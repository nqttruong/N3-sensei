package com.n3sensei.app.feature.listening

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.n3sensei.app.R
import com.n3sensei.app.feature.listening.ui.SpeedMenu
import com.n3sensei.app.feature.listening.ui.ListeningVisualState
import com.n3sensei.app.feature.listening.ui.ListeningTheme
import com.n3sensei.app.feature.listening.ui.ListeningStateBadge
import com.n3sensei.app.feature.listening.ui.ListeningPlaybackStatus
import com.n3sensei.app.feature.listening.ui.ListeningPlayPauseButton
import com.n3sensei.app.feature.listening.ui.ListeningIcons
import com.n3sensei.app.feature.listening.ui.ListeningDimens
import com.n3sensei.app.feature.listening.ui.ListeningAudioTags
import com.n3sensei.app.feature.listening.ui.ListeningAnswerState
import com.n3sensei.app.feature.listening.ui.ListeningAnswerOption
import com.n3sensei.app.domain.listening.session.PlannedClip
import com.n3sensei.app.domain.listening.player.PlaybackState
import androidx.compose.ui.unit.dp
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.Alignment
import androidx.compose.material3.Surface
import androidx.compose.material3.Icon
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.Icons
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.Spacer
import com.n3sensei.app.core.designsystem.component.CardTone
import com.n3sensei.app.core.designsystem.component.Caption
import com.n3sensei.app.domain.listening.player.PlaybackStatus
import com.n3sensei.app.core.designsystem.component.InfoBanner
import com.n3sensei.app.core.designsystem.component.N3Card
import com.n3sensei.app.core.designsystem.component.Tag
import com.n3sensei.app.core.designsystem.component.TagTone
import com.n3sensei.app.core.designsystem.theme.N3Spacing
import com.n3sensei.app.core.designsystem.theme.japanese
import com.n3sensei.app.core.designsystem.theme.japaneseText
import com.n3sensei.app.core.ui.state.LoadingContent
import com.n3sensei.app.domain.listening.ListeningOption
import com.n3sensei.app.domain.listening.session.SessionPhase
import kotlin.math.ceil

data class QuickResponseActions(
    val play: () -> Unit = {},
    val replay: () -> Unit = {},
    val pauseSession: () -> Unit = {},
    val resumeSession: () -> Unit = {},
    val setSpeed: (com.n3sensei.app.domain.listening.player.PlaybackSpeed) -> Unit = {},
    val select: (String) -> Unit = {},
    val submit: () -> Unit = {},
    val next: () -> Unit = {},
    val retrySave: () -> Unit = {},
    val playSegment: (String) -> Unit = {},
    val pauseAudio: () -> Unit = {},
    val skip: () -> Unit = {},
    val newSession: () -> Unit = {},
    val back: () -> Unit = {},
)

@Composable
fun QuickResponseScreen(viewModel: QuickResponseViewModel, onNewSession: () -> Unit, onBack: () -> Unit, modifier: Modifier = Modifier) {
    val ui by viewModel.ui.collectAsStateWithLifecycle()
    LifecycleEventEffect(Lifecycle.Event.ON_START) { viewModel.onForeground() }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { viewModel.onBackground() }
    QuickResponseContent(
        ui,
        QuickResponseActions(
            play = viewModel::play, replay = viewModel::replay, pauseSession = viewModel::pauseSession, resumeSession = viewModel::resumeSession,
            setSpeed = viewModel::setSpeed, select = viewModel::select, submit = viewModel::submit, next = viewModel::next,
            retrySave = viewModel::retrySave, playSegment = viewModel::playSegment, pauseAudio = viewModel::pause, skip = viewModel::skip,
            newSession = onNewSession, back = onBack,
        ),
        modifier,
    )
}

@Composable
fun QuickResponseContent(ui: QuickResponseUi, actions: QuickResponseActions, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxSize().testTag(ListeningTags.QUICK_SESSION)) {
        when (ui) {
            QuickResponseUi.Loading -> com.n3sensei.app.feature.listening.ui.ListeningScreenSkeleton()
            is QuickResponseUi.Failed -> Column(Modifier.padding(N3Spacing.screen), verticalArrangement = Arrangement.spacedBy(N3Spacing.m)) {
                Text(
                    stringResource(
                        when (ui.reason) {
                            QuickResponseUi.Failed.Reason.NO_LESSONS -> R.string.quick_failed_no_lines
                            QuickResponseUi.Failed.Reason.NOT_FOUND -> R.string.quick_failed_not_found
                            QuickResponseUi.Failed.Reason.LOAD_FAILED -> R.string.quick_failed_load
                        },
                    ),
                )
                BackButton(actions.back)
            }
            is QuickResponseUi.Active -> Active(ui, actions)
            is QuickResponseUi.Completed -> Completed(ui, actions)
        }
    }
}

