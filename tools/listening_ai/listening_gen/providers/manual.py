"""Manual provider: JSON written by hand or by Claude Code (no API key needed).

Looks in a directory for <specId>.json or <lessonId>.json. A file holds the draft content object
(lesson, audioScript, …) or a full draft wrapper with a "content" key. Use `generate.py prompts` to
write the prompts for a batch, produce the JSON from them, then run with --provider manual.
"""
from __future__ import annotations

import json
from pathlib import Path

from .base import FatalProviderError, GenerationRequest, ProviderResult


class ManualProvider:
    name = "manual"
    supports_regeneration = False
    review_status = "AI_GENERATED"

    def __init__(self, directory: Path, model_label: str = "claude-code-manual"):
        self.directory = Path(directory)
        self.model_label = model_label

    def generate(self, request: GenerationRequest) -> ProviderResult:
        for name in (request.spec.specId, request.spec.lessonId):
            path = self.directory / f"{name}.json"
            if path.exists():
                raw = path.read_text(encoding="utf-8")
                try:
                    data = json.loads(raw)
                except json.JSONDecodeError as e:
                    return ProviderResult(None, raw, self.model_label, problem=f"{path.name}: invalid JSON: {e}")
                content = data.get("content", data) if isinstance(data, dict) else data
                return ProviderResult(content, raw, self.model_label, stop_reason="manual")
        raise FatalProviderError(f"no manual file {request.spec.specId}.json or {request.spec.lessonId}.json in {self.directory}")
