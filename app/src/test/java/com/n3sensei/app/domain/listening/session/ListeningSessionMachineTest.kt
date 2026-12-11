package com.n3sensei.app.domain.listening.session

import com.n3sensei.app.domain.listening.ListeningAssistance
import com.n3sensei.app.domain.listening.player.PlaybackSpeed
import com.n3sensei.app.domain.listening.session.SessionPhase.ANSWERING
import com.n3sensei.app.domain.listening.session.SessionPhase.COMPLETED
import com.n3sensei.app.domain.listening.session.SessionPhase.IDLE
import com.n3sensei.app.domain.listening.session.SessionPhase.PLAYING
import com.n3sensei.app.domain.listening.session.SessionPhase.REVIEW
import com.n3sensei.app.domain.listening.session.SessionPhase.SUBMITTED
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** IDLE → PLAYING → ANSWERING → SUBMITTED → REVIEW → COMPLETED, the two conditions, recorded help, foreground-only timing. */
class ListeningSessionMachineTest {

    private var now = 1_000L
    private var state = ListeningSessionState.start(SessionConditions.PRACTICE, 0, 2)
    private val effects = mutableListOf<SessionEffect>()

    private fun send(event: SessionEvent): SessionStep {
        val step = ListeningSessionMachine.reduce(state, event, now, wallClockMs = 1_700_000_000_000)
        state = step.state
        effects += step.effects
        return step
    }

    private fun exam() {
        state = ListeningSessionState.start(SessionConditions.EXAM, 0, 1)
    }

    private fun toAnswering() {
        send(SessionEvent.Play)
        send(SessionEvent.AudioEnded)
    }

    @Test
    fun happyPath_goesThroughEveryPhase_andCompletesAfterTheLastSlot() {
        assertEquals(IDLE, state.phase)
        send(SessionEvent.Play)
        assertEquals(PLAYING, state.phase)
        assertEquals(SessionEffect.PlayLesson(fromStart = true), effects.last())
        send(SessionEvent.AudioEnded)
        assertEquals(ANSWERING, state.phase)
        send(SessionEvent.Select("2"))
        now += 4_000
        val submit = send(SessionEvent.Submit(correct = true))
        assertEquals(SUBMITTED, state.phase)
        val save = submit.effects.filterIsInstance<SessionEffect.SaveAnswer>().single()
        assertEquals("2", save.optionId)
        assertEquals(4_000, save.responseTimeMs)
        assertEquals(ListeningAssistance.NONE, save.assistance)
        assertEquals(1_700_000_000_000, save.startedAtEpochMs)
        send(SessionEvent.AnswerSaved)
        assertEquals(REVIEW, state.phase)

        val next = send(SessionEvent.Next)
        assertEquals(IDLE, state.phase)
        assertEquals(1, state.slotIndex)
        assertEquals(SlotProgress(), state.progress)
        assertTrue(SessionEffect.LoadSlot(1) in next.effects)

        toAnswering()
        send(SessionEvent.Select("1"))
        send(SessionEvent.Submit(correct = false))
        send(SessionEvent.AnswerSaved)
        val done = send(SessionEvent.Next)
        assertEquals(COMPLETED, state.phase)
        assertTrue(SessionEffect.CompleteSession in done.effects)
        assertTrue(send(SessionEvent.Play).rejected)
    }

    @Test
    fun emptySession_startsCompleted() {
        assertEquals(COMPLETED, ListeningSessionState.start(SessionConditions.PRACTICE, 0, 0).phase)
    }

    @Test
    fun outOfOrderEvents_areRejected_andChangeNothing() {
        val before = state
        listOf(SessionEvent.Select("1"), SessionEvent.Submit(true), SessionEvent.Next, SessionEvent.Replay, SessionEvent.AnswerNow, SessionEvent.UseHint, SessionEvent.PlaySegment("u0"))
            .forEach { assertTrue("$it", send(it).rejected) }
        assertEquals(before, state)
        send(SessionEvent.Play)
        assertTrue("no answer before the audio in this phase", send(SessionEvent.Select("1")).rejected)
        send(SessionEvent.AudioEnded)
        assertTrue("submit needs a selection", send(SessionEvent.Submit(true)).rejected)
    }

    // ---- Practice ----

