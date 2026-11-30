"""Tests of the N2 normalization pipeline on small made-up Anki exports (no real deck needed).

Run: python3 -I tools/content/n2_anki/test_pipeline.py
"""
import hashlib
import json
import sqlite3
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

HERE = Path(__file__).parent
sys.path.insert(0, str(HERE))
sys.path.insert(0, str(HERE.parent / "n2_kanji"))
import normalize as N  # noqa: E402
from apkg import Apkg  # noqa: E402

BUILD = HERE / "build_dataset.py"
PNG = (b"\x89PNG\r\n\x1a\n" + b"\x00\x00\x00\x0dIHDR" + (64).to_bytes(4, "big") + (32).to_bytes(4, "big") +
       b"\x08\x02\x00\x00\x00" + b"\x00" * 4 + b"\x00\x00\x00\x00IEND\xaeB`\x82")


def zstd(data: bytes) -> bytes:
    try:
        import zstandard
        return zstandard.ZstdCompressor().compress(data)
    except ImportError:
        return subprocess.run(["zstd", "-q", "-c"], input=data, capture_output=True, check=True).stdout


def varint(n: int) -> bytes:
    out = b""
    while True:
        b, n = n & 0x7F, n >> 7
        out += bytes([b | (0x80 if n else 0)])
        if not n:
            return out


def media_index(names: list[str]) -> bytes:
    out = b""
    for name in names:
        entry = b"\x0a" + varint(len(name.encode())) + name.encode()
        out += b"\x0a" + varint(len(entry)) + entry
    return out


VOCAB_MODEL, GRAMMAR_MODEL = 1732500201001, 1773904764967
DECKS = {1: "Default", 10: "N2\x1fTừ Vựng N2\x1fBài 01 - Động từ (1章)", 11: "N2\x1fTừ Vựng N2\x1fBài 07 - Katakana (7章)",
         20: "N2\x1fNgữ Pháp N2\x1fChương 01", 21: "N2\x1fNgữ Pháp N2\x1fChương 11"}


def vocab(word, ex="", reading="", meaning="", tr="", section="Bài 1 (1章) • 1.1 - 動詞 • #1"):
    return [word, ex, reading, meaning, tr, section]


