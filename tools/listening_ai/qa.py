#!/usr/bin/env python3
"""Independent QA of listening content: checks that do NOT reuse the pipeline's own validator.

    qa.py metrics --archive FILE.n3lpack [--batch-dir B] [--json OUT]
    qa.py metrics --batch-dir B                    (drafts only: no audio checks)
    qa.py sample  --batch-dir B | --archive FILE  --seed 1 [--per-cell 1] --out sample.md

`metrics` measures, from the files themselves:
- schema: pack.json against docs/listening/listening-pack.schema.json, manifest against the archive schema;
- integrity: every manifest entry present with the declared size and sha256, no extra or unsafe paths;
- answer consistency: the key is one of the options, option ids and texts are unique, evidence lines exist;
- duplicates: character 3-gram Jaccard between every pair of lessons (independent of listening_review);
- audio availability: each audio file exists, matches its checksum and decodes (ffprobe) to its declared length;
- transcript alignment: every timed segment points at a real audio file, lies inside it, utterances are in
  order without overlap, chunks lie inside their utterance and their text occurs in it. This is structural:
  whether the voice really says that text needs listening or ASR, which this tool does not claim;
- generation: success rate, attempts, failures and validator states read from the batch's own records.

`sample` plans a human check stratified by question type × difficulty × voice set, so every cell that
exists in the batch is looked at by a person, and writes a checklist. Passing the AI reviewer is never
treated as proof of quality.
"""
from __future__ import annotations

import argparse
import hashlib
import itertools
import json
import random
import re
import shutil
import subprocess
import sys
import zipfile
from collections import Counter
from pathlib import Path, PurePosixPath

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE))
from listening_audio import voices as voice_cfg  # noqa: E402

ROOT = HERE.parent.parent
PACK_SCHEMA = ROOT / "docs/listening/listening-pack.schema.json"
ARCHIVE_SCHEMA = ROOT / "docs/listening/listening-archive.schema.json"
DUPLICATE = 0.85
NEAR_DUPLICATE = 0.55
DURATION_TOLERANCE_MS = 150


# ---------- loading ----------

def load_archive(path: Path) -> tuple[dict, dict, dict[str, bytes]]:
    with zipfile.ZipFile(path) as z:
        files = {i.filename: z.read(i) for i in z.infolist() if not i.is_dir()}
    manifest = json.loads(files["manifest.json"]) if "manifest.json" in files else {}
    pack = json.loads(files["pack.json"]) if "pack.json" in files else {}
    return manifest, pack, files


def load_drafts(batch_dir: Path) -> list[dict]:
    out = []
    for p in sorted((batch_dir / "drafts").glob("*.json")):
        d = json.loads(p.read_text(encoding="utf-8"))
        out.append(d["content"]["lesson"])
    return out


# ---------- checks ----------

def schema_issues(pack: dict, manifest: dict | None) -> list[str]:
    try:
        import jsonschema
    except ImportError:
        return ["NOT RUN: jsonschema is not installed"]
    issues = []
    for name, doc, schema_path in (("pack.json", pack, PACK_SCHEMA), ("manifest.json", manifest, ARCHIVE_SCHEMA)):
        if doc is None:
            continue
        schema = json.loads(schema_path.read_text(encoding="utf-8"))
        v = jsonschema.Draft202012Validator(schema) if "2020-12" in schema.get("$schema", "") else jsonschema.Draft7Validator(schema)
        issues += [f"{name}: {'/'.join(map(str, e.absolute_path)) or '<root>'}: {e.message[:160]}" for e in v.iter_errors(doc)]
    return issues


def unsafe(path: str) -> bool:
    p = PurePosixPath(path)
    return path.startswith("/") or "\\" in path or ".." in p.parts or ":" in path or path != str(p)


def integrity_issues(manifest: dict, files: dict[str, bytes]) -> list[str]:
    issues, declared = [], set()
    for f in manifest.get("files", []):
        path = f.get("path", "")
        declared.add(path)
        if unsafe(path):
            issues.append(f"unsafe path {path!r}")
        elif path not in files:
            issues.append(f"missing {path}")
        else:
            data = files[path]
            if len(data) != f.get("bytes"):
                issues.append(f"{path}: {len(data)} bytes, manifest says {f.get('bytes')}")
            if hashlib.sha256(data).hexdigest() != f.get("sha256"):
                issues.append(f"{path}: sha256 differs")
    issues += [f"not in manifest: {p}" for p in sorted(set(files) - declared - {"manifest.json"})]
    issues += [f"unsafe entry name {p!r}" for p in files if unsafe(p)]
    return issues


