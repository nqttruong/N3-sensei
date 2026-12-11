"""Curated sections, validation rules and the difficulty scale."""
import copy
import json
import unittest

from helpers import REPO

from listening_kb import curated, difficulty
from listening_kb.ids import PREFIX
from listening_kb.records import Record
from listening_kb.sources import CURATED_SOURCE_ID, Registry
from listening_kb.validate import question_type_rules, validate


def curated_records():
    reg = Registry()
    return curated.load_all(reg), set(reg.sources)


class CuratedTest(unittest.TestCase):
    def setUp(self):
        self.records, self.sources = curated_records()

    def test_curated_sections_validate_without_errors(self):
        f = validate(self.records, self.sources)
        self.assertEqual([], f.errors)

    def test_every_requested_section_is_present(self):
        kinds = {r.kind for r in self.records}
        for k in ("particle", "connector", "contraction", "register", "topic", "confusable", "question_template", "distractor", "difficulty_rule"):
            self.assertIn(k, kinds)
        topics = {t for r in self.records if r.kind == "topic" for t in r.tags}
        for t in ("topic:daily-life", "topic:school", "topic:work", "topic:transport", "topic:shopping"):
            self.assertIn(t, topics)
        registers = [r for r in self.records if r.kind == "register"]
        self.assertTrue(any(r.metadata["type"] == "verb-forms" for r in registers))
        self.assertTrue(any(f["register"] == "casual" for r in registers if r.metadata["type"] == "function" for f in r.metadata["forms"]))

    def test_templates_cover_the_five_types_with_the_schema_rules(self):
        rules = question_type_rules()
        self.assertEqual({"TASK_BASED", "POINT_COMPREHENSION", "SUMMARY_COMPREHENSION", "EXPRESSION", "QUICK_RESPONSE"}, set(rules))
        templates = [r for r in self.records if r.kind == "question_template"]
        self.assertEqual(set(rules), {t.metadata["questionType"] for t in templates})
        for t in templates:
            rule = rules[t.metadata["questionType"]]
            self.assertEqual(rule["optionCount"], t.metadata["optionCount"], t.id)
            self.assertEqual(rule["optionPresentation"], t.metadata["optionPresentation"], t.id)

    def test_curated_data_is_labelled_as_estimate_from_our_own_source(self):
        for r in self.records:
            self.assertEqual([CURATED_SOURCE_ID], [s["sourceId"] for s in r.sources], r.id)
            self.assertFalse(r.to_dict()["level"]["official"])
            self.assertIn(r.level_basis, ("curator-estimate", "unknown"))
            self.assertTrue(r.id.startswith(PREFIX[r.kind] + "-"), r.id)

    def test_confusables_have_kana_members(self):
        for r in (x for x in self.records if x.kind == "confusable"):
            self.assertGreaterEqual(len(r.metadata["members"]), 2, r.id)


