"""Checks of a built Knowledge Base. ERRORS stop the build; WARNINGS go to the report.

Besides field checks, the curated sections are checked against each other and against the shared
listening pack schema (docs/listening/listening-pack.schema.json): question templates must use the
option count and presentation of their question type, every distractor they cite must exist, all
five question types must be covered, and the difficulty rules must be a consistent 1..5 scale.
"""
from __future__ import annotations

import json
import re
from dataclasses import dataclass, field
from pathlib import Path

from . import difficulty
from .ids import PREFIX
from .normalize import is_kana
from .records import KINDS, LEVEL_BASES, LEVELS, Record

REPO = Path(__file__).resolve().parents[3]
PACK_SCHEMA = REPO / "docs/listening/listening-pack.schema.json"

ID = re.compile(r"^[a-z]+-[a-z0-9-]+$")
TAG = re.compile(r"^[a-z0-9-]+(:[A-Za-z0-9_-]+)?$")
CONTRAST_TYPES = {"long-vowel", "sokuon", "voicing", "youon", "moraic-n", "pitch", "homophone", "number", "negation"}
READING_KINDS = {"vocabulary", "particle", "connector", "contraction"}
MEANING_KINDS = {"vocabulary", "grammar", "kanji"}


@dataclass
class Findings:
    errors: list[str] = field(default_factory=list)
    warnings: list[str] = field(default_factory=list)

    def error(self, rid: str, msg: str) -> None:
        self.errors.append(f"{rid}: {msg}")

    def warn(self, rid: str, msg: str) -> None:
        self.warnings.append(f"{rid}: {msg}")


def question_type_rules(path: Path = PACK_SCHEMA) -> dict[str, dict]:
    schema = json.loads(path.read_text(encoding="utf-8"))
    rules = schema["$defs"]["questionType"]["x-n3sensei-rules"]
    return {k: v for k, v in rules.items() if k != "description"}


def _reading_ok(reading: str) -> bool:
    return all(is_kana(part) for part in re.split(r"[／/〜 ]+", reading) if part)


def validate(records: list[Record], source_ids: set[str], qtype_rules: dict[str, dict] | None = None) -> Findings:
    f = Findings()
    qtype_rules = qtype_rules or question_type_rules()
    by_id: dict[str, Record] = {}
    for r in records:
        if r.id in by_id:
            f.error(r.id, "duplicate id")
        by_id[r.id] = r

    for r in records:
        if r.kind not in KINDS:
            f.error(r.id, f"unknown kind {r.kind!r}")
            continue
        if not ID.match(r.id) or not r.id.startswith(PREFIX[r.kind] + "-"):
            f.error(r.id, f"id must match {ID.pattern} and start with '{PREFIX[r.kind]}-'")
        if not (r.text or "").strip():
            f.error(r.id, "empty text")
        if r.level is not None and r.level not in LEVELS:
            f.error(r.id, f"level {r.level!r} not in {LEVELS}")
        if r.level_basis not in LEVEL_BASES:
            f.error(r.id, f"level basis {r.level_basis!r} not in {LEVEL_BASES}")
        if (r.level is None) != (r.level_basis == "unknown"):
            f.error(r.id, "level and basis disagree (a level needs a basis, no level means basis 'unknown')")
        if r.level is None and r.kind not in ("difficulty_rule", "question_template", "distractor"):
            f.warn(r.id, "no level estimate")
        if not r.sources:
            f.error(r.id, "no source")
        for s in r.sources:
            if s.get("sourceId") not in source_ids:
                f.error(r.id, f"source {s.get('sourceId')!r} is not registered")
        for t in r.tags:
            if not TAG.match(t):
                f.error(r.id, f"tag {t!r} must match {TAG.pattern}")
        if r.reading and r.kind in READING_KINDS and not _reading_ok(r.reading):
            # Our own data must be right; a source pack's reading is reported, never rewritten.
            authored = "from:curated" in r.tags or "from:import" in r.tags
            (f.error if authored else f.warn)(r.id, f"reading {r.reading!r} is not kana")
        if r.kind in MEANING_KINDS and not r.meaning_vi and not r.metadata.get("meaningEn"):
            f.warn(r.id, "no meaning")
        if r.kind == "vocabulary" and not r.reading:
            f.warn(r.id, "vocabulary without reading")
        _kind_checks(r, by_id, qtype_rules, f)

    _global_checks(records, qtype_rules, f)
    return f


