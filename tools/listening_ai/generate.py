#!/usr/bin/env python3
"""AI generation of N3 listening lesson drafts. See tools/listening_ai/GENERATION.md.

  plan      write the specs of a batch                  generate.py plan --type TASK_BASED --difficulty 3 --count 5 --seed 7
  prompts   write the prompts (for manual generation)   generate.py prompts --type all --count 5 --seed 7 --batch b001
  run       generate drafts                             generate.py run --type all --count 5 --seed 7 --provider mock
                                                        generate.py run --specs <batch>/specs.json --provider manual --manual-dir DIR
                                                        generate.py run ... --provider anthropic --allow-paid   (paid: only once approved)
  validate  re-check the drafts of a batch              generate.py validate --batch-dir local-content/listening-drafts/b001
  packcheck convert drafts to a validation-only pack    generate.py packcheck --batch-dir ...
  review    write review.md for the human reviewer      generate.py review --batch-dir ...

--type accepts one question type or "all" (the five types, --count each). Output defaults to
local-content/listening-drafts/<batch>/ (git-ignored). Drafts are UNREVIEWED, never production content.
"""
import argparse
import json
import logging
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))

from listening_gen import config as C  # noqa: E402
from listening_gen import quality  # noqa: E402
from listening_gen.convert import pack_from_drafts  # noqa: E402
from listening_gen.kb import load_records  # noqa: E402
from listening_gen.pipeline import Pipeline  # noqa: E402
from listening_gen.spec import QUESTION_TYPES, GenerationSpec, SpecError, plan  # noqa: E402


def _specs(args, kb) -> list[GenerationSpec]:
    if getattr(args, "specs", None):
        return [GenerationSpec.from_dict(d) for d in json.loads(Path(args.specs).read_text(encoding="utf-8"))]
    types = QUESTION_TYPES if args.type == "all" else (args.type,)
    out, used = [], set()
    for t in types:
        out += plan(t, args.difficulty, args.count, args.seed, kb, batch=args.batch, topic=args.topic, speech_style=args.style, used=used)
    return out


def main(argv=None) -> int:
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    sub = ap.add_subparsers(dest="cmd", required=True)

    def common(p, planning=True):
        p.add_argument("--config", type=Path, help="TOML config (default local-content/listening-gen.toml if present)")
        p.add_argument("--out", type=Path, help="output root (default local-content/listening-drafts)")
        p.add_argument("--batch", default="b001", help="batch name (directory and id prefix)")
        p.add_argument("--kb", help="built knowledge_base.json (default: build in memory)")
        if planning:
            p.add_argument("--type", choices=QUESTION_TYPES + ("all",), default="all")
            p.add_argument("--difficulty", type=int, default=3)
            p.add_argument("--count", type=int, default=1, help="lessons per type")
            p.add_argument("--seed", type=int, default=1)
            p.add_argument("--topic", help="force a topic id (e.g. topic-work)")
            p.add_argument("--style", choices=("casual", "polite", "mixed", "formal"))
            p.add_argument("--specs", help="use an existing specs.json instead of planning")

    common(sub.add_parser("plan"))
    common(sub.add_parser("prompts"))
    r = sub.add_parser("run")
    common(r)
    r.add_argument("--provider", choices=("mock", "manual", "anthropic"))
    r.add_argument("--manual-dir")
    r.add_argument("--allow-paid", action="store_true", help="allow calls to a paid API (only with an approved budget)")
    r.add_argument("--force", action="store_true", help="regenerate even when a valid draft exists")
    r.add_argument("--concurrency", type=int)
    r.add_argument("--max-regenerations", type=int)
    v = sub.add_parser("validate")
    v.add_argument("--batch-dir", type=Path, required=True)
    v.add_argument("--kb")
    pc = sub.add_parser("packcheck")
    pc.add_argument("--batch-dir", type=Path, required=True)
    rv = sub.add_parser("review")
    rv.add_argument("--batch-dir", type=Path, required=True)
    args = ap.parse_args(argv)
    logging.basicConfig(level=logging.INFO, format="%(levelname)s %(message)s")

    try:
        if args.cmd in ("validate", "packcheck", "review"):
            return {"validate": _validate, "packcheck": _packcheck, "review": _review}[args.cmd](args)
        cfg = C.load(args.config, provider=getattr(args, "provider", None), manual_dir=getattr(args, "manual_dir", None),
                     allow_paid_calls=True if getattr(args, "allow_paid", False) else None,
                     concurrency=getattr(args, "concurrency", None), max_regenerations=getattr(args, "max_regenerations", None),
                     kb_path=args.kb, output_dir=str(args.out) if args.out else None)
        kb = load_records(cfg.kb_path)
        specs = _specs(args, kb)
        batch_dir = Path(cfg.output_dir) / args.batch
        if args.cmd == "plan":
            batch_dir.mkdir(parents=True, exist_ok=True)
            (batch_dir / "specs.json").write_text(json.dumps([s.to_dict() for s in specs], ensure_ascii=False, indent=1) + "\n", encoding="utf-8")
            print(f"{len(specs)} specs -> {batch_dir / 'specs.json'}")
            return 0
        provider = C.make_provider(cfg, {r["id"]: r for r in kb}) if args.cmd == "run" else C.make_provider(C.load(args.config, provider="mock"))
        pipe = Pipeline(cfg, provider, kb, batch_dir)
        if args.cmd == "prompts":
            paths = pipe.export_prompts(specs)
            print(f"{len(paths)} prompts -> {batch_dir / 'prompts'}")
            return 0
        report = pipe.run(specs, force=args.force)
        print(json.dumps(report["counts"]), "->", batch_dir)
        return 0 if report["counts"]["failed"] == 0 else 1
    except (C.ConfigError, SpecError) as e:
        print(f"error: {e}", file=sys.stderr)
        return 2


