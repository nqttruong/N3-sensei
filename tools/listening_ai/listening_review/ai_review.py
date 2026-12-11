"""Layer 2: AI reviewer in two isolated phases.

Phase 1, BLIND SOLVE. The reviewer receives what a learner hears and sees (the lines in playing
order with speaker labels, the question, the options and, for EXPRESSION, the picture description)
and nothing the generator wrote about the answer: no correct option, explanation, feedback, evidence,
key information, chunks, focus lists, translations or title. It answers the question, says how sure
it is, which lines decide it, and whether another option is also defensible.

Phase 2, CRITIQUE. A separate request (fresh context, no history) receives the whole draft, the
generator's answer and the blind result, and scores eleven criteria from 1 to 5 with issues and a
verdict.

The two phases are separate API calls, so the critique cannot influence the blind answer, and
neither sees the generator's prompt or reasoning. When the reviewer is the same model (family) as the
generator, it may share the generator's blind spots: this is recorded in every review and in the report.
An AI review is evidence for a person, never a substitute for one.
"""
from __future__ import annotations

import json
from dataclasses import dataclass, field
from pathlib import Path
from typing import Protocol

from listening_gen.providers.base import FatalProviderError

CRITERIA = (
    "japanese_accuracy",     # 正確さ: vocabulary and expressions used correctly
    "grammar",
    "naturalness",           # would native speakers say this, in this relationship
    "n3_level",              # vocabulary, grammar, speed of thought within N3
    "answer_uniqueness",     # exactly one defensible option
    "evidence",              # the answer follows from specific lines
    "distractor_quality",    # wrong options plausible but clearly wrong from the audio
    "translation_vi",
    "explanation_quality",   # explanation and per-option feedback correct and helpful
    "chunk_quality",         # chunks are meaningful units copied from the lines
    "jlpt_format_fit",       # matches the question type's format and intent
)
SEVERITIES = ("critical", "major", "minor")
SAME_MODEL_LIMITATION = (
    "AI reviewer cùng họ model với generator. Hai pha là các request riêng nên context độc lập "
    "(reviewer không thấy prompt hay lập luận của generator, và giải đề trước khi thấy đáp án), nhưng "
    "hai bên vẫn có thể có cùng điểm mù: lỗi mà generator mắc một cách tự nhiên có thể cũng trông tự "
    "nhiên với reviewer. Vẫn bắt buộc có người lấy mẫu kiểm tra."
)
BLIND_SCHEMA = {
    "type": "object", "additionalProperties": False,
    "required": ["chosenOptionId", "confidence", "evidenceUtterances", "otherDefensibleOptions", "unanswerable", "reasoningVi"],
    "properties": {
        "chosenOptionId": {"type": ["string", "null"]},
        "confidence": {"type": "number", "description": "0 to 1"},
        "evidenceUtterances": {"type": "array", "items": {"type": "integer"}},
        "otherDefensibleOptions": {"type": "array", "items": {"type": "string"}},
        "unanswerable": {"type": "boolean"},
        "reasoningVi": {"type": "string"},
    },
}
CRITIQUE_SCHEMA = {
    "type": "object", "additionalProperties": False,
    "required": ["scores", "issues", "verdict", "summaryVi"],
    "properties": {
        "scores": {"type": "object", "additionalProperties": False, "required": list(CRITERIA),
                   "properties": {c: {"type": "integer", "description": "1 (unusable) to 5 (excellent)"} for c in CRITERIA}},
        "issues": {"type": "array", "items": {
            "type": "object", "additionalProperties": False, "required": ["criterion", "severity", "location", "descriptionVi", "suggestion"],
            "properties": {"criterion": {"enum": list(CRITERIA)}, "severity": {"enum": list(SEVERITIES)},
                           "location": {"type": "string"}, "descriptionVi": {"type": "string"}, "suggestion": {"type": "string"}}}},
        "verdict": {"enum": ["approve", "revise", "reject"]},
        "summaryVi": {"type": "string"},
    },
}