def _kind_checks(r: Record, by_id: dict[str, Record], qtype_rules: dict, f: Findings) -> None:
    m = r.metadata
    if r.kind in ("vocabulary", "grammar"):
        for ex in m.get("examples", []):
            if ex not in by_id:
                f.error(r.id, f"example {ex} does not exist")
    elif r.kind == "example":
        for link in m.get("linkedRecords", []):
            if link not in by_id:
                f.error(r.id, f"linked record {link} does not exist")
    elif r.kind == "contraction":
        if not m.get("full"):
            f.error(r.id, "metadata.full (the unreduced form) is required")
    elif r.kind == "confusable":
        if m.get("contrastType") not in CONTRAST_TYPES:
            f.error(r.id, f"contrastType must be one of {sorted(CONTRAST_TYPES)}")
        members = m.get("members", [])
        if len(members) < 2:
            f.error(r.id, "a confusable needs at least two members")
        for mem in members:
            if not mem.get("text") or not mem.get("reading") or not _reading_ok(mem["reading"]):
                f.error(r.id, f"member {mem!r} needs text and a kana reading")
    elif r.kind == "register":
        if m.get("type") == "verb-forms":
            for k in ("casual", "polite", "honorific", "humble"):
                if not m.get(k):
                    f.error(r.id, f"verb-forms needs {k}")
        elif m.get("type") == "function":
            if not m.get("forms"):
                f.error(r.id, "function needs forms")
            for form in m.get("forms", []):
                if not form.get("form") or not form.get("register"):
                    f.error(r.id, "each form needs form and register")
        else:
            f.error(r.id, "metadata.type must be verb-forms or function")
    elif r.kind == "topic":
        if not m.get("keyVocabulary"):
            f.error(r.id, "keyVocabulary is required")
        for q in m.get("questionTypes", []):
            if q not in qtype_rules:
                f.error(r.id, f"question type {q} unknown")
    elif r.kind == "question_template":
        q = m.get("questionType")
        if q not in qtype_rules:
            f.error(r.id, f"question type {q!r} unknown")
        else:
            rule = qtype_rules[q]
            if m.get("optionCount") != rule["optionCount"]:
                f.error(r.id, f"{q} has {rule['optionCount']} options (schema), not {m.get('optionCount')}")
            if m.get("optionPresentation") != rule["optionPresentation"]:
                f.error(r.id, f"{q} options are {rule['optionPresentation']} (schema), not {m.get('optionPresentation')}")
        if not m.get("flow"):
            f.error(r.id, "flow is required")
        for d in m.get("commonDistractors", []):
            if by_id.get(d) is None or by_id[d].kind != "distractor":
                f.error(r.id, f"distractor {d} does not exist")
            elif q and q not in by_id[d].metadata.get("appliesTo", []):
                f.warn(r.id, f"distractor {d} does not list {q} in appliesTo")
    elif r.kind == "distractor":
        applies = m.get("appliesTo", [])
        if not applies:
            f.error(r.id, "appliesTo is required")
        for q in applies:
            if q not in qtype_rules:
                f.error(r.id, f"question type {q} unknown")
        if not m.get("guard"):
            f.error(r.id, "guard (when the distractor is valid) is required")


def _global_checks(records: list[Record], qtype_rules: dict, f: Findings) -> None:
    covered = {r.metadata.get("questionType") for r in records if r.kind == "question_template"}
    for q in qtype_rules:
        if q not in covered:
            f.error("question_template", f"no template for {q}")
    rules = sorted((r.metadata for r in records if r.kind == "difficulty_rule"), key=lambda m: m.get("difficulty", 0))
    if rules:
        for p in difficulty.check_rules(rules):
            f.error("difficulty_rule", p)
    else:
        f.error("difficulty_rule", "no difficulty rules")
