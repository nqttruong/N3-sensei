"""Batch generation: plan → prompt → provider (retries, timeout) → validate → regenerate (limited) → save.

Output of a batch directory (default local-content/listening-drafts/<batch>/, git-ignored):
  specs.json              the specs of the batch
  drafts/<specId>.json    accepted drafts (wrapper + content), status UNREVIEWED
  failed/<specId>.json    items that failed, with the last errors and raw output
  prompts/<specId>.md     prompts (`export_prompts`, for manual generation)
  events.jsonl            one JSON line per event (attempt, retry, accepted, failed, skipped)
  generation.log          human-readable log
  report.json             summary of the last run

Resume: an item whose draft exists and still passes the checks is skipped, so an interrupted batch
continues where it stopped. Nothing here writes to the app: drafts are not production content.
"""
from __future__ import annotations

import json
import logging
import threading
import time
from concurrent.futures import ThreadPoolExecutor
from dataclasses import dataclass, field
from datetime import datetime, timezone
from pathlib import Path
from typing import Callable

from . import quality
from .config import Config
from .draft_schema import DRAFT_FORMAT, DRAFT_FORMAT_VERSION, api_schema
from .prompts import PROMPT_VERSION, render
from .providers.base import FatalProviderError, GenerationRequest, TransientProviderError
from .spec import GenerationSpec, validate_spec


@dataclass
class ItemResult:
    spec_id: str
    status: str            # accepted | skipped | failed
    attempts: int = 0
    errors: list[str] = field(default_factory=list)
    warnings: list[str] = field(default_factory=list)


def _write_atomic(path: Path, data) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    tmp = path.with_suffix(path.suffix + ".tmp")
    tmp.write_text(json.dumps(data, ensure_ascii=False, indent=1) + "\n", encoding="utf-8")
    tmp.replace(path)


