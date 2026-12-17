package com.n3sensei.app.feature.listening

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.n3sensei.app.R
import com.n3sensei.app.feature.listening.ui.ListeningDimens
import com.n3sensei.app.feature.listening.ui.ListeningScreenHeader
import com.n3sensei.app.feature.listening.ui.ListeningScreenSkeleton
import com.n3sensei.app.feature.listening.ui.ListeningSectionHeader
import com.n3sensei.app.feature.listening.ui.ListeningStatRow
import com.n3sensei.app.feature.listening.ui.ListeningStatTile
import com.n3sensei.app.feature.listening.ui.ListeningStateBadge
import com.n3sensei.app.feature.listening.ui.ListeningVisualState
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import com.n3sensei.app.core.designsystem.component.Caption
import com.n3sensei.app.core.designsystem.component.InfoBanner
import com.n3sensei.app.core.designsystem.component.N3Card
import com.n3sensei.app.core.designsystem.theme.N3Spacing
import com.n3sensei.app.core.ui.state.UiState
import com.n3sensei.app.core.ui.state.UiStateContent
import com.n3sensei.app.domain.listening.diagnosis.DiagnosisConfidence
import com.n3sensei.app.domain.listening.diagnosis.DiagnosisReport
import com.n3sensei.app.domain.listening.diagnosis.DiagnosisStatus
import com.n3sensei.app.domain.listening.diagnosis.DiagnosticExercise
import com.n3sensei.app.domain.listening.diagnosis.EvidenceSummary
import com.n3sensei.app.domain.listening.diagnosis.ExerciseKind
import com.n3sensei.app.domain.listening.diagnosis.ListeningDiagnosis
import com.n3sensei.app.domain.listening.diagnosis.ListeningHypothesis
import com.n3sensei.app.domain.listening.diagnosis.SignalKind
import com.n3sensei.app.domain.repository.ListeningContentRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** The report and the titles of the lessons its exercises point to. */
data class DiagnosisUi(val report: DiagnosisReport, val lessonTitles: Map<String, String>)

class ListeningDiagnosisViewModel(
    private val load: suspend () -> DiagnosisReport,
    private val content: ListeningContentRepository,
) : ViewModel() {
    private val _state = MutableStateFlow<UiState<DiagnosisUi>>(UiState.Loading)
    val state: StateFlow<UiState<DiagnosisUi>> = _state.asStateFlow()

    init { refresh() }

    /** Recomputes if answers were added (e.g. back from an exercise); otherwise the stored report. */
    fun refresh() {
        viewModelScope.launch {
            if (_state.value !is UiState.Success) _state.value = UiState.Loading
            _state.value = try {
                val report = load()
                val ids = report.diagnoses.flatMap { d -> d.exercises.mapNotNull { it.lessonId } }.toSet()
                val titles = content.lessons().filter { it.id in ids }.associate { it.id to it.title }
                UiState.Success(DiagnosisUi(report, titles))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                UiState.Error(e)
            }
        }
    }
}

@Composable
fun ListeningDiagnosisScreen(viewModel: ListeningDiagnosisViewModel, onExercise: (DiagnosticExercise) -> Unit, modifier: Modifier = Modifier) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.refresh() }
    ListeningDiagnosisContent(state, viewModel::refresh, onExercise, modifier)
}