class ValidateTest(unittest.TestCase):
    def setUp(self):
        self.records, self.sources = curated_records()

    def errors_after(self, change):
        recs = copy.deepcopy(self.records)
        change(recs)
        return validate(recs, self.sources).errors

    def find(self, recs, rid):
        return next(r for r in recs if r.id == rid)

    def test_wrong_option_count_or_presentation_is_an_error(self):
        errs = self.errors_after(lambda rs: self.find(rs, "qtp-response-reply").metadata.update(optionCount=4))
        self.assertTrue(any("qtp-response-reply" in e and "options" in e for e in errs))
        errs = self.errors_after(lambda rs: self.find(rs, "qtp-summary-about").metadata.update(optionPresentation="PRINTED"))
        self.assertTrue(any("qtp-summary-about" in e for e in errs))

    def test_missing_distractor_and_missing_type_coverage(self):
        errs = self.errors_after(lambda rs: self.find(rs, "qtp-task-next").metadata["commonDistractors"].append("dst-nope"))
        self.assertTrue(any("dst-nope" in e for e in errs))
        errs = self.errors_after(lambda rs: rs.remove(self.find(rs, "qtp-response-reply")))
        self.assertTrue(any("QUICK_RESPONSE" in e for e in errs))

    def test_field_rules(self):
        def bad(rs):
            p = self.find(rs, "prt-wa")
            p.reading = "wa"
            p.level = "N6"
            p.tags.append("Bad Tag")
            p.sources.append({"sourceId": "unknown-src"})
        errs = self.errors_after(bad)
        for needle in ("not kana", "N6", "Bad Tag", "unknown-src"):
            self.assertTrue(any(needle in e for e in errs), needle)

    def test_level_needs_a_basis(self):
        errs = self.errors_after(lambda rs: setattr(self.find(rs, "con-demo"), "level_basis", "unknown"))
        self.assertTrue(any("con-demo" in e and "basis" in e for e in errs))

    def test_id_prefix_must_match_kind(self):
        errs = self.errors_after(lambda rs: setattr(self.find(rs, "con-demo"), "id", "prt-demo2"))
        self.assertTrue(any("prt-demo2" in e and "con-" in e for e in errs))

    def test_kind_specific_rules(self):
        errs = self.errors_after(lambda rs: self.find(rs, "cfs-hashi").metadata.update(contrastType="vibes"))
        self.assertTrue(any("cfs-hashi" in e for e in errs))
        errs = self.errors_after(lambda rs: self.find(rs, "ctr-teru").metadata.pop("full"))
        self.assertTrue(any("ctr-teru" in e for e in errs))
        errs = self.errors_after(lambda rs: self.find(rs, "reg-iku").metadata.pop("humble"))
        self.assertTrue(any("reg-iku" in e for e in errs))
        errs = self.errors_after(lambda rs: self.find(rs, "dst-word-echo").metadata.update(appliesTo=["LISTENING"]))
        self.assertTrue(any("dst-word-echo" in e for e in errs))

    def test_source_reading_problems_are_warnings_ours_are_errors(self):
        pack_word = Record(id="voc-abc", kind="vocabulary", text="2年", reading="2ねん", meaning_vi="2 năm", level="N2",
                           level_basis="source-label", tags=["from:app-pack"], sources=[{"sourceId": CURATED_SOURCE_ID}])
        f = validate(self.records + [pack_word], self.sources)
        self.assertEqual([], f.errors)
        self.assertTrue(any("voc-abc" in w for w in f.warnings))
        pack_word.tags = ["from:import"]
        self.assertTrue(any("voc-abc" in e for e in validate(self.records + [pack_word], self.sources).errors))


class DifficultyTest(unittest.TestCase):
    def test_rules_are_a_consistent_scale(self):
        self.assertEqual([], difficulty.check_rules(difficulty.load_rules()))

    def test_assessment(self):
        easy = difficulty.assess({"speechRate": 5.8, "durationSec": 12, "turns": 1, "contractions": 0, "inference": "none"})
        self.assertEqual(1, easy.level)
        n3 = difficulty.assess({"speechRate": 6.8, "durationSec": 45, "turns": 7, "aboveLevelVocabRatio": 0.02,
                                "contractions": 2, "mentionedDistractors": 2, "infoChanges": 1, "inference": "medium"})
        self.assertEqual(3, n3.level)
        # One very hard dimension raises the level, but not straight to its own level.
        spike = difficulty.assess({"speechRate": 6.0, "durationSec": 20, "turns": 2, "inference": "pragmatic"})
        self.assertEqual(5, spike.per_dimension["inference"])
        self.assertEqual(4, spike.level)
        hard = difficulty.assess({"speechRate": 8.0, "durationSec": 90, "turns": 14, "infoChanges": 3, "inference": "high"})
        self.assertEqual(5, hard.level)

    def test_monotonic_in_each_dimension(self):
        base = {"speechRate": 6.5, "durationSec": 30, "turns": 4, "inference": "low"}
        prev = 0
        for rate in (5.0, 6.2, 6.8, 7.2, 8.0):
            lv = difficulty.assess({**base, "speechRate": rate}).level
            self.assertGreaterEqual(lv, prev)
            prev = lv

    def test_bad_input(self):
        with self.assertRaises(ValueError):
            difficulty.assess({"inference": "telepathy"})
        with self.assertRaises(ValueError):
            difficulty.assess({})

    def test_broken_rule_sets_are_detected(self):
        rules = difficulty.load_rules()
        rules[2]["criteria"]["turns"]["max"] = 1  # level 3 below level 2
        self.assertTrue(any("turns" in p for p in difficulty.check_rules(rules)))
        rules = difficulty.load_rules()
        rules[1]["criteria"]["inference"]["values"] = ["low"]  # level 2 drops "none"
        self.assertTrue(any("inference" in p for p in difficulty.check_rules(rules)))


class SharedSchemaTest(unittest.TestCase):
    def test_rules_read_from_the_shared_pack_schema(self):
        schema = json.loads((REPO / "docs/listening/listening-pack.schema.json").read_text(encoding="utf-8"))
        self.assertEqual(schema["$defs"]["questionType"]["enum"], list(question_type_rules()))


if __name__ == "__main__":
    unittest.main()
