package com.n3sensei.app.feature.listening

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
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
import com.n3sensei.app.domain.listening.skill.MasteryBand
import com.n3sensei.app.core.designsystem.component.Tag
import com.n3sensei.app.core.designsystem.component.TagTone
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.Alignment
import androidx.compose.ui.semantics.heading
import com.n3sensei.app.core.designsystem.component.Caption
import com.n3sensei.app.core.designsystem.component.InfoBanner
import com.n3sensei.app.core.designsystem.component.N3Card
import com.n3sensei.app.core.designsystem.component.SectionHeader
import com.n3sensei.app.core.designsystem.theme.N3Spacing
import com.n3sensei.app.core.ui.state.UiState
import com.n3sensei.app.core.ui.state.UiStateContent
import com.n3sensei.app.domain.listening.ListeningSkill
import com.n3sensei.app.domain.listening.recommend.ContentGapReport
import com.n3sensei.app.domain.listening.skill.SkillProfile
import com.n3sensei.app.domain.listening.skill.SkillProgress
import com.n3sensei.app.domain.listening.skill.SkillState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.ZoneId
import java.time.format.DateTimeFormatter

data class SkillProfileUi(val profile: SkillProfile, val gaps: ContentGapReport?)

class ListeningSkillProfileViewModel(
    private val loadProfile: suspend () -> SkillProfile,
    private val loadGaps: (suspend () -> ContentGapReport)?,
) : ViewModel() {
    private val _state = MutableStateFlow<UiState<SkillProfileUi>>(UiState.Loading)
    val state: StateFlow<UiState<SkillProfileUi>> = _state.asStateFlow()

    init { refresh() }

    fun refresh() {
        viewModelScope.launch {
            if (_state.value !is UiState.Success) _state.value = UiState.Loading
            _state.value = try {
                UiState.Success(SkillProfileUi(loadProfile(), loadGaps?.let { runCatching { it() }.getOrNull() }))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                UiState.Error(e)
            }
        }
    }
}

@Composable
fun ListeningSkillProfileScreen(viewModel: ListeningSkillProfileViewModel, modifier: Modifier = Modifier) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.refresh() }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var exported by remember { mutableStateOf<String?>(null) }
    ListeningSkillProfileContent(
        state, viewModel::refresh, modifier, exported,
        onExport = { report ->
            scope.launch {
                exported = runCatching {
                    withContext(Dispatchers.IO) {
                        // App-specific storage: no permission; read with `adb pull` or the device's file manager.
                        val dir = File(context.getExternalFilesDir(null) ?: context.filesDir, "reports").apply { mkdirs() }
                        File(dir, "listening-content-gaps.json").apply { writeText(report.toJson()) }.absolutePath
                    }
                }.getOrElse { "" }
            }
        },
    )
}

@Composable
fun ListeningSkillProfileContent(
    state: UiState<SkillProfileUi>,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
    exportedPath: String? = null,
    onExport: (ContentGapReport) -> Unit = {},
) {
    Column(modifier.fillMaxSize().testTag(ProfileTags.SCREEN)) {
        if (state is UiState.Loading) {
            ListeningScreenSkeleton(rows = 4)
            return@Column
        }
        UiStateContent(state, onRetry = onRetry) { ui ->
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = N3Spacing.screen, vertical = N3Spacing.m),
                verticalArrangement = Arrangement.spacedBy(N3Spacing.m),
            ) {
                ListeningScreenHeader("能", stringResource(R.string.profile_heading), subtitle = stringResource(R.string.profile_note))
                val states = ListeningSkill.entries.map { ui.profile.state(it) }
                // Counted from the profile itself: how many skills already have enough evidence, how many answers were used.
                ListeningStatRow(
                    {
                        ListeningStatTile(
                            stringResource(R.string.profile_stat_skills), "${states.count { it.band != MasteryBand.INSUFFICIENT_DATA }}/${states.size}", it.testTag(ProfileTags.SUMMARY),
                        )
                    },
                    { ListeningStatTile(stringResource(R.string.profile_stat_answers), ui.profile.sourceAttempts.toString(), it) },
                )
                ListeningSectionHeader(stringResource(R.string.profile_skills_title))
                states.forEach { SkillDetail(ui.profile, it) }
                ui.gaps?.let { GapSection(it, exportedPath, onExport) }
            }
        }
    }
}

private val weekFormat = DateTimeFormatter.ofPattern("dd/MM")
private val dayFormat = DateTimeFormatter.ofPattern("dd/MM/yyyy")

