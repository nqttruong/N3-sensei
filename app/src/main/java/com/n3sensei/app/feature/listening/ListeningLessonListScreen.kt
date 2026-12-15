package com.n3sensei.app.feature.listening

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.n3sensei.app.R
import com.n3sensei.app.core.designsystem.component.Caption
import com.n3sensei.app.core.designsystem.component.N3Card
import com.n3sensei.app.core.designsystem.component.Tag
import com.n3sensei.app.core.designsystem.theme.N3SenseiTheme
import com.n3sensei.app.core.designsystem.theme.N3Spacing
import com.n3sensei.app.core.designsystem.theme.japanese
import com.n3sensei.app.core.ui.state.ErrorContent
import com.n3sensei.app.core.ui.state.UiState
import com.n3sensei.app.core.ui.state.UiStateContent
import com.n3sensei.app.domain.listening.ContentReviewStatus
import com.n3sensei.app.domain.listening.ListeningLessonSummary
import com.n3sensei.app.domain.listening.ListeningQuestionType
import com.n3sensei.app.domain.listening.session.DifficultyBand
import com.n3sensei.app.domain.listening.session.LessonProblem
import com.n3sensei.app.domain.listening.session.SessionConditions
import com.n3sensei.app.domain.listening.session.SessionSetup

@Composable
fun ListeningLessonListScreen(
    viewModel: ListeningLessonListViewModel,
    onStart: (lessonId: String?, setup: SessionSetup) -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val setup by viewModel.setup.collectAsStateWithLifecycle()
    val mockPacks by viewModel.mockPackIds.collectAsStateWithLifecycle()
    val unavailable by viewModel.unavailable.collectAsStateWithLifecycle()
    ListeningLessonListContent(viewModel.type, state, viewModel::retry, modifier, setup, viewModel::updateSetup, onStart, mockPacks, unavailable)
}

/**
 * The installed lessons of one question type, and the session setup: difficulty, topic, number of
 * questions and conditions (practice: replays, slower speeds, transcript; test conditions: heard
 * once, no help). One lesson can also be started on its own.
 */
@Composable
fun ListeningLessonListContent(
    type: ListeningQuestionType?,
    state: UiState<List<ListeningLessonSummary>>,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
    setup: SessionSetup = SessionSetup(),
    onSetup: (SessionSetup) -> Unit = {},
    onStart: (lessonId: String?, setup: SessionSetup) -> Unit = { _, _ -> },
    mockPackIds: Set<String> = emptySet(),
    unavailable: Map<String, List<LessonProblem>> = emptyMap(),
) {
    Column(modifier.fillMaxSize().testTag(ListeningTags.LESSONS)) {
        when (state) {
            is UiState.Error -> ErrorContent(onRetry = onRetry, message = stringResource(R.string.listening_error))
            else -> UiStateContent(
                state,
                emptyMessage = stringResource(R.string.listening_type_empty),
                notFoundMessage = stringResource(R.string.listening_type_unknown),
                onRetry = onRetry,
            ) { lessons -> LessonList(checkNotNull(type), lessons, setup, onSetup, onStart, mockPackIds, unavailable) }
        }
    }
}

