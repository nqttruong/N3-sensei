package com.n3sensei.app.domain.listening.quick

import com.n3sensei.app.domain.listening.ListeningAnswer
import com.n3sensei.app.domain.listening.ListeningAssistance
import com.n3sensei.app.domain.listening.ListeningAttempt
import com.n3sensei.app.domain.listening.ListeningLesson
import com.n3sensei.app.domain.listening.ListeningMode
import com.n3sensei.app.domain.listening.ListeningQuestionType
import com.n3sensei.app.domain.listening.ListeningResponseFunction
import com.n3sensei.app.domain.listening.ListeningResponseFunction.AGREEMENT
import com.n3sensei.app.domain.listening.ListeningResponseFunction.DAILY_LIFE
import com.n3sensei.app.domain.listening.ListeningResponseFunction.HONORIFIC
import com.n3sensei.app.domain.listening.ListeningResponseFunction.REFUSAL
import com.n3sensei.app.domain.listening.ListeningResponseFunction.REQUEST
import com.n3sensei.app.domain.listening.ListeningResponseFunction.WORK
import com.n3sensei.app.domain.listening.ListeningTestData
import com.n3sensei.app.domain.listening.player.PlaybackSpeed
import com.n3sensei.app.domain.listening.session.ListeningSessionMachine
import com.n3sensei.app.domain.listening.session.ListeningSessionState
import com.n3sensei.app.domain.listening.session.SessionConditions
import com.n3sensei.app.domain.listening.session.SessionEffect
import com.n3sensei.app.domain.listening.session.SessionEvent
import com.n3sensei.app.domain.listening.session.SessionPhase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class QuickResponseTest {

    private fun start(mode: QuickResponseMode, slots: Int = 3) = ListeningSessionState.start(SessionConditions.PRACTICE, 0, slots, mode.rules)

    private fun ListeningSessionState.on(event: SessionEvent, at: Long) = ListeningSessionMachine.reduce(this, event, at, 1_000)

    /** Played and heard to the end of the last option at [endAt]. */
    private fun heard(mode: QuickResponseMode, endAt: Long = 10_000): ListeningSessionState =
        start(mode).on(SessionEvent.Play, 0).state.on(SessionEvent.AudioEnded, endAt).state

    // ---- Modes ----

    @Test
    fun modes_differInListens_speeds_presentation_andTiming() {
        val b = QuickResponseMode.BEGINNER
        val s = QuickResponseMode.STANDARD
        val c = QuickResponseMode.CHALLENGE
        assertNull(b.rules.maxListens)
        assertEquals(PlaybackSpeed.entries.toSet(), b.rules.speeds)
        assertTrue(b.showsOptionText && !b.oneTap && !b.timed)
        assertEquals(2, s.rules.maxListens)
        assertEquals(setOf(PlaybackSpeed.NORMAL), s.rules.speeds)
        assertTrue(!s.showsOptionText && s.oneTap && s.timed)
        assertEquals(1, c.rules.maxListens)
        // No timer pressure outside CHALLENGE; harder lines get more time.
        assertNull(b.timeLimitMs(3))
        assertNull(s.timeLimitMs(3))
        assertEquals(5_000L, c.timeLimitMs(1))
        assertEquals(7_000L, c.timeLimitMs(3))
        assertEquals(9_000L, c.timeLimitMs(5))
        assertEquals(9_000L, c.timeLimitMs(9))
        assertFalse(listOf(b, s, c).any { it.rules.canShowTranscript || it.rules.canUseHints })
    }

    @Test
    fun setup_roundTripsThroughTheSessionOptions() {
        val setup = QuickResponseSetup(QuickResponseMode.CHALLENGE, 20, REFUSAL)
        assertEquals(setup, QuickResponseSetup.fromOptions(setup.toOptions()))
        assertEquals(QuickResponseSetup(), QuickResponseSetup.fromOptions(emptyMap()))
        assertEquals(QuickResponseSetup(QuickResponseMode.BEGINNER, 10, null), QuickResponseSetup.fromOptions(mapOf("quick_mode" to "OLD", "count" to "10", "function" to "GONE")))
    }

    // ---- Timer ----

    @Test
    fun responseTime_startsAfterTheLastOption_andCountsForegroundOnly() {
        val limit = QuickResponseMode.CHALLENGE.timeLimitMs(3)!!
        var s = start(QuickResponseMode.CHALLENGE).on(SessionEvent.Play, 0).state
        // While the line and the options play, nothing is timed.
        assertNull(QuickResponseTimer.remainingMs(s, limit, 8_000))
        s = s.on(SessionEvent.AudioEnded, 10_000).state
        assertEquals(SessionPhase.ANSWERING, s.phase)
        assertEquals(limit - 2_000, QuickResponseTimer.remainingMs(s, limit, 12_000))
        // A pause (or the app in background) stops the clock: a minute away costs nothing.
        s = s.on(SessionEvent.Background, 12_000).state
        assertEquals(limit - 2_000, QuickResponseTimer.remainingMs(s, limit, 72_000))
        s = s.on(SessionEvent.Foreground, 72_000).state
        assertEquals(limit - 3_000, QuickResponseTimer.remainingMs(s, limit, 73_000))
        assertFalse(QuickResponseTimer.expired(s, limit, 73_000))
        assertTrue(QuickResponseTimer.expired(s, limit, 72_000 + limit - 2_000))
        assertEquals(0L, QuickResponseTimer.remainingMs(s, limit, 200_000))
    }

    @Test
    fun timeUp_storesAnUnansweredWrongAnswer_withTheTimeUsed() {
        val limit = QuickResponseMode.CHALLENGE.timeLimitMs(3)!!
        var s = heard(QuickResponseMode.CHALLENGE)
        // An option chosen but not confirmed does not count when the time runs out.
        s = s.on(SessionEvent.Select("2"), 11_000).state
        val step = s.on(SessionEvent.TimeUp, 10_000 + limit)
        val st = step.state
        assertEquals(SessionPhase.SUBMITTED, st.phase)
        assertTrue(st.progress.timedOut)
        assertEquals(false, st.progress.correct)
        assertNull(st.progress.selectedOptionId)
        val save = step.effects.filterIsInstance<SessionEffect.SaveAnswer>().single()
        assertNull(save.optionId)
        assertFalse(save.correct)
        assertEquals(limit, save.responseTimeMs)
        // Storing failed: the retry stores the same unanswered result.
        val failed = st.on(SessionEvent.AnswerSaveFailed, 20_000).state
        val retry = failed.on(SessionEvent.RetrySave, 21_000)
        assertFalse(retry.rejected)
        assertNull(retry.effects.filterIsInstance<SessionEffect.SaveAnswer>().single().optionId)
        // Only while answering.
        assertTrue(start(QuickResponseMode.CHALLENGE).on(SessionEvent.TimeUp, 0).rejected)
        assertTrue(st.on(SessionEvent.TimeUp, 30_000).rejected)
    }

    @Test
    fun aRealAnswer_isTimedFromTheEndOfTheOptions() {
        val s = heard(QuickResponseMode.STANDARD).on(SessionEvent.Select("1"), 12_400).state
        val step = s.on(SessionEvent.Submit(correct = true), 12_400)
        val save = step.effects.filterIsInstance<SessionEffect.SaveAnswer>().single()
        assertEquals("1", save.optionId)
        assertEquals(2_400L, save.responseTimeMs)
        assertFalse(step.state.progress.timedOut)
    }

    // ---- Replay ----

    @Test
    fun replays_followTheMode() {
        // STANDARD: heard at most twice; the second listen keeps the time already counted.
        var s = heard(QuickResponseMode.STANDARD)
        val replay = s.on(SessionEvent.Replay, 11_000)
        assertFalse(replay.rejected)
        s = replay.state
        assertEquals(2, s.progress.listenCount)
        assertEquals(SessionPhase.PLAYING, s.phase)
        assertEquals(1_000L, s.progress.answeringActiveMs)
        s = s.on(SessionEvent.AudioEnded, 21_000).state
        assertTrue(s.on(SessionEvent.Replay, 22_000).rejected)
        assertEquals(2_000L, s.responseTimeMs(22_000))
        // CHALLENGE: once.
        assertTrue(heard(QuickResponseMode.CHALLENGE).on(SessionEvent.Replay, 11_000).rejected)
        // BEGINNER: as often as wanted, at any speed.
        var b = heard(QuickResponseMode.BEGINNER)
        repeat(5) { b = b.on(SessionEvent.Replay, 11_000L + it).state.on(SessionEvent.AudioEnded, 12_000L + it).state }
        assertEquals(6, b.progress.listenCount)
        assertFalse(b.on(SessionEvent.SpeedChanged(PlaybackSpeed.entries.minBy { it.factor }), 20_000).rejected)
        assertTrue(heard(QuickResponseMode.STANDARD).on(SessionEvent.SpeedChanged(PlaybackSpeed.entries.minBy { it.factor }), 20_000).rejected)
    }

    @Test
    fun answeringEarly_onlyWhereTheOptionsArePrinted_andTheRulesCarryToTheNextLine() {
        val playing = { m: QuickResponseMode -> start(m).on(SessionEvent.Play, 0).state }
        assertTrue(playing(QuickResponseMode.STANDARD).on(SessionEvent.AnswerNow, 1_000).rejected)
        assertTrue(playing(QuickResponseMode.CHALLENGE).on(SessionEvent.AnswerNow, 1_000).rejected)
        assertFalse(playing(QuickResponseMode.BEGINNER).on(SessionEvent.AnswerNow, 1_000).rejected)
        // Next line: still CHALLENGE rules.
        var s = heard(QuickResponseMode.CHALLENGE).on(SessionEvent.Select("1"), 11_000).state.on(SessionEvent.Submit(true), 11_000).state
        s = s.on(SessionEvent.AnswerSaved, 11_100).state.on(SessionEvent.Next, 12_000).state
        assertEquals(1, s.slotIndex)
        assertEquals(QuickResponseMode.CHALLENGE.rules, s.rules)
        // Restored after a process death: the same rules.
        val restored = ListeningSessionState.restore(SessionConditions.PRACTICE, 1, 3, SessionPhase.ANSWERING, s.progress, PlaybackSpeed.NORMAL, QuickResponseMode.STANDARD.rules)
        assertEquals(2, restored.rules.maxListens)
    }

    // ---- Planner ----

    private fun line(id: String, order: Int, vararg f: ListeningResponseFunction, type: ListeningQuestionType = ListeningQuestionType.QUICK_RESPONSE): ListeningLesson =
        ListeningTestData.lesson(id, type, sortOrder = order).copy(responseFunctions = f.toSet())

    @Test
    fun planner_picksNewLinesFirst_thenMissedOnes_filtersByFunction_andAlternates() {
        val lines = listOf(
            line("a", 0, REQUEST, WORK), line("b", 1, REQUEST, WORK), line("c", 2, REFUSAL, DAILY_LIFE),
            line("d", 3, AGREEMENT, DAILY_LIFE), line("e", 4, HONORIFIC, WORK), line("x", 5, type = ListeningQuestionType.TASK_BASED),
        )
        val history = mapOf("a" to QuickResponseHistory(3, true), "b" to QuickResponseHistory(1, false), "c" to QuickResponseHistory(1, true))
        // Never practised (d, e), then last wrong (b), then the rest (c before a: fewer attempts). Never another type.
        val five = QuickResponsePlanner.select(lines, QuickResponseSetup(count = 5), history)
        assertEquals(setOf("d", "e", "b", "c", "a"), five.map { it.id }.toSet())
        // The four chosen (a, practised most and right, is left out), ordered so that b (WORK) does not follow e (WORK).
        assertEquals(listOf("d", "e", "c", "b"), QuickResponsePlanner.select(lines, QuickResponseSetup(count = 4), history).map { it.id })
        // Fewer lines than asked: a shorter session.
        assertEquals(5, QuickResponsePlanner.select(lines, QuickResponseSetup(count = 20), history).size)
        assertEquals(listOf("b", "a"), QuickResponsePlanner.select(lines, QuickResponseSetup(count = 10, function = REQUEST), history).map { it.id })
        assertTrue(QuickResponsePlanner.select(lines, QuickResponseSetup(function = ListeningResponseFunction.CLARIFICATION), history).isEmpty())
        // Consecutive lines do different things when possible.
        val mixed = QuickResponsePlanner.diversify(listOf(line("1", 0, REQUEST, WORK), line("2", 1, HONORIFIC, WORK), line("3", 2, REFUSAL, DAILY_LIFE)))
        assertEquals(listOf("1", "3", "2"), mixed.map { it.id })
    }

    // ---- Score and analysis ----

    private fun r(mode: QuickResponseMode, correct: Boolean, ms: Long?, difficulty: Int = 3, timedOut: Boolean = false, vararg f: ListeningResponseFunction) =
        QuickResponseResult("l", mode, difficulty, f.toSet(), correct, timedOut, ms)

    @Test
    fun fastWrongAnswers_areReported_neverRewarded() {
        val s = QuickResponseMode.STANDARD
        // Very fast, mostly wrong.
        val fastWrong = List(6) { r(s, false, 600) } + List(5) { r(s, true, 900) }
        val stats = QuickResponseStats.of(fastWrong)
        assertEquals(6, stats.total.fastWrong)
        assertEquals(900L, stats.total.medianCorrectMs)
        assertEquals(ReflexVerdict.ACCURACY_FIRST, stats.verdict)
        // Accurate and quick on correct answers: a good reflex.
        assertEquals(ReflexVerdict.GOOD_REFLEX, QuickResponseStats.verdict(List(9) { r(s, true, 2_000) } + r(s, false, 5_000)))
        // Accurate but slow.
        assertEquals(ReflexVerdict.ACCURATE_BUT_SLOW, QuickResponseStats.verdict(List(5) { r(s, true, 6_000) }))
        // Not enough timed evidence: no verdict, however fast.
        assertEquals(ReflexVerdict.NOT_ENOUGH_DATA, QuickResponseStats.verdict(List(4) { r(s, true, 500) }))
    }

    @Test
    fun theMedian_usesCorrectTimedAnswersOnly_andGroupsByDifficulty() {
        val results = listOf(
            r(QuickResponseMode.STANDARD, true, 2_000, difficulty = 2, f = arrayOf(REQUEST)),
            r(QuickResponseMode.STANDARD, true, 4_000, difficulty = 2, f = arrayOf(REQUEST, WORK)),
            r(QuickResponseMode.STANDARD, false, 1_000, difficulty = 2),
            r(QuickResponseMode.CHALLENGE, false, 7_000, difficulty = 4, timedOut = true, f = arrayOf(WORK)),
            r(QuickResponseMode.CHALLENGE, true, 3_000, difficulty = 4),
            // Untimed practice counts for accuracy, never for speed.
            r(QuickResponseMode.BEGINNER, true, 30_000, difficulty = 4),
            r(QuickResponseMode.BEGINNER, true, 100).copy(difficulty = null),
        )
        val stats = QuickResponseStats.of(results)
        assertEquals(7, stats.total.answered)
        assertEquals(5, stats.total.correct)
        assertEquals(1, stats.total.timedOut)
        assertEquals(listOf(2_000L, 4_000L, 3_000L), stats.total.correctTimesMs)
        assertEquals(3_000L, stats.total.medianCorrectMs)
        assertEquals(1, stats.total.fastWrong)
        assertEquals(listOf(2, 4), stats.byDifficulty.keys.toList())
        assertEquals(3_000L, stats.byDifficulty.getValue(2).medianCorrectMs)
        assertEquals(2.0 / 3, stats.byDifficulty.getValue(2).accuracy!!, 1e-9)
        assertEquals(2, stats.byDifficulty.getValue(4).correct)
        assertEquals(3_000L, stats.byDifficulty.getValue(4).medianCorrectMs)
        assertEquals(2, stats.byFunction.getValue(REQUEST).answered)
        assertEquals(1, stats.byFunction.getValue(WORK).correct)
        assertNull(stats.byMode.getValue(QuickResponseMode.BEGINNER).medianCorrectMs)
        assertEquals(QuickTally.EMPTY, QuickResponseStats.EMPTY.total)
    }

    @Test
    fun storedAttempts_becomeResults_unansweredMeaningTimedOut() {
        fun attempt(option: String?, correct: Boolean, mode: ListeningMode = ListeningMode.QUICK_RESPONSE) = ListeningAttempt(
            ListeningAnswer(
                "r", "s", 0, "l", "l-q1", null, 1, "h", ListeningQuestionType.QUICK_RESPONSE, mode, option, null, correct,
                if (correct) 1.0 else 0.0, ListeningAssistance(1, 1.0f, false, 0), 2_500, Instant.EPOCH, Instant.EPOCH,
            ),
            1,
        )
        val timedOut = QuickResponseResult.of(attempt(null, false), QuickResponseMode.CHALLENGE, 3, setOf(WORK))!!
        assertTrue(timedOut.timedOut)
        assertFalse(timedOut.timed)
        val ok = QuickResponseResult.of(attempt("1", true), QuickResponseMode.STANDARD, 3, emptySet())!!
        assertTrue(ok.correct && ok.timed)
        assertEquals(2_500L, ok.responseTimeMs)
        assertNull(QuickResponseResult.of(attempt("1", true, ListeningMode.EXAM), QuickResponseMode.STANDARD, 3, emptySet()))
    }
}
