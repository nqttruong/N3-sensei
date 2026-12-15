"""Listening pack contract shared with the Android app (formatVersion 1).

The JSON Schema lives in docs/listening/listening-pack.schema.json and is the single source of truth
for the shape of pack.json. The Android side reads the same file in its unit tests
(ListeningPackSchemaContractTest), so both sides fail if they drift apart.

This module only checks the SHAPE and the per-question-type rules the app enforces too. The full
pipeline validator (JLPT rules, N3 vocabulary, LLM review) is milestone P1.

Run the tests: python3 tools/content/listening/test_pack_schema.py   (needs jsonschema)
"""
import json
from pathlib import Path

REPO = Path(__file__).resolve().parents[3]
SCHEMA_PATH = REPO / "docs/listening/listening-pack.schema.json"

FORMAT = "n3sensei-listening-pack"
FORMAT_VERSION = 1

# Must equal the schema's "x-n3sensei-rules" and Kotlin's ListeningQuestionType.
QUESTION_TYPES = {
    "TASK_BASED": {"jlptName": "課題理解", "optionCount": 4, "optionPresentation": "PRINTED", "examQuestionCount": 6},
    "POINT_COMPREHENSION": {"jlptName": "ポイント理解", "optionCount": 4, "optionPresentation": "PRINTED", "examQuestionCount": 6},
    "SUMMARY_COMPREHENSION": {"jlptName": "概要理解", "optionCount": 4, "optionPresentation": "SPOKEN", "examQuestionCount": 3},
    "EXPRESSION": {"jlptName": "発話表現", "optionCount": 3, "optionPresentation": "SPOKEN", "examQuestionCount": 4},
    "QUICK_RESPONSE": {"jlptName": "即時応答", "optionCount": 3, "optionPresentation": "SPOKEN", "examQuestionCount": 9},
}

SKILLS = [
    "VOCABULARY_RECOGNITION",
    "GRAMMAR_RECOGNITION",
    "LONG_SENTENCE_COMPREHENSION",
    "PROCESSING_SPEED",
    "INFORMATION_RETENTION",
    "MAIN_IDEA_COMPREHENSION",
    "CONVERSATIONAL_RESPONSE",
    "REDUCED_SPEECH_RECOGNITION",
]

# Must equal the schema's "responseFunction" and Kotlin's ListeningResponseFunction.
RESPONSE_FUNCTIONS = ["REQUEST", "PERMISSION", "REFUSAL", "AGREEMENT", "SUGGESTION", "CLARIFICATION", "HONORIFIC", "WORK", "DAILY_LIFE"]


def load_schema() -> dict:
    return json.loads(SCHEMA_PATH.read_text(encoding="utf-8"))


def schema_issues(pack, schema: dict | None = None) -> list[str]:
    """JSON Schema errors as 'path: message' strings (empty: the shape is valid)."""
    import jsonschema

    schema = schema or load_schema()
    validator = jsonschema.Draft202012Validator(schema)
    return sorted(
        "/".join(str(p) for p in error.absolute_path) + ": " + error.message
        for error in validator.iter_errors(pack)
    )


def rule_issues(pack: dict) -> list[str]:
    """Per-question-type rules the app also checks (option count, printed vs spoken, answer is an option)."""
    out = []
    for li, lesson in enumerate(pack.get("lessons", [])):
        practice = lesson.get("practice")
        if practice is not None:
            # A practice lesson is its drills or its dictation items: no JLPT question.
            if practice == "CHUNK_LISTENING" and not lesson.get("chunkDrills"):
                out.append(f"lessons/{li}/chunkDrills: a CHUNK_LISTENING practice lesson needs a drill")
            if practice == "DICTATION" and not lesson.get("dictations"):
                out.append(f"lessons/{li}/dictations: a DICTATION practice lesson needs a dictation item")
            if lesson.get("questions"):
                out.append(f"lessons/{li}/questions: a practice lesson has no JLPT question")
            out += drill_issues(pack, li, lesson)
            out += dictation_issues(pack, li, lesson)
            continue
        rules = QUESTION_TYPES.get(lesson.get("questionType"))
        if rules is None:
            continue
        if lesson.get("optionPresentation") != rules["optionPresentation"]:
            out.append(f"lessons/{li}/optionPresentation: {lesson.get('questionType')} needs {rules['optionPresentation']}")
        audio_ids = {a.get("id") for a in lesson.get("audio", [])}
        for qi, q in enumerate(lesson.get("questions", [])):
            options = q.get("options", [])
            if len(options) != rules["optionCount"]:
                out.append(f"lessons/{li}/questions/{qi}/options: {rules['optionCount']} expected, got {len(options)}")
            if q.get("correctOptionId") not in {o.get("id") for o in options}:
                out.append(f"lessons/{li}/questions/{qi}/correctOptionId: not an option")
            if rules["optionPresentation"] == "SPOKEN":
                for oi, o in enumerate(options):
                    if (o.get("audio") or {}).get("audioId") not in audio_ids:
                        out.append(f"lessons/{li}/questions/{qi}/options/{oi}/audio: spoken option needs audio")
        if lesson.get("tags", {}).get("functions") and lesson.get("questionType") != "QUICK_RESPONSE":
            out.append(f"lessons/{li}/tags/functions: only QUICK_RESPONSE lessons have response functions")
        out += drill_issues(pack, li, lesson)
        out += dictation_issues(pack, li, lesson)
    return out