@Composable
private fun LessonList(
    type: ListeningQuestionType,
    lessons: List<ListeningLessonSummary>,
    setup: SessionSetup,
    onSetup: (SessionSetup) -> Unit,
    onStart: (String?, SessionSetup) -> Unit,
    mockPackIds: Set<String>,
    unavailable: Map<String, List<LessonProblem>>,
) {
    // A session takes only lessons that can be practised; the others are listed with why, without a start button.
    val ready = lessons.filter { it.id !in unavailable }
    val selected = setup.select(ready)
    val shown = setup.copy(count = null).select(lessons)
    LazyColumn(
        contentPadding = PaddingValues(horizontal = N3Spacing.screen, vertical = N3Spacing.m),
        verticalArrangement = Arrangement.spacedBy(N3Spacing.m),
    ) {
        item(key = "header") {
            Column(verticalArrangement = Arrangement.spacedBy(N3Spacing.s)) {
                Text(type.jlptName, style = MaterialTheme.typography.headlineSmall.japanese(), modifier = Modifier.semantics { heading() })
                Caption(stringResource(listeningTypeLabel(type)))
                Caption(stringResource(instructionRes(type)))
            }
        }
        item(key = "setup") { SetupCard(ready, setup, onSetup, selected.size) { onStart(null, setup) } }
        if (shown.isEmpty()) {
            item(key = "none") { Caption(stringResource(R.string.listening_setup_no_match)) }
        }
        items(shown, key = { it.id }) { lesson -> LessonCard(lesson, mockAudio = lesson.packId in mockPackIds, problems = unavailable[lesson.id].orEmpty()) { onStart(lesson.id, setup.copy(conditions = it)) } }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SetupCard(lessons: List<ListeningLessonSummary>, setup: SessionSetup, onSetup: (SessionSetup) -> Unit, count: Int, onStart: () -> Unit) {
    N3Card(modifier = Modifier.testTag(ListeningTags.SETUP)) {
        Text(stringResource(R.string.listening_setup_title), style = MaterialTheme.typography.titleMedium)

        Caption(stringResource(R.string.listening_setup_conditions))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(N3Spacing.xs)) {
            SessionConditions.entries.forEach { c ->
                FilterChip(
                    selected = setup.conditions == c, onClick = { onSetup(setup.copy(conditions = c)) },
                    label = { Text(stringResource(if (c == SessionConditions.EXAM) R.string.listening_conditions_exam else R.string.listening_conditions_practice)) },
                    modifier = Modifier.testTag(ListeningTags.conditions(c)),
                )
            }
        }
        Caption(stringResource(if (setup.conditions == SessionConditions.EXAM) R.string.listening_conditions_exam_explained else R.string.listening_conditions_practice_explained))

        Caption(stringResource(R.string.listening_setup_difficulty))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(N3Spacing.xs)) {
            DifficultyBand.entries.forEach { d ->
                FilterChip(
                    selected = setup.difficulty == d, onClick = { onSetup(setup.copy(difficulty = d)) },
                    label = { Text(stringResource(difficultyRes(d))) },
                    modifier = Modifier.testTag(ListeningTags.difficulty(d)),
                )
            }
        }

        val topics = lessons.map { it.topic }.distinct().sorted()
        if (topics.size > 1) {
            Caption(stringResource(R.string.listening_setup_topic))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(N3Spacing.xs)) {
                FilterChip(selected = setup.topic == null, onClick = { onSetup(setup.copy(topic = null)) }, label = { Text(stringResource(R.string.listening_setup_all)) })
                topics.forEach { t ->
                    FilterChip(
                        selected = setup.topic == t, onClick = { onSetup(setup.copy(topic = t)) },
                        label = { Text(topicLabel(t)) },
                        modifier = Modifier.testTag(ListeningTags.topic(t)),
                    )
                }
            }
        }

        Caption(stringResource(R.string.listening_setup_count))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(N3Spacing.xs)) {
            (SessionSetup.COUNTS + listOf<Int?>(null)).forEach { n ->
                FilterChip(
                    selected = setup.count == n, onClick = { onSetup(setup.copy(count = n)) },
                    label = { Text(if (n == null) stringResource(R.string.listening_setup_all) else n.toString()) },
                    modifier = Modifier.testTag(ListeningTags.count(n)),
                )
            }
        }

        Button(onClick = onStart, enabled = count > 0, modifier = Modifier.testTag(ListeningTags.START)) {
            Text(if (count > 0) stringResource(R.string.listening_setup_start, count) else stringResource(R.string.listening_setup_no_match))
        }
    }
}

