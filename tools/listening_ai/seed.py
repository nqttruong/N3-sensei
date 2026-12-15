#!/usr/bin/env python3
"""Source listening bank (N3_Sensei_Listening_35_Bai) -> real-voice audio + native lessons for pack.py.

  python3 seed.py check  --seed DIR                     # references of the bank, without audio
  python3 seed.py build  --seed DIR --out DIR [--provider voicevox] [--lesson ID ...]
  python3 pack.py build  --audio DIR --id n3-sensei-listening-seed-001 ... (see PACK.md)

`build` synthesizes every request of tts_requests.jsonl (VOICEVOX engine on 127.0.0.1:50021, or its cache when the
engine is stopped), assembles each lesson's file from full_audio_assembly, measures every range and writes
<out>/lessons/*.json, <out>/audio/*.opus, <out>/images/*, <out>/segments/* and <out>/audio-report.json.
Exit: 0 ok, 1 errors in the report, 2 bad bank, 3 engine unavailable.
"""
from __future__ import annotations

import argparse
import json
import sys
from pathlib import Path

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE))

from listening_audio import voices  # noqa: E402
from listening_audio.cache import AudioCache  # noqa: E402
from listening_audio.providers import make_provider  # noqa: E402
from listening_audio.tts import TTSUnavailable  # noqa: E402
from listening_seed import adapter  # noqa: E402

REPO = HERE.parents[1]


def load(seed_dir: Path) -> dict:
    seed = json.loads((seed_dir / "listening_seed.json").read_text(encoding="utf-8"))
    jsonl = [json.loads(line) for line in (seed_dir / "tts_requests.jsonl").read_text(encoding="utf-8").splitlines() if line.strip()]
    if jsonl != seed["tts_requests"]:
        raise adapter.SeedError("tts_requests.jsonl differs from the requests embedded in listening_seed.json")
    return seed


def check(seed: dict, seed_dir: Path) -> list[str]:
    """Every audio id of a lesson resolves to a request; ids unique; answers among options; chunks spell the line; images exist."""
    out = []
    requests = {r["audio_id"] for r in seed["tts_requests"]}
    ids = [r["id"] for r in seed["lessons"]]
    if len(set(ids)) != len(ids):
        out.append("lesson ids repeat")
    native = [adapter.native_id(i) for i in ids]
    if len(set(native)) != len(native):
        out.append("two lessons map to one native id")
    for rec in seed["lessons"]:
        refs = list(rec["audio_sequence"]) + list(rec["full_audio_assembly"]["sequence"])
        refs += [u["audio_id"] for u in rec["utterances"]]
        for q in [rec.get("question"), (rec.get("transfer") or {}).get("question")]:
            if q:
                refs.append(q["audio_id"])
                refs += [o["audio_id"] for o in q["options"]]
                if q["correct_option_id"] not in {o["id"] for o in q["options"]}:
                    out.append(f"{rec['id']}: answer not among options")
        refs += [c["audio_id"] for c in rec.get("chunks", [])] + [g["audio_id"] for g in rec.get("chunk_groups", [])]
        if rec.get("transfer"):
            refs.append(rec["transfer"]["audio_id"])
        out += [f"{rec['id']}: audio {r} has no request" for r in refs if r not in requests]
        if rec.get("chunks") and "".join(c["text_ja"] for c in sorted(rec["chunks"], key=lambda c: c["order"])) != rec["utterances"][0]["text_ja"]:
            out.append(f"{rec['id']}: chunks do not spell the line")
        if rec.get("visual") and not (seed_dir / rec["visual"]["image_path"]).is_file():
            out.append(f"{rec['id']}: image {rec['visual']['image_path']} missing")
        if rec["type"] == "DICTATION" and adapter.furigana(rec["utterances"][0]["text_ja"], rec["dictation"]["reference_reading_kana"]) is None:
            out.append(f"{rec['id']}: kana reading does not fit the line")
    return out


def main(argv=None) -> int:
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    sub = ap.add_subparsers(dest="cmd", required=True)
    c = sub.add_parser("check")
    c.add_argument("--seed", type=Path, default=REPO / "N3_Sensei_Listening_35_Bai")
    b = sub.add_parser("build")
    b.add_argument("--seed", type=Path, default=REPO / "N3_Sensei_Listening_35_Bai")
    b.add_argument("--out", type=Path, default=REPO / "local-content/listening-audio/seed-001")
    b.add_argument("--provider", default="voicevox", choices=["voicevox"], help="real voice only (no mock)")
    b.add_argument("--url", default="http://127.0.0.1:50021")
    b.add_argument("--format", default="opus", choices=["opus", "m4a"])
    b.add_argument("--lesson", action="append", help="only these source lesson ids")
    args = ap.parse_args(argv)
    try:
        seed = load(args.seed)
        problems = check(seed, args.seed)
    except (adapter.SeedError, KeyError, json.JSONDecodeError) as e:
        print(f"bad bank: {e}", file=sys.stderr)
        return 2
    if problems:
        print("\n".join(problems), file=sys.stderr)
        return 2
    if args.cmd == "check":
        print(f"OK: {len(seed['lessons'])} lessons, {len(seed['tts_requests'])} requests")
        return 0

    from listening_seed.synth import SeedSynth, write_outputs
    provider = make_provider(args.provider, url=args.url)
    cfg = voices.load()
    try:
        fp = provider.fingerprint()
    except TTSUnavailable as e:
        print(f"engine unavailable: {e}", file=sys.stderr)
        return 3
    synth = SeedSynth(AudioCache(provider), cfg, args.out, args.format)
    try:
        lessons = synth.run(seed, args.seed, set(args.lesson) if args.lesson else None)
    except TTSUnavailable as e:
        print(f"engine unavailable: {e}", file=sys.stderr)
        return 3
    credits = sorted({v.params.get("credit") for v in cfg.voices.values() if v.params.get("credit")})
    write_outputs(args.out, lessons, synth.report, provider, credits)
    rep = synth.report
    print(f"{fp.get('product')} {fp.get('version')}: {len(rep.segments)} segments, {sum(1 for x in lessons if x)} lessons, "
          f"{len(rep.errors)} errors, {sum(1 for f in rep.findings if f['severity'] == 'REVIEW')} to review -> {args.out}")
    for f in rep.errors[:20]:
        print(f"ERROR {f['where']} {f['code']}: {f['message']}", file=sys.stderr)
    return 1 if rep.errors or not all(lessons) else 0


if __name__ == "__main__":
    sys.exit(main())