def answer_issues(lessons: list[dict]) -> tuple[list[str], dict]:
    issues, positions = [], Counter()
    for l in lessons:
        n_utt = len(l.get("utterances", []))
        for q in l.get("questions", []):
            where = f"{l['id']}/{q.get('id')}"
            ids = [o.get("id") for o in q.get("options", [])]
            texts = [re.sub(r"\s", "", o.get("text", "")) for o in q.get("options", []) if o.get("text")]
            if len(ids) != len(set(ids)):
                issues.append(f"{where}: option ids repeat")
            if len(texts) != len(set(texts)):
                issues.append(f"{where}: two options have the same text")
            if q.get("correctOptionId") not in ids:
                issues.append(f"{where}: key {q.get('correctOptionId')!r} is not an option")
            else:
                positions[f"{len(ids)} options: #{ids.index(q['correctOptionId']) + 1}"] += 1
            bad = [i for i in q.get("evidenceUtterances", []) if not 0 <= i < n_utt]
            if bad:
                issues.append(f"{where}: evidence lines {bad} do not exist")
    return issues, dict(sorted(positions.items()))


def answer_bias(positions: dict) -> list[str]:
    """Warn (not fail) when one key position takes over 1.5x its fair share in a group of at least 2k questions.

    The app shows options in the stored order, so a skew is learnable."""
    groups: dict[int, dict[int, int]] = {}
    for key, n in positions.items():
        k, pos = re.match(r"(\d+) options: #(\d+)", key).groups()
        groups.setdefault(int(k), {})[int(pos)] = n
    out = []
    for k, counts in sorted(groups.items()):
        total = sum(counts.values())
        for pos, n in sorted(counts.items()):
            if total >= 2 * k and n / total > 1.5 / k:
                out.append(f"{k} options: key at #{pos} in {n}/{total} questions")
    return out


def lesson_text(l: dict) -> str:
    return re.sub(r"[\s、。！？「」・…]", "", "".join(u.get("text", "") for u in l.get("utterances", [])))


def grams(t: str) -> set[str]:
    return {t[i:i + 3] for i in range(max(1, len(t) - 2))}


def duplicate_pairs(lessons: list[dict]) -> tuple[list[tuple[str, str, float]], float]:
    g = {l["id"]: grams(lesson_text(l)) for l in lessons}
    found, top = [], 0.0
    for a, b in itertools.combinations(sorted(g), 2):
        j = len(g[a] & g[b]) / max(1, len(g[a] | g[b]))
        top = max(top, j)
        if j >= NEAR_DUPLICATE:
            found.append((a, b, round(j, 3)))
    return found, round(top, 3)


def probe_ms(data: bytes, suffix: str, scratch: Path) -> int | None:
    if not shutil.which("ffprobe"):
        return None
    f = scratch / ("probe" + suffix)
    f.write_bytes(data)
    r = subprocess.run(["ffprobe", "-v", "error", "-show_entries", "format=duration", "-of", "csv=p=0", str(f)],
                       capture_output=True, text=True, timeout=60)
    try:
        return round(float(r.stdout.strip()) * 1000)
    except ValueError:
        return -1


def audio_issues(lessons: list[dict], files: dict[str, bytes], scratch: Path) -> tuple[list[str], dict]:
    issues, stats = [], {"files": 0, "bytes": 0, "decoded": 0, "probe": bool(shutil.which("ffprobe"))}
    scratch.mkdir(parents=True, exist_ok=True)
    for l in lessons:
        for a in l.get("audio", []):
            where = f"{l['id']}/{a.get('id')}"
            data = files.get(a.get("path", ""))
            if data is None:
                issues.append(f"{where}: {a.get('path')} not in the archive")
                continue
            stats["files"] += 1
            stats["bytes"] += len(data)
            if hashlib.sha256(data).hexdigest() != a.get("sha256"):
                issues.append(f"{where}: sha256 differs from the lesson")
            ms = probe_ms(data, Path(a["path"]).suffix, scratch)
            if ms is None:
                continue
            if ms < 0:
                issues.append(f"{where}: does not decode")
                continue
            stats["decoded"] += 1
            if abs(ms - a.get("durationMs", 0)) > DURATION_TOLERANCE_MS:
                issues.append(f"{where}: decodes to {ms} ms, lesson says {a.get('durationMs')} ms")
    return issues, stats


