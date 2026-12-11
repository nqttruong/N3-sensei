"""Human sampling of what the automatic layers passed.

The AI reviewer is not proof of quality. Lessons in NEEDS_REVIEW are always reviewed in full by a
person. Lessons the automatic layers passed (VALIDATING, awaiting sign-off) are accepted only after a
person qualified in Japanese has checked a SAMPLE of them:

- size: max(MIN_SAMPLE, ceil(RATE × eligible)), capped at the number eligible;
- stratified: at least one per question type present, then filled at random (seeded);
- always included: items whose blind-solve confidence was below 0.9 or with any AI score of 3
  (borderline passes);
- acceptance (c = 0): if EVERY sampled item is approved, the rest of the batch can be signed off by
  a reviewer (`approve-batch`); if ANY sampled item is rejected or sent back, every unsampled
  eligible item goes to NEEDS_REVIEW for full review.

Rates are deliberately high while the pipeline is new; lower them only with evidence from several
batches (record the sample outcomes, see report.json).
"""
from __future__ import annotations

import math
import random
from dataclasses import dataclass

MIN_SAMPLE = 5
RATE = 0.3
BORDERLINE_CONFIDENCE = 0.9


@dataclass(frozen=True)
class Candidate:
    lessonId: str
    questionType: str
    confidence: float | None
    minScore: int | None


def plan_sample(candidates: list[Candidate], seed: int, rate: float = RATE, minimum: int = MIN_SAMPLE) -> list[str]:
    if not candidates:
        return []
    rng = random.Random(seed)
    size = min(len(candidates), max(minimum, math.ceil(rate * len(candidates))))
    chosen: list[str] = []
    for c in sorted(candidates, key=lambda c: c.lessonId):
        if (c.confidence is not None and c.confidence < BORDERLINE_CONFIDENCE) or (c.minScore is not None and c.minScore <= 3):
            chosen.append(c.lessonId)
    by_type: dict[str, list[str]] = {}
    for c in sorted(candidates, key=lambda c: c.lessonId):
        by_type.setdefault(c.questionType, []).append(c.lessonId)
    for qt in sorted(by_type):
        if not any(x in chosen for x in by_type[qt]):
            chosen.append(rng.choice(by_type[qt]))
    rest = [c.lessonId for c in sorted(candidates, key=lambda c: c.lessonId) if c.lessonId not in chosen]
    rng.shuffle(rest)
    while len(chosen) < size and rest:
        chosen.append(rest.pop())
    return sorted(chosen)
