"""Record ids derived from content, shared by extraction, imports and curation checks.

The same word, pattern or kanji gets the same id whichever source brings it, which is what lets
deduplication merge them.
"""
from __future__ import annotations

from . import normalize as N

PREFIX = {
    "vocabulary": "voc",
    "grammar": "grm",
    "kanji": "kan",
    "example": "exm",
    "particle": "prt",
    "connector": "con",
    "contraction": "ctr",
    "register": "reg",
    "topic": "topic",
    "confusable": "cfs",
    "question_template": "qtp",
    "distractor": "dst",
    "difficulty_rule": "diff",
}


def record_id(kind: str, text: str, reading: str | None = None) -> str:
    if kind == "vocabulary":
        return N.stable_id("voc", N.key(text), N.katakana_to_hiragana(N.clean(reading) or ""))
    if kind == "grammar":
        return N.stable_id("grm", N.grammar_key(text))
    if kind == "kanji":
        return "kan-" + "-".join(f"{ord(c):x}" for c in (N.clean(text) or ""))
    if kind == "example":
        return N.stable_id("exm", N.key(N.strip_furigana(text)))
    return N.stable_id(PREFIX[kind], N.key(text), N.katakana_to_hiragana(N.clean(reading) or ""))
