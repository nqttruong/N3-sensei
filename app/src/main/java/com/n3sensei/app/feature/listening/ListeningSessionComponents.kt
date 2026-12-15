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

/** 発話表現: the situation picture (only a picture shipped in the pack) or, without one, the situation in words. */
@Composable
internal fun SituationCard(imageUri: String?, imageAlt: String?, situationVi: String?) {
    N3Card(modifier = Modifier.testTag(ListeningTags.SITUATION)) {
        Text(stringResource(R.string.listening_situation), style = MaterialTheme.typography.titleSmall)
        val bitmap = imageUri?.let { packImage(it) }
        if (bitmap != null) {
            Image(
                bitmap, contentDescription = imageAlt, contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxWidth().heightIn(max = 220.dp).testTag(ListeningTags.SITUATION_IMAGE),
            )
        } else if (imageUri != null && situationVi == null) {
            Caption(stringResource(R.string.listening_image_unavailable))
        }
        situationVi?.let { Text(it, style = MaterialTheme.typography.bodyLarge) }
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PlayerCard(ui: ListeningSessionUi.Active, actions: SessionActions) {
    val m = ui.machine
    val p = ui.playback
    N3Card(modifier = Modifier.testTag(ListeningTags.PLAYER)) {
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
                OutlinedButton(onClick = actions.retryAudio, modifier = Modifier.testTag(ListeningTags.RETRY_AUDIO)) { Text(stringResource(R.string.listening_retry)) }
                if (!m.answered) TextButton(onClick = actions.skip, modifier = Modifier.testTag(ListeningTags.SKIP)) { Text(stringResource(R.string.listening_skip)) }
            }
            return@N3Card
        }
        // One layout for the whole question and for a clip (a line, a chunk, an option): the transcript
        // below must not move under the finger when a line starts or ends.
        val segment = ui.playingSegment != null
        val clip = ui.currentClip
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
        // Position and duration are the player's: of the question item, or of the clip.
        val duration = p.durationMs ?: if (segment) 0L else ui.lesson.durationMs
        var dragging by remember { mutableStateOf<Float?>(null) }
        Slider(
            value = dragging ?: (p.positionMs.toFloat() / duration.coerceAtLeast(1)).coerceIn(0f, 1f),
            onValueChange = { dragging = it },
            onValueChangeFinished = {
                dragging?.let { actions.seekTo((it * duration).toLong()) }
                dragging = null
            },
            enabled = m.canSeek && !segment,
            modifier = Modifier.fillMaxWidth().testTag(ListeningTags.SEEK),
        )
        Row {
            Caption(formatDuration(p.positionMs) + " / " + formatDuration(duration), Modifier.weight(1f))
            when (p.status) {
                PlaybackStatus.LOADING -> Caption(stringResource(R.string.listening_audio_loading))
                PlaybackStatus.ENDED -> Caption(stringResource(R.string.listening_state_ended))
                else -> Unit
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(N3Spacing.s), verticalAlignment = Alignment.CenterVertically) {
            val canPlay = m.phase == SessionPhase.IDLE || m.phase == SessionPhase.PLAYING || m.phase == SessionPhase.REVIEW
            if (p.isPlaying) {
                Button(onClick = actions.pause, modifier = Modifier.testTag(ListeningTags.PLAY)) { Text(stringResource(R.string.listening_pause)) }
            } else if (canPlay) {
                // No greyed Play while answering: "Nghe lại" is the way to hear it again then.
                val loading = p.status == PlaybackStatus.LOADING && ui.playingSegment == null && m.phase == SessionPhase.PLAYING
                Button(onClick = actions.play, enabled = !loading, modifier = Modifier.testTag(ListeningTags.PLAY)) {
                    Text(
                        stringResource(
                            when {
                                loading -> R.string.listening_audio_loading
                                m.phase == SessionPhase.IDLE -> R.string.listening_play
                                p.status == PlaybackStatus.ENDED && ui.playingSegment == null -> R.string.listening_play_again
                                else -> R.string.listening_resume_play
                            },
                        ),
                    )
                }
            }
            OutlinedButton(onClick = actions.replay, enabled = m.canReplay, modifier = Modifier.testTag(ListeningTags.REPLAY)) { Text(stringResource(R.string.listening_replay)) }
            if (m.phase == SessionPhase.PLAYING && m.rules.canAnswerEarly) {
                TextButton(onClick = actions.answerNow, modifier = Modifier.testTag(ListeningTags.ANSWER_NOW)) { Text(stringResource(R.string.listening_answer_now)) }
            }
        }
        if (m.phase == SessionPhase.REVIEW || m.rules.speeds.size > 1) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(N3Spacing.xs)) {
                PlaybackSpeed.entries.forEach { speed ->
                    FilterChip(
                        selected = m.speed == speed,
                        onClick = { actions.setSpeed(speed) },
                        enabled = m.allowsSpeed(speed),
                        label = { Text("${speed.factor}x") },
                        modifier = Modifier.testTag(ListeningTags.speed(speed)),
                    )
                }
            }
        }
    }
}

/**
 * The question and its options, rendered from the spec: printed options are readable from the start
 * (as in the test booklet) and selectable once answering; spoken options are numbers only until the
 * answer is stored, highlighted while read, and can be heard again in practice and in the review.
 * The question text appears only in practice (types that print it) or after answering.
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
        if (showPrompt) q.prompt?.let { Text(it, style = MaterialTheme.typography.titleMedium.japanese(), modifier = Modifier.testTag(ListeningTags.PROMPT)) }
        if (!spec.optionsPrinted && !m.answered) Caption(stringResource(R.string.listening_spoken_options))
        val selectable = m.phase == SessionPhase.ANSWERING
        q.options.forEachIndexed { i, option ->
            val selected = m.progress.selectedOptionId == option.id
            val textVisible = spec.optionsPrinted || m.answered
            val speaking = ui.speakingOptionId == option.id
            val label = if (textVisible) "${i + 1}. ${option.text}" else stringResource(R.string.listening_option_number, i + 1)
            Row(
                Modifier.fillMaxWidth()
                    .selectable(selected = selected, enabled = selectable, role = Role.RadioButton) { actions.select(option.id) }
                    .testTag(ListeningTags.option(option.id)),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RadioButton(selected = selected, onClick = null, enabled = selectable)
                Text(
                    label,
                    style = MaterialTheme.typography.bodyLarge.japanese(),
                    color = if (speaking) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f),
                )
                if (speaking) Tag(stringResource(R.string.listening_option_speaking))
                if (m.answered && option.id == q.correctOptionId) Tag(stringResource(R.string.listening_correct_answer), tone = TagTone.Accent)
                val canHear = option.audio != null && (m.phase == SessionPhase.REVIEW || (practice && m.phase == SessionPhase.ANSWERING))
                if (canHear) {
                    val id = ListeningSessionViewModel.optionSegment(option.id)
                    SegmentButton(
                        segmentPlayState(id, ui.playingSegment, ui.playback), R.string.listening_hear_option,
                        onClick = { actions.playSegment(id) },
                        modifier = Modifier.testTag(ListeningTags.segment(id)).semantics { contentDescription = "${i + 1}" },
                    )
                }
            }
        }
        if (m.phase == SessionPhase.ANSWERING) {
            Button(onClick = actions.submit, enabled = m.progress.selectedOptionId != null, modifier = Modifier.testTag(ListeningTags.SUBMIT)) {
                Text(stringResource(R.string.listening_submit))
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