# (note id, deck, model, fields, card type, due, card data)
NOTES = [
    (1001, 10, VOCAB_MODEL, vocab("引く", "・このドアは、 引いてください。<br>・カーテンを引くと、外は雨だった。", "ひく", "Kéo",
                                  "Hãy kéo cái cửa này đi.<br>Kéo rèm ra thì thấy ngoài trời đã đổ mưa."), 0, 1, ""),
    (1002, 10, VOCAB_MODEL, vocab("注ぐ", "・コップに牛乳を つぐ。<br>・お茶を注ぐ。", "つぐ", "Đổ (nước)", "Đổ sữa vào cốc."), 2, 300, '{"pos":2}'),
    (1003, 10, VOCAB_MODEL, vocab("犯す", "", "おかす 【PHẠM】", "Phạm (tội)", ""), 0, 3, ""),
    (1004, 10, VOCAB_MODEL, vocab("引く", "", "ひく", "Kéo", ""), 0, 4, ""),                       # same word+reading+meaning
    (1005, 10, VOCAB_MODEL, vocab("払い戻す", "・お金を払い戻す。", "はらいもど す", "Hoàn tiền", "Hoàn lại tiền.\x01"), 0, 5, ""),
    (1101, 11, 1732500205001, vocab("アンテナ", "・アンテナを立てる。", "あんてな • EN: antenna", "Ăng-ten", "Dựng ăng-ten.")
     + ['<img src="pic.png">'], 0, 1, ""),
    (1102, 11, 1732500205001, vocab("ダイヤ", "", "だいや • EN: diagram", "Lịch tàu", "") + ['<img src="missing.png">'], 0, 2, ""),
    # grammar: pattern on the back, the front is a sentence with a blank (never filled in)
    (2001, 20, GRAMMAR_MODEL, ["課長の髪（かみ）、カツラだ(....)。",
                               "<b>〜とか</b><br><b>Dịch:</b> Nghe đồn tóc của sếp là tóc giả.<br><b>Ý nghĩa:</b> Nghe đồn là...<br>"
                               "<b>Cách chia:</b> <code>V / A / N (thể thường)</code> + とか<br><b>Mẹo nhớ:</b> buôn dưa lê."], 0, 1, ""),
    # grammar: pattern first on the front, complete sentence, inline reading
    (2101, 21, GRAMMAR_MODEL, ["〜にしても 忙しい にしても、髪（かみ）くらい 切れるだろう。",
                               "Ý nghĩa: Cứ cho là... thì...<br>Bối cảnh: Nhượng bộ.<br>Cách chia: 普通形 + にしても<br>"
                               "Dịch: Cứ cho là bận thì cũng cắt tóc được chứ!<br>Mẹo nhớ: shite mo."], 0, 1, ""),
    # grammar: emoji layout with an extra example
    (2102, 21, GRAMMAR_MODEL, ["セールで服を買った（ ）、着ていく場所がない。 💡 Đã A, nhưng B.",
                               "～ものの<br>🎯 Mặc dù A, nhưng B.<br>🇻🇳 Mua đồ sale rồi, vậy mà chẳng có dịp mặc.<br>"
                               "🔗 Cách nối: V普通形 + ものの<br>🧠 Mẹo: Có MÓN NỚ.<br>🔄 Ví dụ khác: 日本に来たものの、友達がいない。<br>→ Sang Nhật rồi mà chưa có bạn."], 0, 2, ""),
    # grammar: no structure anywhere -> left out, nothing invented
    (2103, 21, GRAMMAR_MODEL, ["月給が少ない(....)、ラーメンだ。", "〜だけに<br>Dịch: Chính vì lương ít nên ăn mì.<br>Ý nghĩa: Chính vì... nên càng..."], 0, 3, ""),
    # grammar: numbered meanings, two numbered sentences
    (2104, 21, GRAMMAR_MODEL, ["〜につき 1. スマホ1台（だい）につき、1人。 2. 不在（ふざい）につき、閉店。",
                               "Ý nghĩa 1: Cứ mỗi...<br>Ý nghĩa 2: Vì, do...<br>Cách chia 1: Số lượng + につき<br>Cách chia 2: N + につき<br>"
                               "Dịch :<br>1. Mỗi điện thoại một người.<br>2. Chủ vắng nên đóng cửa."], 0, 4, ""),
]


def make_export(folder: Path, notes=NOTES, media=None) -> Path:
    folder.mkdir(parents=True, exist_ok=True)
    media = media if media is not None else {"pic.png": PNG}
    db_path = folder / "c.sqlite"
    db = sqlite3.connect(db_path)
    db.executescript("""
        create table col (id integer primary key, crt integer, mod integer, ver integer);
        create table decks (id integer primary key, name text);
        create table notetypes (id integer primary key, name text);
        create table fields (ntid integer, ord integer, name text);
        create table notes (id integer primary key, guid text, mid integer, mod integer, tags text, flds text);
        create table cards (id integer primary key, nid integer, did integer, ord integer, due integer, type integer, data text);
        create table revlog (id integer primary key, cid integer);
    """)
    db.execute("insert into col values (1, 0, 0, 18)")
    db.executemany("insert into decks values (?, ?)", DECKS.items())
    db.executemany("insert into notetypes values (?, ?)", [(VOCAB_MODEL, "TuVungN2_Model"), (1732500205001, "TuVungN2_Visual_Model"),
                                                          (GRAMMAR_MODEL, "Cơ bản"), (999, "Cloze")])
    names = ["TuVung", "CauViDu", "Hiragana", "YNghia", "DichViDu", "BaiMuc"]
    db.executemany("insert into fields values (?, ?, ?)", [(VOCAB_MODEL, i, n) for i, n in enumerate(names)] +
                   [(1732500205001, i, n) for i, n in enumerate(names + ["HinhMinhHoa"])] +
                   [(GRAMMAR_MODEL, 0, "Mặt trước"), (GRAMMAR_MODEL, 1, "Mặt sau")])
    for nid, did, mid, flds, ctype, due, data in notes:
        db.execute("insert into notes values (?, ?, ?, 0, ?, ?)", (nid, f"g{nid}", mid, " N2 ", "\x1f".join(flds)))
        db.execute("insert into cards values (?, ?, ?, 0, ?, ?, ?)", (nid * 10, nid, did, due, ctype, data))
    db.execute("insert into revlog values (1, 10020)")
    db.commit()
    db.close()
    (folder / "collection.anki21b").write_bytes(zstd(db_path.read_bytes()))
    db_path.unlink()
    (folder / "collection.anki2").write_bytes(b"placeholder")
    (folder / "meta").write_bytes(b"\x08\x03")
    (folder / "media").write_bytes(zstd(media_index(list(media))))
    for i, data in enumerate(media.values()):
        (folder / str(i)).write_bytes(zstd(data))
    return folder


