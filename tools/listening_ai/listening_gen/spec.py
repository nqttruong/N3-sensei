"""Generation specs: what one lesson must be, and a seeded planner that builds them from the KB.

A spec carries every input of the pipeline: question type, difficulty, topic, target grammar,
target vocabulary, target listening skills, speaker count, target duration, distractor types and
speech style, plus the lesson id the model must use. The planner only picks KB records that are
usable for generation (rights checked in tools/listening_ai/data/source_rights.json).
"""
from __future__ import annotations

import random
from dataclasses import asdict, dataclass, field

QUESTION_TYPES = ("TASK_BASED", "POINT_COMPREHENSION", "SUMMARY_COMPREHENSION", "EXPRESSION", "QUICK_RESPONSE")
SKILLS = (
    "VOCABULARY_RECOGNITION", "GRAMMAR_RECOGNITION", "LONG_SENTENCE_COMPREHENSION", "PROCESSING_SPEED",
    "INFORMATION_RETENTION", "MAIN_IDEA_COMPREHENSION", "CONVERSATIONAL_RESPONSE", "REDUCED_SPEECH_RECOGNITION",
)
SPEECH_STYLES = ("casual", "polite", "mixed", "formal")
TYPE_SLUG = {"TASK_BASED": "task", "POINT_COMPREHENSION": "point", "SUMMARY_COMPREHENSION": "summary",
             "EXPRESSION": "expression", "QUICK_RESPONSE": "response"}

# Typical shape of each type (speakers exclude the narrator). Durations include reading the question,
# the spoken options and a short answer pause.
TYPE_DEFAULTS = {
    "TASK_BASED": {"speakers": (2,), "skills": ("INFORMATION_RETENTION",), "duration": (35, 75), "styles": ("mixed", "polite", "casual")},
    "POINT_COMPREHENSION": {"speakers": (2,), "skills": ("INFORMATION_RETENTION", "VOCABULARY_RECOGNITION"), "duration": (40, 80), "styles": ("casual", "mixed", "polite")},
    "SUMMARY_COMPREHENSION": {"speakers": (1, 2), "skills": ("MAIN_IDEA_COMPREHENSION", "LONG_SENTENCE_COMPREHENSION"), "duration": (40, 85), "styles": ("formal", "polite")},
    "EXPRESSION": {"speakers": (1,), "skills": ("CONVERSATIONAL_RESPONSE", "GRAMMAR_RECOGNITION"), "duration": (16, 30), "styles": ("polite", "casual")},
    "QUICK_RESPONSE": {"speakers": (2,), "skills": ("CONVERSATIONAL_RESPONSE", "PROCESSING_SPEED"), "duration": (12, 24), "styles": ("casual", "polite", "mixed")},
}
EXTRA_SKILLS = ("REDUCED_SPEECH_RECOGNITION", "GRAMMAR_RECOGNITION", "VOCABULARY_RECOGNITION", "PROCESSING_SPEED")


class SpecError(ValueError):
    pass


@dataclass
class GenerationSpec:
    specId: str
    lessonId: str
    questionType: str
    difficulty: int
    topic: str
    targetGrammar: list[str] = field(default_factory=list)      # KB grammar record ids
    targetVocabulary: list[str] = field(default_factory=list)   # KB vocabulary record ids
    targetSkills: list[str] = field(default_factory=list)
    speakerCount: int = 2
    targetDurationSec: int = 40
    distractorTypes: list[str] = field(default_factory=list)    # KB distractor record ids
    speechStyle: str = "mixed"
    questionTemplate: str | None = None                         # KB question_template id
    seed: int = 0

    def to_dict(self) -> dict:
        return asdict(self)

    @staticmethod
    def from_dict(d: dict) -> "GenerationSpec":
        return GenerationSpec(**d)


def validate_spec(spec: GenerationSpec, kb_by_id: dict[str, dict]) -> list[str]:
    """Problems with a spec (empty: valid). Every id must exist in the KB with the right kind."""
    out = []
    if spec.questionType not in QUESTION_TYPES:
        out.append(f"questionType {spec.questionType!r} unknown")
    if not 1 <= spec.difficulty <= 5:
        out.append("difficulty must be 1..5")
    if spec.speechStyle not in SPEECH_STYLES:
        out.append(f"speechStyle must be one of {SPEECH_STYLES}")
    if not 1 <= spec.speakerCount <= 4:
        out.append("speakerCount must be 1..4")
    if not 3 <= spec.targetDurationSec <= 180:
        out.append("targetDurationSec must be 3..180")
    for s in spec.targetSkills:
        if s not in SKILLS:
            out.append(f"skill {s!r} unknown")

    def check(ids, kind):
        for i in ids:
            r = kb_by_id.get(i)
            if r is None or r["kind"] != kind:
                out.append(f"{kind} {i!r} not in the knowledge base")
            elif kind in ("grammar", "vocabulary") and not r["metadata"].get("usableForGeneration"):
                out.append(f"{kind} {i!r} comes from a source not usable for generation")
    check([spec.topic], "topic")
    check(spec.targetGrammar, "grammar")
    check(spec.targetVocabulary, "vocabulary")
    check(spec.distractorTypes, "distractor")
    if spec.questionTemplate:
        check([spec.questionTemplate], "question_template")
        t = kb_by_id.get(spec.questionTemplate)
        if t and t["metadata"].get("questionType") != spec.questionType:
            out.append(f"template {spec.questionTemplate} is for {t['metadata'].get('questionType')}")
    for d in spec.distractorTypes:
        r = kb_by_id.get(d)
        if r and spec.questionType not in r["metadata"].get("appliesTo", []):
            out.append(f"distractor {d} does not apply to {spec.questionType}")
    if not spec.lessonId.startswith("n3l-"):
        out.append("lessonId must start with 'n3l-'")
    return out


