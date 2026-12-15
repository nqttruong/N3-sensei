"""Content pack archive (.n3lpack): production gate, test packs, reproducible zip, manifest checksums,
stable ids and revisions against the previous version, and the verifier (same rules as the app)."""
import copy
import json
import shutil
import tempfile
import unittest
import zipfile
from pathlib import Path

from helpers import REPO

from listening_audio import batch, voices
from listening_audio.providers import MockTTS
from listening_pack import archive
from listening_review.states import content_hash

HAVE_FFMPEG = shutil.which("ffmpeg") is not None
DRAFTS = REPO / "tools/listening_ai/drafts/b001"


def approved(names):
    items = []
    for n in names:
        c = json.loads((DRAFTS / n).read_text(encoding="utf-8"))
        items.append({"lessonId": c["lesson"]["id"], "content": c, "spec": None,
                      "approval": {"reviewer": "human:test", "approvedAt": "2026-12-10T00:00:00Z", "contentSha256": content_hash(c), "history": []}})
    return {"format": batch.APPROVED_FORMAT, "batch": "t", "lessons": items}


from listening_review.states import Reviewer  # noqa: E402

REVIEWERS = {"human:test": Reviewer("human:test", "test fixture", True)}


def spec(version=1, pid="test-pack"):
    return archive.PackSpec(pid, "Gói thử", version, "Giấy phép thử")


