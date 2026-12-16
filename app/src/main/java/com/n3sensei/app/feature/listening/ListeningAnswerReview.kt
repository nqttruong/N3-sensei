package com.n3sensei.app.feature.listening

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import com.n3sensei.app.R
import com.n3sensei.app.feature.listening.ui.ListeningVisualState
import com.n3sensei.app.feature.listening.ui.ListeningTheme
import com.n3sensei.app.feature.listening.ui.ListeningDimens
import com.n3sensei.app.feature.listening.ui.ListeningAnswerState
import com.n3sensei.app.feature.listening.ui.ListeningAnswerOption
import com.n3sensei.app.core.designsystem.component.InfoBanner
import androidx.compose.ui.unit.dp
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.material3.Surface
import androidx.compose.material3.Icon
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.heightIn
import com.n3sensei.app.core.designsystem.component.Caption
import com.n3sensei.app.core.designsystem.component.N3Card
import com.n3sensei.app.core.designsystem.component.Tag
import com.n3sensei.app.core.designsystem.component.TagTone
import com.n3sensei.app.core.designsystem.theme.N3Spacing
import com.n3sensei.app.core.designsystem.theme.japanese
import com.n3sensei.app.domain.listening.ListeningAssistance
import com.n3sensei.app.domain.listening.ListeningDifficultyReason
import com.n3sensei.app.domain.listening.ListeningLesson
import com.n3sensei.app.domain.listening.ListeningOption
import com.n3sensei.app.domain.listening.player.PlaybackSpeed
import com.n3sensei.app.domain.listening.player.PlaybackState

/** Everything the answer review shows; built by the session (review phase) and by the review screen. */
data class AnswerReviewUi(
    val lesson: ListeningLesson,
    val selectedOptionId: String?,
    val correct: Boolean?,
    val assistance: ListeningAssistance?,
    val responseTimeMs: Long?,
    val playback: PlaybackState,
    /** The whole question's audio is playing. */
    val lessonPlaying: Boolean,
    /** The line / chunk / option clip playing ("u1", "c0-0", "o2"), to mark it. */
    val playingClipId: String?,
    val chunkPracticeOn: Boolean,
    val hasChunkAudio: Boolean,
    val speed: PlaybackSpeed,
    val extras: ReviewExtras,
    /** The answer is stored: the learner can report difficulties. */
    val canReport: Boolean,
    /** The lesson changed since this answer (review of a past attempt). */
    val contentChanged: Boolean = false,
    /** The segment the learner asked for ("u1", "o2", "chunks"), null for the whole question. */
    val playingSegment: String? = null,
    /** An audio file of the lesson is not on the device: no play button, the reason instead. */
    val audioMissing: Boolean = false,
    /** The whole question was paused here: its button continues it. */
    val lessonPaused: Boolean = false,
) {
    /** State of the button of [id]: in the chunk practice, the chunk being heard. */
    fun segmentState(id: String): SegmentPlayState =
        if (playingSegment == ListeningLessonAudio.CHUNK_PRACTICE) {
            if (playingClipId == id) SegmentPlayState.PLAYING else SegmentPlayState.IDLE
        } else {
            segmentPlayState(id, playingSegment, playback)
        }
}

data class ReviewActions(
    val playLesson: () -> Unit = {},
    val pause: () -> Unit = {},
    val playSegment: (String) -> Unit = {},
    val practiceChunks: () -> Unit = {},
    val setSpeed: (PlaybackSpeed) -> Unit = {},
    val toggleReason: (ListeningDifficultyReason) -> Unit = {},
    val saveWord: (String) -> Unit = {},
    val openVocabulary: (String) -> Unit = {},
    val openGrammar: (String) -> Unit = {},
)

/**
 * The review of one answer, most important first: right or wrong, the chosen option, the correct one, the
 * content's explanation (and the other options' own explanations, when it has them), the transcript with the
 * audio of the question and of each line, the evidence lines when the content names them, a Vietnamese
 * translation switched on by the learner, key words and grammar (the app's dictionary), then the learner's own
 * difficulty reasons. A section whose data the lesson does not have is left out; nothing is written here.
 */
