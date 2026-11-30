"""Normalize the user's Anki export "N2" into app-compatible content packs (staging only).

Usage (from the repository root):
  python3 -I tools/content/n2_anki/build_dataset.py [--strict] [--no-media-hash] \\
      N2-20261127002611 app/src/main/assets/content local-content/n2 docs/data/n2

Arguments:
  source       the extracted .apkg folder (or the .apkg file); read only, never changed
  assets dir   the bundled packs (read only): their ids must not collide with N2 ids
  out dir      staging output (gitignored local-content/): packs, dataset, reports, manifest
  tables dir   tracked trace tables, validation report and manifest (docs/data/n2)

Outputs in <out dir>:
  n2-vocab.json, n2-grammar.json   content packs, format n3sensei-content-pack v1, jlptLevel N2
  n2-dataset.json                  every note: raw fields, normalized fields, issues, status
  media-manifest.json              every media file: name, size, SHA-256, format, size check, users
  validation-report.json           counts, categories, issues by code, id checks, N3 overlap
  review.tsv                       records with an error (left out) or a warning (to check)
  stats.json                       before (source) / after (packs) counts
  manifest.json                    SHA-256 of the source and of every output: the dataset version
Copies of review.tsv, stats.json, validation-report.json, manifest.json and VALIDATION.md, plus the
trace tables n2-vocab.tsv / n2-grammar.tsv, go to <tables dir>.

Kanji N2: with --kanjidic=<kanjidic2.xml.gz> this script also runs tools/content/n2_kanji/build_pack.py
--ignore-other-decks on the same source into <out dir>/kanji/, then compares that staged pack with the
bundled one (same ids? which words changed upstream?) and adds its skipped notes to the review list.

Deterministic: same inputs give byte-identical outputs (no timestamps, sorted keys and lists), so a
second run changes nothing and creates no duplicate. With --strict, any error-level issue fails.
"""
from __future__ import annotations

import csv
import hashlib
import io
import json
import re
import struct
import subprocess
import sys
from collections import Counter, defaultdict
from pathlib import Path

HERE = Path(__file__).parent
sys.path.insert(0, str(HERE))
sys.path.insert(0, str(HERE.parent / "n2_kanji"))
from apkg import Apkg, _zstd  # noqa: E402
import normalize as N  # noqa: E402

AUDIO_EXT = (".mp3", ".ogg", ".wav", ".m4a", ".aac", ".flac", ".opus")
SECTION_HINTS = {"reading": re.compile(r"読解|Đọc hiểu|Reading", re.I), "listening": re.compile(r"聴解|Nghe hiểu|Listening", re.I),
                 "exam": re.compile(r"模試|Đề thi|Exam|Mock|問題", re.I)}

SOURCE_DECK = "n2apkg-deck"
DECK_LICENSE = ("Bộ thẻ Anki “N2” (Từ Vựng N2, Ngữ Pháp N2) do chủ dự án cung cấp để học trong ứng dụng; quyền dùng lại "
                "nội dung bộ thẻ chưa được xác minh.")


def sha256(data: bytes) -> str:
    return hashlib.sha256(data).hexdigest()


def dump(obj) -> bytes:
    return (json.dumps(obj, ensure_ascii=False, indent=1, sort_keys=False) + "\n").encode("utf-8")


# ---- media --------------------------------------------------------------------------------------

def image_info(data: bytes) -> dict:
    """Format, pixel size and completeness of a PNG/JPEG (no decoding library needed)."""
    if data.startswith(b"\x89PNG\r\n\x1a\n"):
        ok = len(data) >= 33 and data[12:16] == b"IHDR"
        w, h = struct.unpack(">II", data[16:24]) if ok else (None, None)
        return {"format": "png", "width": w, "height": h, "complete": data.rstrip(b"\x00").endswith(b"IEND\xaeB`\x82")}
    if data.startswith(b"\xff\xd8\xff"):
        w = h = None
        i = 2
        while i + 9 < len(data):
            if data[i] != 0xFF:
                i += 1
                continue
            marker = data[i + 1]
            if marker in (0xC0, 0xC1, 0xC2, 0xC3, 0xC5, 0xC6, 0xC7, 0xC9, 0xCA, 0xCB, 0xCD, 0xCE, 0xCF):
                h, w = struct.unpack(">HH", data[i + 5:i + 9])
                break
            if marker in (0xD8, 0x01) or 0xD0 <= marker <= 0xD7:
                i += 2
                continue
            i += 2 + struct.unpack(">H", data[i + 2:i + 4])[0]
        return {"format": "jpeg", "width": w, "height": h, "complete": data.rstrip(b"\x00").endswith(b"\xff\xd9")}
    return {"format": "unknown", "width": None, "height": None, "complete": False}