@unittest.skipUnless(HAVE_FFMPEG, "ffmpeg not installed")
class PackTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.tmp = tempfile.TemporaryDirectory()
        cls.root = Path(cls.tmp.name)
        cls.audio = cls.root / "audio"
        batch.run(approved(["b001-task-001.json", "b001-response-001.json"]), MockTTS(), voices.load(), cls.audio, cls.root / "cache")
        # A copy that looks like real-voice output (mock flag off), to exercise the production path.
        cls.real = cls.root / "real"
        shutil.copytree(cls.audio, cls.real)
        rep = json.loads((cls.real / "audio-report.json").read_text(encoding="utf-8"))
        rep["mock"] = False
        (cls.real / "audio-report.json").write_text(json.dumps(rep), encoding="utf-8")

    @classmethod
    def tearDownClass(cls):
        cls.tmp.cleanup()

    def out(self, name):
        d = self.root / name
        d.mkdir(exist_ok=True)
        return d

    def test_production_refuses_mock_audio(self):
        with self.assertRaises(archive.PackError) as e:
            archive.build(spec(), [self.audio], self.out("p1"), reviewers=REVIEWERS)
        self.assertTrue(any("MOCK" in p for p in e.exception.problems))

    def test_production_refuses_unapproved_lessons(self):
        bad = self.root / "unapproved"
        shutil.copytree(self.real, bad)
        f = next((bad / "lessons").glob("*.json"))
        les = json.loads(f.read_text(encoding="utf-8"))
        les["review"] = {"status": "IN_REVIEW"}
        f.write_text(json.dumps(les, ensure_ascii=False), encoding="utf-8")
        with self.assertRaises(archive.PackError) as e:
            archive.build(spec(), [bad], self.out("p2"), reviewers=REVIEWERS)
        self.assertTrue(any("not APPROVED" in p for p in e.exception.problems))

    def test_production_pack_is_valid_and_reproducible(self):
        a = archive.build(spec(), [self.real], self.out("p3a"), reviewers=REVIEWERS)
        b = archive.build(spec(), [self.real], self.out("p3b"), reviewers=REVIEWERS)
        self.assertEqual(a.sha256, b.sha256, "same input, same bytes")
        self.assertEqual(archive.verify(a.path), [])
        with zipfile.ZipFile(a.path) as z:
            names = z.namelist()
            self.assertEqual(names[0], "manifest.json")
            m = json.loads(z.read("manifest.json"))
            self.assertTrue(m["production"])
            self.assertEqual({f["path"] for f in m["files"]}, set(names) - {"manifest.json"})
            self.assertEqual(z.getinfo(names[-1]).compress_type, zipfile.ZIP_STORED)

    def test_test_pack_never_claims_approval(self):
        built = archive.build(spec(), [self.audio], self.out("p4"), test_only=True)
        self.assertFalse(built.manifest["production"])
        self.assertTrue(all(les["review"] == {"status": "IN_REVIEW"} for les in built.pack["lessons"]))
        self.assertIn("not a production pack (production: false)", archive.verify(built.path))
        self.assertEqual(archive.verify(built.path, production=False), [])

    def test_production_needs_a_registered_approver(self):
        # real-voice audio and review fields saying APPROVED are not enough: the approver must be registered
        # with canApprove (a hand-made or test export would otherwise pass once mock audio is gone)
        for reviewers in ({}, {"human:test": Reviewer("human:test", "comments only", False)}):
            with self.assertRaises(archive.PackError) as e:
                archive.build(spec(), [self.real], self.out(f"p6-{len(reviewers)}"), reviewers=reviewers)
            self.assertIn("not a registered reviewer allowed to approve", "\n".join(e.exception.problems))

    def test_qa_practice_items_onlyInTestPacks_onLinesWithAudio(self):
        with self.assertRaises(archive.PackError) as e:
            archive.build(spec(), [self.real], self.out("p7"), reviewers=REVIEWERS, qa_practice=True)
        self.assertIn("only a --test-only pack", "\n".join(e.exception.problems))
        built = archive.build(spec(), [self.real], self.out("p8"), test_only=True, qa_practice=True)
        self.assertEqual(archive.verify(built.path, production=False), [])
        for les in built.pack["lessons"]:
            utts = les["utterances"]
            self.assertEqual([d["utteranceIndex"] for d in les.get("dictations", [])], [i for i, u in enumerate(utts) if u.get("audio")])
            for d in les.get("chunkDrills", []):
                self.assertGreaterEqual(len(utts[d["utteranceIndex"]]["chunks"]), 2)
        self.assertTrue(any(les.get("dictations") for les in built.pack["lessons"]))

    def test_id_suffix_onlyInTestPacks_renamesLessonsAndQuestions(self):
        with self.assertRaises(archive.PackError) as e:
            archive.build(spec(), [self.real], self.out("p9"), reviewers=REVIEWERS, id_suffix="-nemo")
        self.assertIn("only a --test-only pack", "\n".join(e.exception.problems))
        plain = archive.build(spec(), [self.real], self.out("p10"), test_only=True)
        built = archive.build(spec(), [self.real], self.out("p11"), test_only=True, id_suffix="-nemo")
        self.assertEqual(archive.verify(built.path, production=False), [])
        self.assertEqual([les["id"] + "-nemo" for les in plain.pack["lessons"]], [les["id"] for les in built.pack["lessons"]])
        self.assertTrue(all(q["id"].endswith("-nemo") for les in built.pack["lessons"] for q in les["questions"]))

    def test_verifier_catches_tampering(self):
        built = archive.build(spec(), [self.real], self.out("p5"), reviewers=REVIEWERS)
        entries = {}
        with zipfile.ZipFile(built.path) as z:
            for n in z.namelist():
                entries[n] = z.read(n)
        audio = next(n for n in entries if n.startswith("audio/"))

        def variant(name, change):
            e = copy.copy(entries)
            change(e)
            p = self.root / f"{name}.n3lpack"
            with zipfile.ZipFile(p, "w") as z:
                for k, v in e.items():
                    z.writestr(k, v)
            return archive.verify(p)

        self.assertTrue(any("size or sha256" in p for p in variant("t1", lambda e: e.__setitem__(audio, e[audio][:-1] + b"\0"))))
        self.assertTrue(any("not in the manifest" in p for p in variant("t2", lambda e: e.__setitem__("audio/extra.opus", b"x"))))
        self.assertTrue(any("listed but missing" in p for p in variant("t3", lambda e: e.pop(audio))))
        self.assertEqual(archive.verify(self.root / "nope.n3lpack")[0][:10], "not a zip:")

    def test_update_checks_stable_ids_and_revisions(self):
        v1 = archive.build(spec(1), [self.real], self.out("v1"), reviewers=REVIEWERS)
        with self.assertRaises(archive.PackError) as e:
            archive.build(spec(1), [self.real], self.out("v1b"), previous=v1.path, reviewers=REVIEWERS)
        self.assertTrue(any("must be greater" in p for p in e.exception.problems))
        self.assertEqual(archive.build(spec(2), [self.real], self.out("v2"), previous=v1.path, reviewers=REVIEWERS).manifest["contentVersion"], 2)

        changed = self.root / "changed"
        shutil.copytree(self.real, changed)
        files = sorted((changed / "lessons").glob("*.json"))
        les = json.loads(files[0].read_text(encoding="utf-8"))
        les["title"] += " (sửa)"
        files[0].write_text(json.dumps(les, ensure_ascii=False), encoding="utf-8")
        files[1].unlink()
        with self.assertRaises(archive.PackError) as e:
            archive.build(spec(2), [changed], self.out("v2b"), previous=v1.path, reviewers=REVIEWERS)
        text = " | ".join(e.exception.problems)
        self.assertIn("changed but its revision is still", text)
        self.assertIn("is missing", text)
        les["revision"] += 1
        files[0].write_text(json.dumps(les, ensure_ascii=False), encoding="utf-8")
        built = archive.build(spec(2), [changed], self.out("v2c"), previous=v1.path, allow_removal=True, reviewers=REVIEWERS)
        self.assertEqual(len(built.warnings), 1)

    def test_archive_schema_and_extractor_names_agree(self):
        schema = json.loads(archive.ARCHIVE_SCHEMA.read_text(encoding="utf-8"))
        self.assertEqual(schema["properties"]["format"]["const"], archive.ARCHIVE_FORMAT)
        self.assertEqual(schema["properties"]["archiveVersion"]["const"], archive.ARCHIVE_VERSION)


if __name__ == "__main__":
    unittest.main()