/** One skill: band and evidence first; figures only from its answers; the estimate's shape, never a number. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SkillDetail(profile: SkillProfile, s: SkillState) {
    N3Card(modifier = Modifier.fillMaxWidth().testTag(ProfileTags.skill(s.skill))) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(N3Spacing.s)) {
            Text(stringResource(skillRes(s.skill)), style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f).semantics { heading() })
            Tag(stringResource(bandRes(s.band)), tone = if (s.band == MasteryBand.INSUFFICIENT_DATA) TagTone.Neutral else TagTone.Accent)
        }
        if (s.observations == 0 && s.assistedObservations == 0) {
            Caption(stringResource(R.string.profile_no_answers))
            return@N3Card
        }
        Caption(stringResource(R.string.skill_evidence, stringResource(evidenceRes(s.confidence)), s.observations))
        val last = s.lastPracticedAt?.atZone(ZoneId.systemDefault())?.toLocalDate()?.format(dayFormat)
        if (s.firstAttempts > 0 || last != null) {
            ListeningStatRow(
                if (s.firstAttempts > 0) {
                    { m -> ListeningStatTile(stringResource(R.string.profile_stat_first_try), "${s.firstCorrect}/${s.firstAttempts}", m) }
                } else {
                    { m -> ListeningStatTile(stringResource(R.string.profile_stat_last), last!!, m) }
                },
                if (s.firstAttempts > 0 && last != null) { m -> ListeningStatTile(stringResource(R.string.profile_stat_last), last, m) } else null,
            )
        }
        s.difficultyCounts.withIndex().filter { it.value > 0 }.takeIf { it.isNotEmpty() }?.let { counts ->
            Text(stringResource(R.string.profile_by_difficulty), style = MaterialTheme.typography.labelLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(N3Spacing.xs), verticalArrangement = Arrangement.spacedBy(N3Spacing.xs)) {
                counts.forEach { Tag(stringResource(R.string.profile_difficulty_count, it.index + 1, it.value)) }
            }
        }
        if (s.assistedObservations > 0) Caption(stringResource(R.string.skill_assisted, s.assistedObservations))
        val trend = SkillProgress.trend(profile, s.skill)
        if (trend.size >= 2) {
            Text(stringResource(R.string.profile_trend_title), style = MaterialTheme.typography.labelLarge)
            Trend(trend, s.skill)
        }
        val weeks = SkillProgress.weeks(profile, s.skill)
        if (weeks.isNotEmpty()) {
            Text(stringResource(R.string.profile_history), style = MaterialTheme.typography.labelLarge)
            weeks.takeLast(8).reversed().forEach { w ->
                Caption(
                    stringResource(R.string.profile_week, w.weekStart.format(weekFormat), w.answers, stringResource(bandRes(w.bandAtEnd))) +
                        if (w.assisted > 0) " · " + stringResource(R.string.skill_assisted, w.assisted) else "",
                    Modifier.testTag(ProfileTags.week(s.skill, w.weekStart.toString())),
                )
            }
        }
    }
}

/** The estimate after each counted answer, on a fixed 0..1 scale (shape only: no number is shown). */
@Composable
private fun Trend(values: List<Double>, skill: ListeningSkill) {
    val color = MaterialTheme.colorScheme.primary
    val guide = MaterialTheme.colorScheme.outlineVariant
    val description = stringResource(R.string.profile_trend, values.size)
    Canvas(Modifier.fillMaxWidth().height(48.dp).testTag(ProfileTags.trend(skill)).semantics { contentDescription = description }) {
        val dx = size.width / (values.size - 1)
        fun y(v: Double) = (size.height * (1 - v.coerceIn(0.0, 1.0))).toFloat()
        drawLine(guide, Offset(0f, y(0.65)), Offset(size.width, y(0.65)), strokeWidth = 1f)
        values.zipWithNext().forEachIndexed { i, (a, b) -> drawLine(color, Offset(i * dx, y(a)), Offset((i + 1) * dx, y(b)), strokeWidth = 4f) }
    }
}

@Composable
private fun GapSection(report: ContentGapReport, exportedPath: String?, onExport: (ContentGapReport) -> Unit) {
    ListeningSectionHeader(stringResource(R.string.profile_gaps_title))
    N3Card(modifier = Modifier.testTag(ProfileTags.GAPS)) {
        Caption(if (report.entries.isEmpty()) stringResource(R.string.profile_gaps_none) else stringResource(R.string.profile_gaps_count, report.entries.size))
        if (report.entries.isNotEmpty()) {
            OutlinedButton(onClick = { onExport(report) }, modifier = Modifier.heightIn(min = ListeningDimens.minTouchTarget).testTag(ProfileTags.EXPORT)) { Text(stringResource(R.string.profile_gaps_export)) }
        }
        exportedPath?.let { Caption(if (it.isEmpty()) stringResource(R.string.profile_gaps_export_failed) else stringResource(R.string.profile_gaps_exported, it), Modifier.testTag(ProfileTags.EXPORTED)) }
    }
}

object ProfileTags {
    const val SCREEN = "skill_profile_screen"
    const val GAPS = "skill_profile_gaps"
    const val EXPORT = "skill_profile_export"
    const val EXPORTED = "skill_profile_exported"
    const val SUMMARY = "skill_profile_summary"
    fun skill(s: ListeningSkill) = "skill_profile_${s.name}"
    fun trend(s: ListeningSkill) = "skill_profile_trend_${s.name}"
    fun week(s: ListeningSkill, week: String) = "skill_profile_week_${s.name}_$week"
}
