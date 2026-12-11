package com.n3sensei.app.domain.listening.dictation

import com.n3sensei.app.domain.listening.ListeningAttempt
import com.n3sensei.app.domain.listening.ListeningDictation
import com.n3sensei.app.domain.listening.ListeningMode
import com.n3sensei.app.domain.listening.player.PlaybackSpeed
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

/** The dictation flow (state machine), the item plan and what is stored. */
class DictationFlowTest {

    private fun reduce(s: DictationState, e: DictationEvent, now: Long = 1_000) = DictationMachine.reduce(s, e, now)

    // ---- Machine ----

    @Test
    fun listenFirst_thenTypeSomething_thenSubmit() {
        val s0 = DictationMachine.start(DictationConditions.PRACTICE, hasSimilar = true)
        assertTrue(reduce(s0, DictationEvent.Submit("友達")).rejected)
        val s1 = reduce(s0, DictationEvent.Played(PlaybackSpeed.X0_75), 1_000).state
        assertEquals(1, s1.main.listens)
        assertEquals(0.75f, s1.main.slowestSpeed)
        assertEquals(1_000L, s1.main.firstPlayedAt)
        // Punctuation and spaces only: nothing written.
        assertTrue(reduce(s1, DictationEvent.Submit(" 、。 ")).rejected)
        val r = reduce(s1, DictationEvent.Submit("じゃあ友達と"), 9_000)
        assertEquals(listOf(DictationEffect.Save(DictationStage.MAIN)), r.effects)
        assertEquals("じゃあ友達と", r.state.main.answer)
        assertEquals(9_000L, r.state.main.answeredAt)
        // One answer per line.
        assertTrue(reduce(r.state, DictationEvent.Submit("again")).rejected)
    }

    @Test
    fun practice_isUnlimited_test_allowsThreeListensAt1x() {
        var p = DictationMachine.start(DictationConditions.PRACTICE, false)
        repeat(6) { p = reduce(p, DictationEvent.Played(PlaybackSpeed.X0_8)).state }
        assertEquals(6, p.main.listens)
        assertNull(p.listensLeft)

        var t = DictationMachine.start(DictationConditions.TEST, false)
        assertTrue(reduce(t, DictationEvent.Played(PlaybackSpeed.X0_75)).rejected)
        repeat(3) { t = reduce(t, DictationEvent.Played(PlaybackSpeed.NORMAL)).state }
        assertEquals(0, t.listensLeft)
        assertFalse(t.canPlay)
        assertTrue(reduce(t, DictationEvent.Played(PlaybackSpeed.NORMAL)).rejected)
        // After the answer, listening is free and counts nothing.
        val answered = reduce(t, DictationEvent.Submit("x")).state
        assertTrue(answered.canPlay)
        val again = reduce(answered, DictationEvent.Played(PlaybackSpeed.X0_75))
        assertFalse(again.rejected)
        assertEquals(3, again.state.main.listens)
    }

    @Test
    fun conditions_canChangeOnlyBeforeTheFirstListen() {
        val s0 = DictationMachine.start(DictationConditions.PRACTICE, false)
        val s1 = reduce(s0, DictationEvent.SetConditions(DictationConditions.TEST)).state
        assertEquals(DictationConditions.TEST, s1.conditions)
        val s2 = reduce(s1, DictationEvent.Played(PlaybackSpeed.NORMAL)).state
        assertTrue(reduce(s2, DictationEvent.SetConditions(DictationConditions.PRACTICE)).rejected)
    }

    @Test
    fun mainThenSimilarThenDone_eachLineSavedOnce() {
        var s = DictationMachine.start(DictationConditions.PRACTICE, hasSimilar = true)
        assertTrue(reduce(s, DictationEvent.Continue).rejected)
        s = reduce(s, DictationEvent.Played(PlaybackSpeed.NORMAL)).state
        s = reduce(s, DictationEvent.Submit("a")).state
        s = reduce(s, DictationEvent.Continue).state
        assertEquals(DictationStage.SIMILAR, s.stage)
        assertEquals(0, s.similar.listens)
        assertTrue(reduce(s, DictationEvent.Submit("b")).rejected)
        s = reduce(s, DictationEvent.Played(PlaybackSpeed.NORMAL)).state
        val r = reduce(s, DictationEvent.Submit("b"))
        assertEquals(listOf(DictationEffect.Save(DictationStage.SIMILAR)), r.effects)
        s = reduce(r.state, DictationEvent.Continue).state
        assertEquals(DictationStage.DONE, s.stage)
        assertTrue(reduce(s, DictationEvent.Submit("c")).rejected)
        assertTrue(reduce(s, DictationEvent.Continue).rejected)

        var single = DictationMachine.start(DictationConditions.PRACTICE, hasSimilar = false)
        single = reduce(single, DictationEvent.Played(PlaybackSpeed.NORMAL)).state
        single = reduce(single, DictationEvent.Submit("a")).state
        assertEquals(DictationStage.DONE, reduce(single, DictationEvent.Continue).state.stage)
    }

    // ---- Plan ----

