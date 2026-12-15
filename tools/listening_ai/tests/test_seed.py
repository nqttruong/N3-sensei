"""The 35-lesson source bank adapter: ids, furigana for dictation, and each kind of lesson in the app's format."""
import unittest

from helpers import TOOLS  # noqa: F401  (import path)

from listening_seed import adapter

TL = lambda f, s, e: {"file": f, "startMs": s, "endMs": e}  # noqa: E731
AUDIO = [{"id": "main", "path": "audio/x.opus", "durationMs": 9000, "sha256": "0" * 64}]


def point():
    return {
        "id": "n3-point_comprehension-01", "type": "POINT_COMPREHENSION", "level": "N3", "difficulty": 2, "topic": "appointment",
        "utterances": [{"id": "u1", "speaker": "A", "text_ja": "明日の歯医者、三時からだよね。", "translation_vi": "Lịch nha sĩ từ ba giờ nhỉ?", "audio_id": "u1"},
                       {"id": "u2", "speaker": "B", "text_ja": "四時半に変更になったの。", "translation_vi": "Đổi sang 4 giờ rưỡi.", "audio_id": "u2"}],
        "speaker_profiles": [{"speaker": "A", "voice_role": "male"}, {"speaker": "B", "voice_role": "female"}],
        "question": {"text_ja": "予約は何時になりましたか。", "translation_vi": "Mấy giờ?", "audio_id": "q", "option_delivery": "text",
                     "options": [{"id": f"n3-point_comprehension-01-o{i}", "text_ja": t, "translation_vi": t, "audio_id": f"o{i}"}
                                 for i, t in enumerate(["三時", "三時半", "四時", "四時半"], 1)],
                     "correct_option_id": "n3-point_comprehension-01-o4", "explanation_vi": "Giờ hẹn mới."},
        "grammar_tags": ["になった"], "vocabulary_tags": ["予約"], "skill_tags": ["processing_speed"],
        "full_audio_assembly": {"sequence": ["q", "u1", "u2", "q"], "gap_ms": 500},
    }


def dictation():
    line = "資料は机の上に置いといてくれる？"
    return {
        "id": "n3-dictation-02", "type": "DICTATION", "level": "N3", "difficulty": 3, "topic": "work",
        "utterances": [{"id": "u1", "speaker": "A", "text_ja": line, "translation_vi": "Để tài liệu trên bàn giúp nhé?", "audio_id": "u1"}],
        "speaker_profiles": [{"speaker": "A", "voice_role": "female"}],
        "dictation": {"reference_text_ja": line, "reference_reading_kana": "しりょうはつくえのうえにおいといてくれる？"},
        "grammar_tags": [], "vocabulary_tags": [], "skill_tags": ["vocabulary_recognition"],
        "full_audio_assembly": {"sequence": ["u1"], "gap_ms": 450},
    }


def chunk():
    texts = ["この間買った洗濯機は", "毛布も洗えるから、", "今年はうちで", "洗ってみようと思うんだ。"]
    q = lambda p: {"text_ja": "どうしますか。", "translation_vi": "Làm gì?", "audio_id": f"{p}q", "option_delivery": "text",  # noqa: E731
                   "options": [{"id": f"x-{p}o{i}", "text_ja": t, "translation_vi": t, "audio_id": f"{p}o{i}"} for i, t in enumerate(["買う", "洗う", "出す"], 1)],
                   "correct_option_id": f"x-{p}o2", "explanation_vi": "Giặt ở nhà."}
    return {
        "id": "n3-chunk-01", "type": "CHUNK_LISTENING", "level": "N3", "difficulty": 3, "topic": "home",
        "utterances": [{"id": "u1", "speaker": "A", "text_ja": "".join(texts), "translation_vi": "…", "audio_id": "u1"}],
        "speaker_profiles": [{"speaker": "A", "voice_role": "female"}],
        "chunks": [{"id": f"c{i}", "text_ja": t, "translation_vi": f"nghĩa {i}", "audio_id": f"c{i}", "order": i} for i, t in enumerate(texts)],
        "chunk_groups": [{"chunk_ids": ["c0", "c1"]}, {"chunk_ids": ["c3"]}],
        "question": q(""), "transfer": {"text_ja": "新しいオーブンはパンも焼けるから、作ってみようと思う。", "translation_vi": "…", "audio_id": "t", "question": q("t-")},
        "grammar_tags": ["から"], "vocabulary_tags": [], "skill_tags": ["processing_speed"],
        "full_audio_assembly": {"sequence": ["u1"], "gap_ms": 450},
    }


