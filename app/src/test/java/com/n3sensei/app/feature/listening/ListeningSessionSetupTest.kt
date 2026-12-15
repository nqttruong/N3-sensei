package com.n3sensei.app.feature.listening

import androidx.lifecycle.SavedStateHandle
import com.n3sensei.app.domain.listening.ContentReviewStatus
import com.n3sensei.app.domain.listening.ListeningLessonSummary
import com.n3sensei.app.domain.listening.ListeningQuestionType
import com.n3sensei.app.domain.listening.ListeningTestData
import com.n3sensei.app.domain.listening.player.PlaybackSpeed
import com.n3sensei.app.domain.listening.session.DifficultyBand
import com.n3sensei.app.domain.listening.session.SessionConditions
import com.n3sensei.app.domain.listening.session.SessionSetup
import com.n3sensei.app.testing.MainDispatcherRule
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** The session setup: what a setup plans (count, ready lessons only) and the starting speed. */
class ListeningSessionSetupTest {

    @get:Rule
    val main = MainDispatcherRule()

    private val clock = Clock.fixed(Instant.parse("2026-12-11T00:00:00Z"), ZoneOffset.UTC)
    private val players = mutableListOf<RecordingPlayer>()
    private var ids = 0

    private fun store(vararg ids: String) =
        FakeListeningStore(ids.mapIndexed { i, id -> ListeningTestData.lesson(id, ListeningQuestionType.TASK_BASED, sortOrder = i) })

    private fun vm(
        store: FakeListeningStore,
        setup: SessionSetup = SessionSetup(),
        speed: PlaybackSpeed? = null,
        resume: Boolean = false,
        lessonId: String? = null,
    ) = ListeningSessionViewModel(
        store, store, { RecordingPlayer().also { players += it } }, clock, SavedStateHandle(),
        type = ListeningQuestionType.TASK_BASED.takeIf { lessonId == null }, lessonId = lessonId, setup = setup, resume = resume,
        now = { 0L }, newId = { "id${ids++}" }, initialSpeed = speed,
    )

    @Test
    fun aCount_isTakenFromReadyLessonsOnly() {
        val store = store("a", "b", "c", "d")
        store.missingMediaOf += "a" // first in order: must not use up one of the two questions
        vm(store, SessionSetup(count = 2))
        assertEquals(listOf("b", "c"), store.sessions.values.single().slots.map { it.lessonId })
    }

    @Test
    fun noReadyLesson_plansNothing_andSaysSo() {
        val store = store("a")
        store.missingMediaOf += "a"
        val vm = vm(store)
        assertEquals(ListeningSessionUi.Failed(ListeningSessionUi.Failed.Reason.NO_LESSONS), vm.ui.value)
        assertTrue(store.sessions.isEmpty())
    }

    @Test
    fun theStartingSpeed_appliesToANewPracticeSession() {
        val store = store("a", "b")
        val vm = vm(store, speed = PlaybackSpeed.X0_8)
        assertEquals(PlaybackSpeed.X0_8, (vm.ui.value as ListeningSessionUi.Active).machine.speed)
        assertEquals(PlaybackSpeed.X0_8, players.last().speed)
    }

    @Test
    fun theStartingSpeed_isRefusedUnderTestConditions() {
        val store = store("a")
        val vm = vm(store, SessionSetup(conditions = SessionConditions.EXAM), speed = PlaybackSpeed.X0_75)
        assertEquals(PlaybackSpeed.NORMAL, (vm.ui.value as ListeningSessionUi.Active).machine.speed)
    }

    @Test
    fun aResumedSession_keepsItsOwnSpeed() {
        val store = store("a", "b")
        vm(store)
        val resumed = vm(store, speed = PlaybackSpeed.X0_75, resume = true)
        assertEquals(1, store.sessions.size)
        assertEquals(PlaybackSpeed.NORMAL, (resumed.ui.value as ListeningSessionUi.Active).machine.speed)
    }

    @Test
    fun aSingleLesson_withTheStartingSpeed() {
        val store = store("a", "b")
        val vm = vm(store, speed = PlaybackSpeed.X1_25, lessonId = "b")
        assertEquals(listOf("b"), store.sessions.values.single().slots.map { it.lessonId })
        assertEquals(PlaybackSpeed.X1_25, (vm.ui.value as ListeningSessionUi.Active).machine.speed)
    }

    private fun summary(id: String, difficulty: Int, topic: String) =
        ListeningLessonSummary(id, "p", 1, ListeningQuestionType.TASK_BASED, difficulty, topic, id, 20_000, 1, ContentReviewStatus.APPROVED, "h")

    @Test
    fun setupPlan_capsTheCountToTheMatchingLessons_andFollowsTheFilters() {
        val ready = (1..7).map { summary("l$it", if (it <= 4) 2 else 4, if (it % 2 == 0) "work" else "shop") }
        assertEquals(SetupPlan(7, SessionSetup(count = 5)), SetupPlan.of(SessionSetup(count = 5), ready))
        assertEquals(5, SetupPlan.of(SessionSetup(count = 5), ready).questions)
        // 10 of 7: all 7.
        assertEquals(7, SetupPlan.of(SessionSetup(count = 10), ready).questions)
        assertEquals(null, SetupPlan.of(SessionSetup(count = 10), ready).effective.count)
        // A filter lowers what is left: 3 hard lessons, 5 asked → 3.
        val hard = SetupPlan.of(SessionSetup(difficulty = DifficultyBand.HARD, count = 5), ready)
        assertEquals(3, hard.matching)
        assertEquals(3, hard.questions)
        // Exactly as many as asked: "all".
        assertEquals(null, SetupPlan.of(SessionSetup(difficulty = DifficultyBand.EASY, count = 5), ready + summary("l8", 1, "work")).effective.count)
        // Nothing matches.
        assertEquals(0, SetupPlan.of(SessionSetup(difficulty = DifficultyBand.MEDIUM), ready).questions)
    }

    @Test
    fun theLessonList_keepsTheStartingSpeed_whenTheAppIsRestored() {
        val store = store("a")
        val saved = SavedStateHandle()
        val list = ListeningLessonListViewModel(store, ListeningQuestionType.TASK_BASED, saved)
        assertEquals(PlaybackSpeed.NORMAL, list.speed.value)
        list.updateSpeed(PlaybackSpeed.X0_8)
        assertEquals(PlaybackSpeed.X0_8, ListeningLessonListViewModel(store, ListeningQuestionType.TASK_BASED, saved).speed.value)
    }
}
