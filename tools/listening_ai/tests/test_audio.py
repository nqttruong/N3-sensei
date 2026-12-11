"""Audio pipeline: signal helpers, reading risks, voice assignment, cache, the VOICEVOX adapter against a
fake engine, whole-lesson assembly with the mock provider (real WAV/Opus/M4A files through ffmpeg),
timestamps, quality checks, the approval gate, the pack output and the CLI."""
import copy
import io
import json
import math
import shutil
import sys
import tempfile
import threading
import unittest
import wave
from http.server import BaseHTTPRequestHandler, HTTPServer
from pathlib import Path
from urllib.parse import parse_qs, urlparse

import numpy as np

from helpers import REPO

from listening_audio import batch, dsp, readings, voices
from listening_audio.asr import cer
from listening_audio.build import ERROR, REVIEW, LessonBuilder, char_times
from listening_audio.cache import AudioCache, cache_key
from listening_audio.providers import MockTTS, VoicevoxTTS, mora_units
from listening_audio.tts import SynthesisRequest, SynthesisResult, TTSUnavailable, Unit, Voice
from listening_review.states import content_hash

DRAFTS = REPO / "tools/listening_ai/drafts/b001"
HAVE_FFMPEG = shutil.which("ffmpeg") is not None and shutil.which("ffprobe") is not None
sys.path.insert(0, str(REPO / "tools/content/listening"))
from pack_schema import rule_issues, schema_issues  # noqa: E402


def draft(name):
    return json.loads((DRAFTS / name).read_text(encoding="utf-8"))


def approved_item(content, spec=None):
    return {"lessonId": content["lesson"]["id"], "content": content, "spec": spec,
            "approval": {"reviewer": "human:test", "approvedAt": "2026-12-10T00:00:00Z", "contentSha256": content_hash(content), "history": []}}


def wav_bytes(a, sr=dsp.SAMPLE_RATE):
    buf = io.BytesIO()
    with wave.open(buf, "wb") as w:
        w.setnchannels(1)
        w.setsampwidth(2)
        w.setframerate(sr)
        w.writeframes(np.clip(np.round(a * 32767), -32768, 32767).astype("<i2").tobytes())
    return buf.getvalue()


class CountingProvider(MockTTS):
    def __init__(self):
        super().__init__()
        self.calls = 0

    def synthesize(self, request):
        self.calls += 1
        return super().synthesize(request)


class ScriptedProvider(MockTTS):
    """Mock speech, but one chosen text comes back damaged (too loud, or with a long gap)."""

    name = "scripted"

    def __init__(self, damage: str, target: str):
        super().__init__()
        self.damage, self.target = damage, target

    def fingerprint(self):
        return {**super().fingerprint(), "damage": self.damage, "target": self.target}

    def synthesize(self, request):
        r = super().synthesize(request)
        if self.target not in request.text:
            return r
        a = dsp.from_bytes(r.audio)
        if self.damage == "loud":
            a = np.clip(a * 40, -1, 1)
        elif self.damage == "gap":
            half = len(a) // 2
            a = np.concatenate([a[:half], np.zeros(dsp.SAMPLE_RATE * 2, dtype=np.float32), a[half:]])
        return SynthesisResult(wav_bytes(a), ".wav", None, None, {})


