"""Review workflow of one generated batch (the directory written by generate.py).

  <batch>/drafts/*.json          input (never modified here)
  <batch>/review/ledger.jsonl    append-only state history (approval history)
  <batch>/review/rules/<id>.json Layer 1 findings
  <batch>/review/ai/<id>.json    Layer 2 blind + critique results
  <batch>/review/sample.json     the human sampling plan
  <batch>/review/validation-report.{json,md}

Only `export_approved` produces input for production, and only from APPROVED lessons whose content
still has the hash that was approved.
"""
from __future__ import annotations

import json
from datetime import datetime, timezone
from pathlib import Path
from typing import Callable

from listening_gen.providers.base import ProviderError

from . import ai_review, rules, sampling
from .decision import decide
from .states import APPROVED, DRAFT, NEEDS_REVIEW, REJECTED, VALIDATING, Ledger, Reviewer, content_hash

APPROVED_FORMAT = "n3sensei-listening-approved"


class WorkflowError(ValueError):
    pass


def _write(path: Path, data) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    tmp = path.with_suffix(path.suffix + ".tmp")
    tmp.write_text(json.dumps(data, ensure_ascii=False, indent=1) + "\n", encoding="utf-8")
    tmp.replace(path)


class ReviewBatch:
    def __init__(self, batch_dir: Path, clock: Callable[[], datetime] = lambda: datetime.now(timezone.utc)):
        self.dir = Path(batch_dir)
        self.review_dir = self.dir / "review"
        self.clock = clock
        self.ledger = Ledger(self.review_dir / "ledger.jsonl", clock)

    # ---- inputs ----

    def drafts(self) -> dict[str, dict]:
        out = {}
        for p in sorted((self.dir / "drafts").glob("*.json")):
            d = json.loads(p.read_text(encoding="utf-8"))
            out[d["content"]["lesson"]["id"]] = d
        return out

    # ---- validation ----

    def validate(self, reviewer=None, approved_corpus: dict[str, dict] | None = None, kb_by_id: dict | None = None, force: bool = False) -> dict:
        drafts = self.drafts()
        reports = rules.check_batch(list(drafts.values()), approved_corpus, kb_by_id)
        summary = {"validated": 0, "skipped": 0}
        for lesson_id, draft in drafts.items():
            h = content_hash(draft["content"])
            state, last = self.ledger.state(lesson_id)
            if state is None:
                self.ledger.transition(lesson_id, DRAFT, "system", "imported from generation batch", h)
                state = DRAFT
            elif last.contentSha256 != h:
                # Content changed since the last decision: any approval is void, start again.
                self.ledger.transition(lesson_id, DRAFT, "system", "content changed since last decision", h)
                state = DRAFT
            elif not force and state != DRAFT:
                summary["skipped"] += 1
                continue
            if state == REJECTED or state == APPROVED:
                summary["skipped"] += 1
                continue
            self.ledger.transition(lesson_id, VALIDATING, "rules", "validation started", h, {"stage": "running"})
            rep = reports[lesson_id]
            _write(self.review_dir / "rules" / f"{lesson_id}.json", {"lessonId": lesson_id, "contentSha256": h, "findings": [f.to_dict() for f in rep.findings]})
            ai = None
            ai_problem = None
            if reviewer is not None and not rep.errors:
                try:
                    ai = ai_review.review(draft, reviewer)
                    _write(self.review_dir / "ai" / f"{lesson_id}.json", {"contentSha256": h, **ai.to_dict()})
                except ProviderError as e:
                    ai_problem = f"AI review failed: {e}"
            correct = draft["content"]["lesson"]["questions"][0]["correctOptionId"]
            d = decide(rep, ai, correct)
            reasons = ([ai_problem] if ai_problem else []) + d.reasons
            actor = "rules" if d.state == REJECTED else ("ai-reviewer" if ai else "rules")
            self.ledger.transition(lesson_id, d.state, actor, "; ".join(reasons)[:2000], h,
                                   {"stage": d.stage, "aiRecommendsReject": d.aiRecommendsReject, "reviewer": getattr(reviewer, "name", None)})
            summary["validated"] += 1
        return summary

    # ---- human steps ----

    def _eligible(self) -> list[str]:
        return [k for k, e in self.ledger.states().items() if e.toState == VALIDATING and e.details.get("stage") == "awaiting-signoff"]

    def plan_sample(self, seed: int) -> dict:
        drafts = self.drafts()
        candidates = []
        for lesson_id in self._eligible():
            ai_path = self.review_dir / "ai" / f"{lesson_id}.json"
            ai = json.loads(ai_path.read_text(encoding="utf-8")) if ai_path.exists() else None
            candidates.append(sampling.Candidate(
                lesson_id, drafts[lesson_id]["content"]["lesson"]["questionType"],
                ai["blind"]["confidence"] if ai else None, min(ai["critique"]["scores"].values()) if ai else None))
        chosen = sampling.plan_sample(candidates, seed)
        plan = {"seed": seed, "createdAt": self.clock().isoformat(), "eligible": sorted(c.lessonId for c in candidates),
                "sample": chosen, "rule": f"max({sampling.MIN_SAMPLE}, ceil({sampling.RATE} x eligible)), stratified by question type, borderline items always; c = 0"}
        _write(self.review_dir / "sample.json", plan)
        return plan

    def record(self, lesson_id: str, reviewer: Reviewer, decision: str, note: str) -> None:
        """A person's decision on one lesson: approve, reject, or revise (back to DRAFT)."""
        drafts = self.drafts()
        if lesson_id not in drafts:
            raise WorkflowError(f"no draft {lesson_id}")
        state, last = self.ledger.state(lesson_id)
        h = content_hash(drafts[lesson_id]["content"])
        if last is None or last.contentSha256 != h:
            raise WorkflowError("validate the current content first")
        sample = self._sample()
        details = {"decision": decision, "note": note, "sampled": lesson_id in (sample or {}).get("sample", []), "qualification": reviewer.qualification}
        actor = f"human:{reviewer.id}"
        if decision == "approve":
            if not reviewer.canApprove:
                raise WorkflowError(f"{reviewer.id} may not approve")
            if state not in (VALIDATING, NEEDS_REVIEW):
                raise WorkflowError(f"cannot approve from {state}")
            if state == NEEDS_REVIEW and not note.strip():
                raise WorkflowError("approving a flagged lesson needs a note explaining why")
            self.ledger.transition(lesson_id, APPROVED, actor, note or "approved", h, details)
        elif decision == "reject":
            self.ledger.transition(lesson_id, REJECTED, actor, note or "rejected", h, details)
        elif decision == "revise":
            self.ledger.transition(lesson_id, DRAFT, actor, note or "sent back for revision", h, details)
        else:
            raise WorkflowError("decision must be approve, reject or revise")

    def _sample(self) -> dict | None:
        p = self.review_dir / "sample.json"
        return json.loads(p.read_text(encoding="utf-8")) if p.exists() else None

    def approve_batch(self, reviewer: Reviewer) -> dict:
        """Sign off the unsampled eligible lessons, only if every sampled lesson was approved."""
        if not reviewer.canApprove:
            raise WorkflowError(f"{reviewer.id} may not approve")
        sample = self._sample()
        if not sample:
            raise WorkflowError("no sampling plan: run `sample` first")
        states = self.ledger.states()
        sampled = sample["sample"]
        undecided = [x for x in sampled if states[x].toState not in (APPROVED, REJECTED, DRAFT)]
        if undecided:
            raise WorkflowError(f"sampled lessons not decided yet: {undecided}")
        failed = [x for x in sampled if states[x].toState != APPROVED]
        rest = [x for x in self._eligible() if x not in sampled]
        if failed:
            for x in rest:
                self.ledger.transition(x, NEEDS_REVIEW, "system", f"sample failed ({', '.join(failed)}): full review required",
                                       states[x].contentSha256, {"sampleFailed": failed})
            return {"approved": [], "escalated": rest, "failedSample": failed}
        for x in rest:
            self.ledger.transition(x, APPROVED, f"human:{reviewer.id}",
                                   f"batch sign-off after sample: {len(sampled)}/{len(sampled)} sampled lessons approved",
                                   states[x].contentSha256, {"batchSignOff": True, "sample": sampled, "qualification": reviewer.qualification})
        return {"approved": rest, "escalated": [], "failedSample": []}

    # ---- production gate ----

    def approved_lessons(self) -> list[dict]:
        """APPROVED lessons whose current content is exactly the approved content, with their history."""
        out = []
        drafts = self.drafts()
        for lesson_id, event in sorted(self.ledger.states().items()):
            if event.toState != APPROVED or lesson_id not in drafts:
                continue
            content = drafts[lesson_id]["content"]
            if content_hash(content) != event.contentSha256:
                continue  # changed after approval: not production content
            out.append({"lessonId": lesson_id, "content": content, "spec": drafts[lesson_id].get("spec"),
                        "approval": {"reviewer": event.actor.removeprefix("human:"), "approvedAt": event.time,
                                     "contentSha256": event.contentSha256,
                                     "history": [e.to_dict() for e in self.ledger.events(lesson_id)]}})
        return out

    def export_approved(self, out_path: Path) -> int:
        lessons = self.approved_lessons()
        _write(Path(out_path), {"format": APPROVED_FORMAT, "formatVersion": 1, "batch": self.dir.name,
                                "note": "Only APPROVED lessons. Input of the audio and pack stages; audio not produced yet.",
                                "lessons": lessons})
        return len(lessons)

    # ---- report ----

    def report(self) -> dict:
        drafts = self.drafts()
        states = self.ledger.states()
        sample = self._sample()
        items = []
        same_model = False
        for lesson_id, d in drafts.items():
            ev = states.get(lesson_id)
            rp = self.review_dir / "rules" / f"{lesson_id}.json"
            ap = self.review_dir / "ai" / f"{lesson_id}.json"
            rule_findings = json.loads(rp.read_text(encoding="utf-8"))["findings"] if rp.exists() else []
            ai = json.loads(ap.read_text(encoding="utf-8")) if ap.exists() else None
            same_model = same_model or bool(ai and ai.get("sameModelFamily"))
            q = d["content"]["lesson"]["questions"][0]
            items.append({
                "lessonId": lesson_id, "questionType": d["content"]["lesson"]["questionType"],
                "state": ev.toState if ev else None, "stage": ev.details.get("stage") if ev else None,
                "reasons": ev.reason if ev else None, "lastActor": ev.actor if ev else None,
                "ruleFindings": rule_findings,
                "ai": None if ai is None else {
                    "reviewer": ai["reviewer"], "model": ai["model"], "sameModelFamily": ai["sameModelFamily"],
                    "blindAnswer": ai["blind"]["chosenOptionId"], "key": q["correctOptionId"],
                    "agrees": ai["blind"]["chosenOptionId"] == q["correctOptionId"], "confidence": ai["blind"]["confidence"],
                    "scores": ai["critique"]["scores"], "verdict": ai["critique"]["verdict"], "issues": ai["critique"]["issues"]},
                "inSample": bool(sample and lesson_id in sample["sample"]),
                "history": len(self.ledger.events(lesson_id)),
            })
        counts = {s: sum(1 for i in items if i["state"] == s) for s in (DRAFT, VALIDATING, NEEDS_REVIEW, APPROVED, REJECTED)}
        limitations = [
            "Lớp 1 chỉ kiểm cấu trúc và tính nhất quán; không đánh giá được nghĩa, độ tự nhiên hay việc đáp án có thật sự duy nhất.",
            "AI reviewer là bằng chứng tham khảo, không phải bằng chứng tuyệt đối: nó có thể sai giống generator, và không bao giờ tự phê duyệt.",
            "Phát hiện gần trùng so n-gram 3 ký tự: bắt được bản chép và sửa nhẹ, không bắt được diễn đạt lại bằng từ khác.",
            "Lấy mẫu của người chỉ ước lượng chất lượng; mẫu đạt không chứng minh mọi bài ngoài mẫu đều đúng.",
        ]
        if same_model:
            limitations.insert(2, ai_review.SAME_MODEL_LIMITATION)
        rep = {"batch": self.dir.name, "counts": counts, "productionReady": counts[APPROVED], "sample": sample,
               "items": items, "limitations": limitations}
        _write(self.review_dir / "validation-report.json", rep)
        (self.review_dir / "validation-report.md").write_text(report_markdown(rep), encoding="utf-8")
        return rep


