"""Near-duplicate detection by text similarity (stdlib only).

Japanese has no spaces, so the unit is the character n-gram: each text is normalized (NFKC,
katakana folded to hiragana, punctuation and spaces removed) and cut into overlapping 3-grams;
two texts are compared with the Jaccard index of their 3-gram sets and with containment (how much
of the shorter one is inside the longer one, which catches a short item copied into a long one).

What is compared is the CONTENT a learner would recognise: the characters' lines (narrator lines
are left out, they are templates repeated on purpose) and the options. Question prompts are
template-like too and are left out.

An embedding model would also catch paraphrases with different words. It is not used: it would add
a heavy dependency (a model download or a paid API) for a bank of a few hundred items; `embedder`
lets a caller plug one in later (a function text -> vector; cosine similarity is used then).
"""
from __future__ import annotations

import math
import re
import unicodedata
from dataclasses import dataclass
from typing import Callable

NARRATOR = "n"
DUPLICATE = 0.85   # at or above: the same item (ERROR)
NEAR = 0.55        # at or above: a reviewer must compare them (REVIEW)
_DROP = re.compile(r"[\s、。，．！？!?「」『』（）()…・〜～ー-]")


def normalize(text: str) -> str:
    s = unicodedata.normalize("NFKC", text)
    s = "".join(chr(ord(c) - 0x60) if 0x30A1 <= ord(c) <= 0x30F6 else c for c in s)
    return _DROP.sub("", s)


def shingles(text: str, n: int = 3) -> set[str]:
    s = normalize(text)
    if len(s) < n:
        return {s} if s else set()
    return {s[i:i + n] for i in range(len(s) - n + 1)}


def jaccard(a: set[str], b: set[str]) -> float:
    if not a or not b:
        return 0.0
    return len(a & b) / len(a | b)


def containment(a: set[str], b: set[str]) -> float:
    if not a or not b:
        return 0.0
    return len(a & b) / min(len(a), len(b))


def lesson_text(content: dict) -> str:
    """The recognisable content of a draft: non-narrator lines, then the options."""
    lesson = content["lesson"]
    lines = [u["text"] for u in lesson.get("utterances", []) if u.get("speakerId") != NARRATOR]
    options = [o["text"] for q in lesson.get("questions", []) for o in q.get("options", [])]
    if not lines:  # EXPRESSION: the situation is in narrator lines; it is all there is
        lines = [u["text"] for u in lesson.get("utterances", [])]
    return "\n".join(lines + options)


@dataclass(frozen=True)
class Match:
    a: str
    b: str
    score: float
    jaccard: float
    containment: float

    @property
    def level(self) -> str:
        return "DUPLICATE" if self.score >= DUPLICATE else "NEAR_DUPLICATE" if self.score >= NEAR else "DIFFERENT"


def _cosine(u: list[float], v: list[float]) -> float:
    nu, nv = math.sqrt(sum(x * x for x in u)), math.sqrt(sum(x * x for x in v))
    return 0.0 if nu == 0 or nv == 0 else sum(x * y for x, y in zip(u, v)) / (nu * nv)


def find_similar(
    items: dict[str, str],
    corpus: dict[str, str] | None = None,
    threshold: float = NEAR,
    embedder: Callable[[str], list[float]] | None = None,
) -> list[Match]:
    """Pairs at or above `threshold`: within `items`, and between `items` and `corpus` (e.g. already
    approved lessons). Score = max(jaccard, 0.9 × containment), or cosine when an embedder is given."""
    corpus = corpus or {}
    sh = {k: shingles(v) for k, v in {**corpus, **items}.items()}
    vec = {k: embedder(v) for k, v in {**corpus, **items}.items()} if embedder else {}
    keys = sorted(items)
    out = []
    pairs = [(a, b) for i, a in enumerate(keys) for b in keys[i + 1:]] + [(a, c) for a in keys for c in sorted(corpus) if c != a]
    for a, b in pairs:
        j, c = jaccard(sh[a], sh[b]), containment(sh[a], sh[b])
        score = _cosine(vec[a], vec[b]) if embedder else max(j, 0.9 * c)
        if score >= threshold:
            out.append(Match(a, b, round(score, 3), round(j, 3), round(c, 3)))
    return sorted(out, key=lambda m: -m.score)
