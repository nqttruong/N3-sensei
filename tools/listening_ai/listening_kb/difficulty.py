"""Internal difficulty scale 1–5 for listening items (NOT a JLPT scale).

The thresholds live in data/curated/difficulty_rules.json; this module only applies them:
each dimension gets the lowest level whose criterion still contains the value, and the overall
level is max(median, highest − 1): one very hard dimension raises the item, but cannot alone
make it the hardest level.
"""
from __future__ import annotations

import json
from dataclasses import dataclass
from pathlib import Path
from statistics import median

from .sources import DATA

RULES_PATH = DATA / "curated" / "difficulty_rules.json"
NUMERIC = ("speechRate", "durationSec", "turns", "aboveLevelVocabRatio", "contractions", "mentionedDistractors", "infoChanges")
CATEGORICAL = ("inference",)
DIMENSIONS = NUMERIC + CATEGORICAL


@dataclass(frozen=True)
class Assessment:
    level: int
    per_dimension: dict[str, int]


def load_rules(path: Path = RULES_PATH) -> list[dict]:
    """The five rule records' criteria, ordered 1..5."""
    data = json.loads(path.read_text(encoding="utf-8"))
    rules = sorted((r["metadata"] for r in data["records"]), key=lambda m: m["difficulty"])
    return rules


def check_rules(rules: list[dict]) -> list[str]:
    """Problems with a rule set: levels 1..5, every dimension present, thresholds non-decreasing."""
    problems = []
    if [r["difficulty"] for r in rules] != [1, 2, 3, 4, 5]:
        problems.append("difficulty levels must be exactly 1..5")
    for dim in DIMENSIONS:
        if any(dim not in r["criteria"] for r in rules):
            problems.append(f"dimension {dim} missing in a level")
            continue
        if dim in NUMERIC:
            bounds = [r["criteria"][dim]["max"] for r in rules]
            if bounds[-1] is not None:
                problems.append(f"{dim}: level 5 must be unbounded (max null)")
            finite = [b for b in bounds[:-1]]
            if any(b is None for b in finite) or finite != sorted(finite):
                problems.append(f"{dim}: thresholds of levels 1–4 must be set and non-decreasing")
        else:
            sets = [set(r["criteria"][dim]["values"]) for r in rules]
            if any(not a <= b for a, b in zip(sets, sets[1:])):
                problems.append(f"{dim}: each level must accept the values of the level below")
    return problems


def assess(features: dict, rules: list[dict] | None = None) -> Assessment:
    """Difficulty of an item from its measured features (missing dimensions are ignored)."""
    rules = rules or load_rules()
    per: dict[str, int] = {}
    for dim in DIMENSIONS:
        if dim not in features or features[dim] is None:
            continue
        value = features[dim]
        for r in rules:
            c = r["criteria"][dim]
            fits = (c["max"] is None or value <= c["max"]) if dim in NUMERIC else value in c["values"]
            if fits:
                per[dim] = r["difficulty"]
                break
        else:
            raise ValueError(f"{dim}={value!r} fits no level")
    if not per:
        raise ValueError("no known feature to assess")
    levels = sorted(per.values())
    overall = max(int(median(levels) + 0.5), max(levels) - 1)  # median rounded half up
    return Assessment(min(5, max(1, overall)), per)