@Composable
fun AnswerReview(ui: AnswerReviewUi, actions: ReviewActions, modifier: Modifier = Modifier, inSession: Boolean = false) {
    Column(modifier.testTag(ListeningTags.REVIEW), verticalArrangement = Arrangement.spacedBy(N3Spacing.m)) {
        if (ui.contentChanged) InfoBanner(stringResource(R.string.listening_review_content_changed))
        ResultSection(ui, showPrompt = !inSession)
        // In a session the question and its options (marked right / wrong) are just above: not repeated.
        if (!inSession) AnswersSection(ui, actions)
        ExplanationSection(ui, actions)
        TranscriptSection(ui, actions)
        EvidenceSection(ui, actions)
        KeyPointsSection(ui.extras, actions)
        if (ui.canReport) SelfReportSection(ui.extras, actions)
    }
}

private fun optionNumber(ui: AnswerReviewUi, id: String?) = ui.lesson.questions.first().options.indexOfFirst { it.id == id } + 1

/** 1. Right or wrong, in words and an icon, with the question and the help used. */
@Composable
private fun ResultSection(ui: AnswerReviewUi, showPrompt: Boolean) {
    val q = ui.lesson.questions.first()
    val visual = if (ui.correct == true) ListeningVisualState.CORRECT else ListeningVisualState.INCORRECT
    val colors = visual.colors(ListeningTheme.colors)
    Surface(
        color = colors.container, contentColor = colors.content, shape = MaterialTheme.shapes.large,
        modifier = Modifier.fillMaxWidth().testTag(ListeningTags.RESULT),
    ) {
        Column(Modifier.padding(N3Spacing.m), verticalArrangement = Arrangement.spacedBy(N3Spacing.xs)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(N3Spacing.s)) {
                Icon(visual.icon, contentDescription = null, modifier = Modifier.size(28.dp))
                Text(
                    stringResource(if (ui.correct == true) R.string.listening_result_correct else R.string.listening_result_wrong),
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.semantics { heading() },
                )
            }
            if (showPrompt) q.prompt?.let { Text(it, style = MaterialTheme.typography.titleMedium.japanese()) }
            q.promptTranslationVi?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            ui.assistance?.let { a ->
                Text(
                    stringResource(R.string.listening_assistance_summary, a.listenCount, a.playbackSpeed.toString(), ((ui.responseTimeMs ?: 0) + 500) / 1000) +
                        (if (a.transcriptShown) " · " + stringResource(R.string.listening_assistance_transcript) else ""),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
}

/** 2–3. The chosen option and, when it was wrong, the correct one: the shared option with its state in words. */
@Composable
private fun AnswersSection(ui: AnswerReviewUi, actions: ReviewActions) {
    val q = ui.lesson.questions.first()
    val chosen = q.options.firstOrNull { it.id == ui.selectedOptionId }
    N3Card {
        Text(stringResource(R.string.listening_review_your_answer), style = MaterialTheme.typography.titleSmall)
        if (chosen != null) {
            ReviewOption(ui, chosen, if (chosen.id == q.correctOptionId) ListeningAnswerState.CORRECT else ListeningAnswerState.INCORRECT, ListeningTags.REVIEW_CHOSEN, actions)
        } else {
            Text(stringResource(R.string.listening_review_no_answer), modifier = Modifier.testTag(ListeningTags.REVIEW_CHOSEN))
        }
        if (chosen?.id != q.correctOptionId) {
            Text(stringResource(R.string.listening_review_correct_answer), style = MaterialTheme.typography.titleSmall)
            ReviewOption(ui, q.correctOption, ListeningAnswerState.CORRECT_NOT_CHOSEN, ListeningTags.REVIEW_CORRECT, actions)
        }
    }
}

/** One option as answered (not selectable), its translation, and its own audio beside it. */
@Composable
private fun ReviewOption(ui: AnswerReviewUi, option: ListeningOption, state: ListeningAnswerState, tag: String, actions: ReviewActions) {
    Column(Modifier.fillMaxWidth().testTag(tag), verticalArrangement = Arrangement.spacedBy(N3Spacing.xxs)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(N3Spacing.xs)) {
            val number = optionNumber(ui, option.id)
            ListeningAnswerOption(
                number = number, text = option.text, state = state, onClick = {}, enabled = false,
                modifier = Modifier.weight(1f), tag = ListeningTags.reviewAnswer(option.id),
            )
            if (option.audio != null && !ui.audioMissing) {
                val id = ListeningLessonAudio.optionSegment(option.id)
                val hear = stringResource(R.string.listening_hear_option_n, number)
                OptionListenButton(ui.segmentState(id), onClick = { actions.playSegment(id) }, modifier = Modifier.testTag(ListeningTags.segment(id)).semantics { contentDescription = hear })
            }
        }
        option.translationVi?.let { Caption(it, Modifier.padding(start = N3Spacing.l)) }
    }
}

/**
 * 4. Why: the content's explanation and the correct option's own note; then each other option that has an
 * explanation of its own (one without is simply not listed, nothing is made up). Hidden when there is none.
 */
@Composable
private fun ExplanationSection(ui: AnswerReviewUi, actions: ReviewActions) {
    val q = ui.lesson.questions.first()
    val why = q.explanationVi.takeIf { it.isNotBlank() }
    val note = q.correctOption.feedbackVi?.takeIf { it.isNotBlank() }
    val others = q.options.filter { it.id != q.correctOptionId && !it.feedbackVi.isNullOrBlank() }
    if (why == null && note == null && others.isEmpty()) return
    N3Card(modifier = Modifier.testTag(ListeningTags.REVIEW_EXPLANATION)) {
        if (why != null || note != null) {
            Text(stringResource(R.string.listening_review_why_correct), style = MaterialTheme.typography.titleSmall)
            why?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
            note?.let { Caption(it) }
        }
        if (others.isNotEmpty()) {
            Column(Modifier.testTag(ListeningTags.REVIEW_OTHERS), verticalArrangement = Arrangement.spacedBy(N3Spacing.xs)) {
                Text(stringResource(R.string.listening_review_why_wrong), style = MaterialTheme.typography.titleSmall)
                others.forEach { o ->
                    Column(Modifier.fillMaxWidth().testTag(ListeningTags.reviewOption(o.id)), verticalArrangement = Arrangement.spacedBy(N3Spacing.xxs)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(N3Spacing.xs)) {
                            Text("${optionNumber(ui, o.id)}. ${o.text}", style = MaterialTheme.typography.bodyLarge.japanese(), modifier = Modifier.weight(1f))
                            if (o.id == ui.selectedOptionId) Tag(stringResource(R.string.listening_review_you_chose), tone = TagTone.Neutral)
                        }
                        Caption(o.feedbackVi!!)
                    }
                }
            }
        }
    }
}

/**
 * 5–6, 8. The transcript: the whole question's audio on top (play / pause, the chunk practice, position,
 * speed), then each line with its speaker, its own play button and its chunks; the evidence lines marked;
 * the Vietnamese translation off until switched on (the switch only when the lesson has translations).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TranscriptSection(ui: AnswerReviewUi, actions: ReviewActions) {
    val lesson = ui.lesson
    val evidence = evidenceOf(lesson)
    val hasTranslation = lesson.utterances.any { it.translationVi != null || it.chunks.any { c -> c.meaningVi != null } }
    var translation by rememberSaveable { mutableStateOfFalse() }
    N3Card(modifier = Modifier.testTag(ListeningTags.TRANSCRIPT)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.listening_transcript), style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f).semantics { heading() })
            if (hasTranslation) {
                val label = stringResource(R.string.listening_review_translation)
                Caption(label)
                Switch(checked = translation, onCheckedChange = { translation = it }, modifier = Modifier.testTag(ListeningTags.TRANSLATION_TOGGLE).semantics { contentDescription = label })
            }
        }
        AudioRow(ui, actions)
        if (evidence.isNotEmpty()) Caption(stringResource(R.string.listening_review_evidence_hint))
        lesson.utterances.forEach { u ->
            val isEvidence = u.index in evidence
            val speaker = lesson.speakers.firstOrNull { it.id == u.speakerId }?.label ?: stringResource(R.string.listening_review_narrator)
            val playing = ui.segmentState(ListeningLessonAudio.utteranceSegment(u.index)) == SegmentPlayState.PLAYING
            val c = ListeningTheme.colors
            Column(
                Modifier.fillMaxWidth()
                    .background(
                        when {
                            playing -> c.audioPlaying.container
                            isEvidence -> MaterialTheme.colorScheme.secondaryContainer
                            else -> MaterialTheme.colorScheme.surface.copy(alpha = 0f)
                        },
                        MaterialTheme.shapes.small,
                    )
                    .padding(N3Spacing.xs)
                    .testTag(ListeningTags.utterance(u.index)),
                verticalArrangement = Arrangement.spacedBy(N3Spacing.xs),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(N3Spacing.xs)) {
                    Text(speaker, style = MaterialTheme.typography.labelLarge.japanese(), modifier = Modifier.testTag(ListeningTags.speaker(u.index)))
                    if (isEvidence) Tag(stringResource(R.string.listening_review_evidence), tone = TagTone.Accent, modifier = Modifier.testTag(ListeningTags.evidence(u.index)))
                    Row(Modifier.weight(1f)) {}
                    if (u.audio != null && !ui.audioMissing) {
                        val id = ListeningLessonAudio.utteranceSegment(u.index)
                        SegmentButton(ui.segmentState(id), R.string.listening_play_line, onClick = { actions.playSegment(id) }, modifier = Modifier.testTag(ListeningTags.segment(id)))
                    }
                }
                Text(u.text, style = MaterialTheme.typography.bodyLarge.japanese())
                if (translation) u.translationVi?.let { Caption(it, Modifier.testTag(ListeningTags.translation(u.index))) }
                val chunks = u.chunks.withIndex().filter { it.value.audio != null }
                if (chunks.isNotEmpty() && !ui.audioMissing) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(N3Spacing.xs), verticalArrangement = Arrangement.spacedBy(N3Spacing.xs)) {
                        chunks.forEach { (ci, chunk) ->
                            val id = ListeningLessonAudio.chunkSegment(u.index, ci)
                            ChunkChip(
                                chunk.text + if (translation && chunk.meaningVi != null) " · ${chunk.meaningVi}" else "",
                                ui.segmentState(id),
                                onClick = { actions.playSegment(id) },
                                modifier = Modifier.testTag(ListeningTags.segment(id)),
                            )
                        }
                    }
                }
            }
        }
    }
}

/** The question's own audio: play all (or go on), the chunk practice when the lesson has chunk audio, speed. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AudioRow(ui: AnswerReviewUi, actions: ReviewActions) {
    Column(Modifier.fillMaxWidth().testTag(ListeningTags.REVIEW_AUDIO), verticalArrangement = Arrangement.spacedBy(N3Spacing.xs)) {
        if (ui.audioMissing) {
            Text(stringResource(R.string.listening_audio_file_missing), color = MaterialTheme.colorScheme.error, modifier = Modifier.testTag(ListeningTags.AUDIO_ERROR))
            return@Column
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(N3Spacing.s), verticalArrangement = Arrangement.spacedBy(N3Spacing.xs)) {
            if (ui.lessonPlaying) {
                ListeningPlayButton(stringResource(R.string.listening_pause), playing = true, onClick = actions.pause, modifier = Modifier.testTag(ListeningTags.REPLAY_ALL))
            } else {
                ListeningPlayButton(
                    stringResource(if (ui.lessonPaused) R.string.listening_segment_resume else R.string.listening_review_replay_all),
                    playing = false, onClick = actions.playLesson, modifier = Modifier.testTag(ListeningTags.REPLAY_ALL),
                )
            }
            if (ui.hasChunkAudio) {
                if (ui.chunkPracticeOn) {
                    ListeningPlayButton(stringResource(R.string.listening_pause), playing = true, onClick = actions.pause, outlined = true, modifier = Modifier.testTag(ListeningTags.CHUNK_PRACTICE))
                } else {
                    ListeningPlayButton(stringResource(R.string.listening_review_chunk_practice), playing = false, onClick = actions.practiceChunks, outlined = true, modifier = Modifier.testTag(ListeningTags.CHUNK_PRACTICE))
                }
            }
        }
        if (ui.chunkPracticeOn) Caption(stringResource(R.string.listening_review_chunk_practice_hint))
        PlaybackProgress(ui.playback)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(N3Spacing.xs)) {
            PlaybackSpeed.entries.forEach { speed ->
                FilterChip(
                    selected = ui.speed == speed, onClick = { actions.setSpeed(speed) },
                    label = { Text("${speed.factor}x") },
                    modifier = Modifier.heightIn(min = ListeningDimens.minTouchTarget).testTag(ListeningTags.speed(speed)),
                )
            }
        }
    }
}

/** The evidence lines the content names (indices that exist in the transcript); nothing is guessed. */
private fun evidenceOf(lesson: ListeningLesson): Set<Int> {
    val indices = lesson.utterances.mapTo(HashSet()) { it.index }
    return lesson.questions.first().evidenceUtterances.filterTo(LinkedHashSet()) { it in indices }
}

/** 7. The evidence, quoted with its audio: only when the content says which lines it is. */
@Composable
private fun EvidenceSection(ui: AnswerReviewUi, actions: ReviewActions) {
    val lesson = ui.lesson
    val evidence = evidenceOf(lesson)
    if (evidence.isEmpty()) return
    N3Card(modifier = Modifier.testTag(ListeningTags.REVIEW_EVIDENCE)) {
        Text(stringResource(R.string.listening_review_evidence_title), style = MaterialTheme.typography.titleSmall, modifier = Modifier.semantics { heading() })
        evidence.forEach { i ->
            val u = lesson.utterances.first { it.index == i }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(N3Spacing.xs)) {
                Text("「${u.text}」", style = MaterialTheme.typography.bodyLarge.japanese(), modifier = Modifier.weight(1f))
                if (u.audio != null && !ui.audioMissing) {
                    val id = ListeningLessonAudio.utteranceSegment(i)
                    val label = stringResource(R.string.listening_play_line)
                    OptionListenButton(ui.segmentState(id), onClick = { actions.playSegment(id) }, modifier = Modifier.testTag(ListeningTags.evidencePlay(i)).semantics { contentDescription = label })
                }
            }
        }
    }
}

