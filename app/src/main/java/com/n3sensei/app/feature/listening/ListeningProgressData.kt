package com.n3sensei.app.feature.listening

import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.n3sensei.app.R
import com.n3sensei.app.core.ui.state.UiState
import com.n3sensei.app.domain.listening.LessonScope
import com.n3sensei.app.domain.listening.ListeningAttempt
import com.n3sensei.app.domain.listening.ListeningLessonFilter
import com.n3sensei.app.domain.listening.ListeningMode
import com.n3sensei.app.domain.listening.ListeningQuestionType
import com.n3sensei.app.domain.repository.ListeningContentRepository
import com.n3sensei.app.domain.repository.ListeningProgressRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.time.Clock
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.TemporalAdjusters

/** The periods the stored answers can be read for ([ListeningProgressRepository.attemptsBetween]). */
enum class ProgressPeriod(val days: Int?, @StringRes val labelRes: Int) {
    WEEK(7, R.string.progress_period_week),
    MONTH(30, R.string.progress_period_month),
    ALL(null, R.string.progress_period_all),
}

/** One bar of the practice-time chart: a day (or, for [ProgressPeriod.ALL], a week starting [start]). */
data class PracticeBar(val start: LocalDate, val practiceMs: Long)

/**
 * What the stored listening answers of a period say, and nothing more: time (foreground time, else the
 * response time, as in the session summary), answers, lessons practised and the share of right answers
 * among the answers that have a right answer (a self-rated chunk has none).
 */
data class ListeningProgressStats(
    val period: ProgressPeriod,
    val practiceMs: Long,
    val answers: Int,
    val lessons: Int,
    val graded: Int,
    val correct: Int,
    /** First answers ever to a question, without transcript or hints. */
    val firstTryGraded: Int,
    val firstTryCorrect: Int,
    val bars: List<PracticeBar>,
    /** [bars] are weeks (period ALL) rather than days. */
    val weekly: Boolean,
) {
    val accuracy: Double? get() = if (graded == 0) null else correct.toDouble() / graded
    val firstTryAccuracy: Double? get() = if (firstTryGraded == 0) null else firstTryCorrect.toDouble() / firstTryGraded
    val isEmpty: Boolean get() = answers == 0

    companion object {
        /** Weeks shown for "all time": the chart stays readable on a phone. */
        const val MAX_WEEKS = 12

        fun practiceMs(a: ListeningAttempt): Long = a.answer.activeMs ?: a.answer.responseTimeMs ?: 0L

        fun of(all: List<ListeningAttempt>, period: ProgressPeriod, today: LocalDate, zone: ZoneId): ListeningProgressStats {
            fun day(a: ListeningAttempt) = a.answer.completedAt.atZone(zone).toLocalDate()
            val start = period.days?.let { today.minusDays((it - 1).toLong()) }
            val attempts = if (start == null) all else all.filter { day(it) in start..today }
            val graded = attempts.filter { it.answer.correct != null }
            val firstTry = graded.filter { it.attemptNumber == 1 && !it.answer.assistance.transcriptShown && it.answer.assistance.hintsUsed == 0 }
            val bars: List<PracticeBar>
            val weekly: Boolean
            val days = period.days
            if (days != null) {
                weekly = false
                val byDay = attempts.groupBy(::day).mapValues { (_, list) -> list.sumOf(::practiceMs) }
                bars = (days - 1 downTo 0).map { back -> today.minusDays(back.toLong()).let { PracticeBar(it, byDay[it] ?: 0L) } }
            } else {
                weekly = true
                fun weekOf(d: LocalDate) = d.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
                val byWeek = attempts.groupBy { weekOf(day(it)) }.mapValues { (_, list) -> list.sumOf(::practiceMs) }
                val last = weekOf(today)
                val first = byWeek.keys.minOrNull()
                bars = if (first == null) {
                    emptyList()
                } else {
                    val count = (java.time.temporal.ChronoUnit.WEEKS.between(first, last).toInt() + 1).coerceIn(1, MAX_WEEKS)
                    (count - 1 downTo 0).map { back -> last.minusWeeks(back.toLong()).let { PracticeBar(it, byWeek[it] ?: 0L) } }
                }
            }
            return ListeningProgressStats(
                period = period,
                practiceMs = attempts.sumOf(::practiceMs),
                answers = attempts.size,
                lessons = attempts.mapTo(HashSet()) { it.answer.lessonId }.size,
                graded = graded.size,
                correct = graded.count { it.answer.correct == true },
                firstTryGraded = firstTry.size,
                firstTryCorrect = firstTry.count { it.answer.correct == true },
                bars = bars,
                weekly = weekly,
            )
        }
    }
}