class DspTest(unittest.TestCase):
    def test_levels_trim_and_limiter(self):
        tone = (0.5 * np.sin(np.linspace(0, 2000 * np.pi, dsp.SAMPLE_RATE))).astype(np.float32)
        padded = np.concatenate([dsp.silence(500), tone, dsp.silence(700)])
        trimmed, cut = dsp.trim(padded)
        self.assertAlmostEqual(dsp.samples_to_ms(cut), 470, delta=25)
        self.assertLess(len(trimmed), len(tone) + dsp.ms_to_samples(100))
        self.assertAlmostEqual(dsp.db(dsp.rms(dsp.normalize_rms(tone, -20))), -20, places=1)
        loud = dsp.limit_peak(tone * 3, -1.0)
        self.assertLessEqual(dsp.peak(loud), 10 ** (-1 / 20) + 1e-6)
        self.assertEqual(dsp.clipped_ratio(loud), 0.0)
        self.assertGreaterEqual(dsp.longest_silence_ms(padded), 660)
        self.assertEqual(dsp.edge_silence_ms(padded)[0] // 100, 5)

    def test_snap_finds_the_pause(self):
        tone = (0.5 * np.sin(np.linspace(0, 400 * np.pi, dsp.ms_to_samples(200)))).astype(np.float32)
        a = np.concatenate([tone, dsp.silence(60), tone])
        at, level = dsp.snap_to_quiet(a, dsp.ms_to_samples(190))
        self.assertLess(level, -60)
        self.assertTrue(dsp.ms_to_samples(200) <= at <= dsp.ms_to_samples(260))


class ReadingsTest(unittest.TestCase):
    def test_counter_readings(self):
        cases = {(1, "日"): "ついたち", (4, "日"): "よっか", (20, "日"): "はつか", (14, "日"): "じゅうよっか",
                 (4, "月"): "しがつ", (9, "月"): "くがつ", (4, "時"): "よじ", (9, "時"): "くじ", (10, "分"): "じゅっぷん",
                 (3, "分"): "さんぷん", (2, "人"): "ふたり", (4, "人"): "よにん", (20, "歳"): "はたち", (3, "本"): "さんぼん",
                 (300, "円"): "さんびゃくえん", (8000, "円"): "はっせんえん"}
        for (n, c), want in cases.items():
            self.assertIn(want, readings.counter_readings(n, c), (n, c))
        self.assertEqual(readings.to_int("二十四"), 24)
        self.assertEqual(readings.to_int("１５"), 15)

    def test_risks_and_checks(self):
        tokens = {r.token: r.kind for r in readings.find_risks("十月三日の九時に田中さんと明日USBを持って皆さんに")}
        self.assertEqual(tokens, {"十月": "counter", "三日": "counter", "九時": "counter", "明日": "heteronym", "田中": "name", "USB": "latin"})
        ok = readings.check_line("四日に行きます", "よっかにいきます", None)
        bad = readings.check_line("四日に行きます", "よんにちにいきます", None)
        engine_bad = readings.check_line("四日に行きます", None, "ヨンニチニイキマス")
        engine_ok = readings.check_line("四日に行きます", None, "ヨッカニイキマス")
        none = readings.check_line("四日に行きます", None, None)
        self.assertEqual([c.status for c in (ok + bad + engine_bad + engine_ok + none)], ["ok", "mismatch", "mismatch", "ok", "unconfirmed"])
        self.assertEqual(readings.check_line("田中さん", "たなかさん", None)[0].status, "ok")


class LongVowelReadingTest(unittest.TestCase):
    def test_voicevoxLongVowelSpelling_isTheSameReading(self):
        # VOICEVOX reports ジョオズ for 上手 and センセエ for 先生: not a misreading
        ok = readings.check_line("上手な写真", None, "ジョオズナシャシン")
        self.assertEqual([c.status for c in ok], ["chosen"])  # read correctly; じょうず/うわて still needs the context
        self.assertEqual(readings._hira("センセエ"), readings._hira("せんせい"))
        self.assertEqual(readings._hira("コーヒー"), readings._hira("こおひい"))
        self.assertNotEqual(readings._hira("ウワテ"), readings._hira("じょうず"))
        # 十分 is じゅうぶん or じゅっぷん: the engine's choice is reported for a person to confirm
        ten = readings.check_line("十分待ってください", None, "ジュウブンマッテクダサイ")
        self.assertEqual([(c.status, c.detail) for c in ten], [("chosen", "engine chose じゅうぶん")])
        self.assertEqual([c.status for c in readings.check_line("十分待って", "じゅっぷんまって", None)], ["ok"])
        # で + いっしゅうかん must not be read as a long ē (でえっしゅう)
        week = readings.check_line("都合で、一週間早くなりました", None, "ツゴオデイッシュウカンハヤクナリマシタ")
        self.assertEqual([c.status for c in week], ["ok"])
        bad = readings.check_line("上手な写真", None, "カミテナシャシン")
        self.assertEqual([c.status for c in bad], ["mismatch"])


class MoraChunkTest(unittest.TestCase):
    """Chunk boundaries from the engine's morae when the line was sent as kanji."""

    class Cache:
        def __init__(self, table):
            self.table = table

        def morae(self, text, voice):
            return self.table.get(text)

    def builder(self, table):
        return LessonBuilder(self.Cache(table), voices.load())

    def seg(self, text, morae):
        units, t = [], 1000
        for m in morae:
            units.append(Unit(m, t, t + 100))
            t += 100
        from listening_audio.build import Segment
        return Segment("dialogue", 1000, t, utterance=0, voice="f-adult-1", text=text, sent=text, units=units)

    def test_chunks_take_their_own_morae(self):
        u = {"text": "来週の会議は、三時からです。", "chunks": [{"text": "来週の会議は"}, {"text": "三時からです"}]}
        seg = self.seg(u["text"], list("ライシュウノカイギワ") + ["、"] + list("サンジカラデス"))
        b = self.builder({"来週の会議は": list("ライシュウノカイギワ"), "、": [], "三時からです": list("サンジカラデス")})
        self.assertEqual(b._mora_spans(u, seg), [(1000, 2000), (2100, 2800)])
        self.assertEqual(b._chunk_span(u, u["chunks"][1], seg)[2], "engine-morae")

    def test_a_count_that_does_not_add_up_falls_back_to_the_estimate(self):
        u = {"text": "来週の会議は三時からです", "chunks": [{"text": "来週の会議は"}, {"text": "三時からです"}]}
        seg = self.seg(u["text"], list("ライシュウノカイギワサンジカラデス"))
        b = self.builder({"来週の会議は": list("ライシュウノカイギ"), "三時からです": list("サンジカラデス")})
        self.assertIsNone(b._mora_spans(u, seg))
        self.assertEqual(b._chunk_span(u, u["chunks"][0], seg)[2], "estimated")


class VoicesTest(unittest.TestCase):
    def setUp(self):
        self.cfg = voices.load()

    def test_stable_distinct_gendered(self):
        lesson = {"id": "x-1", "speakers": [{"id": "n"}, {"id": "a", "gender": "FEMALE"}, {"id": "b", "gender": "FEMALE"}, {"id": "c", "gender": "MALE"}]}
        first = voices.assign(lesson, self.cfg)
        self.assertEqual({k: v.id for k, v in first.items()}, {k: v.id for k, v in voices.assign(copy.deepcopy(lesson), self.cfg).items()})
        self.assertEqual(first["n"].role, "narrator")
        self.assertEqual({first["a"].gender, first["b"].gender, first["c"].gender}, {"FEMALE", "MALE"})
        self.assertNotEqual(first["a"].id, first["b"].id)
        self.assertEqual(first["c"].gender, "MALE")
        spread = {voices.assign({"id": f"l-{i}", "speakers": [{"id": "a", "gender": "FEMALE"}]}, self.cfg)["a"].id for i in range(30)}
        self.assertGreater(len(spread), 1, "assignment should vary between lessons")

    def test_requested_voice_and_narrator_default(self):
        lesson = {"id": "x-2", "speakers": [{"id": "m", "gender": "MALE", "voice": "m-adult-2"}]}
        got = voices.assign(lesson, self.cfg)
        self.assertEqual(got["m"].id, "m-adult-2")
        self.assertEqual(got["n"].role, "narrator")
        wrong_gender = voices.assign({"id": "x-3", "speakers": [{"id": "m", "gender": "MALE", "voice": "f-adult-1"}]}, self.cfg)
        self.assertEqual(wrong_gender["m"].gender, "MALE")


class CacheTest(unittest.TestCase):
    def test_key_and_hits(self):
        p = CountingProvider()
        v = Voice("f-adult-1", "FEMALE", "speaker", {"mockHz": 230})
        base = SynthesisRequest("こんにちは", v)
        keys = {cache_key(p, r) for r in (base, SynthesisRequest("こんばんは", v), SynthesisRequest("こんにちは", v, speed=1.1),
                                           SynthesisRequest("こんにちは", Voice("f-adult-2", "FEMALE", "speaker", {"mockHz": 260})),
                                           SynthesisRequest("こんにちは", v, intonation=1.2))}
        self.assertEqual(len(keys), 5)
        other = MockTTS(mora_ms=120)
        self.assertNotEqual(cache_key(p, base), cache_key(other, base), "engine configuration is part of the key")
        with tempfile.TemporaryDirectory() as t:
            c = AudioCache(p, Path(t))
            a = c.get(base)
            b = c.get(base)
            self.assertEqual(p.calls, 1)
            self.assertTrue(b.cached and not a.cached)
            np.testing.assert_allclose(a.audio, b.audio, atol=1 / 32768)
            self.assertEqual([u.text for u in b.units], list("こんにちは"))


class FakeVoicevox(BaseHTTPRequestHandler):
    queries = []

    def log_message(self, *a):
        pass

    def _send(self, body: bytes, ctype="application/json"):
        self.send_response(200)
        self.send_header("Content-Type", ctype)
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def do_GET(self):
        if self.path == "/version":
            self._send(b'"0.0.0-fake"')
        elif self.path == "/speakers":
            self._send(json.dumps([{"name": "x", "styles": [{"id": 8}, {"id": 14}]}]).encode())
        else:
            self.send_error(404)


    def do_POST(self):
        url = urlparse(self.path)
        q = parse_qs(url.query)
        if url.path == "/audio_query":
            mora = lambda t, c, v: {"text": t, "consonant_length": c, "vowel_length": v}  # noqa: E731
            self._send(json.dumps({
                "accent_phrases": [{"moras": [mora("ヨ", 0.05, 0.1), mora("ッ", None, 0.08), mora("カ", 0.06, 0.12)], "pause_mora": {"text": "、", "vowel_length": 0.2}},
                                   {"moras": [mora("デ", 0.04, 0.1), mora("ス", 0.05, 0.1)], "pause_mora": None}],
                "speedScale": 1.0, "prePhonemeLength": 0.1, "postPhonemeLength": 0.1, "text": q["text"][0]}).encode())
        elif url.path == "/synthesis":
            body = json.loads(self.rfile.read(int(self.headers["Content-Length"])))
            FakeVoicevox.queries.append((q["speaker"][0], body))
            a = 0.3 * np.sin(np.linspace(0, 300 * np.pi, 48000 // 2)).astype(np.float32)
            self._send(wav_bytes(a, 48000), "audio/wav")


class FakeNemo(FakeVoicevox):
    """VOICEVOX Nemo: same API, its own engine manifest; the first synthesis fails with 503 (busy)."""
    queries = []
    failures = [503]

    def do_GET(self):
        if self.path == "/engine_manifest":
            self._send(json.dumps({"name": "VOICEVOX Nemo", "brand_name": "VOICEVOX"}).encode())
        else:
            super().do_GET()

    def do_POST(self):
        if urlparse(self.path).path == "/synthesis" and FakeNemo.failures:
            self.rfile.read(int(self.headers["Content-Length"]))
            self.send_error(FakeNemo.failures.pop())
            return
        super().do_POST()


class VoicevoxTest(unittest.TestCase):
    def test_adapter_against_fake_engine(self):
        server = HTTPServer(("127.0.0.1", 0), FakeVoicevox)
        threading.Thread(target=server.serve_forever, daemon=True).start()
        try:
            p = VoicevoxTTS(f"http://127.0.0.1:{server.server_port}")
            self.assertEqual(p.fingerprint(), {"engine": "voicevox", "product": "VOICEVOX", "version": "0.0.0-fake"})
            self.assertEqual(p.check_speakers({8, 14, 99}), [99])
            v = Voice("f-adult-2", "FEMALE", "speaker", {"voicevoxSpeaker": 8})
            r = p.synthesize(SynthesisRequest("四日、です", v, speed=1.1, intonation=1.2))
            self.assertEqual(r.reading, "ヨッカデス")
            self.assertEqual([u.text for u in r.units], ["ヨ", "ッ", "カ", "、", "デ", "ス"])
            self.assertEqual(r.units[0].start_ms, round(100 / 1.1))
            speaker, query = FakeVoicevox.queries[-1]
            self.assertEqual(speaker, "8")
            self.assertEqual((query["speedScale"], query["intonationScale"], query["outputSamplingRate"]), (1.1, 1.2, dsp.SAMPLE_RATE))
            if HAVE_FFMPEG:
                self.assertGreater(len(dsp.from_bytes(r.audio)), 1000)
        finally:
            server.shutdown()

    def test_nemo_product_voiceFactors_semitones_andARetryWhenBusy(self):
        server = HTTPServer(("127.0.0.1", 0), FakeNemo)
        threading.Thread(target=server.serve_forever, daemon=True).start()
        try:
            p = VoicevoxTTS(f"http://127.0.0.1:{server.server_port}")
            # the product is in the cache key: VOICEVOX and Nemo audio never mix; the port is not
            self.assertEqual(p.fingerprint()["product"], "VOICEVOX Nemo")
            self.assertNotIn("url", p.fingerprint())
            v = Voice("m-adult-3", "MALE", "speaker", {"voicevoxSpeaker": 10001, "voicevoxSpeedFactor": 0.9})
            p.synthesize(SynthesisRequest("です", v, speed=1.1, pitch=12.0))  # first call answered 503, retried
            _, query = FakeVoicevox.queries[-1]
            self.assertAlmostEqual(query["speedScale"], 0.99)
            self.assertAlmostEqual(query["pitchScale"], math.log(2))  # +12 semitones = one octave
            self.assertEqual(FakeNemo.failures, [])
        finally:
            server.shutdown()

    def test_unreachable_engine(self):
        with self.assertRaises(TTSUnavailable):
            VoicevoxTTS("http://127.0.0.1:9").fingerprint()

    def test_mora_units_speed(self):
        units, reading = mora_units({"speedScale": 2.0, "prePhonemeLength": 0.2,
                                     "accent_phrases": [{"moras": [{"text": "ア", "consonant_length": None, "vowel_length": 0.2}]}]})
        self.assertEqual((reading, units[0].start_ms, units[0].end_ms), ("ア", 100, 200))

    def test_char_times_alignment(self):
        units = [Unit(c, i * 100, i * 100 + 100) for i, c in enumerate("きょうは")]
        self.assertEqual(char_times("きょうは。", units)[3], (300, 400))
        self.assertIsNone(char_times("今日は", units), "units that do not spell the text are not used")


@unittest.skipUnless(HAVE_FFMPEG, "ffmpeg/ffprobe not installed")
class BuildTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.tmp = tempfile.TemporaryDirectory()
        cls.root = Path(cls.tmp.name)
        cls.cfg = voices.load()
        cls.items = [approved_item(draft(n), {"speechStyle": "polite"}) for n in
                     ("b001-task-001.json", "b001-point-001.json", "b001-summary-001.json", "b001-expression-001.json", "b001-response-001.json")]
        cls.report = batch.run({"format": batch.APPROVED_FORMAT, "batch": "t", "lessons": cls.items}, MockTTS(), cls.cfg,
                               cls.root / "out", cls.root / "cache")

    @classmethod
    def tearDownClass(cls):
        cls.tmp.cleanup()

    def test_all_lessons_built_and_pack_valid(self):
        c = self.report["counts"]
        self.assertEqual((c["lessons"], c["ok"], c["withErrors"]), (5, 5, 0))
        self.assertEqual(self.report["packSchemaIssues"], [])
        self.assertTrue(self.report["mock"])
        pack = json.loads((self.root / "out/pack.json").read_text(encoding="utf-8"))
        self.assertEqual(schema_issues(pack) + rule_issues(pack), [])
        self.assertIn("NOT speech", pack["pack"]["license"]["text"])
        self.assertTrue((self.root / "out/audio-report.md").exists())

    def test_files_android_ready(self):
        for les in self.report["lessons"]:
            path = self.root / "out" / les["file"]
            info = json.loads((self.root / "out/manifest" / f"{les['lessonId']}.json").read_text(encoding="utf-8"))["files"]
            self.assertTrue(path.name.endswith(".opus"))
            self.assertEqual((info["codec"], info["channels"]), ("opus", 1))
            self.assertLessEqual(les["metrics"]["peakDbfs"], -1.0)
            self.assertTrue(-26 <= les["metrics"]["loudnessLufs"] <= -16, les["metrics"]["loudnessLufs"])

    def test_ranges_are_consistent(self):
        for les in self.report["lessons"]:
            pl = json.loads((self.root / "out/lessons" / f"{les['lessonId']}.json").read_text(encoding="utf-8"))
            dur = pl["audio"][0]["durationMs"]
            last = 0
            for u in pl["utterances"]:
                r = u["audio"]
                self.assertTrue(0 <= r["startMs"] < r["endMs"] <= dur)
                self.assertGreaterEqual(r["startMs"], last - 1, "lines follow the script order")
                last = r["endMs"]
                for ch in u.get("chunks", []):
                    self.assertTrue(r["startMs"] <= ch["audio"]["startMs"] < ch["audio"]["endMs"] <= r["endMs"])
            q = pl["questions"][0]
            if pl["optionPresentation"] == "SPOKEN":
                starts = [o["audio"]["startMs"] for o in q["options"]]
                self.assertEqual(starts, sorted(starts))
            self.assertEqual(pl["review"]["status"], "APPROVED")
            self.assertNotIn("targetDurationSec", pl)

    def test_spoken_options_voice(self):
        m = json.loads((self.root / "out/manifest/n3l-response-b001-001.json").read_text(encoding="utf-8"))
        option_voices = {s["voice"] for s in m["timeline"] if s["kind"] == "option"}
        self.assertEqual(len(option_voices), 1)
        self.assertNotIn("narrator-1", option_voices, "a quick-response reply is said by the second speaker")
        line_voices = {s["voice"] for s in m["timeline"] if s["kind"] == "dialogue"}
        self.assertTrue(option_voices.isdisjoint(line_voices) or len(line_voices) > 1)

    def test_rebuild_uses_cache_and_m4a(self):
        out = self.root / "m4a"
        rep = batch.run({"format": batch.APPROVED_FORMAT, "batch": "t", "lessons": self.items[:1]}, MockTTS(), self.cfg, out, self.root / "cache", fmt="m4a")
        self.assertEqual(rep["lessons"][0]["metrics"]["cacheMisses"], 0)
        self.assertTrue(rep["lessons"][0]["file"].endswith(".m4a"))
        self.assertEqual(rep["packSchemaIssues"], [])

    def test_speechOpus_isSmaller_andStillAValidLesson(self):
        rep = {}
        for fmt in ("opus", "opus-speech"):
            rep[fmt] = batch.run({"format": batch.APPROVED_FORMAT, "batch": "t", "lessons": self.items[:1]}, MockTTS(), self.cfg,
                                 self.root / fmt, self.root / "cache", fmt=fmt)
            self.assertEqual(rep[fmt]["packSchemaIssues"], [])
        size = {f: sum(p.stat().st_size for p in (self.root / f).rglob("*.opus")) for f in rep}
        self.assertLess(size["opus-speech"], size["opus"])

    def _one(self, item, provider=None, asr=None):
        b = LessonBuilder(AudioCache(provider or MockTTS(), self.root / "cache"), self.cfg, asr)
        return b.build(item, self.root / "single")

    def test_changed_content_is_refused(self):
        item = copy.deepcopy(self.items[0])
        item["content"]["lesson"]["utterances"][1]["text"] += "よ"
        res = self._one(item)
        self.assertFalse(res.ok)
        self.assertEqual(res.findings[0].code, "NOT_APPROVED_CONTENT")

    def test_wrong_reading_is_flagged(self):
        content = draft("b001-point-001.json")
        u = next(u for u in content["lesson"]["utterances"] if "十月三日" in u["text"])
        u["reading"] = u["reading"].replace("みっか", "さんにち") if u.get("reading") else "じゅうがつさんにちですか"
        res = self._one(approved_item(content))
        self.assertIn("READING_MISMATCH", {f.code for f in res.findings if f.severity == REVIEW})

    def test_engine_clipping_is_removed(self):
        res = self._one(self.items[0], ScriptedProvider("loud", "。"))
        self.assertTrue(res.ok)
        self.assertLessEqual(res.metrics["peakDbfs"], -1.0)

    def test_gap_inside_a_line_is_flagged(self):
        u = self.items[0]["content"]["lesson"]["utterances"][1]
        res = self._one(self.items[0], ScriptedProvider("gap", (u.get("reading") or u["text"])[:4]))
        self.assertIn("ABNORMAL_SILENCE", {f.code for f in res.findings})

    def test_asr_cross_check(self):
        class DeafASR:
            name = "deaf"

            def transcribe(self, audio, sr):
                return "まったく違う文です"

        res = self._one(self.items[0], asr=DeafASR())
        self.assertIn("ASR_MISMATCH", {f.code for f in res.findings})
        self.assertLess(cer("今日は、いい天気ですね。", "今日はいい天気ですね"), 0.01)
        self.assertGreater(cer("今日は", "まったく違う"), 0.9)


class CliTest(unittest.TestCase):
    def test_only_approved_exports(self):
        import audio as cli

        with tempfile.TemporaryDirectory() as t:
            bad = Path(t) / "drafts.json"
            bad.write_text(json.dumps({"format": "n3sensei-listening-draft", "lessons": []}), encoding="utf-8")
            self.assertEqual(cli.main(["risks", "--approved", str(bad)]), 2)
            good = Path(t) / "ok.json"
            good.write_text(json.dumps({"format": batch.APPROVED_FORMAT, "batch": "t", "lessons": [approved_item(draft("b001-point-001.json"))]},
                                       ensure_ascii=False), encoding="utf-8")
            self.assertEqual(cli.main(["risks", "--approved", str(good)]), 0)
            self.assertEqual(cli.main(["build", "--approved", str(good), "--provider", "voicevox", "--voicevox-url", "http://127.0.0.1:9",
                                       "--out", str(Path(t) / "o")]), 3)
            if HAVE_FFMPEG:
                self.assertEqual(cli.main(["build", "--approved", str(good), "--out", str(Path(t) / "o"), "--cache", str(Path(t) / "c")]), 0)
                self.assertTrue((Path(t) / "o/pack.json").exists())


if __name__ == "__main__":
    unittest.main()
