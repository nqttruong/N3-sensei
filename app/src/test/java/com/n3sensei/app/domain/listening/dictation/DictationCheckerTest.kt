package com.n3sensei.app.domain.listening.dictation

import com.n3sensei.app.domain.listening.DictationWord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DictationCheckerTest {

    /** Words with verified readings, a variant (友だち) and listed homophones (合う, 替えます). */
    private val line = DictationTarget.of(
        "じゃあ、友達と会う場所を、駅前のレストランに変えます。",
        listOf(
            DictationWord("友達", "ともだち", variants = listOf("友だち")),
            DictationWord("会う", "あう", homophones = listOf("合う")),
            DictationWord("場所", "ばしょ"),
            DictationWord("駅前", "えきまえ"),
            DictationWord("変えます", "かえます", homophones = listOf("替えます")),
        ),
    )
    private val casual = DictationTarget.of("明日、休みなんだって？いいなあ。", listOf(DictationWord("明日", "あした"), DictationWord("休み", "やすみ")))
    private val ruby = DictationTarget.of("私は学生です。", furigana = "{私|わたし}は{学生|がくせい}です。")
    private val bridge = DictationTarget.of("橋を渡る。", furigana = "{橋|はし}を{渡|わた}る。")
    private val bare = DictationTarget.of("工事が延びることもあります。")

    private fun check(t: DictationTarget, answer: String) = DictationChecker.check(t, answer)
    private fun only(t: DictationTarget, answer: String): DictationError = check(t, answer).errors.single()

    // ---- Accepted ----

    @Test
    fun theTranscript_isCorrect() {
        val r = check(line, "じゃあ、友達と会う場所を、駅前のレストランに変えます。")
        assertTrue(r.correct)
        assertEquals(1.0, r.accuracy, 0.0)
        assertTrue(r.lineMarks.filterIndexed { i, _ -> line.text[i] !in "、。" }.all { it == CharMark.CORRECT })
        assertEquals(CharMark.NEUTRAL, r.lineMarks[3])
    }

    @Test
    fun punctuationSpacesAndWidth_doNotMatter() {
        assertTrue(check(line, "じゃあ 友達と会う場所を　駅前のﾚｽﾄﾗﾝに変えます").correct)
        assertTrue(check(line, "じゃあ!友達と会う場所を...駅前の「レストラン」に変えます?").correct)
        assertTrue(check(bare, "工事が延びることもあります").correct)
        // Full-width digits / letters fold too.
        assertEquals("abc123", JapaneseText.clean("ＡＢＣ１２３"))
        assertEquals("ガ", JapaneseText.clean("ｶﾞ"))
    }

    @Test
    fun verifiedReadingsAndVariants_areAccepted_inAnyMix() {
        assertTrue(check(line, "じゃあともだちとあうばしょをえきまえのレストランにかえます").correct)
        assertTrue(check(line, "じゃあ友だちと会うばしょを駅前のレストランに変えます").correct)
        assertTrue(check(line, "じゃあともだちと会う場所をえきまえのレストランに変えます").correct)
        // Readings from the line's furigana are verified content too.
        assertTrue(check(ruby, "わたしはがくせいです").correct)
        assertTrue(check(ruby, "私はがくせいです").correct)
    }

    // ---- Homophones and unverified writings ----

    @Test
    fun aListedHomophone_isNotAccepted_andIsAWritingError() {
        val r = check(line, "じゃあ友達と合う場所を駅前のレストランに変えます")
        assertFalse(r.correct)
        val e = r.errors.single()
        assertEquals(DictationErrorType.SPELLING, e.type)
        assertEquals(DictationEvidence.HOMOPHONE, e.evidence)
        assertEquals("合う", e.note)
        // Compared as words, not as the one character that differs.
        assertEquals("会う", e.expected)
        assertEquals("合う", e.answer)
        assertEquals(DictationErrorSource.WRITING, e.source)
        // Heard right: the listening score is full, the exact score is not.
        assertEquals(1.0, r.listeningAccuracy, 0.0)
        assertTrue(r.accuracy < 1.0)
        assertEquals(CharMark.WRITING, r.lineMarks[line.text.indexOf('会')])
        assertEquals(CharMark.WRITING, r.answerMarks[r.answer.indexOf('合')])
    }

    @Test
    fun otherSoundAlikeKanji_areNeverAssumed() {
        // 逢う is not listed: no evidence it is "the same word written differently".
        val e = only(line, "じゃあ友達と逢う場所を駅前のレストランに変えます")
        assertEquals(DictationErrorType.UNKNOWN, e.type)
        assertEquals(DictationEvidence.UNVERIFIED_KANJI, e.evidence)
        // 箸 / 橋 (both はし): not accepted, not guessed.
        val b = only(bridge, "箸を渡る")
        assertEquals(DictationErrorType.UNKNOWN, b.type)
        assertEquals(DictationEvidence.UNVERIFIED_KANJI, b.evidence)
        assertTrue(check(bridge, "はしをわたる").correct)
    }

    @Test
    fun kanaForKanjiWithoutAVerifiedReading_isUnknown() {
        val e = only(bare, "こうじが延びることもあります")
        assertEquals(DictationErrorType.UNKNOWN, e.type)
        assertEquals(DictationEvidence.UNVERIFIED_KANA, e.evidence)
        assertEquals("工事", e.expected)
        assertEquals("こうじ", e.answer)
    }

    // ---- Writing errors (sound right) ----

    @Test
    fun scriptParticleSpellingAndLongVowelMark_areWritingErrors() {
        val script = only(line, "じゃあ友達と会う場所を駅前のれすとらんに変えます")
        assertEquals(DictationErrorType.SPELLING, script.type)
        assertEquals(DictationEvidence.KANA_SCRIPT, script.evidence)

        val particle = only(ruby, "わたしわがくせいです")
        assertEquals(DictationErrorType.SPELLING, particle.type)
        assertEquals(DictationEvidence.PARTICLE_SPELLING, particle.evidence)

        val mark = only(casual, "明日休みなんだっていいなー")
        assertEquals(DictationErrorType.SPELLING, mark.type)
        assertEquals(DictationEvidence.LONG_VOWEL_MARK, mark.evidence)
    }

    // ---- Listening errors ----

    @Test
    fun particles_areNamed_whenTheyFollowAWord() {
        val swap = only(line, "じゃあ友達を会う場所を駅前のレストランに変えます")
        assertEquals(DictationErrorType.PARTICLE, swap.type)
        assertEquals(DictationEvidence.PARTICLE_SWAP, swap.evidence)
        assertEquals("と", swap.expected)
        assertEquals("を", swap.answer)

        val missing = only(line, "じゃあ友達会う場所を駅前のレストランに変えます")
        assertEquals(DictationEvidence.PARTICLE_MISSING, missing.evidence)
        assertEquals(DictationErrorSource.LISTENING, missing.source)
    }

    @Test
    fun twoErrorsSideBySide_areTypedSeparately() {
        // と→を right next to 会→合: one run of differences, two errors with their own evidence.
        val r = check(line, "じゃあ友達を合う場所を駅前のレストランに変えます")
        assertEquals(listOf(DictationErrorType.PARTICLE, DictationErrorType.SPELLING), r.errors.map { it.type })
        assertEquals(listOf("と", "会う"), r.errors.map { it.expected })
        assertEquals(CharMark.WRONG, r.lineMarks[line.text.indexOf('と')])
        assertEquals(CharMark.WRITING, r.lineMarks[line.text.indexOf('会')])
        // Without evidence for the parts, the run stays one unknown error.
        assertEquals(DictationErrorType.UNKNOWN, only(bare, "工事が伸ばすこともあります").type)
    }

    @Test
    fun soundConfusions_areNamedByWhatDiffers() {
        assertEquals(DictationEvidence.VOICING, only(line, "じゃあ友達と会う場所をえぎまえのレストランに変えます").evidence)
        assertEquals(DictationEvidence.SMALL_KANA, only(line, "じやあ友達と会う場所を駅前のレストランに変えます").evidence)
        val gem = only(casual, "明日休みなんだていいなあ")
        assertEquals(DictationErrorType.SOUND, gem.type)
        assertEquals(DictationEvidence.GEMINATION, gem.evidence)
        assertEquals(DictationEvidence.VOWEL_LENGTH, only(casual, "明日休みなんだっていいな").evidence)
    }

    @Test
    fun contractions_andConjugations() {
        val full = only(casual, "明日休みなんだと？いいなあ")
        assertEquals(DictationErrorType.CONTRACTION, full.type)
        assertEquals(DictationEvidence.WROTE_FULL_FORM, full.evidence)
        assertEquals("って=と", full.note)

        val form = only(line, "じゃあ友達と会う場所を駅前のレストランに変えました")
        assertEquals(DictationErrorType.CONJUGATION, form.type)
        assertEquals("えます→えました", form.note)
        // A katakana noun + する.
        val copy = DictationTarget.of("確認してから、コピーします。")
        assertEquals(DictationErrorType.CONJUGATION, only(copy, "確認してからコピーしました").type)
        // Kana only, no stem: not enough evidence.
        assertEquals(DictationErrorType.UNKNOWN, only(DictationTarget.of("します"), "しました").type)
    }

    @Test
    fun omissionsAndAdditions_andAnEmptyAnswer() {
        val missing = only(line, "じゃあ友達と会う場所をレストランに変えます")
        assertEquals(DictationErrorType.OMISSION, missing.type)
        assertEquals("駅前の", missing.expected)
        assertEquals(line.text.indexOf("駅前"), missing.expectedStart)
        assertEquals(line.text.indexOf("駅前") + 3, missing.expectedEnd)
        assertTrue(check(line, "じゃあ友達と会う場所をレストランに変えます").lineMarks[line.text.indexOf('駅')] == CharMark.MISSING)

        val extra = only(bare, "工事がとても延びることもあります")
        assertEquals(DictationErrorType.ADDITION, extra.type)
        assertEquals("とても", extra.answer)
        val r = check(bare, "工事がとても延びることもあります")
        assertEquals(CharMark.EXTRA, r.answerMarks[r.answer.indexOf('と')])

        val empty = check(line, "")
        assertEquals(DictationErrorType.OMISSION, empty.errors.single().type)
        assertEquals(0.0, empty.accuracy, 0.0)
    }

    @Test
    fun scores_countTheLongerSide_ofEachError() {
        val r = check(bare, "工事が延びることもあります")
        assertEquals("工事が延びることもあります".length, r.expectedLength)
        val one = check(bare, "工事を延びることもあります")
        assertEquals(1.0 - 1.0 / r.expectedLength, one.accuracy, 1e-9)
    }

    @Test
    fun wordsNotInTheLine_areReported_andIgnored() {
        val t = DictationTarget.of("駅前のレストラン", listOf(DictationWord("公園", "こうえん"), DictationWord("駅前", "えきまえ")))
        assertEquals(listOf("公園"), t.missingWords)
        assertTrue(check(t, "えきまえのレストラン").correct)
    }
}
