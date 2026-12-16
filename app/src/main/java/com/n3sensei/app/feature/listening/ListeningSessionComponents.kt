package com.n3sensei.app.feature.listening

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.n3sensei.app.R
import com.n3sensei.app.feature.listening.ui.ListeningVisualState
import com.n3sensei.app.feature.listening.ui.ListeningTheme
import com.n3sensei.app.feature.listening.ui.ListeningStateBadge
import com.n3sensei.app.feature.listening.ui.ListeningIcons
import com.n3sensei.app.feature.listening.ui.ListeningAnswerState
import com.n3sensei.app.feature.listening.ui.ListeningAnswerOption
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.material3.Surface
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.IconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.Icons
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import com.n3sensei.app.feature.listening.ui.ListeningPlaybackStatus
import com.n3sensei.app.feature.listening.ui.ListeningDimens
import com.n3sensei.app.feature.listening.ui.ListeningAudioTags
import com.n3sensei.app.feature.listening.ui.ListeningAudioPermissions
import com.n3sensei.app.feature.listening.ui.ListeningAudioControls
import androidx.compose.ui.semantics.heading
import com.n3sensei.app.core.designsystem.component.Caption
import com.n3sensei.app.core.designsystem.component.InfoBanner
import com.n3sensei.app.core.designsystem.component.N3Card
import com.n3sensei.app.core.designsystem.component.Tag
import com.n3sensei.app.core.designsystem.component.TagTone
import com.n3sensei.app.core.designsystem.theme.N3Spacing
import com.n3sensei.app.core.designsystem.theme.japanese
import com.n3sensei.app.domain.listening.ListeningLesson
import com.n3sensei.app.domain.listening.ListeningQuestionType
import com.n3sensei.app.domain.listening.player.PauseReason
import com.n3sensei.app.domain.listening.player.PlaybackSpeed
import com.n3sensei.app.domain.listening.player.PlaybackState
import com.n3sensei.app.domain.listening.player.PlaybackStatus
import com.n3sensei.app.domain.listening.session.LessonProblem
import com.n3sensei.app.domain.listening.session.ListeningTypeSpec
import com.n3sensei.app.domain.listening.session.PlaybackPart
import com.n3sensei.app.domain.listening.session.SessionConditions
import com.n3sensei.app.domain.listening.session.SessionPhase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.net.URI

// Shared parts of the listening session screen. Each one reads the type's ListeningTypeSpec instead of
// branching per question type, so the five types share one screen.

internal fun instructionRes(type: ListeningQuestionType): Int = when (type) {
    ListeningQuestionType.TASK_BASED -> R.string.listening_instruction_task
    ListeningQuestionType.POINT_COMPREHENSION -> R.string.listening_instruction_point
    ListeningQuestionType.SUMMARY_COMPREHENSION -> R.string.listening_instruction_summary
    ListeningQuestionType.EXPRESSION -> R.string.listening_instruction_expression
    ListeningQuestionType.QUICK_RESPONSE -> R.string.listening_instruction_response
}

/** How the type is played and answered; expanded before listening, one line afterwards. */
@Composable
internal fun InstructionCard(spec: ListeningTypeSpec, expanded: Boolean) {
    var open by remember(expanded) { mutableStateOf(expanded) }
    N3Card(modifier = Modifier.testTag(ListeningTags.INSTRUCTION)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.listening_instruction_title), style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
            TextButton(onClick = { open = !open }) { Text(stringResource(if (open) R.string.listening_instruction_hide else R.string.listening_instruction_show)) }
        }
        if (open) {
            Text(stringResource(instructionRes(spec.type)), style = MaterialTheme.typography.bodyMedium)
            Caption(
                stringResource(
                    if (spec.optionsPrinted) R.string.listening_options_printed else R.string.listening_options_spoken,
                    spec.optionCount,
                ),
            )
        }
    }
}

/**
 * 発話表現: the situation picture (only a picture shipped in the pack) or, without one, the situation in words.
 * The picture keeps its proportions and is never cropped (fit, letterboxed when taller than the room);
 * tapping it (or "Phóng to") opens it full screen, where it can be zoomed and moved.
 */
