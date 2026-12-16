package com.n3sensei.app.feature.listening

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewmodel.CreationExtras
import com.n3sensei.app.core.ui.state.UiState
import com.n3sensei.app.domain.listening.ListeningAnswer
import com.n3sensei.app.domain.listening.ListeningAssistance
import com.n3sensei.app.domain.listening.ListeningAttempt
import com.n3sensei.app.domain.listening.ListeningMode
import com.n3sensei.app.domain.listening.ListeningQuestionType
import com.n3sensei.app.domain.listening.ListeningTestData
import com.n3sensei.app.testing.MainDispatcherRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

/** The Progress tab's period numbers and chart, and the history grouping: from stored answers only. */
class ListeningProgressTest {

    @get:Rule
    val main = MainDispatcherRule()

    private val zone = ZoneOffset.UTC
    private val today = LocalDate.of(2026, 12, 16)
    private val clock = Clock.fixed(Instant.parse("2026-12-16T10:00:00Z"), zone)
    private val store = FakeListeningStore(listOf(ListeningTestData.lesson("a", ListeningQuestionType.TASK_BASED), ListeningTestData.lesson("b", ListeningQuestionType.POINT_COMPREHENSION, 1)))
    private val vmStore = ViewModelStore()

    private var n = 0
    private fun attempt(
        at: String, lessonId: String = "a", correct: Boolean? = true, mode: ListeningMode = ListeningMode.EXAM, sessionId: String? = null,
        type: ListeningQuestionType = ListeningQuestionType.TASK_BASED, activeMs: Long? = 60_000, number: Int = 1,
        assistance: ListeningAssistance = ListeningAssistance.NONE,
    ): ListeningAttempt {
        val done = Instant.parse(at)
        return ListeningAttempt(
            ListeningAnswer(
                "r${n++}", sessionId, sessionId?.let { n }, lessonId, "$lessonId-q1", null, 1, "h", type, mode, "1", null, correct,
                if (correct == true) 1.0 else 0.0, assistance, 5_000, done.minusSeconds(60), done, activeMs,
            ),
            number,
        )
    }