@Composable
private fun Active(ui: QuickResponseUi.Active, actions: QuickResponseActions) {
    val m = ui.machine
    Column(Modifier.fillMaxSize()) {
        QuickHeader(ui)
        Column(
            Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = N3Spacing.screen, vertical = N3Spacing.m),
            verticalArrangement = Arrangement.spacedBy(N3Spacing.m),
        ) {
            if (ui.unusable) {
                N3Card(modifier = Modifier.testTag(ListeningTags.CONTENT_PROBLEM)) {
                    Text(stringResource(R.string.quick_unusable))
                    ui.problems.forEach { Caption("• " + stringResource(problemRes(it))) }
                    if (ui.playback.status == PlaybackStatus.ERROR) AudioErrorText(ui.playback)
                    OutlinedButton(onClick = actions.skip, modifier = Modifier.heightIn(min = ListeningDimens.minTouchTarget).testTag(ListeningTags.QUICK_SKIP)) { Text(stringResource(R.string.quick_skip)) }
                }
                return@Column
            }
            if (ui.learnerPaused) {
                N3Card(tone = CardTone.Default, modifier = Modifier.testTag(ListeningTags.QUICK_PAUSED)) {
                    Text(stringResource(R.string.quick_paused), style = MaterialTheme.typography.titleSmall)
                    Caption(stringResource(if (ui.timeLimitMs != null) R.string.quick_paused_challenge else R.string.quick_paused_note))
                    Button(onClick = actions.resumeSession, modifier = Modifier.heightIn(min = ListeningDimens.minTouchTarget).testTag(ListeningTags.QUICK_RESUME_SESSION)) { Text(stringResource(R.string.quick_resume_session)) }
                }
                return@Column
            }
            if (!m.answered) {
                AudioCard(ui, actions)
                OptionsCard(ui, actions)
            } else {
                ReviewBlock(ui, actions)
            }
        }
        if (!ui.unusable && !ui.learnerPaused) QuickActionBar(ui, actions)
    }
}

/** Line n of N, the question type and the mode, and how far the session is. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun QuickHeader(ui: QuickResponseUi.Active) {
    val m = ui.machine
    Column(Modifier.fillMaxWidth().padding(start = N3Spacing.screen, end = N3Spacing.screen, top = N3Spacing.s, bottom = N3Spacing.xs), verticalArrangement = Arrangement.spacedBy(N3Spacing.xs)) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(N3Spacing.s), verticalArrangement = Arrangement.spacedBy(N3Spacing.xs)) {
            Text(
                stringResource(R.string.quick_progress, m.slotIndex + 1, m.slotCount),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.semantics { heading() }.testTag(ListeningTags.QUICK_PROGRESS),
            )
            Tag(stringResource(R.string.listening_type_quick_response), modifier = Modifier.testTag(ListeningTags.QUICK_TYPE))
            Tag(stringResource(modeRes(ui.mode)), tone = if (ui.mode.timed) TagTone.Accent else TagTone.Neutral)
        }
        LinearProgressIndicator(progress = { (m.slotIndex + if (m.answered) 1f else 0f) / m.slotCount.coerceAtLeast(1) }, modifier = Modifier.fillMaxWidth())
        if (ui.missing > 0 && m.slotIndex == 0) Caption(stringResource(R.string.quick_session_short, m.slotCount, ui.missing))
    }
}

/**
 * The line and the spoken options, played in the engine's order: one big control (play / pause the session /
 * go on), the order of what is read (line, then each option) with the clip now, listens, speed when the mode
 * allows it, and the real time limit of CHALLENGE (from the view model's timer; nothing is counted here).
 */