@Composable
fun ListeningDiagnosisContent(state: UiState<DiagnosisUi>, onRetry: () -> Unit, onExercise: (DiagnosticExercise) -> Unit, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxSize().testTag(DiagnosisTags.SCREEN)) {
        if (state is UiState.Loading) {
            ListeningScreenSkeleton(rows = 4)
            return@Column
        }
        UiStateContent(state, onRetry = onRetry) { ui ->
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = N3Spacing.screen, vertical = N3Spacing.m),
                verticalArrangement = Arrangement.spacedBy(N3Spacing.m),
            ) {
                ListeningScreenHeader("因", stringResource(R.string.diag_heading), subtitle = stringResource(R.string.diag_note))
                val all = ordered(ui.report)
                // Counts of the report itself: how many hypotheses have support, how many still lack data.
                ListeningStatRow(
                    { ListeningStatTile(stringResource(R.string.diag_stat_hypotheses), all.count { it.status == DiagnosisStatus.HYPOTHESIS }.toString(), it) },
                    { ListeningStatTile(stringResource(R.string.diag_stat_insufficient), all.count { it.status == DiagnosisStatus.INSUFFICIENT_DATA }.toString(), it) },
                )
                if (ui.report.active.isEmpty()) {
                    N3Card(modifier = Modifier.testTag(DiagnosisTags.NONE_ACTIVE)) { Caption(stringResource(R.string.diag_none_active)) }
                }
                all.groupBy { it.status }.forEach { (status, group) ->
                    ListeningSectionHeader(stringResource(groupRes(status)))
                    group.forEach { DiagnosisCard(it, ui.lessonTitles, onExercise) }
                }
            }
        }
    }
}

@StringRes
private fun groupRes(s: DiagnosisStatus): Int = when (s) {
    DiagnosisStatus.HYPOTHESIS -> R.string.diag_group_hypothesis
    DiagnosisStatus.UNCLEAR -> R.string.diag_group_unclear
    DiagnosisStatus.INSUFFICIENT_DATA -> R.string.diag_group_insufficient
    DiagnosisStatus.NOT_INDICATED -> R.string.diag_group_not_indicated
}

/** Hypotheses with support first (strongest first), then unclear, then not enough data, then not indicated. */
internal fun ordered(report: DiagnosisReport): List<ListeningDiagnosis> {
    val rank = mapOf(DiagnosisStatus.HYPOTHESIS to 0, DiagnosisStatus.UNCLEAR to 1, DiagnosisStatus.INSUFFICIENT_DATA to 2, DiagnosisStatus.NOT_INDICATED to 3)
    return report.diagnoses.sortedWith(
        compareBy<ListeningDiagnosis> { rank.getValue(it.status) }.thenByDescending { it.confidence }.thenByDescending { it.supportWeight }.thenBy { it.hypothesis },
    )
}