def media_manifest(deck: Apkg, users: dict[str, list[int]], hash_media: bool) -> tuple[list[dict], list[dict]]:
    entries, problems = [], []
    for index, name in enumerate(deck.media_names):
        member = deck.media_member(name)
        stored = deck.raw_member(member)
        entry = {"index": index, "name": name, "member": member, "storedBytes": len(stored), "storedSha256": sha256(stored),
                 "usedBy": sorted(users.get(name, []))}
        ext = Path(name).suffix.lower()
        if hash_media:
            try:
                data = _zstd(stored) if deck.format == "anki21b" else stored
            except Exception as e:  # noqa: BLE001 - reported, never fatal for the dataset
                problems.append({"name": name, "code": "media-not-decompressible", "detail": str(e)[:120]})
                entries.append(entry)
                continue
            info = image_info(data) if ext not in AUDIO_EXT else {"format": ext[1:], "width": None, "height": None, "complete": len(data) > 0}
            entry.update({"bytes": len(data), "sha256": sha256(data), **info})
            expected = {".png": "png", ".jpg": "jpeg", ".jpeg": "jpeg"}.get(ext)
            if len(data) == 0:
                problems.append({"name": name, "code": "media-empty", "detail": ""})
            elif expected and info["format"] != expected:
                problems.append({"name": name, "code": "media-format-mismatch", "detail": f"{ext} nhưng nội dung là {info['format']}"})
            elif not info["complete"]:
                problems.append({"name": name, "code": "media-truncated", "detail": f"{info['format']} thiếu phần kết thúc"})
        if not entry["usedBy"]:
            problems.append({"name": name, "code": "media-unused", "detail": ""})
        entries.append(entry)
    for name, notes in sorted(users.items()):
        if not deck.has_media(name):
            problems.append({"name": name, "code": "media-missing", "detail": f"được note {sorted(notes)[:3]} tham chiếu"})
    return entries, problems


# ---- ids ----------------------------------------------------------------------------------------

def existing_ids(assets: Path) -> dict[str, set[str]]:
    """Every id used by a bundled content pack, by kind (lessons, items, examples, exercises)."""
    out: dict[str, set[str]] = defaultdict(set)
    for path in sorted(assets.glob("*.json")):
        data = json.loads(path.read_text(encoding="utf-8"))
        if data.get("format") != "n3sensei-content-pack":
            continue
        out["pack"].add(data["pack"]["id"])
        out["example"].update(e["id"] for e in data.get("examples", []))
        for lesson in data.get("lessons", []):
            out["lesson"].add(lesson["id"])
            for kind in ("vocabulary", "kanji", "grammar"):
                for item in lesson.get(kind, []):
                    out[kind].add(item["id"])
                    out["exercise"].update(x["id"] for x in item.get("exercises", []))
    return out


def n3_content(assets: Path) -> tuple[set[tuple[str, str]], set[str]]:
    words, patterns = set(), set()
    for path in sorted(assets.glob("*.json")):
        data = json.loads(path.read_text(encoding="utf-8"))
        if data.get("format") != "n3sensei-content-pack" or data["pack"].get("jlptLevel", "N3") != "N3":
            continue
        for lesson in data["lessons"]:
            words.update((v["expression"], v["reading"]) for v in lesson.get("vocabulary", []))
            patterns.update(re.sub(r"[〜～~\s]", "", g["pattern"]) for g in lesson.get("grammar", []))
    return words, patterns


# ---- packs --------------------------------------------------------------------------------------

def pack_shell(pack_id: str, title: str) -> dict:
    return {
        "format": "n3sensei-content-pack", "formatVersion": 1,
        "pack": {"id": pack_id, "title": title, "version": 1, "jlptLevel": N.LEVEL, "defaultSourceId": SOURCE_DECK},
        "sources": [{"id": SOURCE_DECK, "name": "Bộ thẻ Anki “N2” (chủ dự án cung cấp)", "url": None,
                     "license": DECK_LICENSE, "attribution": None, "licenseVerified": False}],
        "tags": [], "examples": [], "lessons": [],
    }


def lesson_for(pack: dict, lessons: dict, prefix: str, deck: str, kind: str, title_prefix: str) -> dict | None:
    found = N.lesson_of(deck)
    if found is None:
        return None
    number, tail = found
    lid = N.lesson_id(prefix, number)
    if lid not in lessons:
        lessons[lid] = {"id": lid, "number": number, "title": f"{title_prefix} · {tail}", "description": f"Theo deck Anki “{deck}”.",
                        "vocabulary": [], "kanji": [], "grammar": []}
        pack["lessons"].append(lessons[lid])
    return lessons[lid]


