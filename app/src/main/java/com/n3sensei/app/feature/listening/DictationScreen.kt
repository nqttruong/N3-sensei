package com.n3sensei.app.feature.listening

import androidx.annotation.StringRes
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
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.n3sensei.app.R
import com.n3sensei.app.core.designsystem.component.Caption
import com.n3sensei.app.core.designsystem.component.InfoBanner
import com.n3sensei.app.core.designsystem.component.N3Card
import com.n3sensei.app.core.designsystem.component.Tag
import com.n3sensei.app.core.designsystem.component.TagTone
import com.n3sensei.app.core.designsystem.theme.N3Spacing
import com.n3sensei.app.core.designsystem.theme.japanese
import com.n3sensei.app.core.designsystem.theme.japaneseText
import com.n3sensei.app.core.ui.state.LoadingContent
import com.n3sensei.app.domain.listening.dictation.CharMark
import com.n3sensei.app.domain.listening.dictation.DictationConditions
import com.n3sensei.app.domain.listening.dictation.DictationError
import com.n3sensei.app.domain.listening.dictation.DictationErrorSource
import com.n3sensei.app.domain.listening.dictation.DictationErrorType
import com.n3sensei.app.domain.listening.dictation.DictationEvidence
import com.n3sensei.app.domain.listening.dictation.DictationProblem
import com.n3sensei.app.domain.listening.dictation.DictationResult
import com.n3sensei.app.domain.listening.dictation.DictationStage
import com.n3sensei.app.domain.listening.player.PlaybackSpeed
import kotlin.math.roundToInt

/** What the dictation screen can ask of its view model. */
data class DictationActions(
    val setConditions: (DictationConditions) -> Unit = {},
    val play: () -> Unit = {},
    val pause: () -> Unit = {},
    val playLine: (DictationStage) -> Unit = {},
    val setSpeed: (PlaybackSpeed) -> Unit = {},
    val setInput: (String) -> Unit = {},
    val submit: () -> Unit = {},
    val next: () -> Unit = {},
    val restart: () -> Unit = {},
    val retrySave: () -> Unit = {},
    val back: () -> Unit = {},
)

@Composable
fun DictationScreen(viewModel: DictationViewModel, onBack: () -> Unit, modifier: Modifier = Modifier) {
    val ui by viewModel.ui.collectAsStateWithLifecycle()
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { viewModel.onBackground() }
    DictationContent(
        ui,
        DictationActions(
            setConditions = viewModel::setConditions, play = viewModel::play, pause = viewModel::pause, playLine = viewModel::playLine,
            setSpeed = viewModel::setSpeed, setInput = viewModel::setInput, submit = viewModel::submit, next = viewModel::next,
            restart = viewModel::restart, retrySave = viewModel::retrySave, back = onBack,
        ),
        modifier,
    )
}

@Composable
fun DictationContent(ui: DictationUi, actions: DictationActions, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxSize().testTag(ListeningTags.DICTATION)) {
        when (ui) {
            DictationUi.Loading -> LoadingContent()
            DictationUi.NotFound -> Column(Modifier.padding(N3Spacing.screen), verticalArrangement = Arrangement.spacedBy(N3Spacing.m)) {
                Text(stringResource(R.string.dictation_not_found))
                OutlinedButton(onClick = actions.back) { Text(stringResource(R.string.listening_session_back)) }
            }
            is DictationUi.Unusable -> Column(Modifier.padding(N3Spacing.screen), verticalArrangement = Arrangement.spacedBy(N3Spacing.m)) {
                N3Card(modifier = Modifier.testTag(ListeningTags.CONTENT_PROBLEM)) {
                    Text(ui.title, style = MaterialTheme.typography.titleMedium)
                    Text(stringResource(R.string.dictation_unusable_explained))
                    ui.problems.filter { it.blocking }.forEach { Caption("• " + stringResource(problemRes(it))) }
                }
                OutlinedButton(onClick = actions.back) { Text(stringResource(R.string.listening_session_back)) }
            }
            is DictationUi.Ready -> Ready(ui, actions)
        }
    }
}

