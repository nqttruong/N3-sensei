"""qa.py: the independent checks pass on the real sample pack and catch each kind of damage."""
from __future__ import annotations

import copy
import hashlib
import json
import sys
import tempfile
import unittest
import zipfile
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import qa  # noqa: E402

SAMPLE = qa.ROOT / "app/src/debug/assets/listening-packs/sample-listening-mock-v1.n3lpack"


class QaTest(unittest.TestCase):

    def setUp(self):
        self.tmp = Path(tempfile.mkdtemp())
        self.manifest, self.pack, self.files = qa.load_archive(SAMPLE)

    def archive(self, pack=None, files=None, manifest=None, fix_pack_entry=True) -> Path:
        files = dict(files if files is not None else self.files)
        manifest = copy.deepcopy(manifest if manifest is not None else self.manifest)
        if pack is not None:
            files["pack.json"] = json.dumps(pack, ensure_ascii=False).encode()
            if fix_pack_entry:
                for f in manifest["files"]:
                    if f["path"] == "pack.json":
                        f["bytes"], f["sha256"] = len(files["pack.json"]), hashlib.sha256(files["pack.json"]).hexdigest()
        files["manifest.json"] = json.dumps(manifest).encode()
        out = self.tmp / "t.n3lpack"
        with zipfile.ZipFile(out, "w") as z:
            for name, data in files.items():
                z.writestr(name, data)
        return out

    def run_metrics(self, path: Path) -> dict:
        return qa.metrics(path, None, self.tmp / "scratch")

    def test_theSamplePack_passesEveryCheck(self):
        r = self.run_metrics(SAMPLE)
        self.assertTrue(all(r["passed"].values()), r["checks"])
        self.assertEqual(15, r["lessons"])
        self.assertGreater(r["segments"], 100)

    def test_aChangedAudioByte_failsIntegrityAndAudio(self):
        path = next(f["path"] for f in self.manifest["files"] if f["path"].startswith("audio/"))
        files = dict(self.files)
        files[path] = files[path][:-1] + bytes([files[path][-1] ^ 1])
        r = self.run_metrics(self.archive(files=files))
        self.assertFalse(r["passed"]["integrity"])
        self.assertFalse(r["passed"]["audio"])

    def test_unsafeAndExtraEntries_areReported(self):
        files = dict(self.files)
        files["../evil.txt"] = b"x"
        issues = qa.integrity_issues(self.manifest, files)
        self.assertTrue(any("unsafe" in i for i in issues))
        self.assertTrue(any("not in manifest" in i for i in issues))

    def test_aKeyThatIsNotAnOption_andMissingEvidence_failAnswers(self):
        pack = copy.deepcopy(self.pack)
        q = pack["lessons"][0]["questions"][0]
        q["correctOptionId"] = "9"
        q["evidenceUtterances"] = [99]
        r = self.run_metrics(self.archive(pack))
        self.assertFalse(r["passed"]["answers"])
        self.assertEqual(2, len(r["checks"]["answers"]))

    def test_segmentsOutsideTheAudio_andChunksNotInTheLine_failAlignment(self):
        pack = copy.deepcopy(self.pack)
        lesson = pack["lessons"][0]
        u = lesson["utterances"][0]
        u["audio"]["endMs"] = lesson["audio"][0]["durationMs"] + 1
        u["chunks"][0]["text"] = "ありえない"
        r = self.run_metrics(self.archive(pack))
        self.assertFalse(r["passed"]["alignment"])
        found = " | ".join(r["checks"]["alignment"])
        self.assertIn("is outside 0..", found)
        self.assertIn("is not in the line", found)
        self.assertIn("starts before the previous line ends", found)  # the longer line now overlaps the next one

    def test_aCopiedLesson_isADuplicate(self):
        pack = copy.deepcopy(self.pack)
        twin = copy.deepcopy(pack["lessons"][0])
        twin["id"] = twin["id"] + "-copy"
        pack["lessons"].append(twin)
        pairs, top = qa.duplicate_pairs(pack["lessons"])
        self.assertEqual(1.0, top)
        self.assertEqual(1, len(pairs))

    def test_aSchemaViolation_failsSchema(self):
        pack = copy.deepcopy(self.pack)
        pack["lessons"][0]["difficulty"] = "hard"
        self.assertTrue(qa.schema_issues(pack, None))

    def test_answerBias_flagsASkewedPosition_only(self):
        self.assertEqual(["3 options: key at #1 in 8/12 questions"], qa.answer_bias({"3 options: #1": 8, "3 options: #2": 2, "3 options: #3": 2}))
        self.assertEqual([], qa.answer_bias({"3 options: #1": 4, "3 options: #2": 3, "3 options: #3": 3}))
        self.assertEqual([], qa.answer_bias({"3 options: #1": 3}))  # too few to say

    def test_theSample_coversEveryTypeDifficultyCell_andEveryVoice(self):
        lessons = self.pack["lessons"]
        rows = qa.plan_sample(lessons, seed=1)
        cells = {(l["questionType"], l["difficulty"]) for l in lessons}
        self.assertEqual(cells, {(r["type"], r["difficulty"]) for r in rows})
        cfg = qa.voice_cfg.load()
        all_voices = {v for l in lessons for v in qa.voice_set(l, cfg).split("+")}
        self.assertEqual(all_voices, {v for r in rows for v in r["voices"].split("+")})
        self.assertEqual(rows, qa.plan_sample(lessons, seed=1))
        md = qa.sample_markdown(rows, "x", 1, len(lessons))
        self.assertIn("AI reviewer không thay", md)


if __name__ == "__main__":
    unittest.main()