def _load_drafts(batch_dir: Path):
    for p in sorted((batch_dir / "drafts").glob("*.json")):
        yield p, json.loads(p.read_text(encoding="utf-8"))


def _validate(args) -> int:
    kb_by_id = {r["id"]: r for r in load_records(args.kb)}
    bad = 0
    for p, d in _load_drafts(args.batch_dir):
        spec = GenerationSpec.from_dict(d["spec"])
        errors, warnings = quality.check(d["content"], spec, kb_by_id, d["content"]["lesson"]["review"]["status"])
        bad += bool(errors)
        print(f"{'FAIL' if errors else 'ok  '} {p.stem}: {len(errors)} errors, {len(warnings)} warnings")
        for e in errors[:10]:
            print("   ERROR", e)
    return 1 if bad else 0


def _packcheck(args) -> int:
    sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "content/listening"))
    from pack_schema import rule_issues, schema_issues

    contents = [d["content"] for _, d in _load_drafts(args.batch_dir)]
    pack = pack_from_drafts(contents, f"draft-check-{args.batch_dir.name}", f"Kiểm tra bản nháp {args.batch_dir.name} (không phát hành)")
    out = args.batch_dir / "validation-pack.json"
    out.write_text(json.dumps(pack, ensure_ascii=False, indent=1) + "\n", encoding="utf-8")
    issues = schema_issues(pack) + rule_issues(pack)
    print(f"{len(contents)} lessons -> {out}: {len(issues)} pack-schema issues")
    for i in issues[:20]:
        print("  ", i)
    return 1 if issues else 0


def _review(args) -> int:
    """review.md: one section per draft with what a reviewer must confirm (status stays UNREVIEWED)."""
    lines = [f"# Duyệt bản nháp {args.batch_dir.name}", "",
             "Trạng thái: **CHƯA DUYỆT**. Kiểm: tiếng Nhật tự nhiên, đúng cấp N3, chỉ một đáp án đúng, giải thích đúng, không giống đề thi có bản quyền.", ""]
    for p, d in _load_drafts(args.batch_dir):
        les = d["content"]["lesson"]
        q = les["questions"][0]
        correct = next(o for o in q["options"] if o["id"] == q["correctOptionId"])
        lines += [f"## {les['id']} · {les['questionType']} · độ khó {les['difficulty']} · {les['title']}", ""]
        if q.get("prompt"):
            lines.append(f"- Câu hỏi: {q['prompt']}")
        lines.append(f"- Đáp án: {correct['id']}. {correct['text']} ({correct['translationVi']})")
        lines.append("- Bằng chứng: " + " / ".join(les["utterances"][i]["text"] for i in q["evidenceUtterances"]))
        lines.append("- Lời thoại:")
        speakers = {s["id"]: s["label"] for s in les["speakers"]}
        lines += [f"  {i}. {speakers.get(u['speakerId'], u['speakerId'])}: {u['text']}" for i, u in enumerate(les["utterances"])]
        lines.append("- Phương án: " + " · ".join(f"{o['id']}. {o['text']}" for o in q["options"]))
        if d.get("warnings"):
            lines.append("- Cảnh báo: " + "; ".join(d["warnings"]))
        lines += ["- [ ] Đã duyệt (người duyệt: ……)", ""]
    out = args.batch_dir / "review.md"
    out.write_text("\n".join(lines), encoding="utf-8")
    print(f"-> {out}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