class SeedAdapterTest(unittest.TestCase):

    def test_ids_are_native_and_stable(self):
        self.assertEqual("n3-task-based-01", adapter.native_id("n3-task_based-01"))
        self.assertEqual("2", adapter.option_id("n3-point_comprehension-01-o2"))
        self.assertEqual(adapter.native_id("n3-chunk-01"), adapter.native_id("n3-chunk-01"))

    def test_furigana_aligns_kanji_with_the_reading(self):
        self.assertEqual("{資料|しりょう}は{机|つくえ}の{上|うえ}に{置|お}いといてくれる？",
                         adapter.furigana("資料は机の上に置いといてくれる？", "しりょうはつくえのうえにおいといてくれる？"))
        self.assertIsNone(adapter.furigana("資料は机", "まったくちがう"))

    def test_jlpt_lesson_has_its_question_and_printed_options(self):
        tl = {k: TL("main", i * 1000, i * 1000 + 800) for i, k in enumerate(["q", "u1", "u2"])}
        les = adapter.to_lesson(point(), tl, AUDIO)
        self.assertEqual("n3-point-comprehension-01", les["id"])
        self.assertEqual(("POINT_COMPREHENSION", "PRINTED"), (les["questionType"], les["optionPresentation"]))
        self.assertNotIn("practice", les)
        q = les["questions"][0]
        self.assertEqual(["1", "2", "3", "4"], [o["id"] for o in q["options"]])
        self.assertEqual("4", q["correctOptionId"])
        self.assertIn("promptAudio", q)
        self.assertEqual("IN_REVIEW", les["review"]["status"])  # never approved by the adapter

    def test_dictation_is_a_practice_lesson_without_options(self):
        les = adapter.to_lesson(dictation(), {"u1": TL("main", 400, 3000)}, AUDIO)
        self.assertEqual("DICTATION", les["practice"])
        self.assertNotIn("questionType", les)
        self.assertEqual([], les["questions"])
        self.assertEqual([{"id": "d1", "utteranceIndex": 0}], les["dictations"])
        self.assertTrue(les["utterances"][0]["furigana"].startswith("{資料|しりょう}"))

    def test_chunk_lesson_has_timed_chunks_transfer_and_real_groups(self):
        tl = {"u1": TL("main", 400, 5000), "t": TL("transfer", 400, 4000)}
        tl.update({f"chunk:c{i}": TL("main", 400 + i * 1100, 1400 + i * 1100) for i in range(4)})
        les = adapter.to_lesson(chunk(), tl, AUDIO)
        self.assertEqual("CHUNK_LISTENING", les["practice"])
        self.assertEqual(4, len(les["utterances"][0]["chunks"]))
        drill = les["chunkDrills"][0]
        self.assertEqual(1, drill["transfer"]["utteranceIndex"])
        self.assertEqual([[0, 1]], drill["groups"])  # the one-chunk group is that chunk: dropped
        self.assertEqual("transfer", les["utterances"][1]["audio"]["audioId"])

    def test_missing_audio_is_an_error_not_a_silent_lesson(self):
        with self.assertRaises(adapter.SeedError):
            adapter.to_lesson(dictation(), {}, AUDIO)
        tl = {"u1": TL("main", 400, 5000), "t": TL("transfer", 400, 4000)}
        with self.assertRaises(adapter.SeedError):  # no chunk timing
            adapter.to_lesson(chunk(), tl, AUDIO)


if __name__ == "__main__":
    unittest.main()