@Composable
private fun Ready(ui: DictationUi.Ready, actions: DictationActions) {
    val m = ui.machine
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = N3Spacing.screen, vertical = N3Spacing.m),
        verticalArrangement = Arrangement.spacedBy(N3Spacing.m),
    ) {
        Text(
            stringResource(stageTitle(m.stage, m.hasSimilar)),
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.semantics { heading() }.testTag(ListeningTags.DICTATION_STAGE),
        )
        val steps = if (m.hasSimilar) 2f else 1f
        val done = when (m.stage) {
            DictationStage.MAIN -> if (m.main.submitted) 1f else 0f
            DictationStage.SIMILAR -> 1f + if (m.similar.submitted) 1f else 0f
            DictationStage.DONE -> steps
        }
        LinearProgressIndicator(progress = { done / steps }, modifier = Modifier.fillMaxWidth())

        if (ui.unsaved.isNotEmpty()) {
            N3Card(modifier = Modifier.testTag(ListeningTags.DICTATION_UNSAVED)) {
                Text(stringResource(R.string.dictation_save_failed))
                TextButton(onClick = actions.retrySave) { Text(stringResource(R.string.listening_retry)) }
            }
        }

        if (m.stage == DictationStage.DONE) {
            DoneCards(ui, actions)
            return@Column
        }
        if (m.stage == DictationStage.MAIN) ConditionsCard(ui, actions)
        ListenCard(ui, actions)
        val result = ui.result
        if (result == null) {
            InputCard(ui, actions)
        } else {
            ResultBlock(result, ui.task?.item?.focusVi)
            Button(onClick = actions.next, modifier = Modifier.testTag(ListeningTags.DICTATION_NEXT)) {
                Text(stringResource(if (m.stage == DictationStage.MAIN && m.hasSimilar) R.string.dictation_to_similar else R.string.dictation_to_summary))
            }
        }
    }
}

// ---- Before the answer ----

@Composable
private fun ConditionsCard(ui: DictationUi.Ready, actions: DictationActions) {
    val m = ui.machine
    N3Card {
        Text(stringResource(R.string.dictation_conditions), style = MaterialTheme.typography.titleSmall)
        Row(horizontalArrangement = Arrangement.spacedBy(N3Spacing.xs)) {
            DictationConditions.entries.forEach { c ->
                FilterChip(
                    selected = m.conditions == c,
                    enabled = m.canChangeConditions,
                    onClick = { actions.setConditions(c) },
                    label = { Text(stringResource(if (c == DictationConditions.PRACTICE) R.string.dictation_conditions_practice else R.string.dictation_conditions_test)) },
                    modifier = Modifier.testTag(ListeningTags.dictationConditions(c)),
                )
            }
        }
        val max = m.conditions.maxListens
        Caption(if (max == null) stringResource(R.string.dictation_conditions_practice_note) else stringResource(R.string.dictation_conditions_test_note, max))
        if (!m.canChangeConditions) Caption(stringResource(R.string.dictation_conditions_locked))
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ListenCard(ui: DictationUi.Ready, actions: DictationActions) {
    val m = ui.machine
    val current = m.current
    N3Card {
        val playingThis = ui.playing && ui.playingLine == m.stage
        val pausedThis = ui.playingLine == m.stage && ui.playback.status == com.n3sensei.app.domain.listening.player.PlaybackStatus.READY
        Button(
            onClick = if (playingThis) actions.pause else actions.play,
            enabled = playingThis || pausedThis || m.canPlay,
            modifier = Modifier.testTag(ListeningTags.DICTATION_PLAY),
        ) {
            Text(
                stringResource(
                    when {
                        playingThis -> R.string.listening_pause
                        pausedThis -> R.string.listening_segment_resume
                        current.heard -> R.string.dictation_play_again
                        else -> R.string.dictation_play
                    },
                ),
            )
        }
        if (ui.playingLine == m.stage) PlaybackProgress(ui.playback)
        val max = m.conditions.maxListens
        Text(
            if (max == null) stringResource(R.string.dictation_listens, current.listens) else stringResource(R.string.dictation_listens_left, current.listens, max),
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.testTag(ListeningTags.DICTATION_LISTENS),
        )
        if (!current.submitted && m.listensLeft == 0) Caption(stringResource(R.string.dictation_no_listens_left))
        // Slower speeds only where the conditions allow them (always after the answer).
        val speeds = if (current.submitted) PlaybackSpeed.entries else m.conditions.speeds.sortedBy { it.factor }
        if (speeds.size > 1) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(N3Spacing.xs)) {
                speeds.forEach { s ->
                    FilterChip(selected = ui.speed == s, onClick = { actions.setSpeed(s) }, label = { Text("${s.factor}x") }, modifier = Modifier.testTag(ListeningTags.speed(s)))
                }
            }
        }
    }
}