def make_assets(folder: Path, extra_vocab_id: str | None = None) -> Path:
    folder.mkdir(parents=True, exist_ok=True)
    pack = {"format": "n3sensei-content-pack", "formatVersion": 1,
            "pack": {"id": "mimikara-n3-vocab", "title": "N3", "version": 1, "jlptLevel": "N3", "defaultSourceId": "s"},
            "sources": [{"id": "s", "name": "s", "license": "x", "licenseVerified": False}], "examples": [],
            "lessons": [{"id": "mimikara-n3-l01", "number": 1, "title": "t", "vocabulary": [
                {"id": extra_vocab_id or "mimikara-n3-v001", "expression": "引く", "reading": "ひく", "meaningVi": "Kéo"}],
                "kanji": [], "grammar": [{"id": "n3g-g001", "pattern": "〜とか", "structure": "x", "meaningVi": "y"}]}]}
    (folder / "mimikara-n3-vocab.json").write_text(json.dumps(pack, ensure_ascii=False), encoding="utf-8")
    return folder


def tree_hash(folder: Path) -> str:
    h = hashlib.sha256()
    for p in sorted(folder.rglob("*")):
        if p.is_file():
            h.update(p.name.encode() + p.read_bytes())
    return h.hexdigest()


class PipelineTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.root = Path(self.tmp.name)
        self.src = make_export(self.root / "N2-export")
        self.assets = make_assets(self.root / "assets")

    def tearDown(self):
        self.tmp.cleanup()

    def build(self, *extra: str, out: str = "out", src: Path | None = None, assets: Path | None = None) -> subprocess.CompletedProcess:
        return subprocess.run([sys.executable, "-I", str(BUILD), *extra, str(src or self.src), str(assets or self.assets),
                               str(self.root / out), str(self.root / f"{out}-tables")], capture_output=True, text=True)

    def load(self, name: str, out: str = "out"):
        return json.loads((self.root / out / name).read_text(encoding="utf-8"))

    def records(self, kind: str) -> dict:
        return {r["noteId"]: r for r in self.load("n2-dataset.json")[kind]}

    # ---- vocabulary
    def test_vocabulary_isNormalizedWithStableIds_level_N2_andExamplesPairedByLine(self):
        self.assertEqual(0, self.build().returncode)
        pack = self.load("n2-vocab.json")
        self.assertEqual("N2", pack["pack"]["jlptLevel"])
        self.assertEqual(["n2v-l01", "n2v-l07"], [l["id"] for l in pack["lessons"]])
        word = pack["lessons"][0]["vocabulary"][0]
        self.assertEqual(("n2v-v1001", "引く", "ひく", "{引|ひ}く", "Kéo"),
                         (word["id"], word["expression"], word["reading"], word["furigana"], word["meaningVi"]))
        examples = {e["id"]: e for e in pack["examples"]}
        self.assertEqual("このドアは、 引いてください。", examples["n2v-x-1001-1"]["japanese"])
        self.assertEqual("Kéo rèm ra thì thấy ngoài trời đã đổ mưa.", examples["n2v-x-1001-2"]["translationVi"])

    def test_studiedCards_keepTheirOriginalDeckPosition(self):
        self.build()
        ids = [v["id"] for v in self.load("n2-vocab.json")["lessons"][0]["vocabulary"]]
        self.assertEqual(["n2v-v1001", "n2v-v1002", "n2v-v1003"], ids[:3])  # 1002 was reviewed: due=300, pos=2

    def test_readingField_glossesAreSplitOut_notLost(self):
        self.build()
        r = self.records("vocabulary")
        self.assertEqual(("おかす", "PHẠM"), (r[1003]["reading"], r[1003]["hanViet"]))
        self.assertEqual(("あんてな", "antenna"), (r[1101]["reading"], r[1101]["english"]))
        self.assertEqual("はらいもどす", r[1005]["reading"])
        self.assertIn("reading-whitespace-removed", {i["code"] for i in r[1005]["issues"]})

    def test_examplesThatDoNotPairUp_areNotGuessed(self):
        self.build()
        r = self.records("vocabulary")
        self.assertEqual([], r[1002]["examples"])  # 2 sentences, 1 translation
        self.assertIn("example-translation-count-mismatch", {i["code"] for i in r[1002]["issues"]})
        self.assertIn("no-example", {i["code"] for i in r[1003]["issues"]})
        self.assertEqual("included", r[1002]["status"])

    def test_duplicateEntry_isLeftOut_andListed(self):
        self.build()
        r = self.records("vocabulary")
        self.assertEqual("excluded", r[1004]["status"])
        self.assertNotIn("n2v-v1004", {v["id"] for l in self.load("n2-vocab.json")["lessons"] for v in l["vocabulary"]})
        review = (self.root / "out" / "review.tsv").read_text(encoding="utf-8")
        self.assertIn("duplicate-entry\tn2v-v1004", review)

    def test_brokenEncoding_isAnError(self):
        self.build()
        r = self.records("vocabulary")
        self.assertIn("encoding-control-character", {i["code"] for i in r[1005]["issues"]})
        self.assertEqual("excluded", r[1005]["status"])

    # ---- grammar
    def test_grammarLayouts_patternMeaningStructure_andNoInventedAnswer(self):
        self.build()
        g = self.records("grammar")
        self.assertEqual(("back-pattern", "〜とか"), (g[2001]["layout"], g[2001]["pattern"]))
        self.assertTrue(g[2001]["cloze"])
        self.assertEqual([], g[2001]["examples"])  # the blank is never filled in
        self.assertEqual("V / A / N (thể thường) + とか", g[2001]["structure"])
        self.assertEqual(("front-pattern", "〜にしても"), (g[2101]["layout"], g[2101]["pattern"]))
        ex = g[2101]["examples"][0]
        self.assertEqual(("忙しい にしても、髪くらい 切れるだろう。", "忙しい にしても、{髪|かみ}くらい 切れるだろう。"), (ex["japanese"], ex["furigana"]))
        self.assertEqual("Nhượng bộ.\nMẹo nhớ: shite mo.", g[2101]["usage"])

    def test_emojiLayout_andNumberedLabels(self):
        self.build()
        g = self.records("grammar")
        self.assertEqual(("〜ものの", "Mặc dù A, nhưng B.", "V普通形 + ものの"), (g[2102]["pattern"], g[2102]["meaningVi"], g[2102]["structure"]))
        self.assertEqual("Đã A, nhưng B.", g[2102]["hint"])
        self.assertEqual([("日本に来たものの、友達がいない。", "Sang Nhật rồi mà chưa có bạn.")],
                         [(e["japanese"], e["translationVi"]) for e in g[2102]["examples"]])
        self.assertEqual("1. Cứ mỗi... 2. Vì, do...", g[2104]["meaningVi"])
        self.assertEqual(["スマホ1台につき、1人。", "不在につき、閉店。"], [e["japanese"] for e in g[2104]["examples"]])
        self.assertEqual(["n2g-x-2104-1", "n2g-x-2104-2"], [e["id"] for e in g[2104]["examples"]])

    def test_missingStructure_isLeftOut_notMadeUp(self):
        self.build()
        g = self.records("grammar")
        self.assertEqual("excluded", g[2103]["status"])
        self.assertIsNone(g[2103]["structure"])
        self.assertNotIn("n2g-g2103", {x["id"] for l in self.load("n2-grammar.json")["lessons"] for x in l["grammar"]})

    def test_overlapWithN3_isInformationOnly(self):
        self.build()
        self.assertIn("also-in-n3", {i["code"] for i in self.records("vocabulary")[1001]["issues"]})
        self.assertIn("also-in-n3", {i["code"] for i in self.records("grammar")[2001]["issues"]})
        self.assertEqual("included", self.records("vocabulary")[1001]["status"])

    # ---- ids, media, categories
    def test_idAlreadyUsedByABundledPack_isAnError(self):
        assets = make_assets(self.root / "assets-taken", extra_vocab_id="n2v-v1001")
        self.build(assets=assets)
        self.assertIn("id-collision", {i["code"] for i in self.records("vocabulary")[1001]["issues"]})
        self.assertEqual(1, self.load("validation-report.json")["ids"]["collisionsWithBundledPacks"])

    def test_media_integrityAndReferences(self):
        src = make_export(self.root / "bad-media", media={"pic.png": PNG[:-12], "unused.jpg": PNG})
        self.build(src=src, out="m")
        media = {m["name"]: m for m in self.load("media-manifest.json", out="m")}
        self.assertEqual((64, 32, "png", False), (media["pic.png"]["width"], media["pic.png"]["height"], media["pic.png"]["format"], media["pic.png"]["complete"]))
        problems = self.load("validation-report.json", out="m")["media"]["problems"]
        self.assertEqual({"media-truncated": 1, "media-format-mismatch": 1, "media-unused": 1, "media-missing": 1}, problems)

    def test_categories_onlyWhatTheSourceHas(self):
        self.build()
        c = self.load("validation-report.json")["categories"]
        self.assertEqual((5 + 2, 5, 0, 0, 0), (c["vocabulary"]["notes"], c["grammar"]["notes"], c["reading"]["notes"],
                                               c["listening"]["notes"], c["examQuestions"]["notes"]))
        self.assertEqual(1, c["mediaAssets"]["images"])
        self.assertEqual(1, self.load("stats.json")["before"]["reviewLogEntries"])

    # ---- reruns, source untouched, strict
    def test_rerun_isByteIdentical_andSourceIsNeverChanged(self):
        before = tree_hash(self.src)
        self.build(out="a")
        self.build(out="a")
        self.build(out="b")
        for name in ("n2-vocab.json", "n2-grammar.json", "n2-dataset.json", "manifest.json", "review.tsv", "media-manifest.json"):
            self.assertEqual((self.root / "a" / name).read_bytes(), (self.root / "b" / name).read_bytes(), name)
        self.assertEqual(before, tree_hash(self.src))
        manifest = self.load("manifest.json", out="a")
        self.assertEqual(hashlib.sha256((self.root / "a" / "n2-vocab.json").read_bytes()).hexdigest(), manifest["outputs"]["n2-vocab.json"]["sha256"])

    def test_strict_failsOnErrors(self):
        self.assertEqual(0, self.build().returncode)
        self.assertEqual(1, self.build("--strict").returncode)

    def test_readerAcceptsTheApkgFileToo(self):
        import zipfile
        apkg = self.root / "export.apkg"
        with zipfile.ZipFile(apkg, "w") as z:
            for p in self.src.iterdir():
                z.write(p, p.name)
        folder, packed = Apkg(str(self.src)), Apkg(str(apkg))
        try:
            self.assertEqual([c["note_id"] for c in folder.cards()], [c["note_id"] for c in packed.cards()])
            self.assertEqual(folder.media_bytes("pic.png"), packed.media_bytes("pic.png"))
        finally:
            folder.close()
            packed.close()


