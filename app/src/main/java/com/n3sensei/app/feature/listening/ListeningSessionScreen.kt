package com.n3sensei.app.feature.listening

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.n3sensei.app.R
import com.n3sensei.app.feature.listening.ui.ListeningDimens
import com.n3sensei.app.domain.listening.ListeningLesson
import androidx.compose.ui.unit.dp
import androidx.compose.material3.Surface
import androidx.compose.material3.IconButton
import androidx.compose.material3.Icon
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.Icons
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import com.n3sensei.app.core.designsystem.component.Caption
import com.n3sensei.app.core.designsystem.component.InfoBanner
import com.n3sensei.app.core.designsystem.component.Tag
import com.n3sensei.app.core.designsystem.component.TagTone
import com.n3sensei.app.core.designsystem.theme.N3Spacing
import com.n3sensei.app.core.designsystem.theme.japanese
import com.n3sensei.app.domain.listening.player.PlaybackSpeed
import com.n3sensei.app.domain.listening.session.SessionConditions
import com.n3sensei.app.domain.listening.session.SessionPhase

/** Learner actions of the session screen (one object keeps the content composable testable). */
data class SessionActions(
    val play: () -> Unit = {},
    val pause: () -> Unit = {},
    val replay: () -> Unit = {},
    val seekTo: (Long) -> Unit = {},
    val setSpeed: (PlaybackSpeed) -> Unit = {},
    val answerNow: () -> Unit = {},
    val select: (String) -> Unit = {},
    val showTranscript: () -> Unit = {},
    val playSegment: (String) -> Unit = {},
    val submit: () -> Unit = {},
    val retrySave: () -> Unit = {},
    val next: () -> Unit = {},
    val retryAudio: () -> Unit = {},
    val skip: () -> Unit = {},
    val exit: () -> Unit = {},
    val review: ReviewActions = ReviewActions(),
)

@Composable
fun ListeningSessionScreen(
    viewModel: ListeningSessionViewModel,
    onExit: () -> Unit,
    modifier: Modifier = Modifier,
    onFinished: (sessionId: String) -> Unit = {},
    onOpenVocabulary: (String) -> Unit = {},
    onOpenGrammar: (String) -> Unit = {},
) {
    val ui by viewModel.ui.collectAsStateWithLifecycle()
    // The session summary is its own screen: go there once the session is completed.
    val finishedId = (ui as? ListeningSessionUi.Completed)?.sessionId
    LaunchedEffect(finishedId) { finishedId?.let(onFinished) }
    // No background playback: stopping the screen pauses the audio and the response timer.
    LifecycleEventEffect(Lifecycle.Event.ON_START) { viewModel.onForeground() }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { viewModel.onBackground() }
    ListeningSessionContent(
        ui,
        SessionActions(
            play = viewModel::play, pause = viewModel::pause, replay = viewModel::replay, seekTo = viewModel::seekTo,
            setSpeed = viewModel::setSpeed, answerNow = viewModel::answerNow, select = viewModel::select,
            showTranscript = viewModel::showTranscript, playSegment = viewModel::playSegment, submit = viewModel::submit,
            retrySave = viewModel::retrySave, next = viewModel::next, retryAudio = viewModel::retryAudio, skip = viewModel::skip, exit = onExit,
            review = ReviewActions(
                playLesson = viewModel::replayAll, pause = viewModel::pause, playSegment = viewModel::playSegment,
                practiceChunks = viewModel::practiceChunks, setSpeed = viewModel::setSpeed,
                toggleReason = viewModel::toggleReason, saveWord = viewModel::saveWord,
                openVocabulary = onOpenVocabulary, openGrammar = onOpenGrammar,
            ),
        ),
        modifier,
    )
}

/**
 * The session screen for every question type: the parts are the shared components of
 * ListeningSessionComponents.kt, chosen by the type's [com.n3sensei.app.domain.listening.session.ListeningTypeSpec]
 * (situation picture, printed or spoken options, question text) and by the session conditions.
 */