internal fun difficultyRes(d: DifficultyBand) = when (d) {
    DifficultyBand.ALL -> R.string.listening_setup_all
    DifficultyBand.EASY -> R.string.listening_difficulty_easy
    DifficultyBand.MEDIUM -> R.string.listening_difficulty_medium
    DifficultyBand.HARD -> R.string.listening_difficulty_hard
}

/** Known topic ids of the content pipeline in Vietnamese; any other id is shown as written. */
@Composable
internal fun topicLabel(topic: String): String = topicLabelRes(topic)?.let { stringResource(it) } ?: topic

/** The Vietnamese label of a known topic id, null for any other (shown as written). */
internal fun topicLabelRes(topic: String): Int? = when (topic) {
    "work", "office" -> R.string.listening_topic_work
    "school" -> R.string.listening_topic_school
    "transport" -> R.string.listening_topic_transport
    "daily-life" -> R.string.listening_topic_daily
    "housing" -> R.string.listening_topic_housing
    "community" -> R.string.listening_topic_community
    "shop", "shopping" -> R.string.listening_topic_shopping
    "health" -> R.string.listening_topic_health
    "hobby-event" -> R.string.listening_topic_hobby_event
    "travel" -> R.string.listening_topic_travel
    "home" -> R.string.listening_topic_home
    "library" -> R.string.listening_topic_library
    "public-place" -> R.string.listening_topic_public_place
    "appointment" -> R.string.listening_topic_appointment
    "leisure" -> R.string.listening_topic_leisure
    "environment" -> R.string.listening_topic_environment
    "study" -> R.string.listening_topic_study
    "health-habits" -> R.string.listening_topic_health_habits
    "restaurant" -> R.string.listening_topic_restaurant
    else -> null
}

@Composable
private fun LessonCard(lesson: ListeningLessonSummary, mockAudio: Boolean, problems: List<LessonProblem>, onStart: (SessionConditions) -> Unit) {
    N3Card(modifier = Modifier.testTag(ListeningTags.lesson(lesson.id))) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(lesson.title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            if (lesson.reviewStatus != ContentReviewStatus.APPROVED) Tag(stringResource(R.string.listening_lesson_unreviewed))
        }
        // Same drafts can exist with mock tones and with a real voice: say which one this is.
        if (mockAudio) Caption(stringResource(R.string.listening_mock_audio), Modifier.testTag(ListeningTags.MOCK_AUDIO))
        Caption(stringResource(R.string.listening_lesson_meta, lesson.difficulty, formatDuration(lesson.durationMs), lesson.questionCount) + " · " + topicLabel(lesson.topic))
        if (problems.isNotEmpty()) {
            val reasons = problems.map { stringResource(problemRes(it)) }
            Text(
                stringResource(R.string.listening_lesson_unavailable, reasons.joinToString(" ")),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error,
                modifier = Modifier.testTag(ListeningTags.lessonUnavailable(lesson.id)),
            )
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(N3Spacing.s)) {
                TextButton(onClick = { onStart(SessionConditions.PRACTICE) }, modifier = Modifier.testTag(ListeningTags.lessonStart(lesson.id))) {
                    Text(stringResource(R.string.listening_start_practice))
                }
                TextButton(onClick = { onStart(SessionConditions.EXAM) }) { Text(stringResource(R.string.listening_start_exam)) }
            }
        }
    }
}

/** m:ss */
internal fun formatDuration(ms: Long): String {
    val seconds = (ms + 500) / 1000
    return "%d:%02d".format(seconds / 60, seconds % 60)
}

@Preview(showBackground = true)
@Composable
private fun ListeningLessonListPreview() = N3SenseiTheme {
    ListeningLessonListContent(
        ListeningQuestionType.TASK_BASED,
        UiState.Success(listOf(ListeningLessonSummary("a", "p", 1, ListeningQuestionType.TASK_BASED, 2, "office", "Chuẩn bị tài liệu họp", 32_000, 1, ContentReviewStatus.DRAFT, "h"))),
        {},
    )
}
