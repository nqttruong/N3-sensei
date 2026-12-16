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
import com.n3sensei.app.feature.listening.ui.ListeningVisualState
import com.n3sensei.app.feature.listening.ui.ListeningStateBadge
import com.n3sensei.app.feature.listening.ui.ListeningPlaybackStatus
import com.n3sensei.app.feature.listening.ui.ListeningDimens
import com.n3sensei.app.feature.listening.ui.ListeningAudioTags
import com.n3sensei.app.feature.listening.ui.ListeningAudioPermissions
import com.n3sensei.app.feature.listening.ui.ListeningAudioControls
import com.n3sensei.app.domain.listening.player.PlaybackStatus
import com.n3sensei.app.domain.listening.player.PlaybackState
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.Alignment
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.material3.Surface
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.layout.heightIn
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
            DictationUi.Loading -> com.n3sensei.app.feature.listening.ui.ListeningScreenSkeleton()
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
    val result = ui.result
    Column(Modifier.fillMaxSize()) {
        DictationHeader(m)
        // The body scrolls; the action bar below stays above the keyboard (the app pads the IME).
        Column(
            Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = N3Spacing.screen, vertical = N3Spacing.m),
            verticalArrangement = Arrangement.spacedBy(N3Spacing.m),
        ) {
            if (ui.unsaved.isNotEmpty()) {
                N3Card(modifier = Modifier.testTag(ListeningTags.DICTATION_UNSAVED)) {
                    Text(stringResource(R.string.dictation_save_failed))
                    TextButton(onClick = actions.retrySave, modifier = Modifier.heightIn(min = ListeningDimens.minTouchTarget)) { Text(stringResource(R.string.listening_retry)) }
                }
            }
            if (m.stage == DictationStage.DONE) {
                DoneCards(ui, actions)
                return@Column
            }
            if (m.stage == DictationStage.MAIN) ConditionsCard(ui, actions)
            AudioCard(ui, actions)
            if (result == null) {
                Caption(stringResource(R.string.dictation_instruction))
                AnswerField(ui, actions)
            } else {
                ResultBlock(result, ui.task?.item?.focusVi)
                ui.task?.let { TranscriptCard(it, result) }
            }
        }
        DictationActionBar(ui, actions)
    }
}

/** Which line of how many, and how far the item is. */
@Composable
private fun DictationHeader(m: com.n3sensei.app.domain.listening.dictation.DictationState) {
    Column(Modifier.fillMaxWidth().padding(start = N3Spacing.screen, end = N3Spacing.screen, top = N3Spacing.s, bottom = N3Spacing.xs), verticalArrangement = Arrangement.spacedBy(N3Spacing.xs)) {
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
        LinearProgressIndicator(progress = { done / steps }, modifier = Modifier.fillMaxWidth().testTag(ListeningTags.DICTATION_PROGRESS))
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
                    modifier = Modifier.heightIn(min = ListeningDimens.minTouchTarget).testTag(ListeningTags.dictationConditions(c)),
                )
            }
        }
        val max = m.conditions.maxListens
        Caption(if (max == null) stringResource(R.string.dictation_conditions_practice_note) else stringResource(R.string.dictation_conditions_test_note, max))
        if (!m.canChangeConditions) Caption(stringResource(R.string.dictation_conditions_locked))
    }
}

/**
 * The shared Now Playing controls for the line: before the answer each play is a listen (counted, limited by
 * the conditions, at the speeds they allow); after it, listening again is free and every speed is offered.
 */
