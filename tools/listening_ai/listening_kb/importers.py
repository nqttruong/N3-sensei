"""Import of supplementary sources (e.g. an N5/N4 vocabulary list the project has the right to use).

An import is a manifest (JSON) describing ONE source and its records, inline or in a CSV file:

    {
      "format": "n3sensei-listening-kb-import", "formatVersion": 1,
      "source": {"id": "my-n4-list", "name": "...", "license": "...", "licenseVerified": true, "url": null},
      "csv": "my-n4-list.csv"            # or "records": [{...}, ...]
    }

CSV columns: kind,text,reading,meaning_vi,level,tags (tags separated by ';'), note.

Rules:
- the source needs a non-empty license text; an import cannot grant itself the right to be used
  for generation: that is decided in data/source_rights.json (unknown ids stay unusable);
- levels are kept as "import-declared" estimates, never official;
- only content kinds may be imported (not templates, distractors or difficulty rules);
- ids are derived from the content, so an imported word already in the KB merges with it.
"""
from __future__ import annotations

import csv
import json
import re
from pathlib import Path

from . import normalize as N
from .ids import record_id
from .records import LEVELS, Record
from .sources import Registry

IMPORT_FORMAT = "n3sensei-listening-kb-import"
IMPORTABLE_KINDS = ("vocabulary", "grammar", "kanji", "example", "particle", "connector", "contraction", "confusable")
SOURCE_ID = re.compile(r"^[a-z0-9][a-z0-9-]{2,63}$")
RESERVED_PREFIXES = ("n3sensei-", "n3pdf-", "mimikara-", "n2apkg-", "vnjp-np-", "kanjidic2")


class ImportError_(ValueError):
    """An import that must be refused (nothing from it is used)."""


def _check_source(src: dict) -> None:
    sid = src.get("id", "")
    if not SOURCE_ID.match(sid):
        raise ImportError_(f"source id {sid!r} must match {SOURCE_ID.pattern}")
    if sid.startswith(RESERVED_PREFIXES):
        raise ImportError_(f"source id {sid!r} uses a prefix reserved for built-in sources")
    if not (src.get("name") or "").strip():
        raise ImportError_("source.name is required")
    if not (src.get("license") or "").strip():
        raise ImportError_("source.license is required: state the licence or the permission to use the data")
    if not isinstance(src.get("licenseVerified"), bool):
        raise ImportError_("source.licenseVerified must be true or false")


def _rows(manifest: dict, base: Path) -> list[dict]:
    if "records" in manifest:
        return list(manifest["records"])
    if "csv" in manifest:
        path = (base / manifest["csv"]).resolve()
        with path.open(encoding="utf-8-sig", newline="") as f:
            return [
                {"kind": r.get("kind", "").strip(), "text": r.get("text"), "reading": r.get("reading") or None,
                 "meaningVi": r.get("meaning_vi") or None, "level": (r.get("level") or "").strip() or None,
                 "tags": [t.strip() for t in (r.get("tags") or "").split(";") if t.strip()],
                 "metadata": {"note": r["note"]} if r.get("note") else {}}
                for r in csv.DictReader(f)
            ]
    raise ImportError_("manifest needs 'records' or 'csv'")


def load_manifest(path: Path, registry: Registry) -> tuple[list[Record], list[str]]:
    """(records, warnings). Raises ImportError_ when the manifest itself is not acceptable."""
    manifest = json.loads(path.read_text(encoding="utf-8"))
    if manifest.get("format") != IMPORT_FORMAT or manifest.get("formatVersion") != 1:
        raise ImportError_(f"{path.name}: not a {IMPORT_FORMAT} v1 manifest")
    src = manifest.get("source") or {}
    _check_source(src)
    registry.add(src["id"], src["name"], src["license"], src["licenseVerified"], f"import:{path.name}", src.get("url"))
    warnings: list[str] = []
    if src["id"] in registry.unclassified:
        warnings.append(f"{src['id']}: not in source_rights.json, so not usable for generation until a person adds a rule")
    out: list[Record] = []
    for i, row in enumerate(_rows(manifest, path.parent)):
        kind = row.get("kind")
        text = N.clean(row.get("text"))
        if kind not in IMPORTABLE_KINDS:
            warnings.append(f"row {i}: kind {kind!r} cannot be imported, skipped")
            continue
        if not text:
            warnings.append(f"row {i}: empty text, skipped")
            continue
        level = row.get("level")
        if level is not None and level not in LEVELS:
            warnings.append(f"row {i}: level {level!r} is not one of {LEVELS}, kept as unknown")
            level = None
        reading = N.clean(row.get("reading"))
        out.append(Record(
            id=record_id(kind, text, reading), kind=kind, text=text, reading=reading,
            meaning_vi=N.clean(row.get("meaningVi")),
            level=level, level_basis="import-declared" if level else "unknown",
            tags=list(row.get("tags", [])) + ["from:import"],
            sources=[{"sourceId": src["id"], "itemId": str(row.get("id") or i)}],
            metadata=dict(row.get("metadata") or {}),
        ))
    return out, warnings
