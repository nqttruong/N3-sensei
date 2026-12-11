"""JSON schema of a generated lesson DRAFT, derived from the stage-2 pack schema.

docs/listening/listening-pack.schema.json describes a released lesson, with audio files, checksums and
millisecond ranges. A draft is written BEFORE any audio exists, so the draft lesson is the pack lesson
with the audio-only fields removed and the teaching fields made mandatory:
- removed: lesson.audio, lesson.durationMs, lesson.images, utterance/chunk/option audio ranges,
  question.promptAudio, option.imageId (v1 has no picture options);
- added: lesson.targetDurationSec;
- required: a speaker on every utterance, a Vietnamese translation on every utterance and option,
  an explanation (feedbackVi) on EVERY option, evidence utterances and skill tags on every question;
- review.status is AI_GENERATED (or DRAFT for mock output): a draft is never approved content.

The model's whole answer ("content") is this lesson plus generation fields: audioScript (what the
audio will read, in order: instructions, question, dialogue, options), focusVocabulary, focusGrammar,
keyInformation (where the decisive information is), visualScene (EXPRESSION: the picture to draw).

Everything is generated from the pack schema at runtime, so the two cannot drift; convert.py turns a
draft back into a pack lesson and the tests validate that against the pack schema itself.
"""
from __future__ import annotations

import copy
import json
from functools import lru_cache
from pathlib import Path

REPO = Path(__file__).resolve().parents[3]
PACK_SCHEMA_PATH = REPO / "docs/listening/listening-pack.schema.json"

DRAFT_FORMAT = "n3sensei-listening-draft"
DRAFT_FORMAT_VERSION = 1

AUDIO_SCRIPT_KINDS = ["instruction", "question", "dialogue", "options", "pause"]
KEY_INFO_ROLES = ["answer", "distractor", "change", "condition", "context"]

# Keywords the structured-outputs API does not accept; validated client-side with the full schema.
_API_UNSUPPORTED = {"minLength", "maxLength", "minimum", "maximum", "multipleOf", "minItems", "maxItems",
                    "uniqueItems", "pattern", "$id", "$schema", "title"}


@lru_cache(maxsize=1)
def pack_schema() -> dict:
    return json.loads(PACK_SCHEMA_PATH.read_text(encoding="utf-8"))


def question_type_rules() -> dict[str, dict]:
    rules = pack_schema()["$defs"]["questionType"]["x-n3sensei-rules"]
    return {k: v for k, v in rules.items() if k != "description"}


def _drop(obj: dict, *props: str) -> None:
    for p in props:
        obj["properties"].pop(p, None)
        if p in obj.get("required", []):
            obj["required"].remove(p)


def _require(obj: dict, *props: str) -> None:
    for p in props:
        if p not in obj.setdefault("required", []):
            obj["required"].append(p)


