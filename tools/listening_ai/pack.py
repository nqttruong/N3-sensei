#!/usr/bin/env python3
"""Listening content pack (.n3lpack) for the Android app. See tools/listening_ai/PACK.md.

  build   audio-stage outputs -> one archive     pack.py build --audio local-content/listening-audio/b001 --id n3-listening-core
                                                  --title "..." --content-version 1 --license "..." [--previous OLD.n3lpack] [--test-only]
  verify  check an archive like the app does      pack.py verify FILE [--test-only]

Production packs need APPROVED lessons with a named reviewer and real-voice audio. --test-only makes a
test pack (mock audio, unreviewed lessons, production: false): release builds of the app refuse it.
"""
import argparse
import json
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))

from listening_pack.archive import PackError, PackSpec, build, verify  # noqa: E402

REPO = Path(__file__).resolve().parents[2]


def main(argv=None) -> int:
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    sub = ap.add_subparsers(dest="cmd", required=True)
    b = sub.add_parser("build")
    b.add_argument("--audio", action="append", required=True, type=Path, help="audio.py build output dir (repeatable)")
    b.add_argument("--id", required=True)
    b.add_argument("--title", required=True)
    b.add_argument("--description")
    b.add_argument("--content-version", required=True, type=int)
    b.add_argument("--license", required=True, help="license / source text shown in the app")
    b.add_argument("--license-verified", action="store_true", help="only once a person checked every term (TTS voices included)")
    b.add_argument("--previous", type=Path, help="the previous archive of this pack: stable ids and revisions are checked")
    b.add_argument("--allow-removal", action="store_true")
    b.add_argument("--test-only", action="store_true")
    b.add_argument("--qa-practice", action="store_true",
                   help="test packs only: add id-only dictation and Chunk Listening items on every line with audio, to try those screens")
    b.add_argument("--id-suffix", help="test packs only: append this to every lesson and question id (e.g. -nemo), "
                   "so the pack can sit next to another test pack built from the same drafts")
    b.add_argument("--out", type=Path, default=REPO / "local-content/listening-packs")
    v = sub.add_parser("verify")
    v.add_argument("file", type=Path)
    v.add_argument("--test-only", action="store_true", help="accept a test pack")
    args = ap.parse_args(argv)

    if args.cmd == "verify":
        problems = verify(args.file, production=not args.test_only)
        for p in problems:
            print(p)
        print("OK" if not problems else f"{len(problems)} problem(s)")
        return 0 if not problems else 1

    generator = {}
    for d in args.audio:
        rep = d / "audio-report.json"
        if rep.exists():
            r = json.loads(rep.read_text(encoding="utf-8"))
            generator.setdefault("tts", []).append({"provider": r.get("provider"), "engine": r.get("engine"), "credits": r.get("credits", [])})
    spec = PackSpec(args.id, args.title, args.content_version, args.license, args.license_verified, args.description)
    try:
        built = build(spec, args.audio, args.out, args.test_only, args.previous, args.allow_removal, generator or None,
                      qa_practice=args.qa_practice, id_suffix=args.id_suffix)
    except PackError as e:
        for p in e.problems:
            print(f"error: {p}", file=sys.stderr)
        return 1
    for w in built.warnings:
        print(f"warning: {w}")
    print(f"{built.path} ({built.path.stat().st_size} bytes, {len(built.pack['lessons'])} lessons, "
          f"{'production' if built.manifest['production'] else 'TEST ONLY'}) sha256 {built.sha256}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
