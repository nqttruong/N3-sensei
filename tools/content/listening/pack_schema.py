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
    return out