private fun mutableStateOfFalse() = androidx.compose.runtime.mutableStateOf(false)

@Composable
private fun KeyPointsSection(extras: ReviewExtras, actions: ReviewActions) {
    if (extras.vocabulary.isEmpty() && extras.grammar.isEmpty()) return
    N3Card(modifier = Modifier.testTag(ListeningTags.KEY_POINTS)) {
        if (extras.vocabulary.isNotEmpty()) {
            Text(stringResource(R.string.listening_review_vocabulary), style = MaterialTheme.typography.titleSmall)
            extras.vocabulary.forEach { w ->
                Row(Modifier.fillMaxWidth().testTag(ListeningTags.keyWord(w.text)), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(w.text + (w.reading?.takeIf { it != w.text }?.let { "（$it）" } ?: ""), style = MaterialTheme.typography.bodyLarge.japanese())
                        w.meaningVi?.let { Caption(it) }
                        if (w.saveFailed) Caption(stringResource(R.string.listening_review_save_word_failed))
                    }
                    when {
                        w.vocabularyId != null -> TextButton(onClick = { actions.openVocabulary(w.vocabularyId) }) { Text(stringResource(R.string.listening_review_open)) }
                        w.canSave -> TextButton(onClick = { actions.saveWord(w.text) }, enabled = !w.saving) { Text(stringResource(R.string.listening_review_save_word)) }
                    }
                }
            }
        }
        if (extras.grammar.isNotEmpty()) {
            Text(stringResource(R.string.listening_review_grammar), style = MaterialTheme.typography.titleSmall)
            extras.grammar.forEach { g ->
                Row(Modifier.fillMaxWidth().testTag(ListeningTags.keyGrammar(g.pattern)), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(g.pattern, style = MaterialTheme.typography.bodyLarge.japanese())
                        g.meaningVi?.let { Caption(it) }
                    }
                    if (g.grammarId != null) TextButton(onClick = { actions.openGrammar(g.grammarId) }) { Text(stringResource(R.string.listening_review_open)) }
                }
            }
        }
    }
}