class NormalizeUnitTest(unittest.TestCase):
    def test_encodingIssues(self):
        self.assertEqual(["replacement-character"], N.encoding_issues("a�"))
        self.assertEqual(["mojibake"], N.encoding_issues("Viá»‡t"))
        self.assertEqual(["not-nfc"], N.encoding_issues("é"))
        self.assertEqual([], N.encoding_issues("Tiếng Việt 日本語"))

    def test_wordFurigana(self):
        self.assertEqual("{払|はら}い{戻|もど}す", N.word_furigana("払い戻す", "はらいもどす"))
        self.assertIsNone(N.word_furigana("アンテナ", "あんてな"))
        self.assertIsNone(N.word_furigana("不愉快（な）", "ふゆかい"))  # annotation in the spelling: no guess

    def test_idsAreStableAndApartFromN3(self):
        self.assertEqual("n2v-v42", N.vocab_id(42))
        self.assertEqual("n2g-x-42-2", N.grammar_example_id(42, 2))
        self.assertEqual("n2g-l07", N.lesson_id(N.GRAMMAR_PREFIX, 7))
        for prefix in ("mimikara-n3-", "n3g-", "n3k-", "illus-", "n2k-", "user-w-"):
            self.assertFalse(N.vocab_id(1).startswith(prefix) or N.grammar_id(1).startswith(prefix))


if __name__ == "__main__":
    unittest.main()