    @Test
    fun plan_resolvesTheSimilarLine_andReportsContentProblems() {
        val lesson = DictationTestData.lesson()
        val plan = DictationPlan.of(lesson, DictationTestData.main)
        assertTrue(plan.usable)
        assertEquals(DictationTestData.SIMILAR, plan.similar!!.utterance.text)
        assertTrue(plan.problems.isEmpty())
        // The target uses the item's words: the kana reading is accepted.
        assertTrue(DictationChecker.check(plan.main!!.target, "じゃあともだちとあうばしょをえきまえのレストランにかえます").correct)

        assertEquals(setOf(DictationProblem.NO_AUDIO), DictationPlan.of(lesson, DictationTestData.silent).problems)
        assertFalse(DictationPlan.of(lesson, DictationTestData.silent).usable)
        assertEquals(setOf(DictationProblem.NO_UTTERANCE), DictationPlan.of(lesson, ListeningDictation("x", 9)).problems)

        // Optional parts: a broken similar line or an unknown word only drop that part.
        val noSimilar = DictationPlan.of(lesson, DictationTestData.main.copy(similarId = "nope"))
        assertTrue(noSimilar.usable)
        assertNull(noSimilar.similar)
        assertEquals(setOf(DictationProblem.NO_SIMILAR), noSimilar.problems)
        assertEquals(setOf(DictationProblem.NO_SIMILAR), DictationPlan.of(lesson, DictationTestData.main.copy(similarId = "d1")).problems)
        val silentSimilar = DictationPlan.of(lesson, DictationTestData.main.copy(similarId = "d3"))
        assertNull(silentSimilar.similar)
        val word = DictationPlan.of(lesson, DictationTestData.similar.copy(words = DictationTestData.similar.words + com.n3sensei.app.domain.listening.DictationWord("公園", "こうえん")))
        assertTrue(word.usable)
        assertEquals(setOf(DictationProblem.WORD_NOT_IN_LINE), word.problems)

        // A similar line in another lesson of the pack.
        val other = DictationTestData.lesson("dict-b")
        val cross = DictationPlan.of(lesson, DictationTestData.main.copy(similarId = "d2", similarLessonId = "dict-b"), mapOf("dict-b" to other))
        assertEquals("dict-b", cross.similar!!.lesson.id)
    }

    // ---- Records and stats ----

    private val lesson = DictationTestData.lesson()
    private val task = DictationPlan.of(lesson, DictationTestData.main).main!!
    private val at = Instant.parse("2026-12-11T03:00:00Z")

    @Test
    fun anAnswer_isStoredWithItsScoresAndEvidence() {
        val typed = "じゃあ友達を会う場所を駅前のレストランに変えます"
        val result = DictationChecker.check(task.target, typed)
        val progress = DictationProgress(listens = 2, slowestSpeed = 0.75f, firstPlayedAt = at.toEpochMilli() - 20_000, answeredAt = at.toEpochMilli(), answer = typed)
        val a = DictationRecords.answer("run:main", task, progress, result, at)
        assertEquals(ListeningMode.DICTATION, a.mode)
        assertEquals("dictation:d1", a.questionId)
        assertEquals("d1", DictationRecords.itemOf(a.questionId))
        assertNull(DictationRecords.itemOf("chunk:d1:sentence"))
        assertEquals(0, a.utteranceIndex)
        assertEquals(typed, a.typedText)
        assertEquals(false, a.correct)
        assertEquals(result.accuracy, a.score, 0.0)
        assertEquals(2, a.assistance.listenCount)
        assertEquals(0.75f, a.assistance.playbackSpeed)
        assertFalse(a.assistance.usedHelp)
        assertEquals(20_000L, a.activeMs)
        assertEquals(at.minusSeconds(20), a.startedAt)

        val r = DictationRecords.record("run:main", task, result)
        assertEquals(DictationErrorType.PARTICLE, r.errors.single().type)
        assertEquals(result.listeningAccuracy, r.listeningAccuracy, 0.0)
        assertEquals(result.expectedLength, r.expectedLength)
    }

    @Test
    fun stats_averageFirstAttemptsOnly_soRepeatsNeverRaiseThem() {
        fun attempt(id: String, number: Int, item: String = "d1"): ListeningAttempt {
            val base = DictationRecords.answer(id, task, DictationProgress(1, answer = "x"), DictationChecker.check(task.target, "x"), at)
            return ListeningAttempt(base.copy(questionId = DictationRecords.questionId(item)), number)
        }
        fun record(id: String, listening: Double, vararg types: DictationErrorType) =
            DictationRecord(id, lesson.id, "d1", 20, listening, listening, types.map { DictationError(it, DictationEvidence.NO_EVIDENCE, "a", "b", 0, 1, 0, 1) })

        assertEquals(DictationStats.EMPTY, DictationStats.of(emptyList(), emptyList()))
        val attempts = listOf(attempt("a", 1), attempt("b", 2), attempt("c", 3), attempt("d", 1, "d2"))
        val records = listOf(
            record("a", 0.5, DictationErrorType.PARTICLE, DictationErrorType.SOUND),
            record("b", 1.0),
            record("c", 1.0),
            record("d", 0.7, DictationErrorType.PARTICLE),
        )
        val stats = DictationStats.of(attempts, records)
        assertEquals(2, stats.linesPractised)
        assertEquals(4, stats.attempts)
        assertEquals(2, stats.firstTries)
        // (0.5 + 0.7) / 2: the perfect repeats of d1 do not count.
        assertEquals(0.6, stats.averageListening!!, 1e-9)
        assertEquals(mapOf(DictationErrorType.PARTICLE to 2, DictationErrorType.SOUND to 1), stats.errorsByType)
        // Other modes are ignored.
        val chunk = ListeningAttempt(attempts[0].answer.copy(requestId = "z", mode = ListeningMode.CHUNK), 1)
        assertEquals(stats, DictationStats.of(attempts + chunk, records))
    }
}
