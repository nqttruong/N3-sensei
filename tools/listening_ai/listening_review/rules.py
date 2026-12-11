"""Layer 1: rule-based validation of a batch of drafts. Deterministic, no model involved.

Severities: ERROR -> the lesson is REJECTED (regenerate or fix); REVIEW -> a person must look
(NEEDS_REVIEW); INFO -> recorded in the report only.

Checks (codes in parentheses):
- JSON schema of the draft and of its wrapper (SCHEMA, REQUIRED_FIELD);
- unique ids in the batch and against approved content: lesson, question, option, speaker (DUPLICATE_ID);
- question type and difficulty valid and consistent with the spec and the lesson id (INVALID_QUESTION_TYPE,
  INVALID_DIFFICULTY, METADATA_CONFLICT);
- option count of the question type, the answer is an option (OPTION_COUNT, ANSWER_MISSING);
- speaker ids of every line exist; the narrator id is only the narrator (SPEAKER_ID);
- no empty or non-Japanese line (EMPTY_TRANSCRIPT);
- chunks and key-information quotes map back to their line (CHUNK_UNMAPPED, QUOTE_UNMAPPED);
- no unsafe file path anywhere in the content (UNSAFE_PATH);
- no duplicate or near-duplicate content in the batch or against approved lessons (DUPLICATE_CONTENT,
  NEAR_DUPLICATE);
- no contradictory metadata: presentation vs type, level, speaker gender vs label, review status,
  skills, translation language, picture for EXPRESSION (METADATA_CONFLICT, TRANSLATION_LANGUAGE);
- the generator's own format checks (audio script order, evidence…) re-run here (FORMAT).
"""
from __future__ import annotations

import re
from dataclasses import dataclass, field

from listening_gen import quality
from listening_gen.draft_schema import DRAFT_FORMAT, question_type_rules, schema_errors
from listening_gen.spec import TYPE_SLUG, GenerationSpec

from . import similarity

ERROR, REVIEW, INFO = "ERROR", "REVIEW", "INFO"
NARRATOR = "n"
_JA = re.compile(r"[぀-ヿ一-鿿]")
_KANA = re.compile(r"[぀-ヿ]")
_LATIN = re.compile(r"[A-Za-zÀ-ỹ]")
_UNSAFE = [
    (re.compile(r"(^|[\\/])\.\.([\\/]|$)"), "parent-directory segment"),
    (re.compile(r"^(/|~/|\\\\)"), "absolute path"),
    (re.compile(r"^[A-Za-z]:[\\/]"), "drive path"),
    (re.compile(r"^(file|content|jar|data):", re.I), "URI scheme"),
    (re.compile(r"[\x00-\x08\x0b\x0c\x0e-\x1f]"), "control character"),
]
_PATH_KEYS = {"path", "file", "audioFile", "imagePath"}
_SAFE_RELATIVE = re.compile(r"^(audio|images)/[a-z0-9][a-z0-9._-]{0,119}$")


@dataclass
class Finding:
    code: str
    severity: str
    path: str
    message: str

    def to_dict(self) -> dict:
        return dict(self.__dict__)


@dataclass
class LessonReport:
    lessonId: str
    findings: list[Finding] = field(default_factory=list)

    def add(self, code, severity, path, message):
        self.findings.append(Finding(code, severity, path, message))

    @property
    def errors(self) -> list[Finding]:
        return [f for f in self.findings if f.severity == ERROR]

    @property
    def to_review(self) -> list[Finding]:
        return [f for f in self.findings if f.severity == REVIEW]


def _strings(node, path=""):
    if isinstance(node, dict):
        for k, v in node.items():
            yield from _strings(v, f"{path}.{k}" if path else k)
    elif isinstance(node, list):
        for i, v in enumerate(node):
            yield from _strings(v, f"{path}[{i}]")
    elif isinstance(node, str):
        yield path, node


def unsafe_paths(content) -> list[tuple[str, str]]:
    """(json path, why) for every string that looks like an unsafe file reference."""
    out = []
    for path, value in _strings(content):
        for rx, why in _UNSAFE:
            if rx.search(value):
                out.append((path, why))
                break
        else:
            key = path.rsplit(".", 1)[-1]
            if key in _PATH_KEYS and not _SAFE_RELATIVE.match(value):
                out.append((path, "path outside audio/ or images/"))
    return out


def _gender_conflict(label: str, gender: str | None) -> bool:
    if gender == "FEMALE" and re.search(r"男", label) and not re.search(r"女", label):
        return True
    return gender == "MALE" and bool(re.search(r"女", label)) and not re.search(r"男", label)


