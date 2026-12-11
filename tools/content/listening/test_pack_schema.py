"""Tests of the listening pack contract (no network, no API calls).

Run: python3 tools/content/listening/test_pack_schema.py   (needs jsonschema)
"""
import copy
import json
import sys
import unittest
from pathlib import Path

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE))

from pack_schema import FORMAT, FORMAT_VERSION, QUESTION_TYPES, REPO, RESPONSE_FUNCTIONS, SKILLS, load_schema, rule_issues, schema_issues  # noqa: E402

SAMPLE = json.loads((REPO / "docs/listening/listening-pack.sample.json").read_text(encoding="utf-8"))


class SchemaTest(unittest.TestCase):
    def setUp(self):
        self.schema = load_schema()
        self.pack = copy.deepcopy(SAMPLE)

    def test_sample_is_valid(self):
        self.assertEqual([], schema_issues(self.pack, self.schema))
        self.assertEqual([], rule_issues(self.pack))

    def test_constants_match_the_schema(self):
        defs = self.schema["$defs"]
        self.assertEqual(FORMAT, self.schema["properties"]["format"]["const"])
        self.assertEqual(FORMAT_VERSION, self.schema["properties"]["formatVersion"]["const"])
        self.assertEqual(list(QUESTION_TYPES), defs["questionType"]["enum"])
        rules = {k: v for k, v in defs["questionType"]["x-n3sensei-rules"].items() if k != "description"}
        self.assertEqual(QUESTION_TYPES, rules)
        self.assertEqual(SKILLS, defs["skill"]["enum"])
        self.assertEqual(RESPONSE_FUNCTIONS, defs["responseFunction"]["enum"])

    def test_unknown_field_is_rejected(self):
        self.pack["lessons"][0]["surprise"] = 1
        self.assertTrue(any("surprise" in e for e in schema_issues(self.pack, self.schema)))

    def test_unknown_question_type_and_skill_are_rejected(self):
        self.pack["lessons"][0]["questionType"] = "LISTENING"
        self.pack["lessons"][1]["tags"]["skills"] = ["SPEAKING"]
        errors = schema_issues(self.pack, self.schema)
        self.assertTrue(any(e.startswith("lessons/0/questionType") for e in errors))
        self.assertTrue(any(e.startswith("lessons/1/tags/skills/0") for e in errors))

    def test_missing_required_fields_are_rejected(self):
        del self.pack["lessons"][0]["review"]
        del self.pack["pack"]["contentVersion"]
        errors = schema_issues(self.pack, self.schema)
        self.assertTrue(any("'review' is a required property" in e for e in errors))
        self.assertTrue(any("'contentVersion' is a required property" in e for e in errors))

    def test_wrong_format_version_is_rejected(self):
        self.pack["formatVersion"] = 2
        self.assertTrue(any(e.startswith("formatVersion") for e in schema_issues(self.pack, self.schema)))

    def test_bad_audio_path_and_checksum_are_rejected(self):
        self.pack["lessons"][0]["audio"][0]["path"] = "../secret.opus"
        self.pack["lessons"][0]["audio"][0]["sha256"] = "XYZ"
        errors = schema_issues(self.pack, self.schema)
        self.assertTrue(any(e.startswith("lessons/0/audio/0/path") for e in errors))
        self.assertTrue(any(e.startswith("lessons/0/audio/0/sha256") for e in errors))

    def test_question_type_rules(self):
        quick = self.pack["lessons"][1]
        quick["questions"][0]["options"].append({"id": "4", "text": "はい。", "audio": {"audioId": "main", "startMs": 1, "endMs": 2}})
        del quick["questions"][0]["options"][0]["audio"]
        quick["questions"][0]["correctOptionId"] = "9"
        self.pack["lessons"][0]["optionPresentation"] = "SPOKEN"
        errors = rule_issues(self.pack)
        self.assertIn("lessons/1/questions/0/options: 3 expected, got 4", errors)
        self.assertIn("lessons/1/questions/0/correctOptionId: not an option", errors)
        self.assertIn("lessons/1/questions/0/options/0/audio: spoken option needs audio", errors)
        self.assertIn("lessons/0/optionPresentation: TASK_BASED needs PRINTED", errors)

    def test_chunk_drill_rules(self):
        drill = self.pack["lessons"][0]["chunkDrills"][0]
        self.assertEqual([], schema_issues(self.pack, self.schema))
        drill["relations"][0]["kind"] = "WHATEVER"
        self.assertTrue(any(e.startswith("lessons/0/chunkDrills/0/relations/0/kind") for e in schema_issues(self.pack, self.schema)))
        drill["relations"][0]["kind"] = "REASON"
        drill["groups"] = [[0, 5]]
        drill["transfer"]["utteranceIndex"] = 3
        drill["check"]["correctOptionId"] = "9"
        errors = rule_issues(self.pack)
        self.assertIn("lessons/0/chunkDrills/0/groups/0: not a run of chunks", errors)
        self.assertIn("lessons/0/chunkDrills/0/transfer: must be a different sentence", errors)
        self.assertIn("lessons/0/chunkDrills/0/check/correctOptionId: not an option", errors)
        drill["utteranceIndex"] = 0
        self.assertIn("lessons/0/chunkDrills/0/utteranceIndex: needs at least 2 chunks", rule_issues(self.pack))

    def test_dictation_rules(self):
        items = self.pack["lessons"][0]["dictations"]
        self.assertEqual([], schema_issues(self.pack, self.schema))
        self.assertEqual([], rule_issues(self.pack))
        items[0]["words"][1]["reading"] = "kakunin"
        self.assertTrue(any(e.startswith("lessons/0/dictations/0/words/1/reading") for e in schema_issues(self.pack, self.schema)))
        items[0]["words"][1]["reading"] = "かくにん"
        items[0]["words"][1]["homophones"] = ["かくにん"]
        items[0]["words"].append({"text": "公園"})
        items[0]["similarId"] = "t1"
        errors = rule_issues(self.pack)
        self.assertIn("lessons/0/dictations/0/words/1: a writing is repeated or also listed as a homophone", errors)
        self.assertIn("lessons/0/dictations/0/words/2/text: not found (in order) in the line", errors)
        self.assertIn("lessons/0/dictations/0/similarId: must be a different line", errors)
        items[0]["similarId"] = "zz"
        self.assertIn("lessons/0/dictations/0/similarId: no such dictation item", rule_issues(self.pack))

    def test_response_functions(self):
        lesson = self.pack["lessons"][0]
        lesson["tags"]["functions"] = ["REQUEST", "WORK"]
        self.assertEqual([], schema_issues(self.pack, self.schema))
        expected = [] if lesson["questionType"] == "QUICK_RESPONSE" else ["lessons/0/tags/functions: only QUICK_RESPONSE lessons have response functions"]
        self.assertEqual(expected, [e for e in rule_issues(self.pack) if "functions" in e])
        lesson["tags"]["functions"] = ["SMALL_TALK"]
        self.assertTrue(any(e.startswith("lessons/0/tags/functions/0") for e in schema_issues(self.pack, self.schema)))


if __name__ == "__main__":
    unittest.main()