def main(argv: list[str]) -> int:
    strict = "--strict" in argv
    hash_media = "--no-media-hash" not in argv
    kanjidic = next((a.split("=", 1)[1] for a in argv if a.startswith("--kanjidic=")), None)
    args = [a for a in argv if not a.startswith("--")]
    source, assets, out_dir, tables_dir = (Path(a) for a in args[:4])
    out_dir.mkdir(parents=True, exist_ok=True)
    tables_dir.mkdir(parents=True, exist_ok=True)

    deck = Apkg(str(source))
    try:
        cards = deck.cards()
        decks = deck.decks()
        note_types = {i: n for i, n in deck.db.execute("select id, name from notetypes")} if deck.format == "anki21b" else {}
        revlog = deck.db.execute("select count(*) from revlog").fetchone()[0]
        notes_total = deck.db.execute("select count(*) from notes").fetchone()[0]
        source_files = {}
        for member in ("collection.anki21b", "collection.anki21", "collection.anki2", "media", "meta"):
            try:
                source_files[member] = sha256(deck.raw_member(member))
            except (KeyError, FileNotFoundError):
                pass

        by_category: dict[str, list[dict]] = defaultdict(list)
        for c in cards:
            by_category[N.category_of(c["deck"])].append(c)
        ids = existing_ids(assets)
        n3_words, n3_patterns = n3_content(assets)

        # ---- vocabulary
        vocab_pack = pack_shell(N.VOCAB_PACK, "Từ vựng N2 (theo bộ thẻ Anki Từ Vựng N2)")
        vocab_lessons: dict[str, dict] = {}
        vocab_records = []
        seen_entry: dict[tuple, str] = {}
        seen_word: dict[tuple, str] = {}
        for c in by_category["vocabulary"]:
            rec = N.parse_vocabulary(c)
            rec["category"] = "vocabulary"
            lesson = lesson_for(vocab_pack, vocab_lessons, N.VOCAB_PREFIX, c["deck"], "vocabulary", "Từ vựng N2")
            if lesson is None:
                rec["issues"].append({"severity": "error", "code": "lesson-not-found", "detail": c["deck"]})
            key = (rec["expression"], rec["reading"], rec["meaningVi"])
            if key in seen_entry:
                # The app's validator keeps one entry per word + reading + meaning.
                rec["issues"].append({"severity": "error", "code": "duplicate-entry", "detail": f"trùng {seen_entry[key]}"})
            elif (rec["expression"], rec["reading"]) in seen_word:
                rec["issues"].append({"severity": "info", "code": "same-word-other-meaning", "detail": f"cùng từ và cách đọc với {seen_word[(rec['expression'], rec['reading'])]}"})
            if (rec["expression"], rec["reading"]) in n3_words:
                rec["issues"].append({"severity": "info", "code": "also-in-n3", "detail": f"{rec['expression']} ({rec['reading']})"})
            for kind, value in (("vocabulary", rec["id"]), *(("example", e["id"]) for e in rec["examples"])):
                if value in ids[kind]:
                    rec["issues"].append({"severity": "error", "code": "id-collision", "detail": f"{kind} {value} đã có trong gói đi kèm"})
            rec["lessonId"] = lesson["id"] if lesson else None
            rec["status"] = "excluded" if N.has_error(rec) else "included"
            if rec["status"] == "included":
                seen_entry.setdefault(key, rec["id"])
                seen_word.setdefault((rec["expression"], rec["reading"]), rec["id"])
                for e in rec["examples"]:
                    vocab_pack["examples"].append({**e, "sourceId": SOURCE_DECK, "origin": {"note": rec["noteId"]}})
                lesson["vocabulary"].append({
                    "id": rec["id"], "expression": rec["expression"], "reading": rec["reading"], "furigana": rec["furigana"],
                    "meaningVi": rec["meaningVi"], "partOfSpeech": None, "note": None, "examples": [e["id"] for e in rec["examples"]],
                    "tags": [], "sourceId": SOURCE_DECK,
                    "origin": {"deck": rec["deck"], "note": rec["noteId"], "guid": rec["guid"], "section": rec["section"],
                               "hanViet": rec["hanViet"], "english": rec["english"], "readingNote": rec["readingNote"],
                               "images": rec["images"], "ankiTags": rec["tags"],
                               "flags": sorted({i["code"] for i in rec["issues"] if i["severity"] != "error"})},
                })
            vocab_records.append(rec)

        # ---- grammar
        grammar_pack = pack_shell(N.GRAMMAR_PACK, "Ngữ pháp N2 (theo bộ thẻ Anki Ngữ Pháp N2)")
        grammar_lessons: dict[str, dict] = {}
        grammar_records = []
        seen_pattern: dict[str, str] = {}
        for c in by_category["grammar"]:
            rec = N.parse_grammar(c)
            rec["category"] = "grammar"
            lesson = lesson_for(grammar_pack, grammar_lessons, N.GRAMMAR_PREFIX, c["deck"], "grammar", "Ngữ pháp N2")
            if lesson is None:
                rec["issues"].append({"severity": "error", "code": "lesson-not-found", "detail": c["deck"]})
            if rec["pattern"]:
                bare = re.sub(r"[〜～~\s]", "", rec["pattern"])
                if bare in seen_pattern:
                    rec["issues"].append({"severity": "warning", "code": "pattern-repeated", "detail": f"cùng mẫu với {seen_pattern[bare]}"})
                if bare in n3_patterns:
                    rec["issues"].append({"severity": "info", "code": "also-in-n3", "detail": rec["pattern"]})
            for kind, value in (("grammar", rec["id"]), *(("example", e["id"]) for e in rec["examples"])):
                if value in ids[kind]:
                    rec["issues"].append({"severity": "error", "code": "id-collision", "detail": f"{kind} {value} đã có trong gói đi kèm"})
            rec["lessonId"] = lesson["id"] if lesson else None
            rec["status"] = "excluded" if N.has_error(rec) else "included"
            if rec["status"] == "included":
                seen_pattern.setdefault(re.sub(r"[〜～~\s]", "", rec["pattern"]), rec["id"])
                for e in rec["examples"]:
                    grammar_pack["examples"].append({**e, "sourceId": SOURCE_DECK, "origin": {"note": rec["noteId"]}})
                lesson["grammar"].append({
                    "id": rec["id"], "pattern": rec["pattern"], "structure": rec["structure"], "meaningVi": rec["meaningVi"],
                    "usage": rec["usage"], "cautionNote": None, "examples": [e["id"] for e in rec["examples"]], "exercises": [],
                    "sourceId": SOURCE_DECK,
                    "origin": {"deck": rec["deck"], "note": rec["noteId"], "guid": rec["guid"], "layout": rec["layout"],
                               "mnemonic": rec["mnemonic"], "cloze": rec["sentence"] if rec["cloze"] else None,
                               "translationVi": rec["translationVi"],
                               "flags": sorted({i["code"] for i in rec["issues"] if i["severity"] != "error"})},
                })
            grammar_records.append(rec)

        for pack in (vocab_pack, grammar_pack):
            pack["lessons"].sort(key=lambda l: l["number"])
            for kind in ("lesson",):
                for l in pack["lessons"]:
                    if l["id"] in ids[kind]:
                        raise SystemExit(f"id collision: lesson {l['id']} already in a bundled pack")
            if pack["pack"]["id"] in ids["pack"]:
                raise SystemExit(f"pack id {pack['pack']['id']} already bundled")

        # ---- media
        users: dict[str, list[int]] = defaultdict(list)
        for c in cards:
            for value in c["values"]:
                for name in N.media_refs(value):
                    users[name].append(c["note_id"])
        media, media_problems = media_manifest(deck, users, hash_media)
    finally:
        deck.close()

    kanji = build_kanji(source, assets, out_dir, kanjidic) if kanjidic else None

    # ---- categories actually present
    audio_refs = sum(len(N.SOUND.findall(v)) for c in cards for v in c["values"])
    audio_files = [m for m in media if m["name"].lower().endswith(AUDIO_EXT)]
    image_files = [m for m in media if not m["name"].lower().endswith(AUDIO_EXT)]
    deck_hits = {k: sorted(d for d in decks.values() if rx.search(d)) for k, rx in SECTION_HINTS.items()}
    unused_types = sorted(n for i, n in note_types.items() if not any(c["note_type"] == i for c in cards))
    explanation_notes = sum(1 for r in grammar_records if r["meaningVi"] or r["structure"])
    categories = {
        "vocabulary": {"notes": len(by_category["vocabulary"]), "evidence": f"deck {N.VOCAB_DECK}*, note types TuVungN2_Model/TuVungN2_Visual_Model"},
        "kanji": {"notes": len(by_category["kanji"]), "evidence": f"deck {N.KANJI_DECK}* (tools/content/n2_kanji)"},
        "grammar": {"notes": len(by_category["grammar"]), "evidence": f"deck {N.GRAMMAR_DECK}*"},
        "reading": {"notes": 0, "evidence": f"không có deck/note đọc hiểu (deck khớp: {deck_hits['reading']})"},
        "listening": {"notes": 0, "evidence": f"không có audio: {audio_refs} tham chiếu [sound:], {len(audio_files)} file audio (deck khớp: {deck_hits['listening']})"},
        "examQuestions": {"notes": 0, "evidence": f"không có câu hỏi trắc nghiệm có đáp án; note type không dùng: {unused_types}; deck khớp: {deck_hits['exam']}"},
        "explanation": {"notes": explanation_notes, "evidence": "giải thích ngữ pháp nằm trong mặt sau thẻ ngữ pháp (Ý nghĩa, Cách chia, Bối cảnh, Mẹo nhớ); không có lời giải đề thi"},
        "mediaAssets": {"files": len(media), "images": len(image_files), "audio": len(audio_files),
                        "evidence": "ảnh minh họa (HinhMinhHoa của từ vựng, ảnh trong thẻ Kanji); không đưa vào gói"},
        "other": {"notes": len(by_category["other"]), "decks": sorted({c["deck"] for c in by_category["other"]})},
    }

    # ---- report rows
    review_rows = []
    issue_counts: dict[str, Counter] = {"vocabulary": Counter(), "grammar": Counter()}
    for rec in vocab_records + grammar_records:
        for i in rec["issues"]:
            issue_counts[rec["category"]][f"{i['severity']}:{i['code']}"] += 1
            if i["severity"] in ("error", "warning"):
                label = rec.get("expression") or rec.get("pattern") or (rec.get("sentence") or "")[:40]
                review_rows.append([rec["category"], i["severity"], i["code"], rec["id"], str(rec["noteId"]), rec["deck"].split("::")[-1],
                                    label, i["detail"]])
    for p in media_problems:
        review_rows.append(["media", "warning", p["code"], p["name"], "", "", "", p["detail"]])
    if kanji:
        for row in kanji["review"]:
            review_rows.append(row)
    review_rows.sort(key=lambda r: (r[0], {"error": 0, "warning": 1}[r[1]], r[2], r[3]))

    def pack_counts(pack: dict, kind: str) -> dict:
        return {"lessons": len(pack["lessons"]), "items": sum(len(l[kind]) for l in pack["lessons"]), "examples": len(pack["examples"])}

    stats = {
        "before": {
            "format": "anki21b" if "collection.anki21b" in source_files else "older", "notes": notes_total, "cards": len(cards),
            "decks": len([d for d in decks.values() if d.startswith("N2::") and d.count("::") >= 2]),
            "byCategory": {k: len(v) for k, v in sorted(by_category.items())},
            "mediaFiles": len(media), "reviewLogEntries": revlog,
        },
        "after": {
            "n2-vocab": pack_counts(vocab_pack, "vocabulary"),
            "n2-grammar": pack_counts(grammar_pack, "grammar"),
            "excluded": {"vocabulary": sum(r["status"] == "excluded" for r in vocab_records),
                         "grammar": sum(r["status"] == "excluded" for r in grammar_records)},
            "toCheck": {"vocabulary": sum(r["status"] == "included" and any(i["severity"] == "warning" for i in r["issues"]) for r in vocab_records),
                        "grammar": sum(r["status"] == "included" and any(i["severity"] == "warning" for i in r["issues"]) for r in grammar_records)},
            "kanji": kanji["stats"] if kanji else "not built (pass --kanjidic=…)",
            "mediaInPacks": 0,
        },
    }
    report = {
        "tool": N.TOOL_VERSION,
        "categories": categories,
        "issues": {k: dict(sorted(v.items())) for k, v in issue_counts.items()},
        "media": {"files": len(media), "problems": dict(sorted(Counter(p["code"] for p in media_problems).items())),
                  "hashed": hash_media, "storedBytes": sum(m["storedBytes"] for m in media),
                  "bytes": sum(m.get("bytes", 0) for m in media) if hash_media else None,
                  "formats": dict(sorted(Counter(m.get("format", "?") for m in media).items()))},
        "ids": {"prefixes": {"vocabulary": f"{N.VOCAB_PREFIX}-v<note id>", "vocabularyExample": f"{N.VOCAB_PREFIX}-x-<note id>-<n>",
                             "grammar": f"{N.GRAMMAR_PREFIX}-g<note id>", "grammarExample": f"{N.GRAMMAR_PREFIX}-x-<note id>-<n>",
                             "lessons": f"{N.VOCAB_PREFIX}-lNN / {N.GRAMMAR_PREFIX}-lNN"},
                "collisionsWithBundledPacks": sum(1 for r in vocab_records + grammar_records for i in r["issues"] if i["code"] == "id-collision"),
                "bundledPacksChecked": sorted(ids["pack"])},
        "n3Overlap": {"vocabulary": sum(1 for r in vocab_records for i in r["issues"] if i["code"] == "also-in-n3"),
                      "grammar": sum(1 for r in grammar_records for i in r["issues"] if i["code"] == "also-in-n3")},
        "layouts": dict(sorted(Counter(r["layout"] for r in grammar_records).items())),
        "kanji": kanji["report"] if kanji else None,
    }
    dataset = {
        "schema": N.DATASET_SCHEMA, "tool": N.TOOL_VERSION, "level": N.LEVEL,
        "source": {"files": source_files},
        "vocabulary": vocab_records, "grammar": grammar_records,
    }

    outputs = {
        "n2-vocab.json": dump(vocab_pack),
        "n2-grammar.json": dump(grammar_pack),
        "n2-dataset.json": dump(dataset),
        "media-manifest.json": dump(media),
        "validation-report.json": dump(report),
        "stats.json": dump(stats),
        "review.tsv": tsv(["category", "severity", "code", "id", "note", "deck", "label", "detail"], review_rows),
    }
    kanji_outputs = {}
    if kanji:
        for name in ("n2-kanji.json", "report.json"):
            kanji_outputs[f"kanji/{name}"] = (out_dir / "kanji" / name).read_bytes()
    media_set = sha256("\n".join(f"{m['name']}\t{m['storedSha256']}" for m in media).encode())
    manifest = {
        "tool": N.TOOL_VERSION, "schema": N.DATASET_SCHEMA,
        "source": {"files": source_files, "mediaSetSha256": media_set, "mediaFiles": len(media)},
        "outputs": {name: {"sha256": sha256(data), "bytes": len(data)} for name, data in sorted({**outputs, **kanji_outputs}.items())},
    }
    manifest["datasetVersion"] = sha256(json.dumps(manifest["outputs"], sort_keys=True).encode())[:16]
    outputs["manifest.json"] = dump(manifest)

    for name, data in outputs.items():
        write_if_changed(out_dir / name, data)
    tables = {
        "n2-vocab.tsv": tsv(["id", "lesson", "note", "status", "expression", "reading", "meaning_vi", "han_viet", "examples", "image", "flags"],
                            [[r["id"], r["lessonId"] or "", str(r["noteId"]), r["status"], r["expression"], r["reading"], r["meaningVi"],
                              r["hanViet"] or "", str(len(r["examples"])), " ".join(r["images"]),
                              " ".join(sorted({i["code"] for i in r["issues"]}))] for r in vocab_records]),
        "n2-grammar.tsv": tsv(["id", "lesson", "note", "status", "layout", "pattern", "structure", "meaning_vi", "example", "flags"],
                              [[r["id"], r["lessonId"] or "", str(r["noteId"]), r["status"], r["layout"], r["pattern"] or "", r["structure"] or "",
                                r["meaningVi"] or "", r["examples"][0]["japanese"] if r["examples"] else "",
                                " ".join(sorted({i["code"] for i in r["issues"]}))] for r in grammar_records]),
        "review.tsv": outputs["review.tsv"], "stats.json": outputs["stats.json"],
        "validation-report.json": outputs["validation-report.json"], "manifest.json": outputs["manifest.json"],
        "VALIDATION.md": markdown(stats, report, manifest, review_rows).encode("utf-8"),
    }
    for name, data in tables.items():
        write_if_changed(tables_dir / name, data)

    errors = sum(1 for r in review_rows if r[1] == "error")
    print(json.dumps({"datasetVersion": manifest["datasetVersion"], **stats["after"], "errors": errors,
                      "warnings": sum(1 for r in review_rows if r[1] == "warning")}, ensure_ascii=False))
    return 1 if strict and errors else 0


