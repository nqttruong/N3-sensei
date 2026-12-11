"""Curated KB sections written for listening (data/curated/*.json), source n3sensei-listening-kb.

Their level is the curator's estimate (basis "curator-estimate"), never an official JLPT level.
"""
from __future__ import annotations

import json
from pathlib import Path

from . import normalize as N
from .records import Record
from .sources import CURATED_SOURCE_ID, DATA, Registry

CURATED_DIR = DATA / "curated"


def register_source(registry: Registry) -> None:
    registry.add(
        CURATED_SOURCE_ID,
        "N3 Sensei tự soạn · Knowledge Base nghe (tools/listening_ai/data/curated)",
        "Do N3 Sensei biên soạn cho Knowledge Base nghe; chưa qua kiểm duyệt chuyên môn. Cấp độ là ước lượng của người biên soạn.",
        False,
        "curated",
    )


def load_file(path: Path) -> list[Record]:
    data = json.loads(path.read_text(encoding="utf-8"))
    kind = data["kind"]
    out = []
    for r in data["records"]:
        level = r.get("level")
        out.append(Record(
            id=r["id"], kind=kind, text=N.clean(r["text"]) or r["text"], reading=N.clean(r.get("reading")),
            meaning_vi=N.clean(r.get("meaningVi")),
            level=level, level_basis="curator-estimate" if level else "unknown",
            tags=list(r.get("tags", [])) + ["from:curated"],
            sources=[{"sourceId": CURATED_SOURCE_ID, "itemId": r["id"], "file": path.name}],
            metadata=dict(r.get("metadata", {})),
        ))
    return out


def load_all(registry: Registry, directory: Path = CURATED_DIR) -> list[Record]:
    register_source(registry)
    records: list[Record] = []
    for path in sorted(directory.glob("*.json")):
        records.extend(load_file(path))
    return records
