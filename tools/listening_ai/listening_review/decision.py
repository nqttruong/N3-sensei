"""From the two layers to a state. Automatic layers never approve.

- any rule ERROR                                   -> REJECTED
- no AI review                                     -> NEEDS_REVIEW (a person reviews it fully)
- blind answer differs, unanswerable, another
  option defensible, or confidence < 0.7           -> NEEDS_REVIEW (answer in doubt)
- AI verdict reject, a critical issue, a score <= 2 -> NEEDS_REVIEW, flagged aiRecommendsReject
- verdict revise, a major issue, a score of 3      -> NEEDS_REVIEW
- a rule REVIEW finding                            -> NEEDS_REVIEW
- otherwise                                        -> VALIDATING, stage "awaiting-signoff": eligible for
                                                      sign-off by a person after sampling (sampling.py)
"""
from __future__ import annotations

from dataclasses import dataclass, field

from .ai_review import AIReview
from .rules import LessonReport
from .states import NEEDS_REVIEW, REJECTED, VALIDATING

MIN_CONFIDENCE = 0.7


@dataclass
class Decision:
    state: str
    reasons: list[str] = field(default_factory=list)
    stage: str | None = None
    aiRecommendsReject: bool = False


def decide(rules: LessonReport, ai: AIReview | None, correct_option: str | None) -> Decision:
    if rules.errors:
        return Decision(REJECTED, [f"rule {f.code}: {f.message}" for f in rules.errors[:10]])
    reasons: list[str] = []
    flag = False
    if ai is None:
        reasons.append("AI review not performed: full human review required")
    else:
        b, c = ai.blind, ai.critique
        if b["unanswerable"]:
            reasons.append("blind solver found the item unanswerable")
        elif b["chosenOptionId"] != correct_option:
            reasons.append(f"blind solver chose {b['chosenOptionId']}, the key says {correct_option}")
        if b["otherDefensibleOptions"]:
            reasons.append(f"other defensible option(s): {', '.join(b['otherDefensibleOptions'])}")
        if b["confidence"] < MIN_CONFIDENCE:
            reasons.append(f"blind solver confidence {b['confidence']:.2f} < {MIN_CONFIDENCE}")
        low = {k: v for k, v in c["scores"].items() if v <= 2}
        mid = {k: v for k, v in c["scores"].items() if v == 3}
        critical = [i for i in c["issues"] if i["severity"] == "critical"]
        major = [i for i in c["issues"] if i["severity"] == "major"]
        if c["verdict"] == "reject" or critical or low:
            flag = True
            reasons.append(f"AI reviewer: verdict {c['verdict']}, {len(critical)} critical issue(s), low scores {low or '-'}")
        elif c["verdict"] == "revise" or major or mid:
            reasons.append(f"AI reviewer: verdict {c['verdict']}, {len(major)} major issue(s), scores of 3 {mid or '-'}")
    reasons += [f"rule {f.code}: {f.message}" for f in rules.to_review]
    if reasons:
        return Decision(NEEDS_REVIEW, reasons, aiRecommendsReject=flag)
    return Decision(VALIDATING, ["both automatic layers passed"], stage="awaiting-signoff")
