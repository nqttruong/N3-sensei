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
 * The review of one answer: result, the chosen and the correct option, why it is right and why each
 * other option is wrong (only what the content says), the Japanese transcript with speakers and the
 * evidence lines, a Vietnamese translation that can be switched on, key words and grammar (linked to
 * the app's vocabulary and grammar), audio replay of the whole question, a line, a chunk or an option,
 * the chunk practice, and the learner's own difficulty reasons.
 */
@Composable
fun AnswerReview(ui: AnswerReviewUi, actions: ReviewActions, modifier: Modifier = Modifier) {
    Column(modifier.testTag(ListeningTags.REVIEW), verticalArrangement = Arrangement.spacedBy(N3Spacing.m)) {
        if (ui.contentChanged) Caption(stringResource(R.string.listening_review_content_changed))
        ResultSection(ui, actions)
        OtherOptionsSection(ui, actions)
        AudioSection(ui, actions)
        TranscriptSection(ui, actions)
        KeyPointsSection(ui.extras, actions)
        if (ui.canReport) SelfReportSection(ui.extras, actions)
    }
}

private fun optionNumber(ui: AnswerReviewUi, id: String?) = ui.lesson.questions.first().options.indexOfFirst { it.id == id } + 1

@Composable
private fun ResultSection(ui: AnswerReviewUi, actions: ReviewActions) {
    val q = ui.lesson.questions.first()
    N3Card(modifier = Modifier.testTag(ListeningTags.RESULT)) {
        Text(
            stringResource(if (ui.correct == true) R.string.listening_result_correct else R.string.listening_result_wrong),
            style = MaterialTheme.typography.titleLarge,
            color = if (ui.correct == true) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
            modifier = Modifier.semantics { heading() },
        )
        q.prompt?.let { Text(it, style = MaterialTheme.typography.titleMedium.japanese()) }
        q.promptTranslationVi?.let { Caption(it) }
        val chosen = q.options.firstOrNull { it.id == ui.selectedOptionId }
        Caption(stringResource(R.string.listening_review_your_answer))
        if (chosen != null) {
            OptionLine(ui, chosen, Modifier.testTag(ListeningTags.REVIEW_CHOSEN), actions)
        } else {
            Text(stringResource(R.string.listening_review_no_answer))
        }
        if (ui.correct != true) {
            Caption(stringResource(R.string.listening_review_correct_answer))
            OptionLine(ui, q.correctOption, Modifier.testTag(ListeningTags.REVIEW_CORRECT), actions)
        }
        Text(stringResource(R.string.listening_review_why_correct), style = MaterialTheme.typography.titleSmall)
        Text(q.explanationVi, style = MaterialTheme.typography.bodyMedium)
        q.correctOption.feedbackVi?.let { Caption(it) }
        ui.assistance?.let { a ->
            Caption(
                stringResource(R.string.listening_assistance_summary, a.listenCount, a.playbackSpeed.toString(), ((ui.responseTimeMs ?: 0) + 500) / 1000) +
                    (if (a.transcriptShown) " · " + stringResource(R.string.listening_assistance_transcript) else ""),
            )
        }
    }
}

@Composable
private fun OptionLine(ui: AnswerReviewUi, option: ListeningOption, modifier: Modifier, actions: ReviewActions) {
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("${optionNumber(ui, option.id)}. ${option.text}", style = MaterialTheme.typography.bodyLarge.japanese())
            option.translationVi?.let { Caption(it) }
        }
        if (option.audio != null && !ui.audioMissing) {
            val id = ListeningLessonAudio.optionSegment(option.id)
            SegmentButton(ui.segmentState(id), R.string.listening_hear_option, onClick = { actions.playSegment(id) }, modifier = Modifier.testTag(ListeningTags.segment(id)))
        }
    }
}

/** Why each other option is wrong: the content's explanation, or a plain "none" when the content has none. */
@Composable
private fun OtherOptionsSection(ui: AnswerReviewUi, actions: ReviewActions) {
    val q = ui.lesson.questions.first()
    val others = q.options.filter { it.id != q.correctOptionId }
    if (others.isEmpty()) return
    N3Card(modifier = Modifier.testTag(ListeningTags.REVIEW_OTHERS)) {
        Text(stringResource(R.string.listening_review_why_wrong), style = MaterialTheme.typography.titleSmall)
        others.forEach { o ->
            OptionLine(ui, o, Modifier.testTag(ListeningTags.reviewOption(o.id)), actions)
            if (o.id == ui.selectedOptionId) Tag(stringResource(R.string.listening_review_you_chose), tone = TagTone.Neutral)
            Caption(o.feedbackVi ?: stringResource(R.string.listening_review_no_option_explanation))
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AudioSection(ui: AnswerReviewUi, actions: ReviewActions) {
    N3Card(modifier = Modifier.testTag(ListeningTags.REVIEW_AUDIO)) {
        if (ui.audioMissing) {
            Text(stringResource(R.string.listening_audio_file_missing), color = MaterialTheme.colorScheme.error, modifier = Modifier.testTag(ListeningTags.AUDIO_ERROR))
            return@N3Card
        }
        // Wraps: two labelled buttons with icons do not fit side by side on a narrow phone.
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
        // Real position / duration of what plays (the question, a line, a chunk), or why it failed.
        PlaybackProgress(ui.playback)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(N3Spacing.xs)) {
            PlaybackSpeed.entries.forEach { speed ->
                FilterChip(
                    selected = ui.speed == speed, onClick = { actions.setSpeed(speed) },
                    label = { Text("${speed.factor}x") },
                    modifier = Modifier.testTag(ListeningTags.speed(speed)),
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TranscriptSection(ui: AnswerReviewUi, actions: ReviewActions) {
    val lesson = ui.lesson
    val evidence = lesson.questions.first().evidenceUtterances.toSet()
    var translation by rememberSaveable { mutableStateOfFalse() }
    N3Card(modifier = Modifier.testTag(ListeningTags.TRANSCRIPT)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.listening_transcript), style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            Caption(stringResource(R.string.listening_review_translation))
            Switch(checked = translation, onCheckedChange = { translation = it }, modifier = Modifier.testTag(ListeningTags.TRANSLATION_TOGGLE))
        }
        if (evidence.isNotEmpty()) Caption(stringResource(R.string.listening_review_evidence_hint))
        lesson.utterances.forEach { u ->
            val isEvidence = u.index in evidence
            val speaker = lesson.speakers.firstOrNull { it.id == u.speakerId }?.label ?: stringResource(R.string.listening_review_narrator)
            Column(
                Modifier.fillMaxWidth()
                    .then(if (isEvidence) Modifier.background(MaterialTheme.colorScheme.secondaryContainer).padding(N3Spacing.xs) else Modifier)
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
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(N3Spacing.xs)) {
                        chunks.forEach { (c, chunk) ->
                            val id = ListeningLessonAudio.chunkSegment(u.index, c)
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