/** The Progress tab's numbers for the chosen period; the skill profile and plan stay with the home. */
class ListeningProgressViewModel(
    private val progress: ListeningProgressRepository,
    private val clock: Clock = Clock.systemDefaultZone(),
) : ViewModel() {
    private val _period = MutableStateFlow(ProgressPeriod.WEEK)
    val period: StateFlow<ProgressPeriod> = _period.asStateFlow()
    private val _state = MutableStateFlow<UiState<ListeningProgressStats>>(UiState.Loading)
    val state: StateFlow<UiState<ListeningProgressStats>> = _state.asStateFlow()

    init { refresh() }

    fun setPeriod(p: ProgressPeriod) {
        if (p == _period.value) return
        _period.value = p
        refresh()
    }

    fun refresh() {
        val p = _period.value
        viewModelScope.launch {
            if (_state.value !is UiState.Success) _state.value = UiState.Loading
            _state.value = try {
                val zone = clock.zone
                val today = LocalDate.now(clock)
                // Days: from the start of the first day shown; all time: everything.
                val from: Instant? = p.days?.let { today.minusDays((it - 1).toLong()).atStartOfDay(zone).toInstant() }
                val attempts = progress.attemptsBetween(from, null)
                if (p != _period.value) return@launch // a newer choice is loading
                UiState.Success(ListeningProgressStats.of(attempts, p, today, zone))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                UiState.Error(e)
            }
        }
    }
}

// ---- History ----

/**
 * One practice in the history: a session (every answer with its session id), or the answers given to one
 * lesson in one mode on one day outside a session (chunk drills, dictation).
 */
data class HistoryEntry(
    val key: String,
    val mode: ListeningMode,
    val types: Set<ListeningQuestionType>,
    /** The lesson's title when the entry is about one lesson; null for a session of several. */
    val lessonTitle: String?,
    val answers: Int,
    val graded: Int,
    val correct: Int,
    val practiceMs: Long,
    val startedAt: Instant,
    val endedAt: Instant,
    val sessionId: String?,
    /** The answer to open when the entry is one JLPT answer outside a session. */
    val reviewRequestId: String?,
) {
    /** The existing summary screen reads JLPT and quick-response sessions. */
    val opensSummary: Boolean get() = sessionId != null && (mode == ListeningMode.EXAM || mode == ListeningMode.QUICK_RESPONSE)
    val opensReview: Boolean get() = !opensSummary && reviewRequestId != null
}

data class HistoryDay(val date: LocalDate, val entries: List<HistoryEntry>)

object ListeningHistory {
    /** Days, newest first; in a day, entries newest first. */
    fun days(attempts: List<ListeningAttempt>, titles: Map<String, String>, zone: ZoneId): List<HistoryDay> {
        fun day(i: Instant) = i.atZone(zone).toLocalDate()
        val groups = attempts.groupBy { a ->
            a.answer.sessionId?.let { "s:$it" } ?: "l:${a.answer.mode}:${a.answer.lessonId}:${day(a.answer.completedAt)}"
        }
        val entries = groups.map { (key, list) ->
            val sorted = list.sortedBy { it.answer.completedAt }
            val first = sorted.first().answer
            val lessons = sorted.mapTo(LinkedHashSet()) { it.answer.lessonId }
            val graded = sorted.filter { it.answer.correct != null }
            HistoryEntry(
                key = key,
                mode = first.mode,
                types = sorted.mapTo(LinkedHashSet()) { it.answer.questionType },
                lessonTitle = lessons.singleOrNull()?.let { titles[it] ?: it },
                answers = sorted.size,
                graded = graded.size,
                correct = graded.count { it.answer.correct == true },
                practiceMs = sorted.sumOf(ListeningProgressStats::practiceMs),
                startedAt = first.startedAt,
                endedAt = sorted.last().answer.completedAt,
                sessionId = first.sessionId,
                reviewRequestId = sorted.singleOrNull()?.takeIf { it.answer.mode == ListeningMode.EXAM && it.answer.sessionId == null }?.requestId,
            )
        }
        return entries.groupBy { day(it.endedAt) }
            .map { (d, list) -> HistoryDay(d, list.sortedByDescending { it.endedAt }) }
            .sortedByDescending { it.date }
    }
}

class ListeningHistoryViewModel(
    private val content: ListeningContentRepository,
    private val progress: ListeningProgressRepository,
    private val zone: ZoneId = ZoneId.systemDefault(),
) : ViewModel() {
    private val _state = MutableStateFlow<UiState<List<HistoryDay>>>(UiState.Loading)
    val state: StateFlow<UiState<List<HistoryDay>>> = _state.asStateFlow()

    init { refresh() }

    fun refresh() {
        viewModelScope.launch {
            if (_state.value !is UiState.Success) _state.value = UiState.Loading
            _state.value = try {
                val titles = content.lessons(ListeningLessonFilter(scope = LessonScope.ALL)).associate { it.id to it.title }
                UiState.Success(ListeningHistory.days(progress.attemptsBetween(null, null), titles, zone))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                UiState.Error(e)
            }
        }
    }
}