class Pipeline:
    def __init__(
        self,
        cfg: Config,
        provider,
        kb_records: list[dict],
        batch_dir: Path,
        sleep: Callable[[float], None] = time.sleep,
        clock: Callable[[], datetime] = lambda: datetime.now(timezone.utc),
    ):
        self.cfg = cfg
        self.provider = provider
        self.kb_by_id = {r["id"]: r for r in kb_records}
        self.dir = Path(batch_dir)
        self.sleep = sleep
        self.clock = clock
        self._lock = threading.Lock()
        self.dir.mkdir(parents=True, exist_ok=True)
        self.log = logging.getLogger(f"listening_gen.{self.dir.name}")
        self.log.setLevel(cfg.log_level)
        if not any(isinstance(h, logging.FileHandler) and Path(h.baseFilename) == (self.dir / "generation.log").resolve() for h in self.log.handlers):
            fh = logging.FileHandler(self.dir / "generation.log", encoding="utf-8")
            fh.setFormatter(logging.Formatter("%(asctime)s %(levelname)s %(message)s"))
            self.log.addHandler(fh)

    # ---- events ----

    def _event(self, spec_id: str, event: str, **data) -> None:
        line = {"time": self.clock().isoformat(), "spec": spec_id, "event": event, **data}
        with self._lock, (self.dir / "events.jsonl").open("a", encoding="utf-8") as f:
            f.write(json.dumps(line, ensure_ascii=False) + "\n")

    # ---- one item ----

    def _call(self, request: GenerationRequest):
        """provider.generate with retries on transient errors (exponential backoff, capped)."""
        for retry in range(self.cfg.max_retries + 1):
            try:
                return self.provider.generate(request)
            except TransientProviderError as e:
                if retry == self.cfg.max_retries:
                    raise FatalProviderError(f"gave up after {retry + 1} tries: {e}") from e
                delay = e.retry_after if e.retry_after is not None else min(self.cfg.backoff_max_sec, self.cfg.backoff_base_sec * (2 ** retry))
                self.log.warning("%s: transient error (%s), retry %d in %.1fs", request.spec.specId, e, retry + 1, delay)
                self._event(request.spec.specId, "retry", attempt=request.attempt, retry=retry + 1, delay=delay, error=str(e))
                self.sleep(delay)
        raise AssertionError("unreachable")

    def process(self, spec: GenerationSpec, force: bool = False) -> ItemResult:
        draft_path = self.dir / "drafts" / f"{spec.specId}.json"
        failed_path = self.dir / "failed" / f"{spec.specId}.json"
        if draft_path.exists() and not force:
            try:
                existing = json.loads(draft_path.read_text(encoding="utf-8"))
                errors, warnings = quality.check(existing["content"], spec, self.kb_by_id, existing["content"]["lesson"]["review"]["status"])
            except (json.JSONDecodeError, KeyError, TypeError) as e:
                errors, warnings = [f"unreadable draft: {e}"], []
            if not errors:
                self._event(spec.specId, "skipped", reason="valid draft exists")
                return ItemResult(spec.specId, "skipped", warnings=warnings)
            self.log.info("%s: existing draft no longer valid, regenerating", spec.specId)

        problems = validate_spec(spec, self.kb_by_id)
        if problems:
            return self._fail(spec, failed_path, 0, problems, None)

        attempts = 1 + (self.cfg.max_regenerations if self.provider.supports_regeneration else 0)
        feedback: list[str] | None = None
        last_raw = None
        schema = api_schema()
        for attempt in range(1, attempts + 1):
            prompt = render(spec, self.kb_by_id, feedback)
            request = GenerationRequest(spec, prompt, schema, attempt)
            self._event(spec.specId, "attempt", attempt=attempt, provider=self.provider.name)
            try:
                result = self._call(request)
            except FatalProviderError as e:
                return self._fail(spec, failed_path, attempt, [str(e)], last_raw)
            last_raw = result.raw_text
            if result.content is None:
                feedback = [result.problem or "no content"]
                self.log.warning("%s: attempt %d gave no usable content: %s", spec.specId, attempt, feedback[0])
                continue
            errors, warnings = quality.check(result.content, spec, self.kb_by_id, self.provider.review_status)
            if errors:
                feedback = errors
                self._event(spec.specId, "invalid", attempt=attempt, errors=errors[:20])
                self.log.warning("%s: attempt %d invalid (%d problems)", spec.specId, attempt, len(errors))
                continue
            wrapper = {
                "draftFormat": DRAFT_FORMAT,
                "draftVersion": DRAFT_FORMAT_VERSION,
                "status": "UNREVIEWED",
                "spec": spec.to_dict(),
                "generation": {
                    "provider": self.provider.name, "model": result.model, "promptVersion": prompt.version,
                    "attempts": attempt, "usage": result.usage, "stopReason": result.stop_reason,
                    "generatedAt": self.clock().isoformat(),
                },
                "warnings": warnings,
                "content": result.content,
            }
            _write_atomic(draft_path, wrapper)
            if failed_path.exists():
                failed_path.unlink()
            self._event(spec.specId, "accepted", attempt=attempt, warnings=len(warnings))
            self.log.info("%s: accepted on attempt %d (%d warnings)", spec.specId, attempt, len(warnings))
            return ItemResult(spec.specId, "accepted", attempt, warnings=warnings)
        return self._fail(spec, failed_path, attempts, feedback or ["no valid content"], last_raw)

    def _fail(self, spec, path, attempts, errors, raw) -> ItemResult:
        _write_atomic(path, {"spec": spec.to_dict(), "attempts": attempts, "errors": errors, "rawOutput": raw,
                             "provider": self.provider.name, "promptVersion": PROMPT_VERSION})
        self._event(spec.specId, "failed", attempts=attempts, errors=errors[:20])
        self.log.error("%s: failed after %d attempt(s): %s", spec.specId, attempts, errors[:3])
        return ItemResult(spec.specId, "failed", attempts, errors)

    # ---- batch ----

    def run(self, specs: list[GenerationSpec], force: bool = False) -> dict:
        _write_atomic(self.dir / "specs.json", [s.to_dict() for s in specs])
        self.log.info("batch %s: %d specs, provider %s", self.dir.name, len(specs), self.provider.name)
        with ThreadPoolExecutor(max_workers=self.cfg.concurrency) as pool:
            results = list(pool.map(lambda s: self.process(s, force), specs))
        positions, batch_warnings = self.answer_positions(specs)
        report = {
            "batch": self.dir.name,
            "answerPositions": positions,
            "batchWarnings": batch_warnings,
            "provider": self.provider.name,
            "promptVersion": PROMPT_VERSION,
            "counts": {k: sum(1 for r in results if r.status == k) for k in ("accepted", "skipped", "failed")},
            "items": [{"spec": r.spec_id, "status": r.status, "attempts": r.attempts, "errors": r.errors[:10], "warnings": r.warnings}
                      for r in results],
            "note": "Drafts are UNREVIEWED and not production content: a reviewer must approve them before any pack is built.",
        }
        _write_atomic(self.dir / "report.json", report)
        return report

    def answer_positions(self, specs: list[GenerationSpec]) -> tuple[dict, list[str]]:
        """Where the correct option sits, per option count. A position holding over half of 6+ items is a
        pattern learners can exploit (models tend to put the answer first): reorder before review."""
        counts: dict[str, dict[str, int]] = {}
        for s in specs:
            path = self.dir / "drafts" / f"{s.specId}.json"
            if not path.exists():
                continue
            q = json.loads(path.read_text(encoding="utf-8"))["content"]["lesson"]["questions"][0]
            bucket = counts.setdefault(f"{len(q['options'])} options", {})
            bucket[q["correctOptionId"]] = bucket.get(q["correctOptionId"], 0) + 1
        warnings = []
        for k, bucket in counts.items():
            total = sum(bucket.values())
            top, n = max(bucket.items(), key=lambda kv: kv[1])
            if total >= 6 and n / total > 0.5:
                warnings.append(f"{k}: the answer is option {top} in {n} of {total} items")
        return {k: dict(sorted(v.items())) for k, v in sorted(counts.items())}, warnings

    def export_prompts(self, specs: list[GenerationSpec]) -> list[Path]:
        """Writes the prompt of each spec (for manual generation, e.g. by Claude Code)."""
        _write_atomic(self.dir / "specs.json", [s.to_dict() for s in specs])
        out = []
        for s in specs:
            p = render(s, self.kb_by_id)
            path = self.dir / "prompts" / f"{s.specId}.md"
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_text(f"<!-- prompt {p.version} · spec {s.specId} -->\n# SYSTEM\n\n{p.system}\n\n# USER\n\n{p.user}", encoding="utf-8")
            out.append(path)
        return out
