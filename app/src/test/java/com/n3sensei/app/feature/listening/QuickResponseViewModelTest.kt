package com.n3sensei.app.feature.listening

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewmodel.CreationExtras
import com.n3sensei.app.domain.listening.ListeningMode
import com.n3sensei.app.domain.listening.ListeningQuestionType
import com.n3sensei.app.domain.listening.ListeningResponseFunction
import com.n3sensei.app.domain.listening.ListeningSessionStatus
import com.n3sensei.app.domain.listening.ListeningTestData
import com.n3sensei.app.domain.listening.player.PlaybackStatus
import com.n3sensei.app.domain.listening.quick.QuickResponseMode
import com.n3sensei.app.domain.listening.quick.QuickResponseSetup
import com.n3sensei.app.domain.listening.session.SessionPhase
import com.n3sensei.app.testing.MainDispatcherRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

/** Quick Response Training end to end with a fake player, store and monotonic clock. */
class QuickResponseViewModelTest {

    @get:Rule
    val main = MainDispatcherRule()

    private fun line(id: String, order: Int, vararg f: ListeningResponseFunction) =
        ListeningTestData.lesson(id, ListeningQuestionType.QUICK_RESPONSE, sortOrder = order).copy(responseFunctions = f.toSet())

    private val store = FakeListeningStore(
        listOf(
            line("qa", 0, ListeningResponseFunction.REQUEST, ListeningResponseFunction.WORK),
            line("qb", 1, ListeningResponseFunction.REFUSAL, ListeningResponseFunction.DAILY_LIFE),
            line("qc", 2, ListeningResponseFunction.HONORIFIC, ListeningResponseFunction.WORK),
            ListeningTestData.lesson("exam", ListeningQuestionType.TASK_BASED, sortOrder = 3),
        ),
    )
    private val players = mutableListOf<RecordingPlayer>()
    private val player get() = players.last()
    private val vmStore = ViewModelStore()
    private var ids = 0
    private var now = 0L
    private val clock = Clock.fixed(Instant.parse("2026-12-11T05:00:00Z"), ZoneOffset.UTC)

