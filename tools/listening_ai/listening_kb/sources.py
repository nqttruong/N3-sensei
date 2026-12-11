"""Source registry: every record points to sources registered here, each with a rights decision."""
from __future__ import annotations

import json
from pathlib import Path

from .records import RIGHTS, Source

DATA = Path(__file__).resolve().parents[1] / "data"
CURATED_SOURCE_ID = "n3sensei-listening-kb"


def load_rules(path: Path | None = None) -> list[dict]:
    rules = json.loads((path or DATA / "source_rights.json").read_text(encoding="utf-8"))["rules"]
    for r in rules:
        if r["rights"] not in RIGHTS:
            raise ValueError(f"unknown rights {r['rights']!r} in source_rights.json")
    return rules


def classify(source_id: str, rules: list[dict]) -> tuple[str, bool, str | None]:
    """(rights, usableForGeneration, note). Unknown sources are unverified and not usable."""
    for r in rules:
        hit = source_id == r["match"] if r["kind"] == "exact" else source_id.startswith(r["match"])
        if hit:
            return r["rights"], bool(r["usableForGeneration"]), r.get("note")
    return "unverified-third-party", False, None


class Registry:
    def __init__(self, rules: list[dict] | None = None):
        self.rules = rules if rules is not None else load_rules()
        self.sources: dict[str, Source] = {}
        self.unclassified: set[str] = set()

    def add(self, source_id: str, name: str, license: str, license_verified: bool, origin: str, url: str | None = None) -> Source:
        if source_id in self.sources:
            return self.sources[source_id]
        rights, usable, _ = classify(source_id, self.rules)
        if not any((source_id == r["match"]) if r["kind"] == "exact" else source_id.startswith(r["match"]) for r in self.rules):
            self.unclassified.add(source_id)
        src = Source(source_id, name, license, license_verified, rights, usable, origin, url)
        self.sources[source_id] = src
        return src

    def usable(self, source_id: str) -> bool:
        s = self.sources.get(source_id)
        return bool(s and s.usable_for_generation)