@Composable
private fun AudioCard(ui: DictationUi.Ready, actions: DictationActions) {
    val m = ui.machine
    val current = m.current
    val thisLine = ui.playingLine == m.stage
    // Played to the end: the view model lets go of the line, the player still says ENDED; the last line
    // heard is this one (a new line stops the player first).
    val endedHere = ui.playingLine == null && current.heard && ui.playback.status == PlaybackStatus.ENDED
    val playback = if (thisLine || endedHere) ui.playback else PlaybackState()
    val pausedThis = thisLine && ui.playback.status == PlaybackStatus.READY
    val speeds = if (current.submitted) PlaybackSpeed.entries else m.conditions.speeds.sortedBy { it.factor }
    N3Card(modifier = Modifier.testTag(ListeningTags.DICTATION_AUDIO)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.dictation_audio_title), style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
            ListeningPlaybackStatus(playback)
        }
        ListeningAudioControls(
            playback = playback,
            speed = ui.speed,
            permissions = ListeningAudioPermissions(canSeek = false, canReplay = false, speeds = speeds, canPlay = thisLine && ui.playing || pausedThis || m.canPlay),
            onPlay = actions.play,
            onPause = actions.pause,
            onSpeed = actions.setSpeed,
            tags = dictationAudioTags,
            playLabel = stringResource(
                when {
                    pausedThis -> R.string.listening_segment_resume
                    current.heard -> R.string.dictation_play_again
                    else -> R.string.dictation_play
                },
            ),
            seekLockedLabel = stringResource(R.string.dictation_progress_label),
        )
        val max = m.conditions.maxListens
        Text(
            if (max == null) stringResource(R.string.dictation_listens, current.listens) else stringResource(R.string.dictation_listens_left, current.listens, max),
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.testTag(ListeningTags.DICTATION_LISTENS),
        )
        if (!current.submitted && m.listensLeft == 0) Caption(stringResource(R.string.dictation_no_listens_left))
    }
}

private val dictationAudioTags = ListeningAudioTags(play = ListeningTags.DICTATION_PLAY, speedItem = { ListeningTags.speed(it) })

/**
 * The Japanese answer. The field keeps its own [TextFieldValue] (the IME's composing kana stays underlined
 * and is not reset by a late state update), saved across rotation; each change goes to the view model,
 * which keeps it across process death. One field per line: a new line starts empty.
 */
@Composable
private fun AnswerField(ui: DictationUi.Ready, actions: DictationActions) {
    var field by rememberSaveable(ui.machine.stage, stateSaver = TextFieldValue.Saver) {
        mutableStateOf(TextFieldValue(ui.input, TextRange(ui.input.length)))
    }
    OutlinedTextField(
        value = field,
        onValueChange = {
            val changed = it.text != field.text
            field = it
            if (changed) actions.setInput(it.text)
        },
        label = { Text(stringResource(R.string.dictation_input_label)) },
        supportingText = { Text(stringResource(R.string.dictation_input_hint)) },
        textStyle = MaterialTheme.typography.titleMedium.japanese(),
        minLines = 3,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text, autoCorrectEnabled = false),
        modifier = Modifier.fillMaxWidth().testTag(ListeningTags.DICTATION_INPUT),
    )
}

/** Check (before the answer), Continue (after), or start again / finish (at the end). Never covers the body. */
@Composable
private fun DictationActionBar(ui: DictationUi.Ready, actions: DictationActions) {
    val m = ui.machine
    Surface(tonalElevation = 3.dp, shadowElevation = 3.dp, modifier = Modifier.fillMaxWidth().testTag(ListeningTags.DICTATION_ACTION_BAR)) {
        Column(Modifier.padding(horizontal = N3Spacing.screen, vertical = N3Spacing.s), verticalArrangement = Arrangement.spacedBy(N3Spacing.xs)) {
            when {
                m.stage == DictationStage.DONE -> Row(horizontalArrangement = Arrangement.spacedBy(N3Spacing.s)) {
                    OutlinedButton(onClick = actions.restart, modifier = Modifier.weight(1f).heightIn(min = ListeningDimens.minTouchTarget).testTag(ListeningTags.DICTATION_RESTART)) { Text(stringResource(R.string.dictation_restart)) }
                    Button(onClick = actions.back, modifier = Modifier.weight(1f).heightIn(min = ListeningDimens.minTouchTarget).testTag(ListeningTags.DICTATION_DONE)) { Text(stringResource(R.string.dictation_done)) }
                }
                ui.result == null -> {
                    val heard = m.current.heard
                    if (!heard) Caption(stringResource(R.string.dictation_listen_first))
                    Button(
                        onClick = actions.submit,
                        enabled = heard && ui.input.isNotBlank(),
                        modifier = Modifier.fillMaxWidth().heightIn(min = ListeningDimens.minTouchTarget).testTag(ListeningTags.DICTATION_SUBMIT),
                    ) { Text(stringResource(R.string.dictation_submit)) }
                }
                else -> Button(onClick = actions.next, modifier = Modifier.fillMaxWidth().heightIn(min = ListeningDimens.minTouchTarget).testTag(ListeningTags.DICTATION_NEXT)) {
                    Text(stringResource(if (m.stage == DictationStage.MAIN && m.hasSimilar) R.string.dictation_to_similar else R.string.dictation_to_summary))
                }
            }
        }
    }
}