@Composable
fun ListeningSessionContent(ui: ListeningSessionUi, actions: SessionActions, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxSize().testTag(ListeningTags.SESSION)) {
        when (ui) {
            ListeningSessionUi.Loading -> Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                CircularProgressIndicator()
            }
            is ListeningSessionUi.Failed -> Message(
                stringResource(
                    when (ui.reason) {
                        ListeningSessionUi.Failed.Reason.NO_LESSONS -> R.string.listening_session_no_lessons
                        ListeningSessionUi.Failed.Reason.NOT_FOUND -> R.string.listening_session_not_found
                        ListeningSessionUi.Failed.Reason.LOAD_FAILED -> R.string.listening_error
                    },
                ),
                actions.exit,
            )
            is ListeningSessionUi.Completed -> Completed(ui, actions.exit)
            is ListeningSessionUi.Active -> Active(ui, actions)
        }
    }
}

@Composable
private fun Message(text: String, onExit: () -> Unit) {
    Column(Modifier.fillMaxSize().padding(N3Spacing.screen), verticalArrangement = Arrangement.spacedBy(N3Spacing.m)) {
        Text(text, style = MaterialTheme.typography.bodyLarge)
        OutlinedButton(onClick = onExit) { Text(stringResource(R.string.listening_session_back)) }
    }
}

@Composable
private fun Completed(ui: ListeningSessionUi.Completed, onExit: () -> Unit) {
    Column(Modifier.fillMaxSize().padding(N3Spacing.screen).testTag(ListeningTags.COMPLETED), verticalArrangement = Arrangement.spacedBy(N3Spacing.m)) {
        Text(stringResource(R.string.listening_session_completed), style = MaterialTheme.typography.headlineSmall, modifier = Modifier.semantics { heading() })
        Text(stringResource(R.string.listening_session_score, ui.correct, ui.answered), style = MaterialTheme.typography.titleMedium)
        if (ui.skipped > 0) Caption(stringResource(R.string.listening_session_skipped, ui.skipped))
        if (ui.conditions == SessionConditions.EXAM) Caption(stringResource(R.string.listening_session_completed_exam))
        Button(onClick = onExit) { Text(stringResource(R.string.listening_session_back)) }
    }
}

/**
 * One practice question, the same layout for the five types: header (exit, position, conditions, progress),
 * then a scrolling body (type and difficulty, instructions, the situation picture, the player, the question
 * and its options, the transcript when the rules allow it, the feedback after the answer), then a bar with
 * the one action of the moment (check, saving, next) that sits below the content instead of over it.
 */
@Composable
private fun Active(ui: ListeningSessionUi.Active, actions: SessionActions) {
    val m = ui.machine
    Column(Modifier.fillMaxSize()) {
        SessionHeader(ui, actions.exit)
        Column(
            Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = N3Spacing.screen, vertical = N3Spacing.m),
            verticalArrangement = Arrangement.spacedBy(N3Spacing.m),
        ) {
            QuestionHeader(ui.lesson)
            InstructionCard(ui.spec, expanded = m.phase == SessionPhase.IDLE)
            if (m.conditions == SessionConditions.EXAM && !m.answered) InfoBanner(stringResource(R.string.listening_exam_rules))

            if (ui.problems.isNotEmpty()) {
                ContentProblemCard(ui.problems, actions.skip, actions.exit)
                return@Column
            }
            if (ui.spec.showsSituation) SituationCard(ui.imageUri, ui.imageAlt, ui.lesson.situationVi)

            if (m.phase == SessionPhase.REVIEW) {
                // The options with their result (icon + label), then the feedback of the review.
                QuestionCard(ui, actions)
                AnswerReview(ui.review(), actions.review)
                return@Column
            }
            PlayerCard(ui, actions)
            QuestionCard(ui, actions)
            TranscriptCard(ui, actions)
        }
        if (ui.problems.isEmpty()) ActionBar(ui, actions)
    }
}