@Composable
internal fun SituationCard(imageUri: String?, imageAlt: String?, situationVi: String?) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    N3Card(modifier = Modifier.testTag(ListeningTags.SITUATION)) {
        Text(stringResource(R.string.listening_situation), style = MaterialTheme.typography.titleSmall)
        val bitmap = imageUri?.let { packImage(it) }
        if (bitmap != null) {
            val ratio = bitmap.width.toFloat() / bitmap.height.coerceAtLeast(1)
            Image(
                bitmap, contentDescription = imageAlt, contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxWidth().heightIn(max = 360.dp).aspectRatio(ratio, matchHeightConstraintsFirst = true)
                    .clickable(onClickLabel = stringResource(R.string.listening_situation_expand)) { expanded = true }
                    .testTag(ListeningTags.SITUATION_IMAGE),
            )
            TextButton(
                onClick = { expanded = true },
                modifier = Modifier.heightIn(min = ListeningDimens.minTouchTarget).testTag(ListeningTags.SITUATION_EXPAND),
            ) { Text(stringResource(R.string.listening_situation_expand)) }
            if (expanded) SituationViewer(bitmap, imageAlt) { expanded = false }
        } else if (imageUri != null && situationVi == null) {
            Caption(stringResource(R.string.listening_image_unavailable))
        }
        situationVi?.let { Text(it, style = MaterialTheme.typography.bodyLarge) }
    }
}

/** The picture full screen, fit to it (nothing cut), with pinch zoom (1x–4x) and drag. */
@Composable
private fun SituationViewer(bitmap: ImageBitmap, alt: String?, onClose: () -> Unit) {
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        var scale by remember { mutableFloatStateOf(1f) }
        var offset by remember { mutableStateOf(Offset.Zero) }
        Surface(color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxSize().testTag(ListeningTags.SITUATION_VIEWER)) {
            Column {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(N3Spacing.xs)) {
                    Caption(stringResource(R.string.listening_situation_zoom_hint), Modifier.weight(1f).padding(start = N3Spacing.s))
                    IconButton(onClick = onClose, modifier = Modifier.size(ListeningDimens.minTouchTarget)) {
                        Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.listening_situation_close))
                    }
                }
                Image(
                    bitmap, contentDescription = alt, contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize().clipToBounds()
                        .pointerInput(Unit) {
                            detectTransformGestures { _, pan, zoom, _ ->
                                scale = (scale * zoom).coerceIn(1f, 4f)
                                offset = if (scale == 1f) Offset.Zero else offset + pan
                            }
                        }
                        .graphicsLayer(scaleX = scale, scaleY = scale, translationX = offset.x, translationY = offset.y),
                )
            }
        }
    }
}

/** Decodes a picture of an installed pack (file:// or asset:///) off the main thread; null while loading or if unreadable. */
@Composable
private fun packImage(uri: String): ImageBitmap? {
    val context = LocalContext.current
    val image by produceState<ImageBitmap?>(null, uri) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                val bitmap = if (uri.startsWith(ASSET_PREFIX)) {
                    context.assets.open(uri.removePrefix(ASSET_PREFIX)).use(BitmapFactory::decodeStream)
                } else {
                    BitmapFactory.decodeFile(File(URI(uri)).path)
                }
                bitmap?.asImageBitmap()
            }.getOrNull()
        }
    }
    return image
}

private const val ASSET_PREFIX = "asset:///"

/** Content of the slot that cannot be practised: why, and skip it. */
@Composable
internal fun ContentProblemCard(problems: List<LessonProblem>, onSkip: () -> Unit, onExit: () -> Unit) {
    N3Card(modifier = Modifier.testTag(ListeningTags.CONTENT_PROBLEM)) {
        Text(stringResource(R.string.listening_content_unavailable), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.error)
        problems.forEach { Caption("• " + stringResource(problemRes(it))) }
        Row(horizontalArrangement = Arrangement.spacedBy(N3Spacing.s)) {
            Button(onClick = onSkip, modifier = Modifier.testTag(ListeningTags.SKIP)) { Text(stringResource(R.string.listening_skip)) }
            OutlinedButton(onClick = onExit) { Text(stringResource(R.string.listening_session_back)) }
        }
    }
}

internal fun problemRes(p: LessonProblem) = when (p) {
    LessonProblem.NO_QUESTION -> R.string.listening_problem_no_question
    LessonProblem.WRONG_OPTION_COUNT -> R.string.listening_problem_option_count
    LessonProblem.NO_MAIN_AUDIO -> R.string.listening_problem_no_audio
    LessonProblem.SPOKEN_OPTION_WITHOUT_AUDIO -> R.string.listening_problem_option_audio
    LessonProblem.NO_SITUATION -> R.string.listening_problem_no_situation
    LessonProblem.AUDIO_FILE_MISSING -> R.string.listening_problem_file_missing
    LessonProblem.IMAGE_FILE_MISSING -> R.string.listening_problem_image_missing
    LessonProblem.NOT_A_JLPT_QUESTION -> R.string.listening_problem_not_jlpt
    LessonProblem.PRACTICE_ITEM_UNUSABLE -> R.string.listening_problem_practice_item
}

