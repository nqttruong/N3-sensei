#!/usr/bin/env python3
"""Two-layer validation and human review of generated listening drafts. See tools/listening_ai/REVIEW.md.

  validate   Layer 1 rules + Layer 2 AI reviewer, then states     review.py validate --batch-dir B [--reviewer none|manual|anthropic]
  prompts    export AI-reviewer prompts (blind first, then critique) review.py prompts --batch-dir B --phase blind|critique
  sample     plan the human sample of auto-passed lessons          review.py sample --batch-dir B --seed 1
  record     a person's decision on one lesson                     review.py record --batch-dir B --lesson ID --reviewer RID --decision approve|reject|revise --note "..."
  approve-batch  sign off the rest after a fully approved sample   review.py approve-batch --batch-dir B --reviewer RID
  export     APPROVED lessons only (production input)              review.py export --batch-dir B --out local-content/listening-approved/B.json
  report     write review/validation-report.{json,md}              review.py report --batch-dir B

Reviewers are read from local-content/listening-reviewers.json (see data/reviewers.example.json).
The anthropic reviewer calls a paid API: it needs --allow-paid and an API key (as generate.py).
"""
import argparse
import json
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))

from listening_gen import config as C  # noqa: E402
from listening_gen.kb import load_records  # noqa: E402
from listening_review import ai_review  # noqa: E402
from listening_review.states import REVIEWERS_FILE, load_reviewers  # noqa: E402
from listening_review.workflow import ReviewBatch, WorkflowError  # noqa: E402

APPROVED_DIR = C.REPO / "local-content/listening-approved"


def _reviewer(args):
    if args.reviewer == "none":
        return None
    if args.reviewer == "manual":
        if not args.manual_review_dir:
            raise C.ConfigError("--reviewer manual needs --manual-review-dir")
        return ai_review.ManualReviewer(Path(args.manual_review_dir), model=args.manual_model)
    cfg = C.load(args.config, allow_paid_calls=True if args.allow_paid else None)
    if not cfg.allow_paid_calls:
        raise C.ConfigError("the anthropic reviewer calls a paid API: pass --allow-paid once the budget is approved")
    key, _ = C.resolve_api_key(cfg)
    if not key:
        raise C.ConfigError(f"no API key: set {cfg.api_key_env} or {cfg.api_key_file}")
    return ai_review.AnthropicReviewer(args.model or cfg.model, cfg.max_tokens, cfg.effort, cfg.timeout_sec, api_key=key)


def _approved_corpus(exclude_batch: str) -> dict:
    corpus = {}
    if APPROVED_DIR.is_dir():
        for p in sorted(APPROVED_DIR.glob("*.json")):
            data = json.loads(p.read_text(encoding="utf-8"))
            if data.get("batch") != exclude_batch:
                corpus.update({x["lessonId"]: x["content"] for x in data.get("lessons", [])})
    return corpus


def main(argv=None) -> int:
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    sub = ap.add_subparsers(dest="cmd", required=True)
    for name in ("validate", "prompts", "sample", "record", "approve-batch", "export", "report"):
        p = sub.add_parser(name)
        p.add_argument("--batch-dir", type=Path, required=True)
        if name == "validate":
            p.add_argument("--reviewer", choices=("none", "manual", "anthropic"), default="none")
            p.add_argument("--manual-review-dir")
            p.add_argument("--manual-model", default="manual", help="model name of a manual reviewer (recorded; same-family detection)")
            p.add_argument("--model", help="anthropic reviewer model (default from config)")
            p.add_argument("--config", type=Path)
            p.add_argument("--allow-paid", action="store_true")
            p.add_argument("--force", action="store_true", help="re-validate lessons already decided (not APPROVED / REJECTED)")
        if name == "prompts":
            p.add_argument("--phase", choices=("blind", "critique"), required=True)
            p.add_argument("--manual-review-dir", help="where blind answers are (critique phase)")
        if name == "sample":
            p.add_argument("--seed", type=int, default=1)
        if name in ("record", "approve-batch"):
            p.add_argument("--reviewer", required=True, help="reviewer id from the registry")
            p.add_argument("--registry", type=Path, default=REVIEWERS_FILE)
        if name == "record":
            p.add_argument("--lesson", required=True)
            p.add_argument("--decision", choices=("approve", "reject", "revise"), required=True)
            p.add_argument("--note", default="")
        if name == "export":
            p.add_argument("--out", type=Path)
    args = ap.parse_args(argv)
    batch = ReviewBatch(args.batch_dir)
    try:
        if args.cmd == "validate":
            kb = {r["id"]: r for r in load_records()}
            summary = batch.validate(_reviewer(args), _approved_corpus(args.batch_dir.name), kb, force=args.force)
            rep = batch.report()
            print(json.dumps(summary), json.dumps(rep["counts"]), "->", batch.review_dir / "validation-report.md")
        elif args.cmd == "prompts":
            out = batch.review_dir / "prompts" / args.phase
            out.mkdir(parents=True, exist_ok=True)
            n = 0
            for lesson_id, d in batch.drafts().items():
                if args.phase == "blind":
                    system, user = ai_review.blind_prompt(d["content"])
                else:
                    blind_file = Path(args.manual_review_dir or "") / f"{lesson_id}.blind.json"
                    if not blind_file.exists():
                        continue  # the critique is only shown after the blind answer exists
                    blind = json.loads(blind_file.read_text(encoding="utf-8"))
                    system, user = ai_review.critique_prompt(d["content"], blind.get("result", blind))
                (out / f"{lesson_id}.md").write_text(f"# SYSTEM\n\n{system}\n\n# USER\n\n{user}\n", encoding="utf-8")
                n += 1
            print(f"{n} {args.phase} prompts -> {out}")
        elif args.cmd == "sample":
            plan = batch.plan_sample(args.seed)
            print(f"sample {len(plan['sample'])} of {len(plan['eligible'])}: {plan['sample']}")
        elif args.cmd in ("record", "approve-batch"):
            reviewers = load_reviewers(args.registry)
            if args.reviewer not in reviewers:
                raise WorkflowError(f"reviewer {args.reviewer!r} is not in {args.registry}")
            r = reviewers[args.reviewer]
            if args.cmd == "record":
                batch.record(args.lesson, r, args.decision, args.note)
                print(f"{args.lesson}: {args.decision} by {r.id}")
            else:
                print(json.dumps(batch.approve_batch(r), ensure_ascii=False))
            batch.report()
        elif args.cmd == "export":
            out = args.out or APPROVED_DIR / f"{args.batch_dir.name}.json"
            n = batch.export_approved(out)
            print(f"{n} approved lessons -> {out}")
        elif args.cmd == "report":
            rep = batch.report()
            print(json.dumps(rep["counts"]), "->", batch.review_dir / "validation-report.md")
    except (WorkflowError, C.ConfigError) as e:
        print(f"error: {e}", file=sys.stderr)
        return 2
    return 0


if __name__ == "__main__":
    sys.exit(main())