    @Test
    fun practice_countsListens_andTheSlowestSpeed() {
        send(SessionEvent.SpeedChanged(PlaybackSpeed.X1_25))
        send(SessionEvent.Play)
        send(SessionEvent.SpeedChanged(PlaybackSpeed.X0_8))
        send(SessionEvent.AudioEnded)
        send(SessionEvent.Replay)
        assertEquals(PLAYING, state.phase)
        send(SessionEvent.Replay)
        send(SessionEvent.SpeedChanged(PlaybackSpeed.X1_0))
        send(SessionEvent.AudioEnded)
        send(SessionEvent.Select("3"))
        val save = send(SessionEvent.Submit(true)).effects.filterIsInstance<SessionEffect.SaveAnswer>().single()
        assertEquals(3, save.assistance.listenCount)
        assertEquals(0.8f, save.assistance.playbackSpeed)
        assertFalse("slower and repeated listening is not help", save.assistance.usedHelp)
        assertFalse(save.assistance.examConditions)
    }

    @Test
    fun practice_resumeAfterPause_isNotANewListen() {
        send(SessionEvent.Play)
        send(SessionEvent.Play) // continue after a pause
        assertEquals(1, state.progress.listenCount)
        assertEquals(SessionEffect.PlayLesson(fromStart = false), effects.last())
    }

    @Test
    fun practice_transcriptAndHints_areRecordedAsHelp_andUnlockSegments() {
        send(SessionEvent.Play)
        assertTrue("segments are played from the transcript", send(SessionEvent.PlaySegment("u0")).rejected)
        send(SessionEvent.ShowTranscript)
        assertEquals(SessionEffect.PlaySegment("u0"), send(SessionEvent.PlaySegment("u0")).effects.single())
        send(SessionEvent.UseHint)
        send(SessionEvent.AnswerNow)
        assertEquals(ANSWERING, state.phase)
        assertEquals(SessionEffect.PausePlayback, effects.last())
        send(SessionEvent.Select("1"))
        val a = send(SessionEvent.Submit(true)).effects.filterIsInstance<SessionEffect.SaveAnswer>().single().assistance
        assertTrue(a.transcriptShown)
        assertEquals(1, a.hintsUsed)
        assertTrue(a.usedHelp)
    }

    @Test
    fun practice_canSeek_whileListeningAndAnswering() {
        assertFalse(state.canSeek)
        send(SessionEvent.Play)
        assertTrue(state.canSeek)
        send(SessionEvent.AudioEnded)
        assertTrue(state.canSeek)
    }

    // ---- Exam conditions ----

    @Test
    fun exam_heardOnce_atNormalSpeed_withoutSeekTranscriptHintsOrEarlyAnswer() {
        exam()
        assertTrue(send(SessionEvent.SpeedChanged(PlaybackSpeed.X0_75)).rejected)
        send(SessionEvent.Play)
        assertFalse(state.canSeek)
        assertFalse(state.canReplay)
        listOf(SessionEvent.Replay, SessionEvent.ShowTranscript, SessionEvent.UseHint, SessionEvent.AnswerNow, SessionEvent.SpeedChanged(PlaybackSpeed.X1_25))
            .forEach { assertTrue("$it", send(it).rejected) }
        send(SessionEvent.AudioEnded)
        assertTrue(send(SessionEvent.Replay).rejected)
        send(SessionEvent.Select("2"))
        val a = send(SessionEvent.Submit(false)).effects.filterIsInstance<SessionEffect.SaveAnswer>().single().assistance
        assertTrue(a.examConditions)
        send(SessionEvent.AnswerSaved)
        // Review: everything is open again, nothing more is recorded.
        assertFalse(send(SessionEvent.Replay).rejected)
        assertFalse(send(SessionEvent.SpeedChanged(PlaybackSpeed.X0_75)).rejected)
        assertTrue(state.canSeek)
        assertTrue(state.transcriptVisible)
        assertFalse(send(SessionEvent.PlaySegment("c0-1")).rejected)
        assertEquals(1, state.progress.listenCount)
    }

    @Test
    fun exam_reviewSpeed_isResetForTheNextSlot() {
        state = ListeningSessionState.start(SessionConditions.EXAM, 0, 2)
        toAnswering()
        send(SessionEvent.Select("1"))
        send(SessionEvent.Submit(true))
        send(SessionEvent.AnswerSaved)
        send(SessionEvent.SpeedChanged(PlaybackSpeed.X0_75))
        val next = send(SessionEvent.Next)
        assertEquals(PlaybackSpeed.NORMAL, state.speed)
        assertTrue(SessionEffect.ApplySpeed(PlaybackSpeed.NORMAL) in next.effects)
    }

    // ---- Time ----