def report_markdown(rep: dict) -> str:
    c = rep["counts"]
    lines = [f"# Báo cáo kiểm định — batch {rep['batch']}", "",
             f"DRAFT {c['DRAFT']} · VALIDATING {c['VALIDATING']} · NEEDS_REVIEW {c['NEEDS_REVIEW']} · APPROVED {c['APPROVED']} · REJECTED {c['REJECTED']}",
             f"Dùng được cho production (APPROVED): **{rep['productionReady']}**", ""]
    if rep["sample"]:
        lines += [f"Mẫu kiểm tra của người: {', '.join(rep['sample']['sample'])} (seed {rep['sample']['seed']})", ""]
    lines += ["## Giới hạn", ""] + [f"- {x}" for x in rep["limitations"]] + ["", "## Từng bài", ""]
    for it in rep["items"]:
        lines.append(f"### {it['lessonId']} · {it['questionType']} · **{it['state']}**" + (f" ({it['stage']})" if it["stage"] else ""))
        if it["reasons"]:
            lines.append(f"- Lý do: {it['reasons']}")
        errs = [f for f in it["ruleFindings"] if f["severity"] != "INFO"]
        info = [f for f in it["ruleFindings"] if f["severity"] == "INFO"]
        for f in errs:
            lines.append(f"- Lớp 1 {f['severity']} {f['code']} @ {f['path']}: {f['message']}")
        if info:
            lines.append(f"- Lớp 1 INFO: {'; '.join(f['message'] for f in info)}")
        if it["ai"]:
            a = it["ai"]
            lines.append(f"- Lớp 2 ({a['reviewer']}, {a['model']}{', cùng họ model với generator' if a['sameModelFamily'] else ''}): giải mù chọn {a['blindAnswer']} / đáp án {a['key']} "
                         f"({'khớp' if a['agrees'] else 'KHÔNG khớp'}), độ tin cậy {a['confidence']}, verdict {a['verdict']}")
            lines.append("  - điểm: " + ", ".join(f"{k} {v}" for k, v in a["scores"].items()))
            for i in a["issues"]:
                lines.append(f"  - [{i['severity']}] {i['criterion']} @ {i['location']}: {i['descriptionVi']}")
        else:
            lines.append("- Lớp 2: chưa chạy")
        lines.append(f"- Lịch sử: {it['history']} sự kiện; trong mẫu kiểm tra: {'có' if it['inSample'] else 'không'}")
        lines.append("")
    return "\n".join(lines)