private fun partRes(part: PlaybackPart?) = when (part) {
    PlaybackPart.QUESTION -> R.string.listening_part_question
    PlaybackPart.DIALOGUE -> R.string.listening_part_dialogue
    PlaybackPart.READING_TIME -> R.string.listening_part_reading
    PlaybackPart.SPOKEN_OPTIONS -> R.string.listening_part_option
    null -> R.string.listening_part_pause
}

/** The session's own tags on the shared controls (tests and earlier screens use them). */
private val sessionAudioTags = ListeningAudioTags(
    play = ListeningTags.PLAY,
    replay = ListeningTags.REPLAY,
    seek = ListeningTags.SEEK,
    speedItem = { ListeningTags.speed(it) },
)

/**
 * Now Playing of the question: what is loaded (part of the question, or a line / chunk / option) and its
 * state, the seek bar, then replay · play/pause · speed. Everything comes from the session's single player
 * ([ListeningSessionUi.Active.playback]) and its rules ([ListeningSessionState]); the buttons only call the
 * ViewModel. No timer, no waveform (the packs have no amplitude data).
 */
@Composable
internal fun PlayerCard(ui: ListeningSessionUi.Active, actions: SessionActions) {
    val m = ui.machine
    val p = ui.playback
    N3Card(modifier = Modifier.testTag(ListeningTags.PLAYER)) {
        val segment = ui.playingSegment != null
        val clip = ui.currentClip
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(N3Spacing.s)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(N3Spacing.xxs)) {
                Text(stringResource(R.string.listening_now_playing), style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
                // One line for the whole question and for a clip: the transcript below must not move.
                when {
                    segment -> Caption(stringResource(R.string.listening_playing_segment))
                    // The bar is the part's: name the part whenever one is loaded (also once it ended).
                    clip != null && ui.plan.size > 1 -> {
                        // Which part of the question is playing, e.g. "Phần 2/5 · Hội thoại".
                        val optionNo = clip.optionId?.let { id -> ui.lesson.questions.first().options.indexOfFirst { it.id == id } + 1 }
                        val label = if (optionNo != null) stringResource(R.string.listening_part_option_n, optionNo) else stringResource(partRes(clip.part))
                        Caption(stringResource(R.string.listening_part_of, p.itemIndex + 1, ui.plan.size, label), Modifier.testTag(ListeningTags.PART))
                    }
                    else -> Caption(stringResource(R.string.listening_whole_question))
                }
            }
            ListeningPlaybackStatus(p)
        }
        when (m.phase) {
            SessionPhase.IDLE -> if (p.status != PlaybackStatus.ERROR) Caption(stringResource(R.string.listening_phase_idle))
            SessionPhase.PLAYING -> Caption(stringResource(R.string.listening_phase_playing))
            SessionPhase.ANSWERING -> Caption(stringResource(R.string.listening_phase_answering))
            else -> Unit
        }
        if (ui.mockAudio) Text(stringResource(R.string.listening_mock_audio), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag(ListeningTags.MOCK_AUDIO))
        p.interruption?.let {
            InfoBanner(stringResource(if (it == PauseReason.AUDIO_BECOMING_NOISY) R.string.listening_paused_noisy else R.string.listening_paused_focus))
        }
        if (p.status == PlaybackStatus.ERROR) {
            // No Play button that cannot work: why, retry, or leave the question.
            AudioErrorText(p)
            Row(horizontalArrangement = Arrangement.spacedBy(N3Spacing.s)) {
                OutlinedButton(onClick = actions.retryAudio, modifier = Modifier.heightIn(min = ListeningDimens.minTouchTarget).testTag(ListeningTags.RETRY_AUDIO)) { Text(stringResource(R.string.listening_retry)) }
                if (!m.answered) TextButton(onClick = actions.skip, modifier = Modifier.heightIn(min = ListeningDimens.minTouchTarget).testTag(ListeningTags.SKIP)) { Text(stringResource(R.string.listening_skip)) }
            }
            return@N3Card
        }
        // While answering the question audio is over: "Nghe lại" (when allowed) is the way to hear it again.
        // (The review has its own audio section, AnswerReview.)
        val canPlay = m.phase == SessionPhase.IDLE || m.phase == SessionPhase.PLAYING
        // Exam: 1.0x only, no speed control.
        val speeds = PlaybackSpeed.entries.filter { m.allowsSpeed(it) }
        ListeningAudioControls(
            playback = p,
            speed = m.speed,
            permissions = ListeningAudioPermissions(canSeek = m.canSeek && !segment, canReplay = m.canReplay, speeds = speeds, canPlay = canPlay),
            onPlay = actions.play,
            onPause = actions.pause,
            onReplay = actions.replay,
            onSeek = actions.seekTo,
            onSpeed = actions.setSpeed,
            tags = sessionAudioTags,
            playLabel = stringResource(
                when {
                    m.phase == SessionPhase.IDLE -> R.string.listening_play
                    p.status == PlaybackStatus.ENDED && !segment -> R.string.listening_play_again
                    else -> R.string.listening_resume_play
                },
            ),
            showError = false,
            // The question is loaded paused before the first Play: LOADING then is preparing, a tap must play.
            loadingPlays = m.phase == SessionPhase.PLAYING || segment,
        )
        if (m.phase == SessionPhase.PLAYING && m.rules.canAnswerEarly) {
            TextButton(onClick = actions.answerNow, modifier = Modifier.heightIn(min = ListeningDimens.minTouchTarget).testTag(ListeningTags.ANSWER_NOW)) {
                Text(stringResource(R.string.listening_answer_now))
            }
        }
    }
}