BLIND_SYSTEM = """You are taking a JLPT N3 listening item, as a careful test taker who is also an experienced Japanese teacher. You only have the audio script (what is heard, in order), the question and the options. Answer from what is said, not from general knowledge.

Return JSON: chosenOptionId (or null if no option fits), confidence (0 to 1), evidenceUtterances (indexes of the lines that decide the answer), otherDefensibleOptions (ids of any OTHER option that a reasonable listener could also defend from the audio), unanswerable (true if the audio does not determine an answer), reasoningVi (short reasoning in Vietnamese)."""

CRITIQUE_SYSTEM = """You review a JLPT N3 listening item written for Vietnamese learners, before a human reviewer sees it. You are given the full item, the answer its author marked as correct, and the answer an independent solver chose without seeing it. Judge the item strictly; do not rewrite it.

Score each criterion from 1 (unusable) to 5 (excellent): japanese_accuracy, grammar, naturalness (would native speakers say this, in this relationship and situation), n3_level (vocabulary and grammar within N3, apart from deliberate targets), answer_uniqueness (exactly one option is defensible), evidence (the answer follows from specific lines), distractor_quality (wrong options plausible yet clearly wrong from the audio), translation_vi (accurate, natural Vietnamese), explanation_quality (explanation and every option's feedback correct and helpful), chunk_quality (chunks are meaningful units of their line), jlpt_format_fit (matches the question type's format and intent).

List concrete issues with severity (critical: wrong answer, two defensible answers, wrong Japanese, wrong translation of the key line; major: unnatural line, weak distractor, misleading explanation; minor: small wording). Verdict: approve, revise or reject. Write descriptions in Vietnamese; quote the Japanese you refer to. If the solver's answer differs from the author's, decide who is right and say why."""


def blind_view(content: dict) -> dict:
    """What the blind solver may see: no answer, no author notes, no translations, no title."""
    lesson = content["lesson"]
    labels = {s["id"]: s["label"] for s in lesson["speakers"]}
    lines = [{"index": i, "speaker": labels.get(u["speakerId"], u["speakerId"]), "text": u["text"]} for i, u in enumerate(lesson["utterances"])]
    q = lesson["questions"][0]
    view = {
        "questionType": lesson["questionType"],
        "optionsAre": "read aloud only" if lesson["optionPresentation"] == "SPOKEN" else "printed",
        "script": lines,
        "question": q.get("prompt"),
        "options": [{"id": o["id"], "text": o["text"]} for o in q["options"]],
    }
    if lesson["questionType"] == "EXPRESSION" and content.get("visualScene"):
        view["picture"] = content["visualScene"]["descriptionVi"]
    return view


def blind_prompt(content: dict) -> tuple[str, str]:
    return BLIND_SYSTEM, "Item:\n" + json.dumps(blind_view(content), ensure_ascii=False, indent=1)


def critique_prompt(content: dict, blind: dict) -> tuple[str, str]:
    q = content["lesson"]["questions"][0]
    user = (
        "Item (full):\n" + json.dumps(content, ensure_ascii=False, indent=1)
        + f"\n\nAuthor's answer: {q['correctOptionId']}"
        + "\nIndependent solver (did not see the author's answer):\n" + json.dumps(blind, ensure_ascii=False, indent=1)
    )
    return CRITIQUE_SYSTEM, user


def _validate(data, schema, what: str) -> dict:
    import jsonschema

    errors = sorted(e.message for e in jsonschema.Draft202012Validator(schema).iter_errors(data))
    if errors:
        raise FatalProviderError(f"{what} output does not match its schema: {errors[:3]}")
    return data


class ReviewProvider(Protocol):
    name: str
    model: str

    def solve(self, lesson_id: str, system: str, user: str) -> dict: ...

    def critique(self, lesson_id: str, system: str, user: str) -> dict: ...


@dataclass
class AIReview:
    lessonId: str
    reviewer: str
    model: str
    generatorModel: str | None
    sameModelFamily: bool
    blind: dict
    critique: dict
    limitations: list[str] = field(default_factory=list)

    def to_dict(self) -> dict:
        return dict(self.__dict__)