@Composable
private fun AudioCard(ui: QuickResponseUi.Active, actions: QuickResponseActions) {
    val m = ui.machine
    val lessonPlayback = if (ui.playingSegment == null) ui.playback else PlaybackState()
    N3Card(modifier = Modifier.testTag(ListeningTags.QUICK_AUDIO)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.quick_audio_title), style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
            if (m.phase == SessionPhase.PLAYING) ListeningPlaybackStatus(lessonPlayback)
        }
        PlaySequence(ui)
        if (m.phase == SessionPhase.PLAYING) PlaybackProgress(lessonPlayback)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(N3Spacing.s, Alignment.CenterHorizontally)) {
            when (m.phase) {
                SessionPhase.IDLE, SessionPhase.PLAYING -> {
                    val loadingPlays = m.phase == SessionPhase.PLAYING
                    val status = lessonPlayback.status
                    val playing = status == PlaybackStatus.PLAYING || (loadingPlays && status == PlaybackStatus.LOADING)
                    ListeningPlayPauseButton(
                        status = status,
                        onPlay = actions.play,
                        onPause = actions.pauseSession,
                        tag = if (playing) ListeningTags.QUICK_PAUSE else ListeningTags.QUICK_PLAY,
                        playLabel = stringResource(if (m.phase == SessionPhase.PLAYING) R.string.quick_continue else R.string.quick_play),
                        loadingPlays = loadingPlays,
                    )
                }
                SessionPhase.ANSWERING -> {
                    if (m.canReplay) {
                        FilledTonalButton(onClick = actions.replay, modifier = Modifier.heightIn(min = ListeningDimens.minTouchTarget).testTag(ListeningTags.QUICK_REPLAY)) {
                            Icon(ListeningIcons.Replay, contentDescription = null, modifier = Modifier.size(ListeningDimens.stateIcon))
                            Spacer(Modifier.size(N3Spacing.xs))
                            Text(stringResource(R.string.quick_replay))
                        }
                    }
                    OutlinedButton(onClick = actions.pauseSession, modifier = Modifier.heightIn(min = ListeningDimens.minTouchTarget).testTag(ListeningTags.QUICK_PAUSE)) {
                        Icon(ListeningIcons.Pause, contentDescription = null, modifier = Modifier.size(ListeningDimens.stateIcon))
                        Spacer(Modifier.size(N3Spacing.xs))
                        Text(stringResource(R.string.quick_pause))
                    }
                }
                else -> Unit
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            val max = m.rules.maxListens
            Text(
                if (max == null) stringResource(R.string.quick_listens, m.progress.listenCount) else stringResource(R.string.quick_listens_left, m.progress.listenCount, max),
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.weight(1f).testTag(ListeningTags.QUICK_LISTENS),
            )
            val speeds = m.rules.speeds.sortedBy { it.factor }
            if (speeds.size > 1) SpeedMenu(m.speed, speeds, actions.setSpeed, quickAudioTags)
        }
        val status = when {
            m.phase == SessionPhase.PLAYING && ui.speakingOptionId != null -> stringResource(R.string.quick_status_option, ui.speakingOptionId!!)
            m.phase == SessionPhase.PLAYING -> stringResource(R.string.quick_status_line)
            m.phase == SessionPhase.ANSWERING && ui.timeLimitMs != null -> null
            m.phase == SessionPhase.ANSWERING && ui.mode.timed -> stringResource(R.string.quick_status_choose_timed)
            m.phase == SessionPhase.ANSWERING -> stringResource(R.string.quick_status_choose_untimed)
            else -> null
        }
        status?.let { Caption(it, Modifier.semantics { liveRegion = LiveRegionMode.Polite }) }
        TimeLimit(ui)
    }
}

private val quickAudioTags = ListeningAudioTags(speedItem = { ListeningTags.speed(it) })