/**
 * The question and its options, rendered from the spec: printed options are readable from the start
 * (as in the test booklet) and selectable once answering; spoken options are numbers only until the
 * answer is stored, marked while read, and can be heard again in practice and in the review.
 * The question text appears only in practice (types that print it) or after answering.
 *
 * Every option of the content is shown (3 or 4, never a fixed count). States: default, selected, correct,
 * wrong, the right answer not chosen, and disabled (before answering), each with an icon and a word, not
 * colour alone. A spoken option's listen button sits beside the option, outside its tap area.
 */
@Composable
internal fun QuestionCard(ui: ListeningSessionUi.Active, actions: SessionActions) {
    val m = ui.machine
    val spec = ui.spec
    val q = ui.lesson.questions.first()
    if (!spec.optionsPrinted && m.phase == SessionPhase.IDLE) return
    val practice = m.conditions == SessionConditions.PRACTICE
    N3Card(modifier = Modifier.testTag(ListeningTags.QUESTION)) {
        val showPrompt = m.answered || (practice && spec.questionTextInPractice) || m.progress.transcriptShown
        if (showPrompt) q.prompt?.let { PromptBlock(it, emphasized = spec.type == ListeningQuestionType.POINT_COMPREHENSION) }
        if (!spec.optionsPrinted && !m.answered) Caption(stringResource(R.string.listening_spoken_options))
        val selectable = m.phase == SessionPhase.ANSWERING
        if (!selectable && !m.answered) Caption(stringResource(R.string.listening_options_locked))
        Column(verticalArrangement = Arrangement.spacedBy(N3Spacing.s)) {
            q.options.forEachIndexed { i, option ->
                val selected = m.progress.selectedOptionId == option.id
                val state = when {
                    m.answered && option.id == q.correctOptionId -> if (selected) ListeningAnswerState.CORRECT else ListeningAnswerState.CORRECT_NOT_CHOSEN
                    m.answered && selected -> ListeningAnswerState.INCORRECT
                    selected -> ListeningAnswerState.SELECTED
                    else -> ListeningAnswerState.NEUTRAL
                }
                val textVisible = spec.optionsPrinted || m.answered
                val speaking = ui.speakingOptionId == option.id
                val canHear = option.audio != null && (m.phase == SessionPhase.REVIEW || (practice && m.phase == SessionPhase.ANSWERING))
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(N3Spacing.xs)) {
                    ListeningAnswerOption(
                        number = i + 1,
                        text = option.text.takeIf { textVisible },
                        state = state,
                        onClick = { actions.select(option.id) },
                        modifier = Modifier.weight(1f),
                        enabled = selectable,
                        trailing = if (speaking) ({ ListeningStateBadge(ListeningVisualState.PLAYING, label = stringResource(R.string.listening_option_speaking)) }) else null,
                        tag = ListeningTags.option(option.id),
                    )
                    if (canHear) {
                        val id = ListeningSessionViewModel.optionSegment(option.id)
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
    }
}

/** The question text; ポイント理解 puts it first and large: the point to listen for. */
@Composable
private fun PromptBlock(prompt: String, emphasized: Boolean) {
    val c = ListeningTheme.colors
    if (emphasized) {
        Column(
            Modifier.fillMaxWidth().background(c.answer.container, ListeningTheme.shapes.option).padding(N3Spacing.m),
            verticalArrangement = Arrangement.spacedBy(N3Spacing.xxs),
        ) {
            Caption(stringResource(R.string.listening_question_label))
            Text(prompt, style = MaterialTheme.typography.titleLarge.japanese(), modifier = Modifier.testTag(ListeningTags.PROMPT))
        }
    } else {
        Text(prompt, style = MaterialTheme.typography.titleMedium.japanese(), modifier = Modifier.testTag(ListeningTags.PROMPT))
    }
}

/** Round 48 dp listen button of a spoken option: play, pause, spinner, retry. Separate from the option's tap area. */
@Composable
internal fun OptionListenButton(state: SegmentPlayState, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val description = stringResource(
        when (state) {
            SegmentPlayState.IDLE -> R.string.listening_state_ready
            SegmentPlayState.LOADING -> R.string.listening_audio_loading
            SegmentPlayState.PLAYING -> R.string.listening_segment_playing
            SegmentPlayState.PAUSED -> R.string.listening_state_paused
            SegmentPlayState.ERROR -> R.string.listening_state_error
        },
    )
    val active = state == SegmentPlayState.PLAYING || state == SegmentPlayState.LOADING || state == SegmentPlayState.PAUSED
    val c = ListeningTheme.colors
    FilledTonalIconButton(
        onClick = onClick,
        colors = if (active) IconButtonDefaults.filledTonalIconButtonColors(containerColor = c.audioPlaying.container, contentColor = c.audioPlaying.content) else IconButtonDefaults.filledTonalIconButtonColors(),
        modifier = modifier.size(ListeningDimens.minTouchTarget).semantics { stateDescription = description },
    ) {
        Box(contentAlignment = Alignment.Center) {
            when (state) {
                SegmentPlayState.LOADING -> CircularProgressIndicator(Modifier.size(ListeningDimens.stateIcon), strokeWidth = 2.dp)
                SegmentPlayState.PLAYING -> Icon(ListeningIcons.Pause, contentDescription = null)
                SegmentPlayState.ERROR -> Icon(ListeningIcons.Replay, contentDescription = null)
                else -> Icon(ListeningIcons.Play, contentDescription = null)
            }
        }
    }
}

@Composable
internal fun TranscriptCard(ui: ListeningSessionUi.Active, actions: SessionActions) {
    val m = ui.machine
    if (m.phase == SessionPhase.IDLE) return
    if (!m.transcriptVisible) {
        if (m.canShowTranscript && !m.answered) {
            OutlinedButton(onClick = actions.showTranscript, modifier = Modifier.testTag(ListeningTags.TRANSCRIPT)) {
                Text(stringResource(R.string.listening_show_transcript))
            }
        }
        return
    }
    N3Card(modifier = Modifier.testTag(ListeningTags.TRANSCRIPT)) {
        Text(stringResource(R.string.listening_transcript), style = MaterialTheme.typography.titleMedium)
        if (!m.answered) Caption(stringResource(R.string.listening_transcript_counts_as_help))
        ui.lesson.utterances.forEach { u -> UtteranceRow(ui.lesson, u.index, m.answered, ui.playingSegment, ui.playback, actions) }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun UtteranceRow(lesson: ListeningLesson, index: Int, answered: Boolean, playing: String?, playback: PlaybackState, actions: SessionActions) {
    val u = lesson.utterances[index]
    val speaker = lesson.speakers.firstOrNull { it.id == u.speakerId }?.label
    Column(verticalArrangement = Arrangement.spacedBy(N3Spacing.xs)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text((speaker?.let { "$it：" } ?: "") + u.text, style = MaterialTheme.typography.bodyLarge.japanese(), modifier = Modifier.weight(1f))
            if (u.audio != null) {
                val id = ListeningSessionViewModel.utteranceSegment(index)
                SegmentButton(segmentPlayState(id, playing, playback), R.string.listening_play_line, onClick = { actions.playSegment(id) }, modifier = Modifier.testTag(ListeningTags.segment(id)))
            }
        }
        if (answered) u.translationVi?.let { Caption(it) }
        val chunks = u.chunks.withIndex().filter { it.value.audio != null }
        if (chunks.isNotEmpty()) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(N3Spacing.xs)) {
                chunks.forEach { (c, chunk) ->
                    val id = ListeningSessionViewModel.chunkSegment(index, c)
                    ChunkChip(chunk.text, segmentPlayState(id, playing, playback), onClick = { actions.playSegment(id) }, modifier = Modifier.testTag(ListeningTags.segment(id)))
                }
            }
        }
    }
}