@Composable
private fun InputCard(ui: DictationUi.Ready, actions: DictationActions) {
    val heard = ui.machine.current.heard
    N3Card {
        OutlinedTextField(
            value = ui.input,
            onValueChange = actions.setInput,
            label = { Text(stringResource(R.string.dictation_input_label)) },
            textStyle = MaterialTheme.typography.bodyLarge.japanese(),
            minLines = 2,
            modifier = Modifier.fillMaxWidth().testTag(ListeningTags.DICTATION_INPUT),
        )
        Caption(stringResource(R.string.dictation_input_hint))
        if (!heard) Caption(stringResource(R.string.dictation_listen_first))
        Button(
            onClick = actions.submit,
            enabled = heard && ui.input.isNotBlank(),
            modifier = Modifier.testTag(ListeningTags.DICTATION_SUBMIT),
        ) { Text(stringResource(R.string.dictation_submit)) }
    }
}

// ---- After the answer ----

@Composable
private fun ResultBlock(result: DictationResult, focusVi: String?) {
    N3Card(modifier = Modifier.testTag(ListeningTags.DICTATION_RESULT)) {
        if (result.correct) {
            Text(stringResource(R.string.dictation_all_correct), style = MaterialTheme.typography.titleSmall)
        }
        Text(stringResource(R.string.dictation_score_listening, percent(result.listeningAccuracy)), style = MaterialTheme.typography.titleSmall)
        Text(stringResource(R.string.dictation_score_accuracy, percent(result.accuracy)))
        if (result.errors.any { it.source == DictationErrorSource.WRITING }) Caption(stringResource(R.string.dictation_score_note))

        Caption(stringResource(R.string.dictation_line_label))
        Text(marked(result.line, result.lineMarks), style = MaterialTheme.typography.titleMedium.japanese(), modifier = Modifier.testTag(ListeningTags.DICTATION_LINE))
        Caption(stringResource(R.string.dictation_answer_label))
        Text(marked(result.answer, result.answerMarks), style = MaterialTheme.typography.titleMedium.japanese(), modifier = Modifier.testTag(ListeningTags.DICTATION_ANSWER))
        if (!result.correct) Caption(stringResource(R.string.dictation_legend))
    }
    if (result.errors.isNotEmpty()) {
        Text(stringResource(R.string.dictation_errors_title), style = MaterialTheme.typography.titleSmall, modifier = Modifier.semantics { heading() })
        result.errors.forEachIndexed { i, e -> ErrorCard(e, Modifier.testTag(ListeningTags.dictationError(i))) }
    }
    focusVi?.let { InfoBanner(stringResource(R.string.dictation_focus, it)) }
    Caption(stringResource(R.string.dictation_accepted_note))
}

