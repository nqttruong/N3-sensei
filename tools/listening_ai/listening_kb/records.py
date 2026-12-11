"""Knowledge Base record and source model (KB format 1).

Every record carries:
- id: stable, kind-prefixed ("voc-…", "grm-…", "prt-wa"…);
- kind: one of KINDS;
- text / reading / meaningVi: the entry itself (reading in kana when known);
- level: an ESTIMATE ({"estimate": "N3", "basis": "…", "official": False}). Since 2010 JLPT has
  published no official vocabulary or grammar list, so "official" is always False and "basis" says
  where the estimate comes from;
- tags, sources (source id + item id in that source), metadata (kind-specific).
"""
from __future__ import annotations

from dataclasses import dataclass, field
from typing import Any

KB_FORMAT = "n3sensei-listening-kb"
KB_FORMAT_VERSION = 1

KINDS = (
    "vocabulary",
    "grammar",
    "kanji",
    "example",
    "particle",
    "connector",
    "contraction",
    "register",
    "topic",
    "confusable",
    "question_template",
    "distractor",
    "difficulty_rule",
)

LEVELS = ("N5", "N4", "N3", "N2", "N1")
LEVEL_ORDER = {lv: i for i, lv in enumerate(LEVELS)}  # lower = easier

# Where a level estimate comes from. None of them is an official JLPT list.
LEVEL_BASES = (
    "source-label",        # the source (textbook, deck, document) files it under this level
    "kanjidic2-old-jlpt",  # KANJIDIC2's pre-2010 JLPT level, mapped (old 4→N5, 3→N4, 2→N3, 1→N1)
    "curator-estimate",    # N3 Sensei's own estimate in the curated files
    "import-declared",     # declared by an imported source's manifest
    "derived",             # computed from linked records (e.g. lowest level among merged sources)
    "unknown",
)

# Who may use a source's content, decided by a person and kept in data/source_rights.json.
RIGHTS = (
    "project-authored",        # written by N3 Sensei itself
    "owner-verified",          # provided by the project owner, right to use confirmed
    "open-license",            # e.g. CC BY-SA (attribution / share-alike apply)
    "unverified-third-party",  # third-party material whose reuse is not verified
)


@dataclass
class Source:
    id: str
    name: str
    license: str
    license_verified: bool
    rights: str
    usable_for_generation: bool
    origin: str
    url: str | None = None

    def to_dict(self) -> dict[str, Any]:
        return {
            "id": self.id,
            "name": self.name,
            "license": self.license,
            "licenseVerified": self.license_verified,
            "rights": self.rights,
            "usableForGeneration": self.usable_for_generation,
            "origin": self.origin,
            "url": self.url,
        }


@dataclass
class Record:
    id: str
    kind: str
    text: str
    reading: str | None = None
    meaning_vi: str | None = None
    level: str | None = None
    level_basis: str = "unknown"
    tags: list[str] = field(default_factory=list)
    sources: list[dict[str, str]] = field(default_factory=list)
    metadata: dict[str, Any] = field(default_factory=dict)

    def to_dict(self) -> dict[str, Any]:
        return {
            "id": self.id,
            "kind": self.kind,
            "text": self.text,
            "reading": self.reading,
            "meaningVi": self.meaning_vi,
            "level": {"estimate": self.level, "basis": self.level_basis, "official": False},
            "tags": sorted(set(self.tags)),
            "sources": sorted(self.sources, key=lambda s: (s["sourceId"], s.get("itemId") or "")),
            "metadata": self.metadata,
        }

    @staticmethod
    def from_dict(d: dict[str, Any]) -> "Record":
        level = d.get("level") or {}
        return Record(
            id=d["id"],
            kind=d["kind"],
            text=d["text"],
            reading=d.get("reading"),
            meaning_vi=d.get("meaningVi"),
            level=level.get("estimate"),
            level_basis=level.get("basis", "unknown"),
            tags=list(d.get("tags", [])),
            sources=[dict(s) for s in d.get("sources", [])],
            metadata=dict(d.get("metadata", {})),
        )


def easier_level(a: str | None, b: str | None) -> str | None:
    """The easier of two estimates (N5 < N4 < N3 < N2 < N1); None counts as unknown."""
    if a is None:
        return b
    if b is None:
        return a
    return a if LEVEL_ORDER[a] <= LEVEL_ORDER[b] else b
