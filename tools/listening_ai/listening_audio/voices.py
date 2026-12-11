"""Voice configuration and stable speaker -> voice assignment."""
from __future__ import annotations

import hashlib
import json
from dataclasses import dataclass
from pathlib import Path

from .tts import Voice

VOICES_FILE = Path(__file__).resolve().parents[1] / "data/voices.json"
NARRATOR = "n"


class VoiceError(ValueError):
    pass


@dataclass(frozen=True)
class VoiceConfig:
    voices: dict[str, Voice]
    styles: dict[str, dict]
    difficulty_speed: dict[int, float]
    timing: dict[str, int]
    levels: dict[str, float]
    option_numbers: list[str]

    def narrator(self) -> Voice:
        for v in self.voices.values():
            if v.role == "narrator":
                return v
        raise VoiceError("no narrator voice")

    def pool(self, gender: str | None) -> list[Voice]:
        speakers = [v for v in self.voices.values() if v.role == "speaker"]
        same = [v for v in speakers if v.gender == gender]
        return sorted(same or speakers, key=lambda v: v.id)


def load(path: Path = VOICES_FILE) -> VoiceConfig:
    data = json.loads(Path(path).read_text(encoding="utf-8"))
    voices = {v["id"]: Voice(v["id"], v["gender"], v["role"], v["params"]) for v in data["voices"]}
    if len(voices) != len(data["voices"]):
        raise VoiceError("voice ids repeat")
    return VoiceConfig(
        voices,
        {k: v for k, v in data["styles"].items() if k != "description"},
        {int(k): float(v) for k, v in data["difficultySpeed"].items()},
        {k: v for k, v in data["timing"].items() if k != "description"},
        data["levels"],
        data["optionNumbers"],
    )


def assign(lesson: dict, cfg: VoiceConfig) -> dict[str, Voice]:
    """speakerId -> Voice. Stable: the same lesson and speaker always get the same voice (hash of
    lessonId and speakerId), distinct speakers of a lesson get distinct voices when the pool allows,
    a speaker's `voice` field is honoured when it names a configured voice of the right gender."""
    out: dict[str, Voice] = {}
    used: set[str] = set()
    for s in sorted(lesson["speakers"], key=lambda s: s["id"]):
        if s["id"] == NARRATOR:
            out[s["id"]] = cfg.narrator()
            continue
        wanted = cfg.voices.get(s.get("voice") or "")
        if wanted and wanted.role == "speaker" and (s.get("gender") in (None, wanted.gender)) and wanted.id not in used:
            out[s["id"]] = wanted
            used.add(wanted.id)
            continue
        pool = cfg.pool(s.get("gender"))
        start = int(hashlib.sha256(f"{lesson['id']}/{s['id']}".encode()).hexdigest(), 16) % len(pool)
        for k in range(len(pool)):
            v = pool[(start + k) % len(pool)]
            if v.id not in used:
                break
        out[s["id"]] = v
        used.add(v.id)
    out.setdefault(NARRATOR, cfg.narrator())  # instructions, questions, option numbers
    return out