@Composable
private fun DiagnosisCard(d: ListeningDiagnosis, titles: Map<String, String>, onExercise: (DiagnosticExercise) -> Unit) {
    N3Card(modifier = Modifier.fillMaxWidth().testTag(DiagnosisTags.card(d.hypothesis)), verticalArrangement = Arrangement.spacedBy(N3Spacing.m)) {
        Column(verticalArrangement = Arrangement.spacedBy(N3Spacing.xs)) {
            Text(stringResource(hypothesisRes(d.hypothesis)), style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
            // A hypothesis with support is a warning; the other states are information. Icon and words, never colour alone.
            ListeningStateBadge(
                if (d.status == DiagnosisStatus.HYPOTHESIS) ListeningVisualState.WARNING else ListeningVisualState.INFO,
                Modifier.testTag(DiagnosisTags.status(d.hypothesis)).semantics(mergeDescendants = true) {},
                stringResource(statusRes(d.status, d.confidence)),
            )
            if (d.observations > 0) Caption(stringResource(R.string.diag_observations, d.observations))
            d.comparison?.let { c ->
                comparisonLabels(d.hypothesis)?.let { (target, reference) ->
                    Caption(stringResource(R.string.diag_comparison, stringResource(target), c.targetRight, c.targetTotal, stringResource(reference), c.referenceRight, c.referenceTotal))
                }
            }
            if (d.status == DiagnosisStatus.INSUFFICIENT_DATA) Caption(stringResource(needRes(d.hypothesis)))
        }
        EvidenceList(R.string.diag_supporting, d.supporting)
        EvidenceList(R.string.diag_contradicting, d.contradicting)
        if (d.status != DiagnosisStatus.NOT_INDICATED) {
            Column(verticalArrangement = Arrangement.spacedBy(N3Spacing.xs)) {
                Text(stringResource(R.string.diag_exercises), style = MaterialTheme.typography.labelLarge)
                if (d.exercises.isEmpty()) Caption(stringResource(R.string.diag_exercises_none))
                d.exercises.forEach { e ->
                    OutlinedButton(
                        onClick = { onExercise(e) },
                        modifier = Modifier.fillMaxWidth().heightIn(min = ListeningDimens.minTouchTarget).testTag(DiagnosisTags.exercise(d.hypothesis, e)),
                    ) { Text(exerciseText(e, titles)) }
                }
            }
        }
    }
}

@Composable
private fun EvidenceList(@StringRes title: Int, items: List<EvidenceSummary>) {
    if (items.isEmpty()) return
    Column(verticalArrangement = Arrangement.spacedBy(N3Spacing.xxs)) {
        Text(stringResource(title), style = MaterialTheme.typography.labelLarge)
        items.forEach { Caption("• " + stringResource(R.string.diag_evidence_line, stringResource(signalRes(it.kind)), it.count)) }
    }
}

@Composable
private fun exerciseText(e: DiagnosticExercise, titles: Map<String, String>): String {
    val title = e.lessonId?.let { titles[it] ?: it }.orEmpty()
    return when (e.kind) {
        ExerciseKind.CHUNK_DRILL -> stringResource(R.string.diag_ex_chunk, title)
        ExerciseKind.DICTATION -> stringResource(R.string.diag_ex_dictation, title)
        ExerciseKind.EXAM_LESSON -> stringResource(R.string.diag_ex_exam, title)
        ExerciseKind.QUICK_CHALLENGE -> stringResource(R.string.diag_ex_quick)
    }
}

/** The entry on the Listening home. */
@Composable
fun DiagnosisEntryCard(onOpen: () -> Unit, modifier: Modifier = Modifier) {
    N3Card(modifier = modifier.testTag(DiagnosisTags.HOME_ENTRY)) {
        Text(stringResource(R.string.diag_title), style = MaterialTheme.typography.titleSmall)
        Caption(stringResource(R.string.diag_home_description))
        OutlinedButton(onClick = onOpen, modifier = Modifier.heightIn(min = ListeningDimens.minTouchTarget).testTag(DiagnosisTags.HOME_OPEN)) { Text(stringResource(R.string.diag_open)) }
    }
}

object DiagnosisTags {
    const val SCREEN = "diagnosis_screen"
    const val NONE_ACTIVE = "diagnosis_none_active"
    const val HOME_ENTRY = "diagnosis_home_entry"
    const val HOME_OPEN = "diagnosis_home_open"
    fun card(h: ListeningHypothesis) = "diagnosis_${h.name}"
    fun status(h: ListeningHypothesis) = "diagnosis_status_${h.name}"
    fun exercise(h: ListeningHypothesis, e: DiagnosticExercise) = "diagnosis_ex_${h.name}_${e.kind.name}_${e.lessonId}_${e.itemId}"
}

@StringRes
internal fun hypothesisRes(h: ListeningHypothesis): Int = when (h) {
    ListeningHypothesis.VOCABULARY_GAP -> R.string.diag_h_vocabulary
    ListeningHypothesis.GRAMMAR_GAP -> R.string.diag_h_grammar
    ListeningHypothesis.SOUND_RECOGNITION -> R.string.diag_h_sound
    ListeningHypothesis.PROCESSING_SPEED -> R.string.diag_h_speed
    ListeningHypothesis.LONG_SENTENCE -> R.string.diag_h_long
    ListeningHypothesis.INFORMATION_RETENTION -> R.string.diag_h_retention
    ListeningHypothesis.MAIN_IDEA -> R.string.diag_h_main_idea
    ListeningHypothesis.CONVERSATIONAL_REFLEX -> R.string.diag_h_reflex
    ListeningHypothesis.REDUCED_SPEECH -> R.string.diag_h_reduced
}

@StringRes
internal fun statusRes(s: DiagnosisStatus, c: DiagnosisConfidence?): Int = when (s) {
    DiagnosisStatus.INSUFFICIENT_DATA -> R.string.diag_status_insufficient
    DiagnosisStatus.NOT_INDICATED -> R.string.diag_status_not_indicated
    DiagnosisStatus.UNCLEAR -> R.string.diag_status_unclear
    DiagnosisStatus.HYPOTHESIS -> when (c) {
        DiagnosisConfidence.HIGH -> R.string.diag_status_high
        DiagnosisConfidence.MEDIUM -> R.string.diag_status_medium
        else -> R.string.diag_status_low
    }
}

@StringRes
internal fun needRes(h: ListeningHypothesis): Int = when (h) {
    ListeningHypothesis.VOCABULARY_GAP, ListeningHypothesis.GRAMMAR_GAP -> R.string.diag_need_words
    ListeningHypothesis.SOUND_RECOGNITION -> R.string.diag_need_sound
    ListeningHypothesis.PROCESSING_SPEED -> R.string.diag_need_speed
    ListeningHypothesis.LONG_SENTENCE -> R.string.diag_need_long
    ListeningHypothesis.INFORMATION_RETENTION -> R.string.diag_need_retention
    ListeningHypothesis.MAIN_IDEA -> R.string.diag_need_main_idea
    ListeningHypothesis.CONVERSATIONAL_REFLEX -> R.string.diag_need_reflex
    ListeningHypothesis.REDUCED_SPEECH -> R.string.diag_need_reduced
}

internal fun comparisonLabels(h: ListeningHypothesis): Pair<Int, Int>? = when (h) {
    ListeningHypothesis.PROCESSING_SPEED -> R.string.diag_cmp_natural to R.string.diag_cmp_slow
    ListeningHypothesis.INFORMATION_RETENTION -> R.string.diag_cmp_task to R.string.diag_cmp_other_types
    ListeningHypothesis.MAIN_IDEA -> R.string.diag_cmp_summary to R.string.diag_cmp_details
    ListeningHypothesis.CONVERSATIONAL_REFLEX -> R.string.diag_cmp_timed to R.string.diag_cmp_untimed
    ListeningHypothesis.REDUCED_SPEECH -> R.string.diag_cmp_reduced to R.string.diag_cmp_standard
    else -> null
}

@StringRes
internal fun signalRes(k: SignalKind): Int = when (k) {
    SignalKind.SELF_REPORT -> R.string.diag_sig_self_report
    SignalKind.TEXT_NOT_UNDERSTOOD -> R.string.diag_sig_text_not_understood
    SignalKind.MEANING_NEEDED -> R.string.diag_sig_meaning_needed
    SignalKind.TEXT_UNDERSTOOD -> R.string.diag_sig_text_understood
    SignalKind.HEARD_CLEARLY -> R.string.diag_sig_heard_clearly
    SignalKind.DICTATION_SOUND_ERRORS -> R.string.diag_sig_dictation_sound
    SignalKind.DICTATION_CLEAN -> R.string.diag_sig_dictation_clean
    SignalKind.DICTATION_CONJUGATION -> R.string.diag_sig_dictation_conjugation
    SignalKind.DICTATION_CONTRACTION -> R.string.diag_sig_dictation_contraction
    SignalKind.TARGET_MISSED -> R.string.diag_sig_target_missed
    SignalKind.TARGET_UNDERSTOOD -> R.string.diag_sig_target_understood
    SignalKind.NO_GAP -> R.string.diag_sig_no_gap
    SignalKind.CHUNKS_CLEAR_SENTENCE_NOT -> R.string.diag_sig_chunks_clear_sentence_not
    SignalKind.SENTENCE_UNDERSTOOD -> R.string.diag_sig_sentence_understood
    SignalKind.QUICK_MISSED_UNDER_TIME -> R.string.diag_sig_quick_missed
    SignalKind.QUICK_SLOW -> R.string.diag_sig_quick_slow
    SignalKind.QUICK_FAST -> R.string.diag_sig_quick_fast
}