internal fun reasonRes(r: ListeningDifficultyReason) = when (r) {
    ListeningDifficultyReason.UNKNOWN_WORD -> R.string.listening_reason_word
    ListeningDifficultyReason.GRAMMAR -> R.string.listening_reason_grammar
    ListeningDifficultyReason.SOUND_RECOGNITION -> R.string.listening_reason_sound
    ListeningDifficultyReason.LONG_SENTENCE -> R.string.listening_reason_long
    ListeningDifficultyReason.MEMORY -> R.string.listening_reason_memory
    ListeningDifficultyReason.DISTRACTOR -> R.string.listening_reason_distractor
}

/** The learner's own reasons (several allowed), stored at once; stated as the learner's view only. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SelfReportSection(extras: ReviewExtras, actions: ReviewActions) {
    N3Card(modifier = Modifier.testTag(ListeningTags.SELF_REPORT)) {
        Text(stringResource(R.string.listening_reason_title), style = MaterialTheme.typography.titleSmall)
        Caption(stringResource(R.string.listening_reason_note))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(N3Spacing.xs)) {
            ListeningDifficultyReason.entries.forEach { r ->
                FilterChip(
                    selected = r in extras.reasons, onClick = { actions.toggleReason(r) },
                    label = { Text(stringResource(reasonRes(r))) },
                    modifier = Modifier.testTag(ListeningTags.reason(r)),
                )
            }
        }
        when {
            extras.reasonsFailed -> Text(stringResource(R.string.listening_reason_failed), color = MaterialTheme.colorScheme.error)
            extras.reasonsSaved -> Caption(stringResource(R.string.listening_reason_saved), Modifier.testTag(ListeningTags.REASON_SAVED))
        }
    }
}
