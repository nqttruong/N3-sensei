"""Draft → stage-2 pack lesson (docs/listening/listening-pack.schema.json).

The audio stage (TTS, later) will fill real files, checksums and millisecond ranges. Until then,
`placeholder_audio=True` writes clearly fake values (sha256 of zeros, estimated durations, evenly
spaced ranges) so a draft can be checked against the pack schema and its question-type rules. A pack
built this way is for validation only: its lessons are AI_GENERATED / DRAFT, the app's release
importer refuses them, and it must never be copied into app/src/main.
"""
from __future__ import annotations

import copy

from .quality import estimate_seconds

PLACEHOLDER_SHA = "0" * 64


def pack_lesson(content: dict, placeholder_audio: bool = True) -> dict:
    lesson = copy.deepcopy(content["lesson"])
    target = lesson.pop("targetDurationSec")
    if not placeholder_audio:
        return lesson
    duration_ms = max(1000, int(estimate_seconds(content) * 1000)) if content.get("audioScript") else target * 1000
    lesson["durationMs"] = duration_ms
    lesson["audio"] = [{"id": "main", "role": "MAIN", "path": f"audio/{lesson['id']}.opus", "durationMs": duration_ms,
                        "bytes": 1, "sha256": PLACEHOLDER_SHA}]
    if lesson["optionPresentation"] == "SPOKEN":
        opts = lesson["questions"][0]["options"]
        start = int(duration_ms * 0.6)
        step = max(2, (duration_ms - start) // (len(opts) + 1))
        for i, o in enumerate(opts):
            o["audio"] = {"audioId": "main", "startMs": start + i * step, "endMs": start + i * step + step - 1}
    return lesson


def pack_from_drafts(contents: list[dict], pack_id: str, title: str) -> dict:
    return {
        "format": "n3sensei-listening-pack",
        "formatVersion": 1,
        "pack": {
            "id": pack_id, "title": title, "jlptLevel": "N3", "contentVersion": 1,
            "license": {"text": "AI-generated drafts, not reviewed; placeholder audio. Validation only, never released.", "verified": False},
            "aiGenerated": True,
            "generator": {"pipeline": "tools/listening_ai/listening_gen", "placeholderAudio": True},
        },
        "lessons": [pack_lesson(c) for c in contents],
    }