    private inline fun <reified VM : ViewModel> create(key: String, crossinline make: () -> VM): VM = ViewModelProvider.create(
        vmStore,
        object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: kotlin.reflect.KClass<T>, extras: CreationExtras): T = make() as T
        },
    )[key, VM::class]

    @Test
    fun noData_isEmpty_withoutAnInventedAccuracyOrChart() {
        val s = ListeningProgressStats.of(emptyList(), ProgressPeriod.WEEK, today, zone)
        assertTrue(s.isEmpty)
        assertNull(s.accuracy)
        assertNull(s.firstTryAccuracy)
        assertEquals(0L, s.practiceMs)
        assertEquals("seven empty days", List(7) { 0L }, s.bars.map { it.practiceMs })
        assertTrue(ListeningProgressStats.of(emptyList(), ProgressPeriod.ALL, today, zone).bars.isEmpty())
    }

    @Test
    fun aWeek_countsOnlyItsDays_timeLessonsAndGradedAnswers() {
        val attempts = listOf(
            attempt("2026-12-01T09:00:00Z"), // before the 7 days
            attempt("2026-12-10T09:00:00Z", activeMs = 120_000), // first day of the 7
            attempt("2026-12-16T08:00:00Z", lessonId = "b", correct = false, activeMs = null), // response time instead
            attempt("2026-12-16T09:00:00Z", mode = ListeningMode.CHUNK, correct = null, activeMs = 30_000), // self-rated: no right answer
            attempt("2026-12-16T09:30:00Z", number = 2), // a retry: not a first try
        )
        val s = ListeningProgressStats.of(attempts, ProgressPeriod.WEEK, today, zone)
        assertEquals(4, s.answers)
        assertEquals(2, s.lessons)
        assertEquals(120_000L + 5_000L + 30_000L + 60_000L, s.practiceMs)
        assertEquals(3, s.graded)
        assertEquals(2, s.correct)
        assertEquals(2.0 / 3, s.accuracy!!, 1e-9)
        assertEquals(2, s.firstTryGraded)
        assertEquals(1, s.firstTryCorrect)
        assertEquals(LocalDate.of(2026, 12, 10), s.bars.first().start)
        assertEquals(listOf(120_000L, 0, 0, 0, 0, 0, 95_000L), s.bars.map { it.practiceMs })
        assertFalse(s.weekly)
    }

    @Test
    fun allTime_isWeekly_fromTheFirstWeek_capped() {
        val few = ListeningProgressStats.of(listOf(attempt("2026-12-02T09:00:00Z"), attempt("2026-12-15T09:00:00Z")), ProgressPeriod.ALL, today, zone)
        assertTrue(few.weekly)
        // Weeks start on Monday: 30/11, 7/12, 14/12.
        assertEquals(listOf(LocalDate.of(2026, 11, 30), LocalDate.of(2026, 12, 7), LocalDate.of(2026, 12, 14)), few.bars.map { it.start })
        assertEquals(listOf(60_000L, 0L, 60_000L), few.bars.map { it.practiceMs })
        val long = ListeningProgressStats.of(listOf(attempt("2025-01-06T09:00:00Z"), attempt("2026-12-16T09:00:00Z")), ProgressPeriod.ALL, today, zone)
        assertEquals(ListeningProgressStats.MAX_WEEKS, long.bars.size)
        assertEquals("all answers counted, the chart shows the recent weeks", 2, long.answers)
    }

    @Test
    fun history_groupsSessionsAndPracticesByDay_newestFirst_andOpensOnlyWhatHasAScreen() {
        val attempts = listOf(
            attempt("2026-12-15T09:00:00Z", sessionId = "s1"),
            attempt("2026-12-15T09:02:00Z", lessonId = "b", sessionId = "s1", type = ListeningQuestionType.POINT_COMPREHENSION, correct = false),
            attempt("2026-12-16T08:00:00Z", mode = ListeningMode.CHUNK, correct = null),
            attempt("2026-12-16T08:05:00Z", mode = ListeningMode.CHUNK, correct = null),
            attempt("2026-12-16T09:00:00Z", mode = ListeningMode.QUICK_RESPONSE, sessionId = "q1", type = ListeningQuestionType.QUICK_RESPONSE),
            attempt("2026-12-16T10:00:00Z"), // one JLPT answer outside a session
        )
        val days = ListeningHistory.days(attempts, mapOf("a" to "Bài a", "b" to "Bài b"), zone)
        assertEquals(listOf(LocalDate.of(2026, 12, 16), LocalDate.of(2026, 12, 15)), days.map { it.date })
        val (single, quick, chunk) = days[0].entries
        assertTrue(single.opensReview)
        assertFalse(single.opensSummary)
        assertTrue(quick.opensSummary)
        assertEquals(1, quick.answers)
        assertEquals(ListeningMode.CHUNK, chunk.mode)
        assertEquals(2, chunk.answers)
        assertEquals(0, chunk.graded)
        assertFalse(chunk.opensSummary || chunk.opensReview)
        assertEquals("Bài a", chunk.lessonTitle)
        val session = days[1].entries.single()
        assertEquals("s1", session.sessionId)
        assertEquals(2, session.answers)
        assertEquals(1, session.correct)
        assertNull("several lessons", session.lessonTitle)
        assertEquals(2, session.types.size)
        assertEquals(120_000L, session.practiceMs)
    }

    @Test
    fun history_ofManySessions_keepsEveryOne() {
        val attempts = (0 until 300).map { i -> attempt(Instant.parse("2026-06-01T09:00:00Z").plusSeconds(i * 3_600L * 7).toString(), sessionId = "s$i") }
        val days = ListeningHistory.days(attempts, emptyMap(), zone)
        assertEquals(300, days.sumOf { it.entries.size })
        assertEquals(days.map { it.date }.sortedDescending(), days.map { it.date })
        days.forEach { d -> assertEquals(d.entries.sortedByDescending { it.endedAt }, d.entries) }
    }

    @Test
    fun viewModels_readTheStore_andChangePeriod() {
        store.attempts += attempt("2026-12-16T09:00:00Z")
        store.attempts += attempt("2026-11-20T09:00:00Z")
        val vm = create("p") { ListeningProgressViewModel(store, clock) }
        assertEquals(1, (vm.state.value as UiState.Success).data.answers)
        vm.setPeriod(ProgressPeriod.MONTH)
        assertEquals(ProgressPeriod.MONTH, vm.period.value)
        assertEquals(2, (vm.state.value as UiState.Success).data.answers)

        val history = create("h") { ListeningHistoryViewModel(store, store, zone) }
        assertEquals(2, (history.state.value as UiState.Success).data.size)
        assertEquals("history only reads", 2, store.attempts.size)
    }
}