def _family(model: str | None) -> str | None:
    if not model:
        return None
    if model.startswith("claude"):
        return "claude"
    return model.split("-")[0]


def review(draft: dict, provider: ReviewProvider) -> AIReview:
    """Phase 1 then phase 2, as two separate provider calls; the critique gets the stored blind result."""
    content = draft["content"]
    lesson_id = content["lesson"]["id"]
    s1, u1 = blind_prompt(content)
    blind = _validate(provider.solve(lesson_id, s1, u1), BLIND_SCHEMA, "blind")
    s2, u2 = critique_prompt(content, blind)
    crit = _validate(provider.critique(lesson_id, s2, u2), CRITIQUE_SCHEMA, "critique")
    generator_model = draft.get("generation", {}).get("model")
    # Manual drafts written by Claude Code count as the Claude family.
    gen_family = "claude" if generator_model == "claude-code-manual" else _family(generator_model)
    same = gen_family is not None and gen_family == _family(provider.model)
    limitations = [SAME_MODEL_LIMITATION] if same else []
    return AIReview(lesson_id, provider.name, provider.model, generator_model, same, blind, crit, limitations)


# ---- providers --------------------------------------------------------------------------------------

class ScriptedReviewer:
    """Tests and dry runs: answers come from a script given by the caller, never from the draft."""

    name = "scripted"

    def __init__(self, blind: dict[str, dict], critique: dict[str, dict], model: str = "scripted"):
        self.blind_answers, self.critiques, self.model = blind, critique, model
        self.calls: list[tuple[str, str, str]] = []

    def solve(self, lesson_id, system, user):
        self.calls.append(("solve", lesson_id, user))
        return self.blind_answers[lesson_id]

    def critique(self, lesson_id, system, user):
        self.calls.append(("critique", lesson_id, user))
        return self.critiques[lesson_id]


class ManualReviewer:
    """Review JSON written by a person or by a separate Claude session from exported prompts.

    <lessonId>.blind.json must exist before <lessonId>.critique.json is used; `review.py prompts
    --phase critique` only exports critique prompts for lessons whose blind file exists."""

    name = "manual"

    def __init__(self, directory: Path, model: str = "manual"):
        self.dir, self.model = Path(directory), model

    def _read(self, lesson_id, phase):
        path = self.dir / f"{lesson_id}.{phase}.json"
        if not path.exists():
            raise FatalProviderError(f"no {path.name}")
        data = json.loads(path.read_text(encoding="utf-8"))
        if isinstance(data, dict) and "model" in data and "result" in data:
            self.model = data["model"]
            data = data["result"]
        return data

    def solve(self, lesson_id, system, user):
        return self._read(lesson_id, "blind")

    def critique(self, lesson_id, system, user):
        if not (self.dir / f"{lesson_id}.blind.json").exists():
            raise FatalProviderError("critique before blind solve")
        return self._read(lesson_id, "critique")


class AnthropicReviewer:
    """Claude as reviewer: two structured-output requests, each in a fresh context."""

    name = "anthropic"

    def __init__(self, model: str, max_tokens: int, effort: str, timeout: float, api_key: str | None = None, client=None):
        if client is None:
            import anthropic

            client = anthropic.Anthropic(api_key=api_key, timeout=timeout, max_retries=2)
        self.client, self.model, self.max_tokens, self.effort = client, model, max_tokens, effort

    def _call(self, system, user, schema, what):
        from listening_gen.providers.anthropic_provider import structured_call

        result = structured_call(self.client, self.model, self.max_tokens, self.effort, system, user, schema)
        if result.content is None:
            raise FatalProviderError(f"{what}: {result.problem}")
        return result.content

    def solve(self, lesson_id, system, user):
        return self._call(system, user, BLIND_SCHEMA, "blind")

    def critique(self, lesson_id, system, user):
        return self._call(system, user, CRITIQUE_SCHEMA, "critique")