def alignment_issues(lessons: list[dict]) -> tuple[list[str], int]:
    issues, segments = [], 0
    for l in lessons:
        length = {a["id"]: a.get("durationMs", 0) for a in l.get("audio", [])}

        def seg(where: str, s: dict | None) -> tuple[int, int] | None:
            nonlocal segments
            if not s:
                return None
            segments += 1
            if s.get("audioId") not in length:
                issues.append(f"{where}: audio {s.get('audioId')!r} does not exist")
                return None
            a, b = s.get("startMs", -1), s.get("endMs", -1)
            if not 0 <= a < b <= length[s["audioId"]]:
                issues.append(f"{where}: {a}..{b} is outside 0..{length[s['audioId']]}")
            return a, b

        last_end = {}
        for i, u in enumerate(l.get("utterances", [])):
            span = seg(f"{l['id']}/line {i}", u.get("audio"))
            if span:
                aid = u["audio"]["audioId"]
                if span[0] < last_end.get(aid, 0):
                    issues.append(f"{l['id']}/line {i}: starts before the previous line ends")
                last_end[aid] = span[1]
            for c in u.get("chunks", []):
                cs = seg(f"{l['id']}/line {i}/chunk {c.get('text')}", c.get("audio"))
                if c.get("text") and c["text"] not in u.get("text", ""):
                    issues.append(f"{l['id']}/line {i}: chunk {c['text']!r} is not in the line")
                if span and cs and not (span[0] <= cs[0] and cs[1] <= span[1]):
                    issues.append(f"{l['id']}/line {i}: chunk {c.get('text')!r} is outside the line")
        for q in l.get("questions", []):
            seg(f"{l['id']}/{q.get('id')}/prompt", q.get("promptAudio"))
            for o in q.get("options", []):
                seg(f"{l['id']}/{q.get('id')}/option {o.get('id')}", o.get("audio"))
    return issues, segments


def generation_stats(batch_dir: Path) -> dict:
    out: dict = {}
    report = batch_dir / "report.json"
    if report.exists():
        r = json.loads(report.read_text(encoding="utf-8"))
        items = r.get("items", [])
        attempts = [i.get("attempts", 0) for i in items]
        c = r.get("counts", {})
        total = sum(c.values()) or len(items)
        out["generation"] = {
            "provider": r.get("provider"), "items": total, "accepted": c.get("accepted", 0), "failed": c.get("failed", 0),
            "successRate": round(c.get("accepted", 0) / total, 3) if total else None,
            "firstAttemptRate": round(sum(1 for a in attempts if a == 1) / len(attempts), 3) if attempts else None,
            "meanAttempts": round(sum(attempts) / len(attempts), 2) if attempts else None,
        }
    review = batch_dir / "review/validation-report.json"
    if review.exists():
        r = json.loads(review.read_text(encoding="utf-8"))
        c = r.get("counts", {})
        total = sum(c.values())
        sev = Counter(f["severity"] for i in r.get("items", []) for f in i.get("ruleFindings", []))
        out["validator"] = {
            "states": c, "rejectionRate": round(c.get("REJECTED", 0) / total, 3) if total else None,
            "findingsBySeverity": dict(sev), "aiReviewed": sum(1 for i in r.get("items", []) if i.get("ai")),
        }
    return out


def metrics(archive: Path | None, batch_dir: Path | None, scratch: Path) -> dict:
    res: dict = {"checks": {}}
    if archive:
        manifest, pack, files = load_archive(archive)
        lessons = pack.get("lessons", [])
        res["source"] = archive.name
        res["checks"]["schema"] = schema_issues(pack, manifest)
        res["checks"]["integrity"] = integrity_issues(manifest, files)
        res["checks"]["audio"], res["audio"] = audio_issues(lessons, files, scratch)
        res["checks"]["alignment"], res["segments"] = alignment_issues(lessons)
    else:
        lessons = load_drafts(batch_dir)
        res["source"] = str(batch_dir.name)
        vp = batch_dir / "validation-pack.json"  # written by `generate.py packcheck`; checked here with jsonschema
        res["checks"]["schema"] = schema_issues(json.loads(vp.read_text(encoding="utf-8")), None) if vp.exists() \
            else ["NOT RUN: no validation-pack.json (run generate.py packcheck)"]
    res["lessons"] = len(lessons)
    res["byType"] = dict(Counter(l.get("questionType") for l in lessons))
    res["checks"]["answers"], res["answerPositions"] = answer_issues(lessons)
    res["answerBias"] = answer_bias(res["answerPositions"])
    pairs, top = duplicate_pairs(lessons)
    res["checks"]["duplicates"] = [f"{a} ~ {b}: {j}" for a, b, j in pairs if j >= DUPLICATE]
    res["nearDuplicates"] = [f"{a} ~ {b}: {j}" for a, b, j in pairs if j < DUPLICATE]
    res["maxSimilarity"] = top
    if batch_dir:
        res.update(generation_stats(batch_dir))
    res["passed"] = {k: not v for k, v in res["checks"].items()}
    return res


# ---------- stratified human sample ----------

def voice_set(lesson: dict, cfg) -> str:
    try:
        return "+".join(sorted({v.id for v in voice_cfg.assign(lesson, cfg).values()}))
    except Exception as e:  # a lesson the voice table cannot cover is itself worth a look
        return f"unassignable ({type(e).__name__})"


