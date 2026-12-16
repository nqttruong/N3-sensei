package com.n3sensei.app.feature.listening

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.n3sensei.app.R
import com.n3sensei.app.feature.listening.ui.ListeningVisualState
import com.n3sensei.app.feature.listening.ui.ListeningStateBadge
import com.n3sensei.app.feature.listening.ui.ListeningIcons
import com.n3sensei.app.feature.listening.ui.ListeningDimens
import com.n3sensei.app.domain.listening.recommend.PlanProgress
import com.n3sensei.app.domain.listening.recommend.PlanItem
import com.n3sensei.app.domain.listening.ListeningSessionStatus
import androidx.compose.ui.unit.dp
import androidx.compose.material3.Surface
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Icon
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import com.n3sensei.app.core.designsystem.component.Caption
import com.n3sensei.app.core.designsystem.component.N3Card
import com.n3sensei.app.core.designsystem.component.Tag
import com.n3sensei.app.core.designsystem.component.TagTone
import com.n3sensei.app.core.designsystem.theme.N3Spacing
import com.n3sensei.app.core.designsystem.theme.japanese
import com.n3sensei.app.core.ui.state.UiState
import com.n3sensei.app.core.ui.state.UiStateContent
import com.n3sensei.app.domain.listening.ListeningQuestionType
import com.n3sensei.app.domain.listening.ListeningSessionSummary
import com.n3sensei.app.domain.listening.session.SessionConditions
import com.n3sensei.app.domain.repository.ListeningContentRepository
import com.n3sensei.app.domain.repository.ListeningProgressRepository
import com.n3sensei.app.domain.repository.ListeningSelfReportRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** One answer of the session, to open its review. */
data class SummaryAnswer(
    val requestId: String,
    val position: Int,
    val title: String,
    val type: ListeningQuestionType,
    val correct: Boolean?,
    val helped: Boolean,
)

data class SessionSummaryData(
    val summary: ListeningSessionSummary,
    val conditions: SessionConditions,
    val answers: List<SummaryAnswer>,
    /** The session was finished (else it was left with questions to go: it can be resumed). */
    val completed: Boolean = true,
    /** The next item of today's plan the recommender already made and stored, not done yet; null: none. */
    val next: PlanItem? = null,
    /** Lesson titles for [next]. */
    val titles: Map<String, String> = emptyMap(),
) {
    /** Answers by question type (counts only, no verdict). */
    val byType: List<Triple<ListeningQuestionType, Int, Int>>
        get() = answers.groupBy { it.type }.map { (t, list) -> Triple(t, list.count { it.correct == true }, list.size) }.sortedBy { it.first.ordinal }
}

/**
 * The summary of one session, from what was stored only: completed questions, correct answers, accuracy,
 * first-attempt accuracy, foreground practice time, results by question type (counts), help used and the
 * learner's own difficulty reasons. No inferred weakness. The next step is today's plan as the recommender
 * stored it (read only: nothing is computed here), its first item not done yet.
 */