def build_kanji(source: Path, assets: Path, out_dir: Path, kanjidic: str) -> dict:
    """Runs the Kanji N2 builder on the same source (staging), then diffs it with the bundled pack."""
    kdir = out_dir / "kanji"
    kdir.mkdir(parents=True, exist_ok=True)
    run = subprocess.run([sys.executable, "-I", str(HERE.parent / "n2_kanji" / "build_pack.py"), "--ignore-other-decks", str(source),
                          kanjidic, str(assets / "n3-kanji.json"), str(kdir / "n2-kanji.json"), str(kdir / "report.json"), str(kdir / "tables")],
                         capture_output=True, text=True)
    if run.returncode != 0 or not (kdir / "report.json").exists():
        raise SystemExit(f"Kanji N2 builder failed:\n{run.stdout[-2000:]}\n{run.stderr[-2000:]}")
    built = json.loads((kdir / "report.json").read_text(encoding="utf-8"))
    staged = json.loads((kdir / "n2-kanji.json").read_text(encoding="utf-8"))
    shipped = json.loads((assets / "n2-kanji.json").read_text(encoding="utf-8"))

    def items(p: dict) -> dict:
        return {k["id"]: {x: y for x, y in k.items() if x != "origin"} for l in p["lessons"] for k in l["kanji"]}

    def examples(p: dict) -> dict:
        return {e["id"]: {x: y for x, y in e.items() if x != "origin"} for e in p["examples"]}

    ka, kb, ea, eb = items(shipped), items(staged), examples(shipped), examples(staged)
    changed_examples = sorted(i for i in ea if i in eb and ea[i] != eb[i])
    review = []
    for problem in built.get("skipped", []):
        note = re.search(r"note (\d+)", problem)
        review.append(["kanji", "error", "kanji-note-skipped", "", note.group(1) if note else "", "", "", problem])
    for i in sorted(set(ea) - set(eb)):
        review.append(["kanji", "warning", "kanji-example-gone", i, i.rsplit("-", 1)[-1], "", ea[i]["japanese"], "có trong gói đang phát hành, không còn trong bản xuất mới"])
    for i in changed_examples:
        diff = "; ".join(f"{k}: {str(ea[i].get(k))[:60]} → {str(eb[i].get(k))[:60]}" for k in ea[i] if ea[i].get(k) != eb[i].get(k))
        review.append(["kanji", "warning", "kanji-example-changed-upstream", i, i.rsplit("-", 1)[-1], "", eb[i]["japanese"], diff])
    stats = {"lessons": len(staged["lessons"]), "kanji": len(kb), "examples": len(eb), "skippedNotes": len(built.get("skipped", []))}
    report = {
        "staged": stats, "shipped": {"kanji": len(ka), "examples": len(ea)},
        "sameKanjiIds": set(ka) == set(kb), "sameLessonIds": [l["id"] for l in shipped["lessons"]] == [l["id"] for l in staged["lessons"]],
        "kanjiChanged": sorted(i for i in ka if i in kb and ka[i] != kb[i]),
        "examplesGone": sorted(set(ea) - set(eb)), "examplesNew": sorted(set(eb) - set(ea)), "examplesChanged": len(changed_examples),
        "skipped": built.get("skipped", []), "leftOutAlreadyInN3": [x["kanji"] for x in built.get("leftOut", [])],
        "otherDeckCards": built["apkg"].get("otherDeckCards"),
    }
    return {"stats": stats, "report": report, "review": review}


