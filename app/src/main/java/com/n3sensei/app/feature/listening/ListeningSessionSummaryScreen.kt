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
)

/**
 * The summary of one session, from what was stored only: first-attempt accuracy, completed questions,
 * help used, foreground practice time and the learner's own difficulty reasons. No inferred weakness
 * and no recommendation (the adaptive engine does not exist yet).
 */
class ListeningSessionSummaryViewModel(
    private val sessionId: String,
    private val content: ListeningContentRepository,
    private val progress: ListeningProgressRepository,
    private val selfReports: ListeningSelfReportRepository?,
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
                    UiState.Success(SessionSummaryData(summary, SessionConditions.fromOptions(session.options), answers))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                UiState.Error(e)
            }
        }
    }
}

@Composable
fun ListeningSessionSummaryScreen(
    viewModel: ListeningSessionSummaryViewModel,
    onOpenAnswer: (requestId: String) -> Unit,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_RESUME) { viewModel.load() }
    ListeningSessionSummaryContent(state, viewModel::load, onOpenAnswer, onDone, modifier)
}

private fun percent(v: Double?) = v?.let { "${(it * 100).roundToInt()}%" } ?: "—"

private fun minutes(ms: Long): String {
    val s = (ms + 500) / 1000
    return "%d:%02d".format(s / 60, s % 60)
}

@Composable
fun ListeningSessionSummaryContent(
    state: UiState<SessionSummaryData>,
    onRetry: () -> Unit,
    onOpenAnswer: (String) -> Unit,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier.fillMaxSize().testTag(ListeningTags.SUMMARY)) {
        UiStateContent(state, notFoundMessage = stringResource(R.string.listening_summary_not_found), onRetry = onRetry) { data ->
            val s = data.summary
            LazyColumn(
                contentPadding = PaddingValues(horizontal = N3Spacing.screen, vertical = N3Spacing.m),
                verticalArrangement = Arrangement.spacedBy(N3Spacing.m),
            ) {
                item(key = "head") {
                    Column(verticalArrangement = Arrangement.spacedBy(N3Spacing.s)) {
                        Text(stringResource(R.string.listening_session_completed), style = MaterialTheme.typography.headlineSmall, modifier = Modifier.semantics { heading() })
                        Tag(
                            stringResource(if (data.conditions == SessionConditions.EXAM) R.string.listening_conditions_exam else R.string.listening_conditions_practice),
                            tone = if (data.conditions == SessionConditions.EXAM) TagTone.Accent else TagTone.Neutral,
                        )
                    }
                }
                item(key = "numbers") {
                    N3Card {
                        Stat(stringResource(R.string.listening_summary_completed), stringResource(R.string.listening_summary_of, s.answered, s.slotCount), "completed")
                        Stat(
                            stringResource(R.string.listening_summary_first_accuracy),
                            if (s.firstAttempts == 0) "—" else "${percent(s.firstAttemptAccuracy)} (${s.firstAttemptsCorrect}/${s.firstAttempts})",
                            "first_accuracy",
                        )
                        if (s.firstAttempts == 0 && s.answered > 0) Caption(stringResource(R.string.listening_summary_no_first_attempt))
                        Stat(stringResource(R.string.listening_summary_accuracy), "${percent(s.accuracy)} (${s.correct}/${s.answered})", "accuracy")
                        Stat(stringResource(R.string.listening_summary_time), minutes(s.practiceMs), "time")
                        Caption(stringResource(R.string.listening_summary_time_note))
                        if (s.skipped > 0) Caption(stringResource(R.string.listening_session_skipped, s.skipped))
                        if (s.unavailable > 0) Caption(stringResource(R.string.listening_summary_unavailable, s.unavailable))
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
                if (data.answers.isNotEmpty()) {
                    item(key = "answers_title") { Text(stringResource(R.string.listening_summary_answers), style = MaterialTheme.typography.titleMedium) }
                }
                items(data.answers, key = { it.requestId }) { a ->
                    N3Card(modifier = Modifier.clickable { onOpenAnswer(a.requestId) }.testTag(ListeningTags.summaryAnswer(a.requestId))) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(N3Spacing.s)) {
                            Text("${a.position + 1}. ${a.type.jlptName} · ${a.title}", style = MaterialTheme.typography.bodyLarge.japanese(), modifier = Modifier.weight(1f))
                            Tag(
                                stringResource(if (a.correct == true) R.string.listening_result_correct else R.string.listening_result_wrong),
                                tone = if (a.correct == true) TagTone.Accent else TagTone.Neutral,
                            )
                        }
                        Caption(stringResource(if (a.helped) R.string.listening_summary_answer_helped else R.string.listening_summary_answer_open))
                    }
                }
                item(key = "done") {
                    Button(onClick = onDone, modifier = Modifier.fillMaxWidth().testTag(ListeningTags.SUMMARY + "_done")) { Text(stringResource(R.string.listening_summary_done)) }
                }
            }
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