// ---- After the answer ----

/**
 * The checker's result as it is: its two scores, the line and the answer marked character by character, how
 * many runs were right, missing, wrong, extra, a writing variant or unclassified (from its errors), then
 * each error with its evidence. An error the checker could not classify is never called a hearing error.
 */
@Composable
private fun ResultBlock(result: DictationResult, focusVi: String?) {
    N3Card(modifier = Modifier.testTag(ListeningTags.DICTATION_RESULT)) {
        if (result.correct) {
            ListeningStateBadge(ListeningVisualState.CORRECT, label = stringResource(R.string.dictation_all_correct))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(N3Spacing.s), modifier = Modifier.fillMaxWidth()) {
            ScoreTile(stringResource(R.string.dictation_score_listening, percent(result.listeningAccuracy)), Modifier.weight(1f).testTag(ListeningTags.DICTATION_SCORE_LISTENING))
            ScoreTile(stringResource(R.string.dictation_score_accuracy, percent(result.accuracy)), Modifier.weight(1f).testTag(ListeningTags.DICTATION_SCORE_ACCURACY))
        }
        if (result.errors.any { it.source == DictationErrorSource.WRITING }) Caption(stringResource(R.string.dictation_score_note))
        SegmentCounts(result)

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
}

@Composable
private fun ScoreTile(text: String, modifier: Modifier = Modifier) {
    Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.secondaryContainer, contentColor = MaterialTheme.colorScheme.onSecondaryContainer, modifier = modifier) {
        Text(text, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(horizontal = N3Spacing.s, vertical = N3Spacing.s))
    }
}

/** Runs of the line by the checker's own verdicts: right (runs of correct marks), then its errors by kind. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SegmentCounts(result: DictationResult) {
    val counts = segmentCounts(result)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(N3Spacing.xs), verticalArrangement = Arrangement.spacedBy(N3Spacing.xs), modifier = Modifier.testTag(ListeningTags.DICTATION_SEGMENTS)) {
        counts.forEach { (kind, n) ->
            if (n == 0) return@forEach
            val label = stringResource(kind.label, n)
            // Right / wrong as state badges (icon + word); writing variants and unclassified as plain tags.
            when (val state = kind.state) {
                null -> Tag(label)
                else -> ListeningStateBadge(state, label = label)
            }
        }
    }
}

internal enum class SegmentKind(@StringRes val label: Int, val state: ListeningVisualState?) {
    RIGHT(R.string.dictation_seg_right, ListeningVisualState.CORRECT),
    MISSING(R.string.dictation_seg_missing, ListeningVisualState.INCORRECT),
    WRONG(R.string.dictation_seg_wrong, ListeningVisualState.INCORRECT),
    EXTRA(R.string.dictation_seg_extra, ListeningVisualState.INCORRECT),
    WRITING(R.string.dictation_seg_writing, null),
    UNCLASSIFIED(R.string.dictation_seg_unclassified, null),
}

/** Counts read off the checker's result (marks and typed errors); nothing is compared here. */
internal fun segmentCounts(result: DictationResult): List<Pair<SegmentKind, Int>> {
    var right = 0
    var previous: CharMark? = null
    result.lineMarks.forEach { mark ->
        if (mark == CharMark.CORRECT && previous != CharMark.CORRECT) right++
        if (mark != CharMark.NEUTRAL) previous = mark
    }
    val e = result.errors
    return listOf(
        SegmentKind.RIGHT to right,
        SegmentKind.MISSING to e.count { it.type == DictationErrorType.OMISSION },
        SegmentKind.WRONG to e.count { it.source == DictationErrorSource.LISTENING && it.type != DictationErrorType.OMISSION && it.type != DictationErrorType.ADDITION },
        SegmentKind.EXTRA to e.count { it.type == DictationErrorType.ADDITION },
        SegmentKind.WRITING to e.count { it.source == DictationErrorSource.WRITING },
        SegmentKind.UNCLASSIFIED to e.count { it.source == DictationErrorSource.UNKNOWN },
    )
}