    @Test
    fun responseTime_countsOnlyForegroundTimeWhileAnswering() {
        send(SessionEvent.Play)
        now += 30_000 // listening is not response time
        send(SessionEvent.AudioEnded)
        now += 2_000
        val bg = send(SessionEvent.Background)
        assertEquals(SessionEffect.PausePlayback, bg.effects.single())
        now += 600_000 // ten minutes in another app
        send(SessionEvent.Foreground)
        now += 3_000
        assertEquals(5_000, state.responseTimeMs(now))
        send(SessionEvent.Replay) // listening again stops the clock
        now += 20_000
        send(SessionEvent.AudioEnded)
        now += 1_000
        send(SessionEvent.Select("4"))
        val save = send(SessionEvent.Submit(true)).effects.filterIsInstance<SessionEffect.SaveAnswer>().single()
        assertEquals(6_000, save.responseTimeMs)
        assertNull(state.answeringSince)
    }

    @Test
    fun backgroundWhileListening_pausesAudio_andRepeatedLifecycleEventsAreHarmless() {
        send(SessionEvent.Play)
        send(SessionEvent.Background)
        assertTrue(send(SessionEvent.Background).effects.isEmpty())
        send(SessionEvent.Foreground)
        assertTrue(send(SessionEvent.Foreground).effects.isEmpty())
        assertEquals(PLAYING, state.phase)
        assertNull(state.answeringSince)
    }

    // ---- Saving ----

    @Test
    fun failedSave_staysSubmitted_andRetriesTheSameAnswer() {
        toAnswering()
        send(SessionEvent.Select("2"))
        now += 1_500
        val first = send(SessionEvent.Submit(false)).effects.filterIsInstance<SessionEffect.SaveAnswer>().single()
        send(SessionEvent.AnswerSaveFailed)
        assertEquals(SUBMITTED, state.phase)
        assertTrue(state.progress.saveFailed)
        assertTrue(send(SessionEvent.Next).rejected)
        val retry = send(SessionEvent.RetrySave).effects.single() as SessionEffect.SaveAnswer
        assertEquals(first, retry)
        send(SessionEvent.AnswerSaved)
        assertEquals(REVIEW, state.phase)
    }

    // ---- Restore ----

    @Test
    fun restore_keepsProgress_andWaitsForForegroundToRunTheTimer() {
        val saved = SlotProgress(listenCount = 1, slowestSpeed = 1.0f, answeringActiveMs = 2_000, selectedOptionId = "3")
        state = ListeningSessionState.restore(SessionConditions.EXAM, 0, 1, ANSWERING, saved, PlaybackSpeed.X0_75)
        assertEquals(PlaybackSpeed.NORMAL, state.speed) // not allowed in exam conditions
        now += 50_000
        assertEquals(2_000, state.responseTimeMs(now))
        send(SessionEvent.Foreground)
        now += 1_000
        val save = send(SessionEvent.Submit(true)).effects.filterIsInstance<SessionEffect.SaveAnswer>().single()
        assertEquals(3_000, save.responseTimeMs)
        assertTrue("restored exam slot still cannot replay", !state.canReplay)
    }

    @Test
    fun restorePlaying_continuesFromThePosition() {
        state = ListeningSessionState.restore(SessionConditions.PRACTICE, 0, 1, PLAYING, SlotProgress(listenCount = 1, audioPositionMs = 12_000), PlaybackSpeed.X0_8)
        assertEquals(SessionEffect.PlayLesson(fromStart = false), send(SessionEvent.Play).effects.single())
        assertEquals(1, state.progress.listenCount)
        send(SessionEvent.AudioPosition(13_000))
        assertEquals(13_000, state.progress.audioPositionMs)
    }

    @Test
    fun conditions_comeFromTheSessionOptions() {
        assertEquals(SessionConditions.EXAM, SessionConditions.fromOptions(mapOf("conditions" to "EXAM")))
        assertEquals(SessionConditions.PRACTICE, SessionConditions.fromOptions(emptyMap()))
        assertEquals(SessionConditions.PRACTICE, SessionConditions.fromOptions(mapOf("conditions" to "FUTURE")))
    }

    @Test
    fun practiceTime_countsForegroundListeningAndAnswering_untilTheSubmit() {
        now += 9_000 // before playing: not counted
        send(SessionEvent.Play)
        now += 20_000
        send(SessionEvent.Background)
        now += 300_000
        send(SessionEvent.Foreground)
        now += 4_000
        send(SessionEvent.AudioEnded)
        now += 6_000
        send(SessionEvent.Select("1"))
        val save = send(SessionEvent.Submit(true)).effects.filterIsInstance<SessionEffect.SaveAnswer>().single()
        assertEquals(30_000L, save.activeMs)
        now += 50_000 // review: no longer counted
        send(SessionEvent.AnswerSaved)
        assertEquals(30_000L, state.progress.activeMs)
        assertNull(state.activeSince)
    }
}