def tsv(header: list[str], rows: list[list[str]]) -> bytes:
    buf = io.StringIO()
    w = csv.writer(buf, delimiter="\t", lineterminator="\n")
    w.writerow(header)
    for row in rows:
        w.writerow([str(x).replace("\t", " ").replace("\n", " ⏎ ") for x in row])
    return buf.getvalue().encode("utf-8")


def write_if_changed(path: Path, data: bytes) -> None:
    """A rerun with the same inputs leaves every file (and its mtime) untouched."""
    if path.exists() and path.read_bytes() == data:
        return
    path.write_bytes(data)


def markdown(stats: dict, report: dict, manifest: dict, review_rows: list[list[str]]) -> str:
    b, a = stats["before"], stats["after"]
    lines = [
        "# Kiểm tra dữ liệu N2 (tự sinh bởi tools/content/n2_anki/build_dataset.py)",
        "",
        f"Phiên bản dataset: `{manifest['datasetVersion']}` · công cụ `{report['tool']}`. Không sửa tay: chạy lại công cụ.",
        "",
        "## Trước và sau",
        "",
        "| | Nguồn (Anki) | Gói chuẩn hóa | Loại ra | Cần kiểm tra |",
        "|---|---|---|---|---|",
        f"| Từ vựng | {b['byCategory'].get('vocabulary', 0)} note | {a['n2-vocab']['items']} mục, {a['n2-vocab']['examples']} câu ví dụ, {a['n2-vocab']['lessons']} bài | {a['excluded']['vocabulary']} | {a['toCheck']['vocabulary']} |",
        f"| Ngữ pháp | {b['byCategory'].get('grammar', 0)} note | {a['n2-grammar']['items']} mẫu, {a['n2-grammar']['examples']} câu ví dụ, {a['n2-grammar']['lessons']} bài | {a['excluded']['grammar']} | {a['toCheck']['grammar']} |",
        (f"| Kanji | {b['byCategory'].get('kanji', 0)} note | {a['kanji']['kanji']} chữ, {a['kanji']['examples']} từ ví dụ, {a['kanji']['lessons']} bài (gói staging, tools/content/n2_kanji) | {a['kanji']['skippedNotes']} note | xem review.tsv |"
         if isinstance(a['kanji'], dict) else f"| Kanji | {b['byCategory'].get('kanji', 0)} note | chưa dựng | | |"),
        f"| Media | {b['mediaFiles']} file | 0 (không đưa vào gói) | | |",
        "",
        f"Nguồn: {b['notes']} note, {b['cards']} thẻ, {b['decks']} deck con, {b['reviewLogEntries']} lượt ôn (chỉ đếm, không xuất).",
        "",
        "## Nhóm dữ liệu có thật trong nguồn",
        "",
        "| Nhóm | Số lượng | Căn cứ |",
        "|---|---|---|",
    ]
    for k, v in report["categories"].items():
        count = v.get("notes", v.get("files", 0))
        lines.append(f"| {k} | {count} | {v.get('evidence', v.get('decks', ''))} |")
    lines += ["", "## Vấn đề theo mã", "", "| Nhóm | Mức:mã | Số |", "|---|---|---|"]
    for cat, codes in report["issues"].items():
        for code, n in codes.items():
            lines.append(f"| {cat} | `{code}` | {n} |")
    lines += ["", "## Media", "", f"{report['media']['files']} file, định dạng {report['media']['formats']}, "
              f"nén {report['media']['storedBytes']:,} byte" + (f", giải nén {report['media']['bytes']:,} byte" if report['media']['bytes'] else "") +
              f". Vấn đề: {report['media']['problems'] or 'không có'}.", "",
              "## ID", "", f"Tiền tố: {report['ids']['prefixes']}. Trùng với gói đi kèm ({', '.join(report['ids']['bundledPacksChecked'])}): "
              f"{report['ids']['collisionsWithBundledPacks']}.", "",
              f"Trùng nội dung với N3 (thông tin, vẫn giữ): {report['n3Overlap']['vocabulary']} từ, {report['n3Overlap']['grammar']} mẫu ngữ pháp.", "",
              f"Bố cục thẻ ngữ pháp: {report['layouts']}.", ""]
    k = report.get("kanji")
    if k:
        lines += ["## Kanji N2 (gói staging so với gói đang phát hành)", "",
                  f"- Chữ Hán: {k['staged']['kanji']} (đang phát hành {k['shipped']['kanji']}), cùng id: {k['sameKanjiIds']}, cùng id bài: {k['sameLessonIds']}.",
                  f"- Từ ví dụ: {k['staged']['examples']} (đang phát hành {k['shipped']['examples']}); không còn trong bản xuất mới: {len(k['examplesGone'])}; "
                  f"mới: {len(k['examplesNew'])}; nội dung đổi do sửa trong Anki: {k['examplesChanged']}.",
                  f"- Chữ Hán có dữ liệu đổi: {len(k['kanjiChanged'])} ({', '.join(k['kanjiChanged'])}).",
                  f"- Note bị bỏ qua: {k['skipped'] or 'không'}.",
                  f"- Không đưa vào vì đã có ở N3: {''.join(k['leftOutAlreadyInN3'])}.", ""]
    lines += [
              f"## Bản ghi lỗi / cần kiểm tra ({len(review_rows)} dòng, đầy đủ ở review.tsv)", ""]
    lines += [
]
    for row in review_rows:
        if row[1] == "error":
            lines.append(f"- **{row[0]} · {row[2]}** `{row[3]}` (note {row[4]}, {row[5]}): {row[6]} — {row[7]}")
    lines += ["", "## Checksum", "", "| File | SHA-256 | Byte |", "|---|---|---|"]
    for name, o in manifest["outputs"].items():
        lines.append(f"| {name} | `{o['sha256']}` | {o['bytes']:,} |")
    lines += ["", "Nguồn: " + ", ".join(f"{k} `{v[:16]}…`" for k, v in manifest["source"]["files"].items()) +
              f"; bộ media `{manifest['source']['mediaSetSha256'][:16]}…` ({manifest['source']['mediaFiles']} file).", ""]
    return "\n".join(lines)


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