def plan(
    question_type: str,
    difficulty: int,
    count: int,
    seed: int,
    kb_records: list[dict],
    batch: str = "b001",
    start: int = 1,
    topic: str | None = None,
    speech_style: str | None = None,
    used: set[str] | None = None,
) -> list[GenerationSpec]:
    """`count` specs of one type, deterministic for (inputs, seed, KB).

    `used` (shared across calls for a multi-type batch) holds the grammar and vocabulary ids already
    picked: unused ones are preferred, so a batch does not keep teaching the same items.
    """
    used = used if used is not None else set()

    def pick(pool: list[dict], k: int) -> list[dict]:
        fresh = [x for x in pool if x["id"] not in used]
        chosen = rng.sample(fresh, min(k, len(fresh)))
        if len(chosen) < k:
            rest = [x for x in pool if x not in chosen]
            chosen += rng.sample(rest, min(k - len(chosen), len(rest)))
        used.update(x["id"] for x in chosen)
        return chosen

    if question_type not in QUESTION_TYPES:
        raise SpecError(f"questionType {question_type!r} unknown")
    if not 1 <= difficulty <= 5:
        raise SpecError("difficulty must be 1..5")
    rng = random.Random(f"{seed}:{question_type}:{difficulty}:{batch}")
    by_kind: dict[str, list[dict]] = {}
    for r in kb_records:
        by_kind.setdefault(r["kind"], []).append(r)
    usable = lambda r: r["metadata"].get("usableForGeneration")  # noqa: E731

    topics = [t for t in by_kind.get("topic", []) if question_type in t["metadata"].get("questionTypes", [])] or by_kind.get("topic", [])
    if topic:
        topics = [t for t in by_kind.get("topic", []) if t["id"] == topic]
        if not topics:
            raise SpecError(f"topic {topic!r} not in the knowledge base")
    grammar = sorted((g for g in by_kind.get("grammar", []) if usable(g) and g["level"]["estimate"] == "N3"), key=lambda g: g["id"])
    # Target words: usable, with a reading, at least two characters (single kanji are poor listening targets).
    vocab_by_id = {v["id"]: v for v in by_kind.get("vocabulary", []) if usable(v) and v.get("reading") and len(v["text"]) >= 2}
    templates = sorted((t for t in by_kind.get("question_template", []) if t["metadata"].get("questionType") == question_type), key=lambda t: t["id"])
    distractors = {d["id"]: d for d in by_kind.get("distractor", []) if question_type in d["metadata"].get("appliesTo", [])}
    if not topics or not grammar or not templates:
        raise SpecError("knowledge base lacks topics, usable N3 grammar or templates for this type")

    d = TYPE_DEFAULTS[question_type]
    lo, hi = d["duration"]
    specs = []
    for n in range(start, start + count):
        t = rng.choice(sorted(topics, key=lambda x: x["id"]))
        template = rng.choice(templates)
        # Topic vocabulary first (usable records only), padded with random usable N3 words.
        topic_vocab = [vocab_by_id[i] for i in t["metadata"].get("keyVocabularyIds", []) if i in vocab_by_id]
        n_vocab = 1 if question_type in ("EXPRESSION", "QUICK_RESPONSE") else 2
        # Topic words first (unused ones preferred, reuse allowed): an off-topic random word helps nobody.
        picked = pick(topic_vocab, n_vocab)
        if len(picked) < n_vocab:
            pool = sorted((v for v in vocab_by_id.values() if v["level"]["estimate"] == "N3" and v not in picked), key=lambda v: v["id"])
            picked += pick(pool, n_vocab - len(picked))
        n_grammar = 1 if difficulty <= 2 or question_type in ("EXPRESSION", "QUICK_RESPONSE") else 2
        common = [x for x in template["metadata"].get("commonDistractors", []) if x in distractors] or sorted(distractors)
        n_dist = min(2, len(common))
        skills = list(d["skills"])
        if difficulty >= 3:
            extra = rng.choice([s for s in EXTRA_SKILLS if s not in skills])
            skills.append(extra)
        duration = round(lo + (hi - lo) * (difficulty - 1) / 4)
        specs.append(GenerationSpec(
            specId=f"{batch}-{TYPE_SLUG[question_type]}-{n:03d}",
            lessonId=f"n3l-{TYPE_SLUG[question_type]}-{batch}-{n:03d}",
            questionType=question_type,
            difficulty=difficulty,
            topic=t["id"],
            targetGrammar=[g["id"] for g in pick(grammar, n_grammar)],
            targetVocabulary=[v["id"] for v in picked],
            targetSkills=skills,
            speakerCount=rng.choice(d["speakers"]),
            targetDurationSec=duration,
            distractorTypes=rng.sample(common, n_dist),
            speechStyle=speech_style or rng.choice(d["styles"]),
            questionTemplate=template["id"],
            seed=seed,
        ))
    return specs
