"""Extraction from data already in the repository. Files are only READ, never written.

- App content packs (app/src/main/assets/content/*.json, format n3sensei-content-pack):
  vocabulary, grammar, kanji, example sentences. Short examples of kanji packs (a word plus its
  reading, e.g. 注意 / ちゅうい) become vocabulary records.
- Optional: KANJIDIC2 (local, not committed) for kanji with a pre-2010 JLPT level.
"""
from __future__ import annotations

import gzip
import json
import xml.etree.ElementTree as ET
from pathlib import Path

from . import normalize as N
from .ids import record_id
from .records import LEVELS, Record
from .sources import Registry

REPO = Path(__file__).resolve().parents[3]
APP_PACKS = REPO / "app/src/main/assets/content"
PACK_FORMAT = "n3sensei-content-pack"

# KANJIDIC2 <jlpt> is the OLD (pre-2010) 4-level test. Approximate mapping; old level 2 spanned N3 and N2.
OLD_JLPT_TO_N = {"4": "N5", "3": "N4", "2": "N3", "1": "N1"}


def _level(value: str | None) -> str | None:
    v = (value or "").strip().upper()
    return v if v in LEVELS else None


def _src(item: dict, pack: dict) -> str:
    return item.get("sourceId") or pack["pack"]["defaultSourceId"]


def _word_reading(ex: dict) -> str | None:
    """Reading of a kanji-pack example that is a word (origin.reading, else its furigana); None for a sentence."""
    text = N.clean(ex.get("japanese")) or ""
    if len(text) > 10 or any(p in text for p in "。、！？ "):
        return None
    reading = (ex.get("origin") or {}).get("reading")
    if not reading and ex.get("furigana"):
        reading = N.reading_from_furigana(ex["furigana"])
    return N.clean(reading)


def extract_pack(path: Path, registry: Registry) -> list[Record]:
    """Records of one content pack. The file is opened read-only."""
    with path.open(encoding="utf-8") as f:
        pack = json.load(f)
    if pack.get("format") != PACK_FORMAT:
        return []
    meta = pack["pack"]
    pack_id = meta["id"]
    level = _level(meta.get("jlptLevel"))
    origin = f"app-pack:{path.name}"
    for s in pack.get("sources", []):
        registry.add(s["id"], s["name"], s.get("license") or "", bool(s.get("licenseVerified")), origin, s.get("url"))

    examples = {ex["id"]: ex for ex in pack.get("examples", [])}
    out: list[Record] = []
    example_ids: dict[str, str] = {}  # pack example id -> KB example id

    def add_example(ex: dict, linked: str) -> str | None:
        if ex["id"] in example_ids:
            rid = example_ids[ex["id"]]
            for r in out:
                if r.id == rid and linked not in r.metadata["linkedRecords"]:
                    r.metadata["linkedRecords"].append(linked)
            return rid
        text = N.clean(N.strip_furigana(ex.get("japanese") or ""))
        if not text:
            return None
        furi = N.clean(ex.get("furigana"))
        rid = record_id("example", text)
        out.append(Record(
            id=rid, kind="example", text=text,
            reading=N.clean(N.reading_from_furigana(furi)) if furi else None,
            meaning_vi=N.clean(ex.get("translationVi")),
            level=level, level_basis="derived" if level else "unknown",
            tags=["from:app-pack"],
            sources=[{"sourceId": ex.get("sourceId") or meta["defaultSourceId"], "itemId": ex["id"], "pack": pack_id}],
            metadata={"furigana": furi, "linkedRecords": [linked]},
        ))
        example_ids[ex["id"]] = rid
        return rid

    for lesson in pack.get("lessons", []):
        for v in lesson.get("vocabulary", []):
            expr = N.clean(v.get("expression"))
            reading = N.clean(v.get("reading"))
            if not expr:
                continue
            rid = record_id("vocabulary", expr, reading)
            rec = Record(
                id=rid, kind="vocabulary", text=expr, reading=reading, meaning_vi=N.clean(v.get("meaningVi")),
                level=level, level_basis="source-label" if level else "unknown",
                tags=[t for t in v.get("tags", []) if isinstance(t, str)] + ["from:app-pack"],
                sources=[{"sourceId": _src(v, pack), "itemId": v["id"], "pack": pack_id}],
                metadata={"partOfSpeech": N.clean(v.get("partOfSpeech")), "furigana": N.clean(v.get("furigana")), "examples": []},
            )
            for ex_id in v.get("examples", []):
                if ex_id in examples and (kid := add_example(examples[ex_id], rid)):
                    rec.metadata["examples"].append(kid)
            out.append(rec)
        for g in lesson.get("grammar", []):
            pattern = N.clean(g.get("pattern"))
            if not pattern:
                continue
            rid = record_id("grammar", pattern)
            rec = Record(
                id=rid, kind="grammar", text=pattern, meaning_vi=N.clean(g.get("meaningVi")),
                level=level, level_basis="source-label" if level else "unknown",
                tags=["from:app-pack"],
                sources=[{"sourceId": _src(g, pack), "itemId": g["id"], "pack": pack_id}],
                metadata={"structure": N.clean(g.get("structure")), "usage": N.clean(g.get("usage")),
                          "cautionNote": N.clean(g.get("cautionNote")), "examples": []},
            )
            for ex_id in g.get("examples", []):
                if ex_id in examples and (kid := add_example(examples[ex_id], rid)):
                    rec.metadata["examples"].append(kid)
            out.append(rec)
        for k in lesson.get("kanji", []):
            ch = N.clean(k.get("character"))
            if not ch:
                continue
            rid = record_id("kanji", ch)
            out.append(Record(
                id=rid, kind="kanji", text=ch, meaning_vi=N.clean(k.get("meaningVi")),
                level=level, level_basis="source-label" if level else "unknown",
                tags=["from:app-pack"],
                sources=[{"sourceId": _src(k, pack), "itemId": k["id"], "pack": pack_id}],
                metadata={"onReadings": k.get("onReadings", []), "kunReadings": k.get("kunReadings", []),
                          "hanViet": N.clean(k.get("hanViet")), "strokeCount": k.get("strokeCount")},
            ))
            # Words illustrating the kanji become vocabulary.
            for ex_id in k.get("examples", []):
                ex = examples.get(ex_id)
                reading = _word_reading(ex) if ex else None
                if not reading:
                    continue
                word = N.clean(ex["japanese"])
                vid = record_id("vocabulary", word, reading)
                out.append(Record(
                    id=vid, kind="vocabulary", text=word, reading=reading, meaning_vi=N.clean(ex.get("translationVi")),
                    level=level, level_basis="source-label" if level else "unknown",
                    tags=["from:app-pack", "from:kanji-example"],
                    sources=[{"sourceId": ex.get("sourceId") or meta["defaultSourceId"], "itemId": ex["id"], "pack": pack_id}],
                    metadata={"partOfSpeech": None, "furigana": N.clean(ex.get("furigana")), "examples": [], "kanji": [rid]},
                ))
    return out