class ListeningSessionSummaryViewModel(
    private val sessionId: String,
    private val content: ListeningContentRepository,
    private val progress: ListeningProgressRepository,
    private val selfReports: ListeningSelfReportRepository?,
    private val clock: java.time.Clock = java.time.Clock.systemDefaultZone(),
) : ViewModel() {

    private val _state = MutableStateFlow<UiState<SessionSummaryData>>(UiState.Loading)
    val state: StateFlow<UiState<SessionSummaryData>> = _state.asStateFlow()

    init {
        load()
    }

    /** Reloads (e.g. back from an answer review where reasons were changed). */
    fun load() {
        viewModelScope.launch {
            _state.value = try {
                val session = progress.session(sessionId)
                if (session == null) {
                    UiState.NotFound
                } else {
                    val attempts = progress.attemptsOfSession(sessionId)
                    val reports = selfReports?.selfReportsOfSession(sessionId).orEmpty()
                    val summary = ListeningSessionSummary.of(session, attempts, reports)
                    val answers = attempts.filter { it.answer.slotPosition != null }.groupBy { it.answer.slotPosition }.values
                        .map { list -> list.minBy { it.answer.completedAt } }
                        .sortedBy { it.answer.slotPosition }
                        .map { a ->
                            SummaryAnswer(
                                a.requestId, a.answer.slotPosition ?: 0, content.lesson(a.lessonId)?.title ?: a.lessonId,
                                a.answer.questionType, a.correct, a.answer.assistance.usedHelp,
                            )
                        }
                    val next = runCatching { nextPlanItem() }.getOrNull()
                    val titles = next?.item?.lessonId?.let { id -> content.lesson(id)?.title?.let { mapOf(id to it) } }.orEmpty()
                    UiState.Success(
                        SessionSummaryData(
                            summary, SessionConditions.fromOptions(session.options), answers,
                            completed = session.status == ListeningSessionStatus.COMPLETED, next = next, titles = titles,
                        ),
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                UiState.Error(e)
            }
        }
    }

    private suspend fun nextPlanItem(): PlanItem? {
        val plan = progress.storedPlan(java.time.LocalDate.now(clock)) ?: return null
        val marked = PlanProgress.mark(plan, progress.attemptsBetween(plan.createdAt, null))
        return marked.items.firstOrNull { !it.done }
    }
}

@Composable
fun ListeningSessionSummaryScreen(
    viewModel: ListeningSessionSummaryViewModel,
    onOpenAnswer: (requestId: String) -> Unit,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
    onOverview: () -> Unit = onDone,
    onOpenPlanItem: (PlanItem) -> Unit = {},
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_RESUME) { viewModel.load() }
    ListeningSessionSummaryContent(state, viewModel::load, onOpenAnswer, onDone, modifier, onOverview, onOpenPlanItem)
}

private fun percent(v: Double?) = v?.let { "${(it * 100).roundToInt()}%" } ?: "—"

private fun minutes(ms: Long): String {
    val s = (ms + 500) / 1000
    return "%d:%02d".format(s / 60, s % 60)
}

/**
 * The summary: a quiet word of completion (or that the session was left unfinished), the real numbers, results
 * by question type as counts, the help used and the learner's own reasons, the next step of today's plan when
 * there is one, each answer to review, then "continue" (back where the practice started) and "overview".
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ListeningSessionSummaryContent(
    state: UiState<SessionSummaryData>,
    onRetry: () -> Unit,
    onOpenAnswer: (String) -> Unit,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
    onOverview: () -> Unit = onDone,
    onOpenPlanItem: (PlanItem) -> Unit = {},
) {
    Column(modifier.fillMaxSize().testTag(ListeningTags.SUMMARY)) {
        if (state is UiState.Loading) com.n3sensei.app.feature.listening.ui.ListeningScreenSkeleton() else UiStateContent(state, notFoundMessage = stringResource(R.string.listening_summary_not_found), onRetry = onRetry) { data ->
            val s = data.summary
            Column(Modifier.fillMaxSize()) {
                LazyColumn(
                    modifier = Modifier.weight(1f).fillMaxWidth().testTag(ListeningTags.SUMMARY_LIST),
                    contentPadding = PaddingValues(horizontal = N3Spacing.screen, vertical = N3Spacing.m),
                    verticalArrangement = Arrangement.spacedBy(N3Spacing.m),
                ) {
                    item(key = "head") { SummaryHero(data) }
                    item(key = "numbers") {
                        Column(verticalArrangement = Arrangement.spacedBy(N3Spacing.s)) {
                            Row(horizontalArrangement = Arrangement.spacedBy(N3Spacing.s)) {
                                StatTile(stringResource(R.string.listening_summary_completed), stringResource(R.string.listening_summary_of, s.answered, s.slotCount), "completed", Modifier.weight(1f))
                                StatTile(stringResource(R.string.listening_summary_correct), s.correct.toString(), "correct", Modifier.weight(1f))
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(N3Spacing.s)) {
                                StatTile(stringResource(R.string.listening_summary_accuracy), percent(s.accuracy), "accuracy", Modifier.weight(1f))
                                StatTile(stringResource(R.string.listening_summary_time), minutes(s.practiceMs), "time", Modifier.weight(1f))
                            }
                            N3Card {
                                if (s.firstAttempts > 0) {
                                    Stat(stringResource(R.string.listening_summary_first_accuracy), "${percent(s.firstAttemptAccuracy)} (${s.firstAttemptsCorrect}/${s.firstAttempts})", "first_accuracy")
                                } else if (s.answered > 0) {
                                    Caption(stringResource(R.string.listening_summary_no_first_attempt), Modifier.testTag(ListeningTags.SUMMARY + "_first_accuracy"))
                                }
                                Caption(stringResource(R.string.listening_summary_time_note))
                                if (s.skipped > 0) Caption(stringResource(R.string.listening_session_skipped, s.skipped))
                                if (s.unavailable > 0) Caption(stringResource(R.string.listening_summary_unavailable, s.unavailable))
                            }
                        }
                    }
                    if (data.byType.isNotEmpty()) {
                        item(key = "types") {
                            N3Card(modifier = Modifier.testTag(ListeningTags.SUMMARY + "_types")) {
                                Text(stringResource(R.string.listening_summary_by_type), style = MaterialTheme.typography.titleSmall)
                                data.byType.forEach { (t, right, all) ->
                                    Stat(stringResource(listeningTypeLabel(t)), stringResource(R.string.listening_summary_of, right, all), "type_${t.name}")
                                }
                                // Counts of this session only: no judgement of ability from a few questions.
                                Caption(stringResource(R.string.listening_summary_by_type_note))
                            }
                        }
                    }
                    item(key = "help") {
                        N3Card(modifier = Modifier.testTag(ListeningTags.SUMMARY + "_help")) {
                            Text(stringResource(R.string.listening_summary_help), style = MaterialTheme.typography.titleSmall)
                            Stat(stringResource(R.string.listening_summary_transcript), s.transcriptShown.toString(), "transcript")
                            Stat(stringResource(R.string.listening_summary_replayed), s.replayed.toString(), "replayed")
                            Stat(stringResource(R.string.listening_summary_slowed), s.slowed.toString(), "slowed")
                            if (s.hintsUsed > 0) Stat(stringResource(R.string.listening_summary_hints), s.hintsUsed.toString(), "hints")
                        }
                    }
                    if (s.reasonCounts.isNotEmpty()) {
                        item(key = "reasons") {
                            N3Card(modifier = Modifier.testTag(ListeningTags.SUMMARY + "_reasons")) {
                                Text(stringResource(R.string.listening_summary_reasons), style = MaterialTheme.typography.titleSmall)
                                Caption(stringResource(R.string.listening_reason_note))
                                s.reasonCounts.forEach { (r, n) -> Stat(stringResource(reasonRes(r)), n.toString(), "reason_${r.name}") }
                            }
                        }
                    }
                    data.next?.let { next ->
                        item(key = "next") {
                            N3Card(modifier = Modifier.testTag(ListeningTags.SUMMARY_NEXT)) {
                                Text(stringResource(R.string.listening_summary_next_title), style = MaterialTheme.typography.titleSmall)
                                Text(itemTitle(next, data.titles), style = MaterialTheme.typography.bodyLarge.japanese())
                                next.reasons.forEach { Caption("• " + reasonText(it)) }
                                OutlinedButton(
                                    onClick = { onOpenPlanItem(next) },
                                    modifier = Modifier.heightIn(min = ListeningDimens.minTouchTarget).testTag(ListeningTags.SUMMARY_NEXT_OPEN),
                                ) { Text(stringResource(R.string.plan_open)) }
                            }
                        }
                    }
                    if (data.answers.isNotEmpty()) {
                        item(key = "answers_title") { Text(stringResource(R.string.listening_summary_answers), style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() }) }
                    }
                    items(data.answers, key = { it.requestId }) { a ->
                        N3Card(modifier = Modifier.clickable { onOpenAnswer(a.requestId) }.testTag(ListeningTags.summaryAnswer(a.requestId))) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(N3Spacing.s)) {
                                Text("${a.position + 1}. ${a.type.jlptName} · ${a.title}", style = MaterialTheme.typography.bodyLarge.japanese(), modifier = Modifier.weight(1f))
                                ListeningStateBadge(if (a.correct == true) ListeningVisualState.CORRECT else ListeningVisualState.INCORRECT)
                            }
                            Caption(stringResource(if (a.helped) R.string.listening_summary_answer_helped else R.string.listening_summary_answer_open))
                        }
                    }
                }
                Surface(tonalElevation = 3.dp, shadowElevation = 3.dp, modifier = Modifier.fillMaxWidth()) {
                    Row(Modifier.padding(horizontal = N3Spacing.screen, vertical = N3Spacing.s), horizontalArrangement = Arrangement.spacedBy(N3Spacing.s)) {
                        OutlinedButton(onClick = onOverview, modifier = Modifier.weight(1f).heightIn(min = ListeningDimens.minTouchTarget).testTag(ListeningTags.SUMMARY_OVERVIEW)) {
                            Text(stringResource(R.string.listening_summary_overview))
                        }
                        Button(onClick = onDone, modifier = Modifier.weight(1f).heightIn(min = ListeningDimens.minTouchTarget).testTag(ListeningTags.SUMMARY + "_done")) {
                            Text(stringResource(R.string.listening_summary_continue))
                        }
                    }
                }
            }
        }
    }
}

/** A quiet word: finished (how many heard), or left unfinished; the conditions it was done under. */
@Composable
private fun SummaryHero(data: SessionSummaryData) {
    val s = data.summary
    val c = MaterialTheme.colorScheme
    Surface(color = c.secondaryContainer, contentColor = c.onSecondaryContainer, shape = MaterialTheme.shapes.large, modifier = Modifier.fillMaxWidth().testTag(ListeningTags.SUMMARY_HERO)) {
        Column(Modifier.padding(N3Spacing.m), verticalArrangement = Arrangement.spacedBy(N3Spacing.xs)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(N3Spacing.s)) {
                Icon(if (data.completed) ListeningVisualState.CORRECT.icon else ListeningIcons.Pause, contentDescription = null, modifier = Modifier.size(28.dp))
                Text(
                    stringResource(if (data.completed) R.string.listening_session_completed else R.string.listening_summary_unfinished),
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.semantics { heading() },
                )
            }
            Text(
                when {
                    !data.completed -> stringResource(R.string.listening_summary_unfinished_note, s.answered, s.slotCount)
                    s.answered > 0 -> stringResource(R.string.listening_summary_well_done, s.answered)
                    else -> stringResource(R.string.listening_summary_nothing_answered)
                },
                style = MaterialTheme.typography.bodyMedium,
            )
            Tag(
                stringResource(if (data.conditions == SessionConditions.EXAM) R.string.listening_conditions_exam else R.string.listening_conditions_practice),
                tone = if (data.conditions == SessionConditions.EXAM) TagTone.Accent else TagTone.Neutral,
            )
        }
    }
}

@Composable
private fun StatTile(label: String, value: String, key: String, modifier: Modifier = Modifier) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh, shape = MaterialTheme.shapes.medium, modifier = modifier.testTag(ListeningTags.SUMMARY + "_" + key)) {
        Column(Modifier.padding(N3Spacing.s), verticalArrangement = Arrangement.spacedBy(N3Spacing.xxs)) {
            Text(value, style = MaterialTheme.typography.headlineSmall)
            Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun Stat(label: String, value: String, key: String) {
    Row(Modifier.fillMaxWidth().testTag(ListeningTags.SUMMARY + "_" + key), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Text(value, style = MaterialTheme.typography.titleMedium)
    }
}
