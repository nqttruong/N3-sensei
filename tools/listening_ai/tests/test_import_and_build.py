"""Supplementary-source imports and the end-to-end build on the repository's own data."""
import json
import tempfile
import unittest
from pathlib import Path

from helpers import REPO, sha256, tiny_pack, write_pack

from listening_kb import build as B
from listening_kb.importers import ImportError_, load_manifest
from listening_kb.sources import Registry


def manifest(tmp: Path, source: dict | None = None, **body) -> Path:
    data = {"format": "n3sensei-listening-kb-import", "formatVersion": 1,
            "source": source or {"id": "test-n4-list", "name": "Test N4 list", "license": "CC0 (test)", "licenseVerified": True}}
    data.update(body)
    p = tmp / "manifest.json"
    p.write_text(json.dumps(data, ensure_ascii=False), encoding="utf-8")
    return p


class ImportTest(unittest.TestCase):
    def test_csv_import(self):
        with tempfile.TemporaryDirectory() as t:
            tmp = Path(t)
            (tmp / "list.csv").write_text(
                "kind,text,reading,meaning_vi,level,tags,note\n"
                "vocabulary,切符,きっぷ,vé,N4,topic:transport,\n"
                "vocabulary,宿題,しゅくだい,bài tập về nhà,N5,topic:school;src:test,ghi chú\n"
                "difficulty_rule,x,,,,,\n"
                "vocabulary,改札,かいさつ,cửa soát vé,N9,,\n", encoding="utf-8")
            reg = Registry()
            recs, warns = load_manifest(manifest(tmp, csv="list.csv"), reg)
        self.assertEqual(["切符", "宿題", "改札"], [r.text for r in recs])
        self.assertEqual(("N4", "import-declared"), (recs[0].level, recs[0].level_basis))
        self.assertEqual({"topic:school", "src:test", "from:import"}, set(recs[1].tags))
        self.assertEqual({"note": "ghi chú"}, recs[1].metadata)
        self.assertIsNone(recs[2].level)
        self.assertTrue(any("difficulty_rule" in w for w in warns))
        self.assertTrue(any("N9" in w for w in warns))
        # Not in source_rights.json: imported, but not usable for generation until a person decides.
        self.assertTrue(any("source_rights.json" in w for w in warns))
        self.assertFalse(reg.usable("test-n4-list"))

    def test_refused_manifests(self):
        cases = [
            {"id": "test-x", "name": "x", "license": "", "licenseVerified": True},           # no licence
            {"id": "n3sensei-fake", "name": "x", "license": "y", "licenseVerified": True},    # reserved prefix
            {"id": "Bad Id", "name": "x", "license": "y", "licenseVerified": True},           # bad id
            {"id": "test-x", "name": "x", "license": "y", "licenseVerified": "yes"},          # not a bool
        ]
        for src in cases:
            with tempfile.TemporaryDirectory() as t, self.subTest(src=src):
                with self.assertRaises(ImportError_):
                    load_manifest(manifest(Path(t), src, records=[]), Registry())
        with tempfile.TemporaryDirectory() as t:
            p = Path(t) / "m.json"
            p.write_text(json.dumps({"format": "other", "formatVersion": 1}), encoding="utf-8")
            with self.assertRaises(ImportError_):
                load_manifest(p, Registry())


class ExampleManifestTest(unittest.TestCase):
    def test_the_documented_example_parses(self):
        recs, warns = load_manifest(REPO / "tools/listening_ai/examples/import-manifest.example.json", Registry())
        self.assertEqual(["vocabulary", "grammar"], [r.kind for r in recs])
        self.assertTrue(any("source_rights.json" in w for w in warns))


class BuildTest(unittest.TestCase):
    """Runs on the real app packs and curated files, without KANJIDIC2 (not committed)."""

    @classmethod
    def setUpClass(cls):
        cls.inputs = sorted((REPO / "app/src/main/assets/content").glob("*.json"))
        cls.before = {p: sha256(p) for p in cls.inputs}
        cls.result = B.build(kanjidic=None)

    def test_builds_without_errors_and_never_touches_the_inputs(self):
        self.assertEqual([], self.result.findings.errors)
        self.assertEqual(self.before, {p: sha256(p) for p in self.inputs})

    def test_levels_are_never_official(self):
        self.assertTrue(all(not r.to_dict()["level"]["official"] for r in self.result.records))

    def test_report_lists_what_is_missing(self):
        report = self.result.report
        self.assertEqual(0, report["byKindAndLevel"].get("vocabulary:N5", 0))
        self.assertTrue(any("vocabulary N5" in m for m in report["missingData"]))
        self.assertTrue(any("vocabulary N4" in m for m in report["missingData"]))
        self.assertGreater(report["byKindAndLevel"]["vocabulary:N3"], 0)
        self.assertGreater(report["mergedDuplicates"], 0)
        self.assertIn("mimikara-n3-sheet", {s["id"] for s in report["sources"] if not s["usableForGeneration"]})

    def test_usable_flag_follows_the_sources(self):
        for r in self.result.records:
            usable = any(self.result.registry.usable(s["sourceId"]) for s in r.sources)
            self.assertEqual(usable, r.metadata["usableForGeneration"], r.id)
        mimikara_only = [r for r in self.result.records if {s["sourceId"] for s in r.sources} == {"mimikara-n3-sheet"}]
        self.assertTrue(mimikara_only)
        self.assertTrue(all(not r.metadata["usableForGeneration"] for r in mimikara_only))

    def test_topics_link_to_vocabulary(self):
        work = next(r for r in self.result.records if r.id == "topic-work")
        self.assertTrue(work.metadata["keyVocabularyIds"])
        ids = {r.id for r in self.result.records}
        self.assertTrue(set(work.metadata["keyVocabularyIds"]) <= ids)

    def test_written_output_is_deterministic_and_loadable(self):
        with tempfile.TemporaryDirectory() as t:
            a, b = Path(t) / "a", Path(t) / "b"
            B.write(self.result, a)
            B.write(B.build(kanjidic=None), b)
            for name in ("knowledge_base.json", "report.json", "report.md"):
                self.assertEqual(sha256(a / name), sha256(b / name), name)
            kb = B.load_kb(a / "knowledge_base.json")
            self.assertEqual(len(self.result.records), len(kb["records"]))
            self.assertIn("app/src/main/assets/content/n3-kanji.json", kb["inputs"])

    def test_import_merges_with_existing_entries(self):
        with tempfile.TemporaryDirectory() as t:
            tmp = Path(t)
            packs = tmp / "packs"
            write_pack(packs, tiny_pack())
            m = manifest(tmp, records=[
                {"kind": "vocabulary", "text": "経験", "reading": "けいけん", "meaningVi": "kinh nghiệm", "level": "N4"},
                {"kind": "vocabulary", "text": "切符", "reading": "きっぷ", "meaningVi": "vé", "level": "N4"},
            ])
            result = B.build(packs_dir=packs, kanjidic=None, imports=[m])
        self.assertEqual([], result.findings.errors)
        words = {r.text: r for r in result.records if r.kind == "vocabulary"}
        self.assertEqual({"tiny-pack", None}, {s.get("pack") for s in words["経験"].sources})
        # The easier estimate wins and both estimates are kept.
        self.assertEqual("N4", words["経験"].level)
        self.assertEqual({"N3", "N4"}, {e["estimate"] for e in words["経験"].metadata["levelEvidence"]})
        self.assertIn("切符", words)


if __name__ == "__main__":
    unittest.main()
