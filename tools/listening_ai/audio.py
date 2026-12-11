#!/usr/bin/env python3
"""Audio for APPROVED listening lessons. See tools/listening_ai/AUDIO.md.

  build    synthesize + assemble + time + check + encode     audio.py build --approved local-content/listening-approved/B.json --provider mock|voicevox|openjtalk
  voices   show the voice assignment of each lesson           audio.py voices --approved FILE [--check --provider voicevox]
  risks    pronunciation risks of each line (no audio)        audio.py risks --approved FILE

Only an approved export (format n3sensei-listening-approved, from review.py export) is accepted, and each
lesson must still match its approval hash. Nothing is installed or downloaded; a provider that is not
running fails with a clear message. The mock provider makes synthetic tones (NOT speech), for tests.
"""
import argparse
import json
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))

from listening_audio import batch, readings, voices  # noqa: E402
from listening_audio.cache import DEFAULT_DIR  # noqa: E402
from listening_audio.providers import make_provider  # noqa: E402
from listening_audio.tts import TTSUnavailable  # noqa: E402

REPO = Path(__file__).resolve().parents[2]


def main(argv=None) -> int:
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    sub = ap.add_subparsers(dest="cmd", required=True)
    for name in ("build", "voices", "risks"):
        p = sub.add_parser(name)
        p.add_argument("--approved", required=True, type=Path)
        p.add_argument("--voices", type=Path, default=voices.VOICES_FILE)
        if name in ("build", "voices"):
            p.add_argument("--provider", default="mock", choices=["mock", "voicevox", "openjtalk"])
            p.add_argument("--voicevox-url", default="http://127.0.0.1:50021")
            p.add_argument("--openjtalk-dic", default="/var/lib/mecab/dic/open-jtalk/naist-jdic")
        if name == "build":
            p.add_argument("--out", type=Path, help="default local-content/listening-audio/<batch>")
            p.add_argument("--cache", type=Path, default=DEFAULT_DIR)
            p.add_argument("--format", default="opus", choices=["opus", "opus-speech", "m4a"])
            p.add_argument("--lesson", action="append", help="only these lesson ids")
            p.add_argument("--pack-id")
        if name == "voices":
            p.add_argument("--check", action="store_true", help="verify configured VOICEVOX style ids against the engine")
    args = ap.parse_args(argv)
    try:
        approved = batch.load_approved(args.approved)
    except (OSError, ValueError) as e:
        print(f"error: {e}", file=sys.stderr)
        return 2
    cfg = voices.load(args.voices)

    if args.cmd == "risks":
        for item in approved["lessons"]:
            les = item["content"]["lesson"]
            for i, u in enumerate(les["utterances"]):
                for c in readings.check_line(u["text"], u.get("reading"), None):
                    if c.status != "ok":
                        print(f"{les['id']} u{i} {c.token} [{c.kind}] {c.status}: expected {c.expected} — {u['text']}")
        return 0

    try:
        provider = make_provider(args.provider, url=args.voicevox_url, dic=args.openjtalk_dic)
        if args.cmd == "voices":
            for item in approved["lessons"]:
                print(item["lessonId"], json.dumps({k: v.id for k, v in voices.assign(item["content"]["lesson"], cfg).items()}))
            if args.check:
                if args.provider != "voicevox":
                    print("--check only applies to --provider voicevox", file=sys.stderr)
                    return 2
                missing = provider.check_speakers({v.params["voicevoxSpeaker"] for v in cfg.voices.values() if "voicevoxSpeaker" in v.params})
                print("all VOICEVOX style ids exist" if not missing else f"missing VOICEVOX style ids: {missing}")
                return 1 if missing else 0
            return 0
        provider.fingerprint()  # fail early when the engine is not running
        out = args.out or REPO / "local-content/listening-audio" / str(approved.get("batch", "batch"))
        rep = batch.run(approved, provider, cfg, out, args.cache, args.format, args.pack_id, None, set(args.lesson or []) or None)
    except TTSUnavailable as e:
        print(f"TTS unavailable: {e}", file=sys.stderr)
        return 3
    c = rep["counts"]
    if rep["mock"]:
        print(rep["note"])
    print(f"{c['ok']}/{c['lessons']} lessons with audio, {c['withErrors']} with errors, {c['toListen']} to listen to; "
          f"pack schema issues: {len(rep['packSchemaIssues'])}. Report: {out / 'audio-report.md'}")
    return 0 if c["withErrors"] == 0 and not rep["packSchemaIssues"] else 1


if __name__ == "__main__":
    sys.exit(main())