def drill_issues(pack: dict, li: int, lesson: dict) -> list[str]:
    """Chunk Listening drills: the rules ListeningPackValidator applies too (sentence with >= 2 timed chunks, groups, relations, answers, new sentence)."""
    out = []
    lessons = {l.get("id"): l for l in pack.get("lessons", [])}
    utts = lesson.get("utterances", [])
    seen = set()
    for di, d in enumerate(lesson.get("chunkDrills", [])):
        p = f"lessons/{li}/chunkDrills/{di}"
        if d.get("id") in seen:
            out.append(f"{p}/id: duplicate")
        seen.add(d.get("id"))
        ui = d.get("utteranceIndex", -1)
        u = utts[ui] if 0 <= ui < len(utts) else None
        if u is None:
            out.append(f"{p}/utteranceIndex: no such utterance")
            continue
        chunks = u.get("chunks", [])
        if len(chunks) < 2:
            out.append(f"{p}/utteranceIndex: needs at least 2 chunks")
        if not u.get("audio") or any(not c.get("audio") for c in chunks):
            out.append(f"{p}/utteranceIndex: sentence and chunks need audio")
        for gi, g in enumerate(d.get("groups", [])):
            if not (0 <= g[0] < g[1] < len(chunks)):
                out.append(f"{p}/groups/{gi}: not a run of chunks")
        for ri, r in enumerate(d.get("relations", [])):
            if not (0 <= r["fromChunk"] < len(chunks) and 0 <= r["toChunk"] < len(chunks)) or r["fromChunk"] == r["toChunk"]:
                out.append(f"{p}/relations/{ri}: chunk out of range")
        questions = [("check", d["check"])] if d.get("check") else []
        t = d.get("transfer")
        if t:
            questions.append(("transfer/question", t["question"]))
            target = lesson if t.get("lessonId") in (None, lesson.get("id")) else lessons.get(t.get("lessonId"))
            tu = (target or {}).get("utterances", [])
            tui = t.get("utteranceIndex", -1)
            if target is None or not (0 <= tui < len(tu)):
                out.append(f"{p}/transfer: no such sentence")
            elif not tu[tui].get("audio"):
                out.append(f"{p}/transfer: the new sentence needs audio")
            elif (target is lesson and tui == ui) or tu[tui].get("text") == u.get("text"):
                out.append(f"{p}/transfer: must be a different sentence")
        for name, q in questions:
            ids = [o.get("id") for o in q.get("options", [])]
            if len(set(ids)) != len(ids):
                out.append(f"{p}/{name}/options: duplicate id")
            if q.get("correctOptionId") not in ids:
                out.append(f"{p}/{name}/correctOptionId: not an option")
    return out


_KANA = __import__("re").compile(r"^[\u3041-\u3096\u30A1-\u30FA\u30FC]+$")


def dictation_issues(pack: dict, li: int, lesson: dict) -> list[str]:
    """Dictation items: the rules ListeningPackValidator applies too (line with audio, words in order, kana readings, homophones never accepted, similar line)."""
    out = []
    lessons = {l.get("id"): l for l in pack.get("lessons", [])}
    utts = lesson.get("utterances", [])
    seen = set()
    for di, d in enumerate(lesson.get("dictations", [])):
        p = f"lessons/{li}/dictations/{di}"
        if d.get("id") in seen:
            out.append(f"{p}/id: duplicate")
        seen.add(d.get("id"))
        ui = d.get("utteranceIndex", -1)
        u = utts[ui] if 0 <= ui < len(utts) else None
        if u is None:
            out.append(f"{p}/utteranceIndex: no such utterance")
        else:
            if not u.get("audio"):
                out.append(f"{p}/utteranceIndex: the line needs audio")
            cursor = 0
            for wi, w in enumerate(d.get("words", [])):
                at = u.get("text", "").find(w.get("text", ""), cursor) if w.get("text") else -1
                if at < 0:
                    out.append(f"{p}/words/{wi}/text: not found (in order) in the line")
                else:
                    cursor = at + len(w["text"])
                if "reading" in w and not _KANA.match(w["reading"]):
                    out.append(f"{p}/words/{wi}/reading: kana only")
                writings = [w.get("text")] + ([w["reading"]] if "reading" in w else []) + w.get("variants", [])
                if len(set(writings)) != len(writings) or any(h in writings for h in w.get("homophones", [])):
                    out.append(f"{p}/words/{wi}: a writing is repeated or also listed as a homophone")
        sid = d.get("similarId")
        if sid is not None:
            target = lesson if d.get("similarLessonId") in (None, lesson.get("id")) else lessons.get(d.get("similarLessonId"))
            other = next((x for x in (target or {}).get("dictations", []) if x.get("id") == sid), None)
            if other is None:
                out.append(f"{p}/similarId: no such dictation item")
            else:
                tu = target.get("utterances", [])
                oi = other.get("utteranceIndex", -1)
                same_text = 0 <= oi < len(tu) and u is not None and tu[oi].get("text") == u.get("text")
                if (target is lesson and oi == ui) or same_text:
                    out.append(f"{p}/similarId: must be a different line")
    return out