/** Exit, "Bài n/N", practice or test conditions, and the session progress. Not scrolled away. */
@Composable
private fun SessionHeader(ui: ListeningSessionUi.Active, onExit: () -> Unit) {
    val m = ui.machine
    Column(Modifier.fillMaxWidth().padding(start = N3Spacing.xs, end = N3Spacing.screen, top = N3Spacing.xs, bottom = N3Spacing.xs)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(N3Spacing.xs)) {
            IconButton(onClick = onExit, modifier = Modifier.size(ListeningDimens.minTouchTarget).testTag(ListeningTags.EXIT)) {
                Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.listening_session_exit))
            }
            Text(
                stringResource(R.string.listening_session_position, m.slotIndex + 1, m.slotCount),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.weight(1f).testTag(ListeningTags.SESSION_POSITION),
            )
            Tag(
                stringResource(if (m.conditions == SessionConditions.EXAM) R.string.listening_conditions_exam else R.string.listening_conditions_practice),
                tone = if (m.conditions == SessionConditions.EXAM) TagTone.Accent else TagTone.Neutral,
            )
        }
        LinearProgressIndicator(
            progress = { (m.slotIndex + if (m.answered) 1 else 0).toFloat() / m.slotCount.coerceAtLeast(1) },
            modifier = Modifier.fillMaxWidth().padding(start = N3Spacing.s, top = N3Spacing.xs).testTag(ListeningTags.SESSION_PROGRESS),
        )
    }
}

/** 課題理解 · the Vietnamese type name · the lesson's difficulty, then its title. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun QuestionHeader(lesson: ListeningLesson) {
    Column(verticalArrangement = Arrangement.spacedBy(N3Spacing.xs), modifier = Modifier.testTag(ListeningTags.QUESTION_HEADER)) {
        Text(lesson.questionType.jlptName, style = MaterialTheme.typography.titleLarge.japanese(), modifier = Modifier.semantics { heading() })
        FlowRow(horizontalArrangement = Arrangement.spacedBy(N3Spacing.xs), verticalArrangement = Arrangement.spacedBy(N3Spacing.xs)) {
            Tag(stringResource(listeningTypeLabel(lesson.questionType)))
            Tag(stringResource(R.string.listening_ui_difficulty, lesson.difficulty, 5), modifier = Modifier.testTag(ListeningTags.DIFFICULTY))
        }
        Text(lesson.title, style = MaterialTheme.typography.bodyLarge.japanese())
    }
}

/**
 * The one action of the moment, below the scrolling content (never over it): check the answer, the
 * saving state (or retry), next question. Nothing while listening.
 */
@Composable
private fun ActionBar(ui: ListeningSessionUi.Active, actions: SessionActions) {
    val m = ui.machine
    if (m.phase != SessionPhase.ANSWERING && m.phase != SessionPhase.SUBMITTED && m.phase != SessionPhase.REVIEW) return
    Surface(tonalElevation = 2.dp, modifier = Modifier.fillMaxWidth().testTag(ListeningTags.ACTION_BAR)) {
        Column(Modifier.padding(horizontal = N3Spacing.screen, vertical = N3Spacing.s), verticalArrangement = Arrangement.spacedBy(N3Spacing.xs)) {
            when (m.phase) {
                SessionPhase.ANSWERING -> {
                    if (m.progress.selectedOptionId == null) Caption(stringResource(R.string.listening_choose_option))
                    Button(
                        onClick = actions.submit, enabled = m.progress.selectedOptionId != null,
                        modifier = Modifier.fillMaxWidth().heightIn(min = ListeningDimens.minTouchTarget).testTag(ListeningTags.SUBMIT),
                    ) { Text(stringResource(R.string.listening_submit)) }
                }
                SessionPhase.SUBMITTED -> if (m.progress.saveFailed) {
                    Text(stringResource(R.string.listening_save_failed), color = MaterialTheme.colorScheme.error)
                    OutlinedButton(onClick = actions.retrySave, modifier = Modifier.fillMaxWidth().heightIn(min = ListeningDimens.minTouchTarget)) {
                        Text(stringResource(R.string.listening_retry))
                    }
                } else {
                    Caption(stringResource(R.string.listening_saving))
                }
                else -> Button(
                    onClick = actions.next,
                    modifier = Modifier.fillMaxWidth().heightIn(min = ListeningDimens.minTouchTarget).testTag(ListeningTags.NEXT),
                ) { Text(stringResource(if (m.slotIndex + 1 >= m.slotCount) R.string.listening_finish else R.string.listening_next)) }
            }
        }
    }
}