def extract_app_packs(registry: Registry, packs_dir: Path = APP_PACKS) -> list[Record]:
    records: list[Record] = []
    for path in sorted(packs_dir.glob("*.json")):
        records.extend(extract_pack(path, registry))
    return records


def extract_kanjidic(path: Path, registry: Registry) -> list[Record]:
    """Kanji that KANJIDIC2 files under an old JLPT level (CC BY-SA 4.0, EDRDG). Read-only."""
    registry.add(
        "kanjidic2", "KANJIDIC2 (Electronic Dictionary Research and Development Group)",
        "CC BY-SA 4.0, EDRDG — https://www.edrdg.org/edrdg/licence.html", True, f"file:{path.name}",
        "https://www.edrdg.org/wiki/index.php/KANJIDIC_Project",
    )
    out: list[Record] = []
    opener = gzip.open if path.suffix == ".gz" else open
    with opener(path, "rb") as f:
        for _, el in ET.iterparse(f):
            if el.tag != "character":
                continue
            ch = el.findtext("literal")
            old = el.findtext("misc/jlpt")
            if ch and old in OLD_JLPT_TO_N:
                on = [r.text for r in el.iter("reading") if r.get("r_type") == "ja_on"]
                kun = [r.text for r in el.iter("reading") if r.get("r_type") == "ja_kun"]
                en = [m.text for m in el.iter("meaning") if m.get("m_lang") is None]
                strokes = el.findtext("misc/stroke_count")
                out.append(Record(
                    id=record_id("kanji", ch), kind="kanji", text=ch,
                    level=OLD_JLPT_TO_N[old], level_basis="kanjidic2-old-jlpt",
                    tags=["from:kanjidic2"],
                    sources=[{"sourceId": "kanjidic2", "itemId": ch}],
                    metadata={"onReadings": on, "kunReadings": kun, "meaningEn": en,
                              "strokeCount": int(strokes) if strokes else None, "oldJlpt": int(old)},
                ))
            el.clear()
    return out