/**
 * What the engine reads, in order: the line (its clips together), then each spoken option. Done / now / to
 * come from the player's current clip in the lesson queue; words and icons, not colour alone.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PlaySequence(ui: QuickResponseUi.Active) {
    val m = ui.machine
    val steps = sequenceSteps(ui.plan)
    if (steps.size < 2) return
    val playingIndex = if (m.phase == SessionPhase.PLAYING && ui.playingSegment == null && ui.playback.itemId != null) ui.playback.itemIndex else null
    val current = playingIndex?.let { i -> steps.indexOfFirst { i in it.clips } }?.takeIf { it >= 0 }
    val allDone = m.phase == SessionPhase.ANSWERING || m.answered
    val doneLabel = stringResource(R.string.chunk_stepper_done)
    val nowLabel = stringResource(R.string.listening_visual_playing)
    val nextLabel = stringResource(R.string.chunk_stepper_next)
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(N3Spacing.xs),
        verticalArrangement = Arrangement.spacedBy(N3Spacing.xs),
        modifier = Modifier.testTag(ListeningTags.QUICK_SEQUENCE),
    ) {
        steps.forEachIndexed { i, step ->
            val done = allDone || (current != null && i < current) || (current == null && playingIndex != null && step.clips.last < playingIndex)
            val now = i == current
            val colors = MaterialTheme.colorScheme
            val c = ListeningTheme.colors
            Surface(
                shape = MaterialTheme.shapes.small,
                color = when {
                    now -> c.audioPlaying.container
                    done -> colors.secondaryContainer
                    else -> colors.surfaceContainerHigh
                },
                contentColor = when {
                    now -> c.audioPlaying.content
                    done -> colors.onSecondaryContainer
                    else -> colors.onSurfaceVariant
                },
                modifier = Modifier.testTag(ListeningTags.quickSequence(i)).semantics(mergeDescendants = true) {
                    stateDescription = when {
                        now -> nowLabel
                        done -> doneLabel
                        else -> nextLabel
                    }
                },
            ) {
                Row(Modifier.padding(horizontal = N3Spacing.s, vertical = N3Spacing.xs), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(N3Spacing.xxs)) {
                    when {
                        now -> Icon(ListeningIcons.Playing, contentDescription = null, modifier = Modifier.size(16.dp))
                        done -> Icon(Icons.Filled.Check, contentDescription = null, modifier = Modifier.size(16.dp))
                    }
                    Text(
                        if (step.optionId == null) stringResource(R.string.quick_sequence_line) else stringResource(R.string.quick_option_number, step.optionId),
                        style = MaterialTheme.typography.labelLarge,
                    )
                }
            }
        }
    }
}

/** One step of the reading order: the line (all its clips) or one option; [clips] index the lesson queue. */
internal data class SequenceStep(val optionId: String?, val clips: IntRange)

internal fun sequenceSteps(plan: List<PlannedClip>): List<SequenceStep> {
    val out = mutableListOf<SequenceStep>()
    plan.forEachIndexed { i, clip ->
        val last = out.lastOrNull()
        if (last != null && last.optionId == clip.optionId) out[out.lastIndex] = last.copy(clips = last.clips.first..i)
        else out += SequenceStep(clip.optionId, i..i)
    }
    return out
}

/** CHALLENGE: the seconds left, from the view model's real timer; before answering, the limit to expect. */
@Composable
private fun TimeLimit(ui: QuickResponseUi.Active) {
    val limit = ui.timeLimitMs ?: return
    val left = ui.remainingMs
    if (left != null) {
        val urgent = left <= limit * 0.3
        val color = if (urgent) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(N3Spacing.xs)) {
            Icon(ListeningIcons.Timer, contentDescription = null, tint = color, modifier = Modifier.size(ListeningDimens.stateIcon))
            Text(
                stringResource(R.string.quick_time_left, ceil(left / 1000.0).toInt()),
                style = MaterialTheme.typography.titleMedium,
                color = color,
                modifier = Modifier.testTag(ListeningTags.QUICK_COUNTDOWN),
            )
        }
        LinearProgressIndicator(progress = { left.toFloat() / limit }, color = color, modifier = Modifier.fillMaxWidth())
    } else if (ui.machine.phase != SessionPhase.ANSWERING) {
        Caption(stringResource(R.string.quick_limit_note, seconds(limit)))
    }
}

/**
 * The options with the shared answer component: number, text when the mode prints it (else "Phương án n"),
 * chosen, being read. The listen button sits outside the option, so playing never chooses; it is offered
 * only where the engine plays an option on its own (unlimited listens, while answering).
 */
@Composable
private fun OptionsCard(ui: QuickResponseUi.Active, actions: QuickResponseActions) {
    val m = ui.machine
    val q = ui.lesson.questions.first()
    N3Card(modifier = Modifier.testTag(ListeningTags.QUICK_OPTIONS)) {
        Text(stringResource(R.string.quick_choose), style = MaterialTheme.typography.titleSmall)
        Column(verticalArrangement = Arrangement.spacedBy(N3Spacing.s)) {
            q.options.forEachIndexed { i, o ->
                val selected = m.progress.selectedOptionId == o.id
                val speaking = ui.speakingOptionId == o.id
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(N3Spacing.xs)) {
                    ListeningAnswerOption(
                        number = i + 1,
                        text = o.text.takeIf { ui.mode.showsOptionText },
                        state = if (selected) ListeningAnswerState.SELECTED else ListeningAnswerState.NEUTRAL,
                        onClick = { actions.select(o.id) },
                        modifier = Modifier.weight(1f),
                        enabled = ui.canChoose,
                        trailing = if (speaking) ({ ListeningStateBadge(ListeningVisualState.PLAYING, label = stringResource(R.string.listening_option_speaking)) }) else null,
                        tag = ListeningTags.quickOption(o.id),
                    )
                    if (ui.canPlayOptionAlone && o.audio != null) {
                        val id = ListeningLessonAudio.optionSegment(o.id)
                        val hear = stringResource(R.string.listening_hear_option_n, i + 1)
                        OptionListenButton(
                            segmentPlayState(id, ui.playingSegment, ui.playback),
                            onClick = { actions.playSegment(id) },
                            modifier = Modifier.testTag(ListeningTags.segment(id)).semantics { contentDescription = hear },
                        )
                    }
                }
            }
        }
        if (!ui.canChoose && m.phase == SessionPhase.IDLE) Caption(stringResource(R.string.quick_listen_first))
    }
}