def plan_sample(lessons: list[dict], seed: int, per_cell: int = 1, cfg=None) -> list[dict]:
    """At least `per_cell` lessons from every (type, difficulty) cell, and every voice appears at least once."""
    cfg = cfg or voice_cfg.load()
    rng = random.Random(seed)
    info = [{"id": l["id"], "type": l.get("questionType"), "difficulty": l.get("difficulty"), "voices": voice_set(l, cfg)} for l in lessons]
    info.sort(key=lambda x: x["id"])
    chosen: dict[str, dict] = {}
    cells: dict[tuple, list[dict]] = {}
    for x in info:
        cells.setdefault((x["type"], x["difficulty"]), []).append(x)
    for key in sorted(cells, key=str):
        for x in rng.sample(cells[key], min(per_cell, len(cells[key]))):
            chosen[x["id"]] = x | {"why": f"cell {key[0]} / difficulty {key[1]}"}
    seen = {v for x in chosen.values() for v in x["voices"].split("+")}
    for x in info:
        missing = set(x["voices"].split("+")) - seen
        if missing and x["id"] not in chosen:
            chosen[x["id"]] = x | {"why": "voice " + ", ".join(sorted(missing))}
            seen |= missing
    return sorted(chosen.values(), key=lambda x: (str(x["type"]), str(x["difficulty"]), x["id"]))


CHECKLIST = [
    "Nghe hết bài (không nhìn lời thoại): tự trả lời được và trùng đáp án đúng",
    "Đáp án đúng là duy nhất; các phương án sai thực sự sai",
    "Tiếng Nhật tự nhiên, đúng cấp N3, không lỗi ngữ pháp / từ vựng",
    "Lời thoại khớp với audio (đúng câu, đúng người nói, không thiếu / thừa)",
    "Cách đọc đúng (kanji, số, ngày giờ); ngữ điệu không gây hiểu sai",
    "Giọng phân biệt được người nói; giới tính và vai khớp với lời thoại",
    "Chunk và mốc thời gian khớp với phần audio tương ứng",
    "Bản dịch và giải thích tiếng Việt đúng",
]


def sample_markdown(rows: list[dict], source: str, seed: int, total: int) -> str:
    out = [f"# Mẫu kiểm tra thủ công: {source}", "",
           f"Seed {seed}; {len(rows)}/{total} bài, phân tầng theo dạng đề × độ khó, bổ sung để mọi giọng đều được nghe.",
           "Người kiểm cần đọc được tiếng Nhật. Kết quả AI reviewer không thay cho bước này.", "",
           "| Bài | Dạng | Độ khó | Giọng | Lý do chọn | Kết quả (đạt / sửa / loại) | Ghi chú |", "|---|---|---|---|---|---|---|"]
    out += [f"| {r['id']} | {r['type']} | {r['difficulty']} | {r['voices']} | {r['why']} | | |" for r in rows]
    out += ["", "## Kiểm từng bài", ""] + [f"- [ ] {c}" for c in CHECKLIST]
    out += ["", "Một bài không đạt thì ghi lại bằng `review.py record` và kiểm toàn bộ phần còn lại của batch (quy tắc c = 0)."]
    return "\n".join(out) + "\n"


# ---------- CLI ----------

def main(argv: list[str] | None = None) -> int:
    ap = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    sub = ap.add_subparsers(dest="cmd", required=True)
    m = sub.add_parser("metrics")
    m.add_argument("--archive", type=Path)
    m.add_argument("--batch-dir", type=Path)
    m.add_argument("--json", type=Path)
    m.add_argument("--scratch", type=Path, default=Path(".qa-scratch"))
    s = sub.add_parser("sample")
    s.add_argument("--archive", type=Path)
    s.add_argument("--batch-dir", type=Path)
    s.add_argument("--seed", type=int, required=True)
    s.add_argument("--per-cell", type=int, default=1)
    s.add_argument("--out", type=Path, required=True)
    a = ap.parse_args(argv)
    if not a.archive and not a.batch_dir:
        ap.error("give --archive or --batch-dir")
    if a.cmd == "metrics":
        res = metrics(a.archive, a.batch_dir, a.scratch)
        shutil.rmtree(a.scratch, ignore_errors=True)
        text = json.dumps(res, ensure_ascii=False, indent=1)
        if a.json:
            a.json.write_text(text + "\n", encoding="utf-8")
        print(text)
        return 0 if all(res["passed"].values()) else 1
    lessons = load_archive(a.archive)[1].get("lessons", []) if a.archive else load_drafts(a.batch_dir)
    rows = plan_sample(lessons, a.seed, a.per_cell)
    a.out.write_text(sample_markdown(rows, (a.archive or a.batch_dir).name, a.seed, len(lessons)), encoding="utf-8")
    print(f"{len(rows)}/{len(lessons)} lessons -> {a.out}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