/**
 * After the answer: the line as written, its Vietnamese meaning (when the lesson has one), and the other
 * writings the checker accepts for its words (verified readings and variants from the bank).
 */
@Composable
private fun TranscriptCard(task: com.n3sensei.app.domain.listening.dictation.DictationTask, result: DictationResult) {
    N3Card(modifier = Modifier.testTag(ListeningTags.DICTATION_TRANSCRIPT)) {
        Text(stringResource(R.string.dictation_transcript_title), style = MaterialTheme.typography.titleSmall, modifier = Modifier.semantics { heading() })
        Text(japaneseText(task.utterance.text), style = MaterialTheme.typography.titleMedium.japanese())
        task.utterance.translationVi?.let { Text(it, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.testTag(ListeningTags.DICTATION_TRANSLATION)) }
        val variants = task.target.units.filter { it.writings.size > 1 }
        if (variants.isNotEmpty()) {
            Caption(stringResource(R.string.dictation_variants_title))
            Column(Modifier.testTag(ListeningTags.DICTATION_VARIANTS), verticalArrangement = Arrangement.spacedBy(N3Spacing.xxs)) {
                variants.forEach { u -> Text(japaneseText(u.writings.joinToString(" = ")), style = MaterialTheme.typography.bodyLarge.japanese()) }
            }
        }
        Caption(stringResource(R.string.dictation_accepted_note))
    }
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
            ListeningPlayButton(
                stringResource(if (ui.playing && ui.playingLine == DictationStage.MAIN) R.string.listening_pause else R.string.dictation_line_play),
                playing = ui.playing && ui.playingLine == DictationStage.MAIN, outlined = true,
                onClick = { actions.playLine(DictationStage.MAIN) }, modifier = Modifier.testTag(ListeningTags.dictationLine(DictationStage.MAIN)),
            )
            Text(japaneseText(it.line), style = MaterialTheme.typography.bodyLarge.japanese())
        }
        val similar = ui.similarResult
        if (similar != null) {
            Text(stringResource(R.string.dictation_summary_similar, percent(similar.listeningAccuracy), percent(similar.accuracy)))
            ListeningPlayButton(
                stringResource(if (ui.playing && ui.playingLine == DictationStage.SIMILAR) R.string.listening_pause else R.string.dictation_line_play),
                playing = ui.playing && ui.playingLine == DictationStage.SIMILAR, outlined = true,
                onClick = { actions.playLine(DictationStage.SIMILAR) }, modifier = Modifier.testTag(ListeningTags.dictationLine(DictationStage.SIMILAR)),
            )
            Text(japaneseText(similar.line), style = MaterialTheme.typography.bodyLarge.japanese())
        } else if (!ui.machine.hasSimilar) {
            Caption(stringResource(R.string.dictation_summary_no_similar))
        }
        Caption(stringResource(R.string.dictation_stats_note))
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