/** Confirm (choose-then-confirm modes), the one-tap hint, saving, or Next; outside the scrolling body. */
@Composable
private fun QuickActionBar(ui: QuickResponseUi.Active, actions: QuickResponseActions) {
    val m = ui.machine
    Surface(tonalElevation = 3.dp, shadowElevation = 3.dp, modifier = Modifier.fillMaxWidth().testTag(ListeningTags.QUICK_ACTION_BAR)) {
        Column(Modifier.padding(horizontal = N3Spacing.screen, vertical = N3Spacing.s), verticalArrangement = Arrangement.spacedBy(N3Spacing.xs)) {
            when (m.phase) {
                SessionPhase.IDLE, SessionPhase.PLAYING, SessionPhase.ANSWERING ->
                    if (ui.mode.oneTap) {
                        Caption(stringResource(R.string.quick_one_tap_hint))
                    } else {
                        Button(
                            onClick = actions.submit,
                            enabled = ui.canChoose && m.progress.selectedOptionId != null,
                            modifier = Modifier.fillMaxWidth().heightIn(min = ListeningDimens.minTouchTarget).testTag(ListeningTags.QUICK_SUBMIT),
                        ) { Text(stringResource(R.string.quick_submit)) }
                    }
                SessionPhase.SUBMITTED -> if (!m.progress.saveFailed) Caption(stringResource(R.string.quick_saving))
                SessionPhase.REVIEW -> Button(onClick = actions.next, modifier = Modifier.fillMaxWidth().heightIn(min = ListeningDimens.minTouchTarget).testTag(ListeningTags.QUICK_NEXT)) {
                    Text(stringResource(if (m.slotIndex + 1 >= m.slotCount) R.string.quick_to_summary else R.string.quick_next))
                }
                else -> Unit
            }
        }
    }
}

// ---- After the answer ----

@Composable
private fun ReviewBlock(ui: QuickResponseUi.Active, actions: QuickResponseActions) {
    val m = ui.machine
    val p = m.progress
    val q = ui.lesson.questions.first()
    val correctOption = q.options.first { it.id == q.correctOptionId }
    val visual = when {
        p.timedOut -> ListeningVisualState.WARNING
        p.correct == true -> ListeningVisualState.CORRECT
        else -> ListeningVisualState.INCORRECT
    }
    N3Card(modifier = Modifier.testTag(ListeningTags.QUICK_RESULT).semantics { liveRegion = LiveRegionMode.Polite }) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(N3Spacing.s)) {
            Icon(visual.icon, contentDescription = null, tint = visual.colors(ListeningTheme.colors).content, modifier = Modifier.size(28.dp))
            Text(
                stringResource(
                    when {
                        p.timedOut -> R.string.quick_result_timeout
                        p.correct == true -> R.string.quick_result_correct
                        else -> R.string.quick_result_wrong
                    },
                ),
                style = MaterialTheme.typography.titleLarge,
            )
        }
        if (ui.mode.timed && !p.timedOut) {
            Text(stringResource(R.string.quick_response_time, seconds(p.answeringActiveMs)), style = MaterialTheme.typography.titleMedium, modifier = Modifier.testTag(ListeningTags.QUICK_TIME))
            if (p.correct != true) Caption(stringResource(R.string.quick_time_not_counted))
        }
        if (p.timedOut) Caption(stringResource(R.string.quick_timeout_note))
        Text(stringResource(R.string.quick_correct_answer, correctOption.id), style = MaterialTheme.typography.labelLarge)
        Text(japaneseText(correctOption.text), style = MaterialTheme.typography.bodyLarge.japanese())
        correctOption.translationVi?.let { Caption(it) }
    }
    if (m.phase == SessionPhase.SUBMITTED && p.saveFailed) {
        N3Card(modifier = Modifier.testTag(ListeningTags.QUICK_UNSAVED)) {
            Text(stringResource(R.string.quick_save_failed))
            TextButton(onClick = actions.retrySave, modifier = Modifier.heightIn(min = ListeningDimens.minTouchTarget)) { Text(stringResource(R.string.listening_retry)) }
        }
    }

    N3Card(modifier = Modifier.testTag(ListeningTags.QUICK_CONTEXT)) {
        Text(stringResource(R.string.quick_context), style = MaterialTheme.typography.titleSmall)
        FunctionTags(ui.lesson.responseFunctions)
        ui.lesson.utterances.forEachIndexed { i, u ->
            Text(japaneseText(u.text), style = MaterialTheme.typography.bodyLarge.japanese(), modifier = Modifier.testTag(ListeningTags.QUICK_TRANSCRIPT))
            u.translationVi?.let { Caption(it) }
            if (u.audio != null) {
                val id = ListeningLessonAudio.utteranceSegment(i)
                SegmentButton(segmentPlayState(id, ui.playingSegment, ui.playback), R.string.quick_play_line, onClick = { actions.playSegment(id) }, modifier = Modifier.testTag(ListeningTags.segment(id)))
            }
        }
        q.explanationVi?.let { Text(it) }
    }

    N3Card {
        Text(stringResource(R.string.quick_options_title), style = MaterialTheme.typography.titleSmall)
        q.options.forEachIndexed { i, o ->
            val id = ListeningLessonAudio.optionSegment(o.id)
            OptionReview(i + 1, o, correct = o.id == q.correctOptionId, chosen = o.id == p.selectedOptionId, segmentPlayState(id, ui.playingSegment, ui.playback), actions)
        }
        PlaybackProgress(ui.playback)
    }
}