def _vietnamese(text: str) -> bool:
    return len(_LATIN.findall(text)) >= max(1, len(_KANA.findall(text)))


def check_lesson(draft: dict, kb_by_id: dict | None = None) -> LessonReport:
    """All per-lesson rules (batch-level uniqueness and similarity are in check_batch)."""
    content = draft.get("content") if isinstance(draft, dict) else None
    lesson_id = (content or {}).get("lesson", {}).get("id", "?") if isinstance(content, dict) else "?"
    rep = LessonReport(lesson_id)
    for key in ("draftFormat", "spec", "content", "status"):
        if not isinstance(draft, dict) or key not in draft:
            rep.add("REQUIRED_FIELD", ERROR, key, f"draft wrapper lacks {key}")
    if rep.errors:
        return rep
    if draft["draftFormat"] != DRAFT_FORMAT:
        rep.add("SCHEMA", ERROR, "draftFormat", f"not a {DRAFT_FORMAT} file")
    if draft["status"] != "UNREVIEWED":
        rep.add("METADATA_CONFLICT", ERROR, "status", f"a generated draft is UNREVIEWED, not {draft['status']}")
    for e in schema_errors(content):
        rep.add("SCHEMA", ERROR, e.split(":", 1)[0], e)
    for path, why in unsafe_paths(content):
        rep.add("UNSAFE_PATH", ERROR, path, why)
    if rep.errors:
        return rep  # the remaining rules assume the shape is right

    lesson = content["lesson"]
    qt = lesson["questionType"]
    rules = question_type_rules()
    spec = GenerationSpec.from_dict(draft["spec"])
    utts, q = lesson["utterances"], lesson["questions"]

    # Type, difficulty, ids
    if qt not in rules:
        rep.add("INVALID_QUESTION_TYPE", ERROR, "lesson.questionType", qt)
    if not 1 <= lesson["difficulty"] <= 5:
        rep.add("INVALID_DIFFICULTY", ERROR, "lesson.difficulty", str(lesson["difficulty"]))
    slug = TYPE_SLUG.get(qt)
    if slug and not lesson["id"].startswith(f"n3l-{slug}-"):
        rep.add("METADATA_CONFLICT", ERROR, "lesson.id", f"id {lesson['id']} does not match type {qt}")
    for k, v in (("questionType", qt), ("difficulty", lesson["difficulty"]), ("lessonId", lesson["id"])):
        expected = getattr(spec, k)
        if expected != v:
            rep.add("METADATA_CONFLICT", ERROR, f"lesson.{k}", f"spec says {expected}, lesson says {v}")
    if lesson["jlptLevel"] != "N3":
        rep.add("METADATA_CONFLICT", ERROR, "lesson.jlptLevel", lesson["jlptLevel"])
    if lesson["review"]["status"] == "APPROVED":
        rep.add("METADATA_CONFLICT", ERROR, "lesson.review.status", "a draft cannot claim APPROVED")
    if qt in rules and lesson["optionPresentation"] != rules[qt]["optionPresentation"]:
        rep.add("METADATA_CONFLICT", ERROR, "lesson.optionPresentation", f"{qt} options are {rules[qt]['optionPresentation']}")

    # Speakers
    speakers = {s["id"]: s for s in lesson["speakers"]}
    if len(speakers) != len(lesson["speakers"]):
        rep.add("DUPLICATE_ID", ERROR, "lesson.speakers", "speaker ids repeat")
    for s in lesson["speakers"]:
        if _gender_conflict(s["label"], s.get("gender")):
            rep.add("METADATA_CONFLICT", ERROR, f"speaker {s['id']}", f"label {s['label']} vs gender {s.get('gender')}")
        if s["id"] == NARRATOR and "ナレーター" not in s["label"]:
            rep.add("SPEAKER_ID", ERROR, f"speaker {s['id']}", "id 'n' is reserved for the narrator")
    for i, u in enumerate(utts):
        if u["speakerId"] not in speakers:
            rep.add("SPEAKER_ID", ERROR, f"utterances[{i}].speakerId", u["speakerId"])
        if not u["text"].strip() or not _JA.search(u["text"]):
            rep.add("EMPTY_TRANSCRIPT", ERROR, f"utterances[{i}].text", "empty or not Japanese")
        if u.get("translationVi") and not _vietnamese(u["translationVi"]):
            rep.add("TRANSLATION_LANGUAGE", REVIEW, f"utterances[{i}].translationVi", "does not look like Vietnamese")
        for c, ch in enumerate(u.get("chunks", [])):
            if ch["text"] not in u["text"]:
                rep.add("CHUNK_UNMAPPED", ERROR, f"utterances[{i}].chunks[{c}]", f"{ch['text']!r} is not in the line")
    if not utts:
        rep.add("EMPTY_TRANSCRIPT", ERROR, "lesson.utterances", "no line")
    for k, ki in enumerate(content["keyInformation"]):
        i = ki["utteranceIndex"]
        if not 0 <= i < len(utts) or ki["quote"] not in utts[i]["text"]:
            rep.add("QUOTE_UNMAPPED", ERROR, f"keyInformation[{k}]", f"{ki['quote']!r} is not in line {i}")

    # Question and options
    for qi, question in enumerate(q):
        ids = [o["id"] for o in question["options"]]
        if len(set(ids)) != len(ids):
            rep.add("DUPLICATE_ID", ERROR, f"questions[{qi}].options", "option ids repeat")
        if qt in rules and len(ids) != rules[qt]["optionCount"]:
            rep.add("OPTION_COUNT", ERROR, f"questions[{qi}].options", f"{qt} has {rules[qt]['optionCount']} options, got {len(ids)}")
        if question["correctOptionId"] not in ids:
            rep.add("ANSWER_MISSING", ERROR, f"questions[{qi}].correctOptionId", question["correctOptionId"])
        if not question["id"].startswith(lesson["id"]):
            rep.add("METADATA_CONFLICT", ERROR, f"questions[{qi}].id", "question id does not extend the lesson id")
        if not set(question["skillTags"]) <= set(lesson["tags"]["skills"]):
            rep.add("METADATA_CONFLICT", REVIEW, f"questions[{qi}].skillTags", "skills missing from lesson tags")
        for o in question["options"]:
            if o.get("translationVi") and not _vietnamese(o["translationVi"]):
                rep.add("TRANSLATION_LANGUAGE", REVIEW, f"option {o['id']}.translationVi", "does not look like Vietnamese")

    # The generator's format checks, re-run (independent of what the generator believed).
    errors, warnings = quality.check(content, spec, kb_by_id, lesson["review"]["status"])
    known = {f.message for f in rep.findings}
    for e in errors:
        if e not in known:
            rep.add("FORMAT", ERROR, "content", e)
    for w in warnings:
        rep.add("FORMAT", REVIEW if "test-wise cue" in w else INFO, "content", w)
    return rep


