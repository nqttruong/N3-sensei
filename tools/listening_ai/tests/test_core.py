"""Normalization, ids, extraction, deduplication."""
import json
import tempfile
import unittest
from pathlib import Path

from helpers import sha256, tiny_pack, write_pack

from listening_kb import normalize as N
from listening_kb.dedupe import dedupe
from listening_kb.extract import extract_pack
from listening_kb.ids import record_id
from listening_kb.records import Record, easier_level
from listening_kb.sources import Registry, classify, load_rules


class NormalizeTest(unittest.TestCase):
    def test_clean_unifies_tildes_widths_and_spaces(self):
        self.assertEqual("〜ことにしている", N.clean("～ことにしている"))
        self.assertEqual("〜ても", N.clean(" ~ても  "))
        self.assertEqual("ABC 123", N.clean("ＡＢＣ　１２３"))
        self.assertEqual("カタカナ", N.clean("ｶﾀｶﾅ"))
        self.assertIsNone(N.clean("   "))
        self.assertIsNone(N.clean(None))

    def test_keys_fold_kana_and_drop_punctuation(self):
        self.assertEqual(N.key("コピー"), N.key("こぴー"))
        self.assertEqual(N.key("〜ことにしている"), N.key("ことにしている"))
        self.assertEqual(N.key("行きます。"), N.key("行きます"))
        self.assertNotEqual(N.key("来て"), N.key("切手"))

    def test_furigana_helpers(self):
        self.assertEqual("漢字です", N.strip_furigana("{漢字|かんじ}です"))
        self.assertEqual("かんじです", N.reading_from_furigana("{漢字|かんじ}です"))

    def test_is_kana(self):
        self.assertTrue(N.is_kana("ふたたび"))
        self.assertTrue(N.is_kana("コーヒー"))
        self.assertFalse(N.is_kana("2ねん"))
        self.assertFalse(N.is_kana("漢字"))

    def test_ids_are_stable_and_content_derived(self):
        self.assertEqual(record_id("vocabulary", "経験", "けいけん"), record_id("vocabulary", " 経験 ", "ケイケン"))
        self.assertNotEqual(record_id("vocabulary", "橋", "はし"), record_id("vocabulary", "箸", "はし"))
        self.assertEqual(record_id("grammar", "～ことにしている"), record_id("grammar", "〜ことにしている"))
        self.assertEqual("kan-610f", record_id("kanji", "意"))
        self.assertTrue(record_id("example", "{日本|にほん}です。").startswith("exm-"))


class SourcesTest(unittest.TestCase):
    def test_rights_rules(self):
        rules = load_rules()
        self.assertEqual(("owner-verified", True), classify("n3pdf-kanji", rules)[:2])
        self.assertEqual(("project-authored", True), classify("vnjp-np-042", rules)[:2])
        self.assertEqual(("unverified-third-party", False), classify("mimikara-n3-sheet", rules)[:2])
        self.assertEqual(("unverified-third-party", False), classify("n2apkg-deck", rules)[:2])
        # Unknown sources are never usable for generation.
        self.assertEqual(("unverified-third-party", False), classify("somebody-else", rules)[:2])

    def test_registry_marks_unknown_sources(self):
        reg = Registry()
        reg.add("brand-new", "x", "y", True, "test")
        self.assertIn("brand-new", reg.unclassified)
        self.assertFalse(reg.usable("brand-new"))


class ExtractTest(unittest.TestCase):
    def test_pack_records_and_links_without_touching_the_file(self):
        with tempfile.TemporaryDirectory() as tmp:
            path = write_pack(Path(tmp), tiny_pack())
            before = sha256(path)
            reg = Registry()
            recs = extract_pack(path, reg)
            self.assertEqual(before, sha256(path))
        by_kind = {}
        for r in recs:
            by_kind.setdefault(r.kind, []).append(r)
        self.assertEqual({"vocabulary", "grammar", "kanji", "example"}, set(by_kind))
        words = {r.text: r for r in by_kind["vocabulary"]}
        # Two lesson words + two kanji example words (one reading from origin, one from furigana).
        self.assertEqual({"経験", "コピー", "注意", "死亡"}, set(words))
        self.assertEqual("しぼう", words["死亡"].reading)
        self.assertIn("from:kanji-example", words["注意"].tags)
        self.assertEqual("N3", words["経験"].level)
        self.assertEqual("source-label", words["経験"].level_basis)
        # The sentence example is shared by the word and the grammar point.
        ex = by_kind["example"]
        self.assertEqual(1, len({r.id for r in ex}))
        self.assertEqual("にほんではたらいたけいけんがあります。", ex[0].reading)
        self.assertEqual({words["経験"].id, by_kind["grammar"][0].id}, set(ex[0].metadata["linkedRecords"]))
        self.assertEqual("〜ことにしている", by_kind["grammar"][0].text)
        self.assertIn("n3sensei-illustration-source", reg.sources)

    def test_other_formats_are_ignored(self):
        with tempfile.TemporaryDirectory() as tmp:
            p = Path(tmp) / "x.json"
            p.write_text(json.dumps({"format": "something-else"}), encoding="utf-8")
            self.assertEqual([], extract_pack(p, Registry()))


class DedupeTest(unittest.TestCase):
    def rec(self, source, level, meaning="kinh nghiệm", tags=("a",), examples=()):
        return Record(id="voc-x", kind="vocabulary", text="経験", reading="けいけん", meaning_vi=meaning,
                      level=level, level_basis="source-label", tags=list(tags),
                      sources=[{"sourceId": source, "itemId": source + "-1"}], metadata={"examples": list(examples)})

    def test_merge_keeps_easiest_level_all_sources_and_evidence(self):
        merged, removed = dedupe([self.rec("n2apkg-deck", "N2", "trải nghiệm", ("b",), ["exm-2"]), self.rec("n3pdf-kanji", "N3", examples=["exm-1"])],
                                 usable=lambda s: s.startswith("n3pdf"))
        self.assertEqual(1, removed)
        r = merged[0]
        self.assertEqual("N3", r.level)
        self.assertEqual({"n2apkg-deck", "n3pdf-kanji"}, {s["sourceId"] for s in r.sources})
        self.assertEqual({"a", "b"}, set(r.tags))
        # The usable source comes first, so its meaning wins; the other is kept.
        self.assertEqual("kinh nghiệm", r.meaning_vi)
        self.assertEqual(["trải nghiệm"], r.metadata["altMeaningsVi"])
        self.assertEqual({"exm-1", "exm-2"}, set(r.metadata["examples"]))
        self.assertEqual({("N3", "n3pdf-kanji"), ("N2", "n2apkg-deck")}, {(e["estimate"], e["sourceId"]) for e in r.metadata["levelEvidence"]})

    def test_output_is_order_independent(self):
        a, b = self.rec("s1", "N2"), self.rec("s2", "N3")
        one, _ = dedupe([a, b])
        two, _ = dedupe([self.rec("s2", "N3"), self.rec("s1", "N2")])
        self.assertEqual([r.to_dict() for r in one], [r.to_dict() for r in two])

    def test_same_id_two_kinds_is_refused(self):
        other = Record(id="voc-x", kind="grammar", text="x", sources=[{"sourceId": "s"}])
        with self.assertRaises(ValueError):
            dedupe([self.rec("s1", "N3"), other])

    def test_easier_level(self):
        self.assertEqual("N4", easier_level("N4", "N2"))
        self.assertEqual("N3", easier_level(None, "N3"))
        self.assertIsNone(easier_level(None, None))


if __name__ == "__main__":
    unittest.main()
