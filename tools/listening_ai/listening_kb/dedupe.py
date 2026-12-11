"""Deduplication: records with the same id (same comparison key) are merged into one.

- sources and tags are united;
- the first record (by source priority: usable for generation first, then source id) gives the text,
  reading and meaning; differing meanings are kept in metadata.altMeaningsVi;
- every level estimate is kept in metadata.levelEvidence, and the record's level is the EASIEST one
  (a word filed under N3 by one source and N2 by another is at most N3);
- list metadata are united in order, scalar metadata keep the first non-empty value.
The output is sorted by id, so two builds of the same input are identical.
"""
from __future__ import annotations

from typing import Callable

from .records import Record, easier_level


def _merge_meta(a: dict, b: dict) -> dict:
    out = dict(a)
    for k, v in b.items():
        if k not in out or out[k] in (None, "", [], {}):
            out[k] = v
        elif isinstance(out[k], list) and isinstance(v, list):
            out[k] = out[k] + [x for x in v if x not in out[k]]
    return out


def dedupe(records: list[Record], usable: Callable[[str], bool] = lambda _: True) -> tuple[list[Record], int]:
    """(merged records sorted by id, number of records merged away)."""
    def priority(r: Record):
        first = r.sources[0] if r.sources else {"sourceId": "", "itemId": ""}
        return (r.id, 0 if any(usable(s["sourceId"]) for s in r.sources) else 1, first["sourceId"], first.get("itemId") or "")

    merged: dict[str, Record] = {}
    removed = 0
    for r in sorted(records, key=priority):
        evidence = [{"estimate": r.level, "basis": r.level_basis, "sourceId": s["sourceId"]} for s in r.sources] if r.level else []
        if r.id not in merged:
            r.metadata = dict(r.metadata)
            if evidence:
                r.metadata["levelEvidence"] = evidence
            merged[r.id] = r
            continue
        removed += 1
        m = merged[r.id]
        if r.kind != m.kind:
            raise ValueError(f"id {r.id} used by two kinds: {m.kind} and {r.kind}")
        for s in r.sources:
            if s not in m.sources:
                m.sources.append(s)
        m.tags = sorted(set(m.tags) | set(r.tags))
        if r.meaning_vi and m.meaning_vi and r.meaning_vi != m.meaning_vi:
            alts = m.metadata.setdefault("altMeaningsVi", [])
            if r.meaning_vi not in alts:
                alts.append(r.meaning_vi)
        m.meaning_vi = m.meaning_vi or r.meaning_vi
        m.reading = m.reading or r.reading
        new_level = easier_level(m.level, r.level)
        if new_level != m.level:
            m.level, m.level_basis = new_level, r.level_basis
        m.metadata = _merge_meta(m.metadata, {k: v for k, v in r.metadata.items() if k != "levelEvidence"})
        for e in evidence:
            if e not in m.metadata.setdefault("levelEvidence", []):
                m.metadata["levelEvidence"].append(e)
    return [merged[k] for k in sorted(merged)], removed