@Composable
private fun ErrorCard(e: DictationError, modifier: Modifier = Modifier) {
    N3Card(modifier = modifier) {
        Row(horizontalArrangement = Arrangement.spacedBy(N3Spacing.xs)) {
            Tag(stringResource(typeRes(e.type)), tone = if (e.source == DictationErrorSource.WRITING) TagTone.Info else TagTone.Accent)
            Tag(stringResource(sourceRes(e.source)))
        }
        val compare = when {
            e.answer.isEmpty() -> stringResource(R.string.dictation_error_missing, e.expected)
            e.expected.isEmpty() -> stringResource(R.string.dictation_error_extra, e.answer)
            else -> stringResource(R.string.dictation_error_compare, e.expected, e.answer)
        }
        Text(japaneseText(compare), style = MaterialTheme.typography.bodyLarge.japanese())
        Text(explanation(e), style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun explanation(e: DictationError): String {
    val note = e.note.orEmpty()
    return when (e.evidence) {
        DictationEvidence.MISSING_TEXT -> stringResource(R.string.dictation_ev_missing_text)
        DictationEvidence.EXTRA_TEXT -> stringResource(R.string.dictation_ev_extra_text)
        DictationEvidence.PARTICLE_SWAP -> stringResource(R.string.dictation_ev_particle_swap)
        DictationEvidence.PARTICLE_MISSING -> stringResource(R.string.dictation_ev_particle_missing)
        DictationEvidence.PARTICLE_EXTRA -> stringResource(R.string.dictation_ev_particle_extra)
        DictationEvidence.VOICING -> stringResource(R.string.dictation_ev_voicing)
        DictationEvidence.SMALL_KANA -> stringResource(R.string.dictation_ev_small_kana)
        DictationEvidence.GEMINATION -> stringResource(R.string.dictation_ev_gemination)
        DictationEvidence.VOWEL_LENGTH -> stringResource(R.string.dictation_ev_vowel_length)
        DictationEvidence.SOUND_MIXED -> stringResource(R.string.dictation_ev_sound_mixed)
        DictationEvidence.CONJUGATED_FORM -> stringResource(R.string.dictation_ev_conjugated, note)
        DictationEvidence.WROTE_FULL_FORM -> stringResource(R.string.dictation_ev_full_form, note)
        DictationEvidence.WROTE_SHORT_FORM -> stringResource(R.string.dictation_ev_short_form, note)
        DictationEvidence.MISHEARD_CONTRACTION -> stringResource(R.string.dictation_ev_misheard_contraction, note)
        DictationEvidence.KANA_SCRIPT -> stringResource(R.string.dictation_ev_kana_script)
        DictationEvidence.PARTICLE_SPELLING -> stringResource(R.string.dictation_ev_particle_spelling)
        DictationEvidence.JI_ZU_SPELLING -> stringResource(R.string.dictation_ev_ji_zu)
        DictationEvidence.LONG_VOWEL_MARK -> stringResource(R.string.dictation_ev_long_vowel_mark)
        DictationEvidence.HOMOPHONE -> stringResource(R.string.dictation_ev_homophone, note, e.expected)
        DictationEvidence.UNVERIFIED_KANA -> stringResource(R.string.dictation_ev_unverified_kana)
        DictationEvidence.UNVERIFIED_KANJI -> stringResource(R.string.dictation_ev_unverified_kanji)
        DictationEvidence.NO_EVIDENCE -> stringResource(R.string.dictation_ev_no_evidence)
    }
}

/** The text with each character styled by its mark; colour is never the only signal (underline / strike / weight). */
@Composable
private fun marked(text: String, marks: List<CharMark>): AnnotatedString {
    val c = MaterialTheme.colorScheme
    val correct = SpanStyle(color = c.primary)
    val wrong = SpanStyle(color = c.error, fontWeight = FontWeight.Bold)
    val missing = SpanStyle(color = c.error, background = c.errorContainer, textDecoration = TextDecoration.Underline)
    val extra = SpanStyle(color = c.error, textDecoration = TextDecoration.LineThrough)
    val writing = SpanStyle(color = c.tertiary, textDecoration = TextDecoration.Underline)
    val neutral = SpanStyle(color = c.onSurfaceVariant)
    return buildAnnotatedString {
        append(japaneseText(text))
        marks.forEachIndexed { i, mark ->
            if (i >= text.length) return@forEachIndexed
            val style = when (mark) {
                CharMark.CORRECT -> correct
                CharMark.WRONG -> wrong
                CharMark.MISSING -> missing
                CharMark.EXTRA -> extra
                CharMark.WRITING -> writing
                CharMark.NEUTRAL -> neutral
            }
            addStyle(style, i, i + 1)
        }
    }
}

// ---- The end ----

@Composable
private fun DoneCards(ui: DictationUi.Ready, actions: DictationActions) {
    N3Card(modifier = Modifier.testTag(ListeningTags.DICTATION_SUMMARY)) {
        ui.mainResult?.let {
            Text(stringResource(R.string.dictation_summary_main, percent(it.listeningAccuracy), percent(it.accuracy)))
            TextButton(onClick = { actions.playLine(DictationStage.MAIN) }, modifier = Modifier.testTag(ListeningTags.dictationLine(DictationStage.MAIN))) {
                Text(stringResource(R.string.dictation_line_play))
            }
            Text(japaneseText(it.line), style = MaterialTheme.typography.bodyLarge.japanese())
        }
        val similar = ui.similarResult
        if (similar != null) {
            Text(stringResource(R.string.dictation_summary_similar, percent(similar.listeningAccuracy), percent(similar.accuracy)))
            TextButton(onClick = { actions.playLine(DictationStage.SIMILAR) }, modifier = Modifier.testTag(ListeningTags.dictationLine(DictationStage.SIMILAR))) {
                Text(stringResource(R.string.dictation_line_play))
            }
            Text(japaneseText(similar.line), style = MaterialTheme.typography.bodyLarge.japanese())
        } else if (!ui.machine.hasSimilar) {
            Caption(stringResource(R.string.dictation_summary_no_similar))
        }
        Caption(stringResource(R.string.dictation_stats_note))
    }
    Row(horizontalArrangement = Arrangement.spacedBy(N3Spacing.s)) {
        OutlinedButton(onClick = actions.restart, modifier = Modifier.testTag(ListeningTags.DICTATION_RESTART)) { Text(stringResource(R.string.dictation_restart)) }
        Button(onClick = actions.back, modifier = Modifier.testTag(ListeningTags.DICTATION_DONE)) { Text(stringResource(R.string.dictation_done)) }
    }
}

// ---- Labels ----

internal fun percent(value: Double): Int = (value * 100).roundToInt()

@StringRes
private fun stageTitle(stage: DictationStage, hasSimilar: Boolean): Int = when (stage) {
    DictationStage.MAIN -> if (hasSimilar) R.string.dictation_stage_main else R.string.dictation_stage_single
    DictationStage.SIMILAR -> R.string.dictation_stage_similar
    DictationStage.DONE -> R.string.dictation_stage_done
}

@StringRes
internal fun typeRes(type: DictationErrorType): Int = when (type) {
    DictationErrorType.OMISSION -> R.string.dictation_type_omission
    DictationErrorType.ADDITION -> R.string.dictation_type_addition
    DictationErrorType.PARTICLE -> R.string.dictation_type_particle
    DictationErrorType.SOUND -> R.string.dictation_type_sound
    DictationErrorType.CONJUGATION -> R.string.dictation_type_conjugation
    DictationErrorType.CONTRACTION -> R.string.dictation_type_contraction
    DictationErrorType.SPELLING -> R.string.dictation_type_spelling
    DictationErrorType.UNKNOWN -> R.string.dictation_type_unknown
}

@StringRes
private fun sourceRes(source: DictationErrorSource): Int = when (source) {
    DictationErrorSource.LISTENING -> R.string.dictation_source_listening
    DictationErrorSource.WRITING -> R.string.dictation_source_writing
    DictationErrorSource.UNKNOWN -> R.string.dictation_source_unknown
}

@StringRes
private fun problemRes(p: DictationProblem): Int = when (p) {
    DictationProblem.NO_UTTERANCE -> R.string.dictation_problem_utterance
    DictationProblem.NO_AUDIO -> R.string.dictation_problem_audio
    DictationProblem.AUDIO_FILE_MISSING -> R.string.listening_audio_file_missing
    DictationProblem.EMPTY_LINE -> R.string.dictation_problem_empty
    else -> R.string.dictation_problem_other
}
