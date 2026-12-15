#!/usr/bin/env python3
"""Audit the audio of listening packs (.n3lpack archives or a hand-written pack.json) without trusting
their metadata: is each declared file there, of the declared size and checksum, decodable by ffprobe,
of a format Android plays (Ogg Opus / AAC in M4A / MP3 / WAV), as long as declared, and does it carry
sound (not silence)? Each utterance, chunk and spoken option clip is decoded on its own and must carry
sound too, inside the file.

    python3 audio_audit.py PACK [PACK...] [--json OUT]

Needs ffmpeg/ffprobe. Prints one line per pack and the problems; exit 1 when a file is missing or broken.
"""
from __future__ import annotations

import argparse
import hashlib
import json
import re
import subprocess
import sys
import tempfile
import zipfile
from pathlib import Path

ANDROID_CODECS = {"opus", "aac", "mp3", "pcm_s16le", "vorbis", "flac"}
SILENT_DB = -50.0  # mean volume under this: no speech
CLIP_SILENT_DB = -45.0
DURATION_TOLERANCE_MS = 80


def probe(path: Path) -> dict:
    out = subprocess.run(["ffprobe", "-v", "error", "-show_entries", "format=duration,bit_rate:stream=codec_name,sample_rate,channels",
                          "-of", "json", str(path)], capture_output=True, text=True)
    if out.returncode:
        return {"error": out.stderr.strip()[:200]}
    j = json.loads(out.stdout)
    s = (j.get("streams") or [{}])[0]
    return {"codec": s.get("codec_name"), "sampleRate": int(s.get("sample_rate", 0)), "channels": s.get("channels"),
            "durationMs": round(float(j["format"]["duration"]) * 1000), "bitRate": int(j["format"].get("bit_rate", 0))}


def volume(path: Path, start_ms: int | None = None, end_ms: int | None = None) -> tuple[float, float]:
    cmd = ["ffmpeg", "-v", "info", "-nostats"]
    if start_ms is not None:
        cmd += ["-ss", f"{start_ms / 1000:.3f}", "-to", f"{end_ms / 1000:.3f}"]
    cmd += ["-i", str(path), "-af", "volumedetect", "-f", "null", "-"]
    err = subprocess.run(cmd, capture_output=True, text=True).stderr
    mean = re.search(r"mean_volume: (-?[\d.]+|-inf) dB", err)
    peak = re.search(r"max_volume: (-?[\d.]+|-inf) dB", err)
    f = lambda m: float("-inf") if not m or m.group(1) == "-inf" else float(m.group(1))
    return f(mean), f(peak)


def clips(lesson: dict):
    for i, u in enumerate(lesson.get("utterances", [])):
        if u.get("audio"):
            yield f"u{i}", u["audio"]
        for c, ch in enumerate(u.get("chunks", [])):
            if ch.get("audio"):
                yield f"c{i}-{c}", ch["audio"]
    for q in lesson.get("questions", []):
        for o in q.get("options", []):
            if o.get("audio"):
                yield f"o{o['id']}", o["audio"]


def audit(pack_path: Path, work: Path) -> dict:
    if pack_path.suffix == ".n3lpack":
        root = work / pack_path.stem
        with zipfile.ZipFile(pack_path) as z:
            z.extractall(root)
        pack = json.loads((root / "pack.json").read_text(encoding="utf-8"))
    else:
        root = pack_path.parent
        pack = json.loads(pack_path.read_text(encoding="utf-8"))
    tts = [t.get("provider") for t in (pack["pack"].get("generator") or {}).get("tts", [])]
    rep = {"pack": pack["pack"]["id"], "file": pack_path.name, "tts": tts, "mock": "mock" in tts, "lessons": len(pack["lessons"]),
           "files": 0, "valid": 0, "missing": [], "broken": [], "silent": [], "clips": 0, "silentClips": [], "outOfRange": [],
           "totalMs": 0, "bytes": 0, "codecs": set()}
    for les in pack["lessons"]:
        files = {}
        for a in les.get("audio", []):
            rep["files"] += 1
            f = root / a["path"]
            if not f.is_file() or f.stat().st_size == 0:
                rep["missing"].append(a["path"])
                continue
            data = f.read_bytes()
            problems = []
            if len(data) != a.get("bytes", len(data)):
                problems.append(f"{len(data)} bytes, declared {a['bytes']}")
            if hashlib.sha256(data).hexdigest() != a.get("sha256"):
                problems.append("sha256 differs")
            p = probe(f)
            if "error" in p:
                problems.append("not decodable: " + p["error"])
            else:
                rep["codecs"].add(p["codec"])
                if p["codec"] not in ANDROID_CODECS:
                    problems.append(f"codec {p['codec']}")
                if abs(p["durationMs"] - a.get("durationMs", p["durationMs"])) > DURATION_TOLERANCE_MS:
                    problems.append(f"{p['durationMs']} ms, declared {a['durationMs']}")
                mean, peak = volume(f)
                if mean < SILENT_DB:
                    rep["silent"].append(f"{a['path']} (mean {mean} dB)")
                rep["totalMs"] += p["durationMs"]
                rep["bytes"] += len(data)
                files[a["id"]] = (f, p["durationMs"])
            if problems:
                rep["broken"].append(f"{a['path']}: " + "; ".join(problems))
            else:
                rep["valid"] += 1
        for cid, r in clips(les):
            rep["clips"] += 1
            src = files.get(r.get("audioId"))
            if src is None:
                continue
            f, dur = src
            if not (0 <= r["startMs"] < r["endMs"] <= dur + DURATION_TOLERANCE_MS):
                rep["outOfRange"].append(f"{les['id']} {cid} {r['startMs']}-{r['endMs']} (file {dur} ms)")
                continue
            mean, _ = volume(f, r["startMs"], r["endMs"])
            if mean < CLIP_SILENT_DB:
                rep["silentClips"].append(f"{les['id']} {cid} (mean {mean} dB)")
    rep["codecs"] = sorted(rep["codecs"])
    return rep


def main(argv=None) -> int:
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("packs", nargs="+", type=Path)
    ap.add_argument("--json", type=Path)
    args = ap.parse_args(argv)
    bad = False
    reports = []
    with tempfile.TemporaryDirectory() as tmp:
        for p in args.packs:
            r = audit(p, Path(tmp))
            reports.append(r)
            bad |= bool(r["missing"] or r["broken"])
            print(f"{r['file']}: {r['lessons']} lessons, TTS {','.join(r['tts']) or '-'}{' (MOCK TONES)' if r['mock'] else ''}; "
                  f"files {r['valid']}/{r['files']} valid, {len(r['missing'])} missing, {len(r['broken'])} broken, {len(r['silent'])} silent; "
                  f"{r['totalMs'] / 1000:.1f} s, {r['bytes']} bytes, codecs {r['codecs']}; "
                  f"clips {r['clips']}, {len(r['silentClips'])} silent, {len(r['outOfRange'])} out of range")
            for k in ("missing", "broken", "silent", "silentClips", "outOfRange"):
                for x in r[k][:20]:
                    print(f"  {k}: {x}")
    if args.json:
        args.json.write_text(json.dumps(reports, ensure_ascii=False, indent=1) + "\n", encoding="utf-8")
    return 1 if bad else 0


if __name__ == "__main__":
    sys.exit(main())