    private fun vm(setup: QuickResponseSetup, saved: SavedStateHandle = SavedStateHandle(), key: String = "quick", resume: Boolean = false): QuickResponseViewModel =
        ViewModelProvider.create(
            vmStore,
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: kotlin.reflect.KClass<T>, extras: CreationExtras): T =
                    QuickResponseViewModel(store, store, { RecordingPlayer().also { players += it } }, clock, saved, setup, resume, now = { now }, newId = { "id${ids++}" }, tickMs = null) as T
            },
        )[key, QuickResponseViewModel::class]

    private val QuickResponseViewModel.active get() = ui.value as QuickResponseUi.Active

    /** Plays the line and the options; they end at [endAt]. */
    private fun QuickResponseViewModel.hear(endAt: Long) {
        play()
        now = endAt
        player.finish()
    }

    @Test
    fun standard_aSessionOfTwo_storesScoresAndResponseTimes_andEndsWithTheAnalysis() {
        val vm = vm(QuickResponseSetup(QuickResponseMode.STANDARD, count = 2))
        val session = store.sessions.values.single()
        assertEquals(ListeningMode.QUICK_RESPONSE, session.mode)
        assertEquals(2, session.slots.size)
        assertEquals(QuickResponseSetup(QuickResponseMode.STANDARD, 2), QuickResponseSetup.fromOptions(session.options))
        // Option text hidden, nothing to choose before the options have been heard.
        assertFalse(vm.active.canChoose)
        vm.select("1")
        assertTrue(store.attempts.isEmpty())

        now = 1_000
        vm.hear(endAt = 11_000)
        assertEquals(SessionPhase.ANSWERING, vm.active.machine.phase)
        assertNull(vm.active.remainingMs) // no limit outside CHALLENGE
        now = 13_500
        vm.select("1") // one tap: the answer
        val first = store.attempts.single().answer
        assertEquals(ListeningMode.QUICK_RESPONSE, first.mode)
        assertEquals("1", first.selectedOptionId)
        assertEquals(1.0, first.score, 0.0)
        assertEquals(2_500L, first.responseTimeMs)
        assertEquals(SessionPhase.REVIEW, vm.active.machine.phase)

        vm.next()
        assertEquals(1, vm.active.machine.slotIndex)
        vm.hear(endAt = 30_000)
        now = 30_400
        vm.select("2")
        val second = store.attempts.last().answer
        assertEquals(false, second.correct)
        assertEquals(0.0, second.score, 0.0)

        vm.next()
        val done = vm.ui.value as QuickResponseUi.Completed
        assertEquals(2, done.stats.total.answered)
        assertEquals(1, done.stats.total.correct)
        // Only the correct answer counts for the speed; the fast wrong one is reported.
        assertEquals(listOf(2_500L), done.stats.total.correctTimesMs)
        assertEquals(1, done.stats.total.fastWrong)
        assertEquals(ListeningSessionStatus.COMPLETED, store.sessions.values.single().status)
    }

    @Test
    fun challenge_theLimitRunsOut_andIsStoredAsUnansweredAndWrong() {
        val vm = vm(QuickResponseSetup(QuickResponseMode.CHALLENGE, count = 5))
        // Only three lines exist: the session is shorter, and says so.
        assertEquals(3, vm.active.machine.slotCount)
        assertEquals(2, vm.active.missing)
        assertEquals(7_000L, vm.active.timeLimitMs) // difficulty 3
        vm.hear(endAt = 10_000)
        now = 16_000
        vm.tick()
        assertEquals(1_000L, vm.active.remainingMs)
        assertEquals(SessionPhase.ANSWERING, vm.active.machine.phase)
        now = 17_000
        vm.tick()
        val a = store.attempts.single().answer
        assertNull(a.selectedOptionId)
        assertEquals(false, a.correct)
        assertEquals(7_000L, a.responseTimeMs)
        assertTrue(vm.active.machine.progress.timedOut)
        assertEquals(SessionPhase.REVIEW, vm.active.machine.phase)
        // A late tap changes nothing.
        vm.select("1")
        assertEquals(1, store.attempts.size)
    }

    @Test
    fun pauseAndResume_stopTheAudioAndTheClock_andHideTheOptions() {
        val vm = vm(QuickResponseSetup(QuickResponseMode.CHALLENGE, count = 1))
        // Paused while the line plays: the audio stops, and continues on resume.
        vm.play()
        assertEquals(PlaybackStatus.PLAYING, player.state.value.status)
        vm.pauseSession()
        assertTrue(vm.active.learnerPaused)
        assertEquals(PlaybackStatus.READY, player.state.value.status)
        vm.play() // ignored while paused
        assertEquals(PlaybackStatus.READY, player.state.value.status)
        vm.resumeSession()
        assertEquals(PlaybackStatus.PLAYING, player.state.value.status)

        now = 10_000
        player.finish()
        now = 12_000
        vm.pauseSession()
        assertFalse(vm.active.canChoose)
        vm.select("1")
        assertTrue(store.attempts.isEmpty())
        // A long pause, the app in background and back: still paused, no time lost.
        now = 100_000
        vm.onBackground()
        vm.onForeground()
        vm.tick()
        assertTrue(vm.active.learnerPaused)
        assertEquals(SessionPhase.ANSWERING, vm.active.machine.phase)
        vm.resumeSession()
        assertEquals(5_000L, vm.active.remainingMs)
        now = 101_000
        vm.select("1")
        assertEquals(3_000L, store.attempts.single().answer.responseTimeMs)
        assertEquals(true, store.attempts.single().answer.correct)
    }

    @Test
    fun replay_followsTheModeLimit() {
        val vm = vm(QuickResponseSetup(QuickResponseMode.STANDARD, count = 1))
        vm.hear(endAt = 10_000)
        now = 11_000
        vm.replay()
        assertEquals(2, vm.active.machine.progress.listenCount)
        assertEquals(SessionPhase.PLAYING, vm.active.machine.phase)
        assertEquals(PlaybackStatus.PLAYING, player.state.value.status)
        now = 20_000
        player.finish()
        assertFalse(vm.active.machine.canReplay)
        vm.replay()
        assertEquals(2, vm.active.machine.progress.listenCount)
        assertEquals(SessionPhase.ANSWERING, vm.active.machine.phase)
        now = 20_500
        vm.select("1")
        // 1 s before the replay + 0.5 s after the second listen.
        assertEquals(1_500L, store.attempts.single().answer.responseTimeMs)
        assertEquals(2, store.attempts.single().answer.assistance.listenCount)
    }

    @Test
    fun beginner_answersEarlyFromThePrintedOptions_confirms_andIsNeverTimed() {
        val vm = vm(QuickResponseSetup(QuickResponseMode.BEGINNER, count = 1))
        vm.play()
        assertTrue(vm.active.canChoose)
        vm.select("2")
        assertEquals("2", vm.active.machine.progress.selectedOptionId)
        assertTrue(store.attempts.isEmpty()) // choose, then confirm
        vm.select("1")
        assertNull(vm.active.remainingMs)
        assertNull(vm.active.timeLimitMs)
        vm.submit()
        assertEquals("1", store.attempts.single().answer.selectedOptionId)
        assertEquals(SessionPhase.REVIEW, vm.active.machine.phase)
    }

    @Test
    fun aFailedSave_isRetried_andStoredOnce() {
        val vm = vm(QuickResponseSetup(QuickResponseMode.STANDARD, count = 1))
        vm.hear(endAt = 10_000)
        store.failRecords = true
        vm.select("1")
        assertTrue(vm.active.machine.progress.saveFailed)
        assertEquals(SessionPhase.SUBMITTED, vm.active.machine.phase)
        store.failRecords = false
        vm.retrySave()
        vm.retrySave()
        assertEquals(1, store.attempts.size)
        assertEquals(SessionPhase.REVIEW, vm.active.machine.phase)
    }

    @Test
    fun processDeath_restoresTheLine_thePause_andTheTimeSoFar() {
        val saved = SavedStateHandle()
        val first = vm(QuickResponseSetup(QuickResponseMode.CHALLENGE, count = 2), saved, key = "a")
        first.hear(endAt = 10_000)
        now = 12_000
        first.pauseSession()

        val again = vm(QuickResponseSetup(QuickResponseMode.CHALLENGE, count = 2), saved, key = "b")
        assertEquals(1, store.sessions.size) // the same session, not a new one
        assertEquals(SessionPhase.ANSWERING, again.active.machine.phase)
        assertTrue(again.active.learnerPaused)
        again.onForeground()
        assertTrue(again.active.learnerPaused)
        now = 50_000
        again.resumeSession()
        assertEquals(5_000L, again.active.remainingMs)
        now = 51_000
        again.select("1")
        assertEquals(3_000L, store.attempts.single().answer.responseTimeMs)
    }

    @Test
    fun resume_opensTheOpenQuickSession_andNothingToPlanIsSaid() {
        vm(QuickResponseSetup(QuickResponseMode.STANDARD, count = 2), key = "new")
        val resumed = vm(QuickResponseSetup(), key = "resume", resume = true)
        assertEquals(1, store.sessions.size) // reopened, not planned again
        assertEquals(QuickResponseMode.STANDARD, resumed.active.mode)

        val empty = FakeListeningStore(listOf(ListeningTestData.lesson("exam", ListeningQuestionType.TASK_BASED)))
        val none = QuickResponseViewModel(empty, empty, { RecordingPlayer() }, clock, SavedStateHandle(), QuickResponseSetup(), false, tickMs = null)
        assertEquals(QuickResponseUi.Failed(QuickResponseUi.Failed.Reason.NO_LESSONS), none.ui.value)
        val noOpen = QuickResponseViewModel(empty, empty, { RecordingPlayer() }, clock, SavedStateHandle(), QuickResponseSetup(), true, tickMs = null)
        assertEquals(QuickResponseUi.Failed(QuickResponseUi.Failed.Reason.NOT_FOUND), noOpen.ui.value)
    }
}