def check_batch(drafts: list[dict], approved_corpus: dict[str, dict] | None = None, kb_by_id: dict | None = None) -> dict[str, LessonReport]:
    """Per-lesson rules plus the batch-level ones (unique ids, duplicates, near-duplicates).

    approved_corpus: lessonId -> content of lessons approved before (from earlier batches)."""
    approved_corpus = approved_corpus or {}
    reports: dict[str, LessonReport] = {}
    seen_lessons: dict[str, int] = {}
    seen_questions: dict[str, str] = {}
    texts: dict[str, str] = {}
    for n, d in enumerate(drafts):
        rep = check_lesson(d, kb_by_id)
        key = rep.lessonId if rep.lessonId not in reports else f"{rep.lessonId}#{n}"
        if rep.lessonId in seen_lessons or rep.lessonId in approved_corpus:
            rep.add("DUPLICATE_ID", ERROR, "lesson.id", f"{rep.lessonId} is used by another lesson")
        seen_lessons[rep.lessonId] = n
        content = d.get("content") if isinstance(d, dict) else None
        if isinstance(content, dict) and isinstance(content.get("lesson"), dict):
            for question in content["lesson"].get("questions", []) or []:
                qid = question.get("id")
                if qid in seen_questions and seen_questions[qid] != key:
                    rep.add("DUPLICATE_ID", ERROR, "question.id", f"{qid} is used by another lesson")
                seen_questions.setdefault(qid, key)
            try:
                texts[key] = similarity.lesson_text(content)
            except (KeyError, TypeError):
                pass
        reports[key] = rep
    corpus_texts = {f"approved:{k}": similarity.lesson_text(c) for k, c in approved_corpus.items()}
    order = {k: i for i, k in enumerate(reports)}
    for m in similarity.find_similar(texts, corpus_texts):
        detail = f"(score {m.score}, jaccard {m.jaccard}, containment {m.containment})"
        for own, other in ((m.a, m.b), (m.b, m.a)):
            if own not in reports:
                continue
            if m.level == "DUPLICATE":
                # Keep the earlier lesson (or the approved one): the copy is rejected, the original flagged.
                later = other.startswith("approved:") or order.get(own, 0) > order.get(other, -1)
                sev = ERROR if later else REVIEW
                reports[own].add("DUPLICATE_CONTENT", sev, "content", f"same content as {other} {detail}")
            else:
                reports[own].add("NEAR_DUPLICATE", REVIEW, "content", f"close to {other} {detail}")
    return reports