@lru_cache(maxsize=1)
def _content_schema() -> str:
    defs = copy.deepcopy(pack_schema()["$defs"])
    # The pack-level definitions a draft does not use.
    for name in ("pack", "audio", "image", "range"):
        defs.pop(name, None)

    lesson = defs["lesson"]
    _drop(lesson, "audio", "durationMs", "images")
    lesson["properties"]["targetDurationSec"] = {"type": "integer", "minimum": 3, "maximum": 180}
    _require(lesson, "targetDurationSec")
    lesson["properties"]["review"] = {
        "type": "object", "additionalProperties": False, "required": ["status"],
        "properties": {"status": {"enum": ["AI_GENERATED", "DRAFT"]}},
    }

    utterance = defs["utterance"]
    _drop(utterance, "audio")
    _require(utterance, "speakerId", "translationVi")

    chunk = defs["chunk"]
    _drop(chunk, "audio")
    _require(chunk, "meaningVi")

    option = defs["option"]
    _drop(option, "audio", "imageId")
    _require(option, "translationVi", "feedbackVi")

    question = defs["question"]
    _drop(question, "promptAudio")
    _require(question, "evidenceUtterances", "skillTags")
    question["properties"]["evidenceUtterances"]["minItems"] = 1
    question["properties"]["skillTags"]["minItems"] = 1

    defs["draftLesson"] = defs.pop("lesson")
    schema = {
        "$schema": "https://json-schema.org/draft/2020-12/schema",
        "title": "N3 Sensei listening lesson draft (content), draft format 1",
        "type": "object",
        "additionalProperties": False,
        "required": ["lesson", "audioScript", "focusVocabulary", "focusGrammar", "keyInformation", "visualScene"],
        "properties": {
            "lesson": {"$ref": "#/$defs/draftLesson"},
            "audioScript": {
                "description": "Everything the audio reads, in playing order. 'dialogue' points to an utterance; 'options' reads every option (spoken types); 'instruction'/'question' carry their text or point to a narrator utterance.",
                "type": "array", "minItems": 1,
                "items": {
                    "type": "object", "additionalProperties": False, "required": ["kind", "utteranceIndex", "text"],
                    "properties": {
                        "kind": {"enum": AUDIO_SCRIPT_KINDS},
                        "utteranceIndex": {"type": ["integer", "null"], "minimum": 0},
                        "text": {"type": ["string", "null"]},
                    },
                },
            },
            "focusVocabulary": {
                "type": "array",
                "items": {"type": "object", "additionalProperties": False, "required": ["text", "reading", "meaningVi"],
                          "properties": {"text": {"$ref": "#/$defs/text"}, "reading": {"$ref": "#/$defs/text"}, "meaningVi": {"$ref": "#/$defs/text"}}},
            },
            "focusGrammar": {
                "type": "array",
                "items": {"type": "object", "additionalProperties": False, "required": ["pattern", "meaningVi", "utteranceIndex"],
                          "properties": {"pattern": {"$ref": "#/$defs/text"}, "meaningVi": {"$ref": "#/$defs/text"},
                                         "utteranceIndex": {"type": "integer", "minimum": 0}}},
            },
            "keyInformation": {
                "description": "Where the decisive information is: quote is copied verbatim from the utterance text.",
                "type": "array", "minItems": 1,
                "items": {"type": "object", "additionalProperties": False, "required": ["utteranceIndex", "quote", "role"],
                          "properties": {"utteranceIndex": {"type": "integer", "minimum": 0}, "quote": {"$ref": "#/$defs/text"},
                                         "role": {"enum": KEY_INFO_ROLES}}},
            },
            "visualScene": {
                "description": "EXPRESSION (and any lesson that needs a picture): what the illustration shows, in Vietnamese. null otherwise.",
                "anyOf": [
                    {"type": "null"},
                    {"type": "object", "additionalProperties": False, "required": ["descriptionVi", "elements", "speakerHint"],
                     "properties": {"descriptionVi": {"$ref": "#/$defs/text"},
                                    "elements": {"type": "array", "items": {"$ref": "#/$defs/text"}},
                                    "speakerHint": {"$ref": "#/$defs/text"}}},
                ],
            },
        },
        "$defs": defs,
    }
    return json.dumps(schema, ensure_ascii=False)


def content_schema() -> dict:
    """The full draft content schema (fresh copy)."""
    return json.loads(_content_schema())


def api_schema() -> dict:
    """content_schema() without the keywords the structured-outputs API rejects (validated client-side)."""
    def strip(node):
        if isinstance(node, dict):
            return {k: strip(v) for k, v in node.items() if k not in _API_UNSUPPORTED and not k.startswith("x-")}
        if isinstance(node, list):
            return [strip(v) for v in node]
        return node
    return strip(content_schema())


def schema_errors(content) -> list[str]:
    """Full JSON Schema validation of a draft content object ('path: message')."""
    import jsonschema

    validator = jsonschema.Draft202012Validator(content_schema())
    return sorted(
        ("/".join(str(p) for p in e.absolute_path) or "(root)") + ": " + e.message
        for e in validator.iter_errors(content)
    )
