"""Prompts: one shared system prompt and one template per JLPT question type, filled from the spec and KB.

Prompts are versioned (PROMPT_VERSION is stored in every draft). They contain no example item, so the
model has nothing to copy, and no real JLPT question.
"""
from __future__ import annotations

from dataclasses import dataclass
from pathlib import Path

from .draft_schema import question_type_rules
from .spec import GenerationSpec

PROMPT_VERSION = "lg-p2"  # lg-p2: answer-position rule (added after reviewing batch b001)
PROMPTS = Path(__file__).resolve().parent / "prompts"
TYPE_FILES = {
    "TASK_BASED": "task_based.md",
    "POINT_COMPREHENSION": "point_comprehension.md",
    "SUMMARY_COMPREHENSION": "summary_comprehension.md",
    "EXPRESSION": "expression.md",
    "QUICK_RESPONSE": "quick_response.md",
}
STYLE_TEXT = {
    "casual": "casual speech between friends or family (plain forms, natural contractions such as 〜てる, 〜ちゃう, 〜なきゃ, sentence-final ね/よ)",
    "polite": "polite です/ます speech (colleagues, staff and customers, teacher and student)",
    "mixed": "a natural mix: one speaker polite, the other casual (for example senior and junior), consistent with their relationship",
    "formal": "formal spoken Japanese (announcements, a talk or radio programme; keigo where natural)",
}


@dataclass(frozen=True)
class Prompt:
    system: str
    user: str
    version: str = PROMPT_VERSION


def _lines(items) -> str:
    return "\n".join(f"- {x}" for x in items) or "- (none)"


def render(spec: GenerationSpec, kb_by_id: dict[str, dict], feedback: list[str] | None = None) -> Prompt:
    """The prompt for one spec. `feedback` lists the problems of a previous attempt (regeneration)."""
    system = (PROMPTS / "system.md").read_text(encoding="utf-8")
    type_text = (PROMPTS / TYPE_FILES[spec.questionType]).read_text(encoding="utf-8")
    rule = question_type_rules()[spec.questionType]
    topic = kb_by_id[spec.topic]
    tm = topic["metadata"]

    grammar = []
    for gid in spec.targetGrammar:
        g = kb_by_id[gid]
        bits = [g["text"], g.get("meaningVi") or ""]
        if g["metadata"].get("structure"):
            bits.append(f"structure: {g['metadata']['structure']}")
        grammar.append(" — ".join(b for b in bits if b))
    vocab = [f"{v['text']}（{v.get('reading') or ''}）: {v.get('meaningVi') or ''}" for v in (kb_by_id[i] for i in spec.targetVocabulary)]
    distractors = []
    for did in spec.distractorTypes:
        dm = kb_by_id[did]["metadata"]
        distractors.append(f"{kb_by_id[did]['meaningVi']} — how: {dm.get('mechanism')}; valid only if: {dm.get('guard')}")
    template_lines = []
    if spec.questionTemplate:
        t = kb_by_id[spec.questionTemplate]
        template_lines = [f"question pattern: {t['text']}", f"answer focus: {t['metadata'].get('answerFocus')}"]
    difficulty = next((r for r in kb_by_id.values() if r["kind"] == "difficulty_rule" and r["metadata"].get("difficulty") == spec.difficulty), None)
    diff_lines = []
    if difficulty:
        c = difficulty["metadata"]["criteria"]
        diff_lines = [
            difficulty["meaningVi"],
            f"speech rate up to {c['speechRate']['max'] or 'any'} morae/s; about {spec.targetDurationSec} s of audio",
            f"turns up to {c['turns']['max'] or 'any'}; wrong options mentioned in the audio up to {c['mentionedDistractors']['max'] or 'any'}",
            f"information changes up to {c['infoChanges']['max'] or 'any'}; inference: {', '.join(c['inference']['values'])}",
            difficulty["metadata"].get("guidance", ""),
        ]

    user = f"""{type_text}

# Your item

- lessonId: {spec.lessonId} (question id {spec.lessonId}-q1)
- questionType: {spec.questionType}; options: {rule['optionCount']}, {rule['optionPresentation']}
- difficulty (internal 1–5 scale, not a JLPT level): {spec.difficulty}
- topic: {topic['id']} ({topic['text']}, {topic.get('meaningVi')}); typical situations: {'; '.join(tm.get('situations', [])[:5])}; places: {'、'.join(tm.get('places', []))}; speakers: {'、'.join(tm.get('speakers', []))}
- speakers (excluding the narrator): {spec.speakerCount}
- speech style: {STYLE_TEXT[spec.speechStyle]}
- target duration: about {spec.targetDurationSec} seconds of audio
- target listening skills (put them in tags.skills and questions[0].skillTags): {', '.join(spec.targetSkills)}

Target grammar (use each one naturally at least once, ideally in a line that matters):
{_lines(grammar)}

Target vocabulary (use each one naturally at least once):
{_lines(vocab)}

Wrong options to plant (one of them per distractor type below; the remaining wrong options may be of any valid kind):
{_lines(distractors)}

Question:
{_lines(template_lines)}

Difficulty guidance:
{_lines(x for x in diff_lines if x)}
"""
    if feedback:
        user += "\n# Fix these problems found in your previous attempt\n" + _lines(feedback[:30]) + "\nReturn the corrected item in full.\n"
    return Prompt(system, user)
