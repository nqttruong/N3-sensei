#!/usr/bin/env python3
"""Builds the listening Knowledge Base. Reads repository data, never modifies it.

    python3 tools/listening_ai/build_kb.py                       # -> local-content/listening-kb/
    python3 tools/listening_ai/build_kb.py --out /tmp/kb --no-kanjidic
    python3 tools/listening_ai/build_kb.py --import path/to/manifest.json

Exit code 1 when validation finds errors (the report is still written).
"""
import argparse
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))

from listening_kb import build as B  # noqa: E402


def main(argv=None) -> int:
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--out", type=Path, default=B.DEFAULT_OUT, help="output directory (default: local-content/listening-kb)")
    ap.add_argument("--packs", type=Path, default=B.extract.APP_PACKS, help="app content packs directory")
    ap.add_argument("--kanjidic", type=Path, default=B.DEFAULT_KANJIDIC, help="KANJIDIC2 xml(.gz), used when present")
    ap.add_argument("--no-kanjidic", action="store_true", help="do not use KANJIDIC2")
    ap.add_argument("--import", dest="imports", type=Path, action="append", default=[], help="import manifest (repeatable)")
    ap.add_argument("--imports-dir", type=Path, default=B.DEFAULT_IMPORTS, help="every *.json manifest here is imported too")
    args = ap.parse_args(argv)

    manifests = list(args.imports)
    if args.imports_dir.is_dir():
        manifests += sorted(p for p in args.imports_dir.glob("*.json") if p not in manifests)
    try:
        result = B.build(args.packs, None if args.no_kanjidic else args.kanjidic, manifests)
    except B.importers.ImportError_ as e:
        print(f"import refused: {e}", file=sys.stderr)
        return 2
    B.write(result, args.out)
    r = result.report
    print(f"{r['records']} records ({r['mergedDuplicates']} duplicates merged), {len(r['errors'])} errors, {r['warningsCount']} warnings -> {args.out}")
    for e in r["errors"][:20]:
        print("ERROR", e, file=sys.stderr)
    return 0 if result.ok else 1


if __name__ == "__main__":
    sys.exit(main())
