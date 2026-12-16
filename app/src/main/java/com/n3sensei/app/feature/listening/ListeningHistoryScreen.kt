package com.n3sensei.app.feature.listening

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.n3sensei.app.R
import com.n3sensei.app.core.designsystem.component.Caption
import com.n3sensei.app.core.designsystem.component.N3Card
import com.n3sensei.app.core.designsystem.component.Tag
import com.n3sensei.app.core.designsystem.component.TagTone
import com.n3sensei.app.core.designsystem.theme.N3Spacing
import com.n3sensei.app.core.ui.state.UiState
import com.n3sensei.app.core.ui.state.UiStateContent
import com.n3sensei.app.domain.listening.ListeningMode
import com.n3sensei.app.feature.listening.ui.ListeningSectionHeader
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt

@Composable
fun ListeningHistoryScreen(
    viewModel: ListeningHistoryViewModel,
    onOpenSession: (sessionId: String) -> Unit,
    onOpenAnswer: (requestId: String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.refresh() }
    ListeningHistoryContent(state, viewModel::refresh, onOpenSession, onOpenAnswer, modifier)
}

private val dateFormat = DateTimeFormatter.ofPattern("dd/MM/yyyy")
private val timeFormat = DateTimeFormatter.ofPattern("HH:mm")

/**
 * The practice history, newest first, one header per day: what was practised (type or mode, lesson), how
 * many answers, the time and the result. An entry opens the existing session summary or answer review when
 * there is one for it; the others are not clickable. Nothing here deletes anything.
 */
@Composable
fun ListeningHistoryContent(
    state: UiState<List<HistoryDay>>,
    onRetry: () -> Unit,
    onOpenSession: (String) -> Unit,
    onOpenAnswer: (String) -> Unit,
    modifier: Modifier = Modifier,
    zone: ZoneId = ZoneId.systemDefault(),
    today: LocalDate = LocalDate.now(zone),
) {
    Column(modifier.fillMaxSize().testTag(ListeningTags.HISTORY)) {
        if (state is UiState.Loading) {
            com.n3sensei.app.feature.listening.ui.ListeningScreenSkeleton(rows = 4)
            return@Column
        }
        UiStateContent(state, onRetry = onRetry) { days ->
            if (days.isEmpty()) {
                Column(Modifier.fillMaxWidth().padding(N3Spacing.screen)) {
                    N3Card(modifier = Modifier.testTag(ListeningTags.HISTORY_EMPTY)) {
                        Text(stringResource(R.string.history_empty_title), style = MaterialTheme.typography.titleSmall)
                        Caption(stringResource(R.string.history_empty))
                    }
                }
                return@UiStateContent
            }
            LazyColumn(
                modifier = Modifier.fillMaxSize().testTag(ListeningTags.HISTORY_LIST),
                contentPadding = PaddingValues(horizontal = N3Spacing.screen, vertical = N3Spacing.m),
                verticalArrangement = Arrangement.spacedBy(N3Spacing.s),
            ) {
                days.forEach { day ->
                    item(key = "day-${day.date}", contentType = "day") {
                        val label = when (day.date) {
                            today -> stringResource(R.string.history_today)
                            today.minusDays(1) -> stringResource(R.string.history_yesterday)
                            else -> day.date.format(dateFormat)
                        }
                        Column(Modifier.testTag(ListeningTags.historyDay(day.date)).padding(top = N3Spacing.xs)) {
                            ListeningSectionHeader(label)
                            Caption(stringResource(R.string.history_day_summary, day.entries.size, practiceTime(day.entries.sumOf { it.practiceMs })))
                        }
                    }
                    items(day.entries, key = { it.key }, contentType = { "entry" }) { e -> HistoryRow(e, zone, onOpenSession, onOpenAnswer) }
                }
            }
        }
    }
}

@Composable
private fun HistoryRow(e: HistoryEntry, zone: ZoneId, onOpenSession: (String) -> Unit, onOpenAnswer: (String) -> Unit) {
    val open: (() -> Unit)? = when {
        e.opensSummary -> { { onOpenSession(e.sessionId!!) } }
        e.opensReview -> { { onOpenAnswer(e.reviewRequestId!!) } }
        else -> null
    }
    val clickable = if (open != null) Modifier.clickable(role = Role.Button, onClick = open) else Modifier
    N3Card(modifier = clickable.testTag(ListeningTags.historyEntry(e.key))) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(N3Spacing.xs)) {
            Text(historyTitle(e), style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f).semantics { heading() })
            Text(e.endedAt.atZone(zone).toLocalTime().format(timeFormat), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        e.lessonTitle?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(N3Spacing.xs)) {
            Caption(stringResource(R.string.history_answers, e.answers) + " · " + practiceTime(e.practiceMs), Modifier.weight(1f))
            if (e.graded > 0) {
                Tag(
                    stringResource(R.string.history_result, e.correct, e.graded, ((e.correct.toDouble() / e.graded) * 100).roundToInt()),
                    tone = TagTone.Info,
                    modifier = Modifier.testTag(ListeningTags.historyEntry(e.key) + "_result"),
                )
            } else {
                Tag(stringResource(R.string.history_no_grade), modifier = Modifier.testTag(ListeningTags.historyEntry(e.key) + "_result"))
            }
        }
        if (open != null) Caption(stringResource(if (e.opensSummary) R.string.history_open_summary else R.string.history_open_review))
    }
}

/** The JLPT type (one type) or "several types", or the practice mode. */
@Composable
private fun historyTitle(e: HistoryEntry): String = when (e.mode) {
    ListeningMode.EXAM -> e.types.singleOrNull()?.let { stringResource(listeningTypeLabel(it)) } ?: stringResource(R.string.history_mixed_types)
    ListeningMode.CHUNK -> stringResource(R.string.chunk_list_title)
    ListeningMode.DICTATION -> stringResource(R.string.dictation_list_title)
    ListeningMode.QUICK_RESPONSE -> stringResource(R.string.quick_title)
}