@Composable
private fun OptionReview(number: Int, o: ListeningOption, correct: Boolean, chosen: Boolean, playState: SegmentPlayState, actions: QuickResponseActions) {
    val state = when {
        correct && chosen -> ListeningAnswerState.CORRECT
        correct -> ListeningAnswerState.CORRECT_NOT_CHOSEN
        chosen -> ListeningAnswerState.INCORRECT
        else -> ListeningAnswerState.NEUTRAL
    }
    Column(Modifier.fillMaxWidth().testTag(ListeningTags.quickReviewOption(o.id)), verticalArrangement = Arrangement.spacedBy(N3Spacing.xxs)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(N3Spacing.xs)) {
            ListeningAnswerOption(
                number = number, text = o.text, state = state, onClick = {}, enabled = false, modifier = Modifier.weight(1f),
                trailing = if (chosen) ({ Tag(stringResource(R.string.quick_tag_chosen), tone = TagTone.Info) }) else null,
                tag = ListeningTags.quickReviewAnswer(o.id),
            )
            if (o.audio != null) {
                val id = ListeningLessonAudio.optionSegment(o.id)
                val hear = stringResource(R.string.listening_hear_option_n, number)
                OptionListenButton(playState, onClick = { actions.playSegment(id) }, modifier = Modifier.testTag(ListeningTags.segment(id)).semantics { contentDescription = hear })
            }
        }
        o.translationVi?.let { Caption(it, Modifier.padding(start = N3Spacing.l)) }
        o.feedbackVi?.let { Text(it, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(start = N3Spacing.l)) }
    }
}

// ---- Summary ----

@Composable
private fun Completed(ui: QuickResponseUi.Completed, actions: QuickResponseActions) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = N3Spacing.screen, vertical = N3Spacing.m),
        verticalArrangement = Arrangement.spacedBy(N3Spacing.m),
    ) {
        Text(stringResource(R.string.quick_summary_title), style = MaterialTheme.typography.titleLarge, modifier = Modifier.semantics { heading() })
        Tag(stringResource(modeRes(ui.setup.mode)))
        if (!ui.setup.mode.timed) InfoBanner(stringResource(R.string.quick_summary_untimed))
        QuickStatsCard(ui.stats, Modifier.testTag(ListeningTags.QUICK_SUMMARY), title = R.string.quick_summary_stats)
        if (ui.skipped > 0) Caption(stringResource(R.string.quick_summary_skipped, ui.skipped))
        Button(onClick = actions.newSession, modifier = Modifier.testTag(ListeningTags.QUICK_NEW_SESSION)) { Text(stringResource(R.string.quick_new_session)) }
        BackButton(actions.back)
    }
}
