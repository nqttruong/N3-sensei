package com.n3sensei.app.feature.listening

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import com.n3sensei.app.R
import com.n3sensei.app.core.designsystem.component.BarValue
import com.n3sensei.app.core.designsystem.component.Caption
import com.n3sensei.app.core.designsystem.component.DailyBarChart
import com.n3sensei.app.core.designsystem.component.N3Card
import com.n3sensei.app.core.designsystem.component.Tag
import com.n3sensei.app.core.designsystem.component.TagTone
import com.n3sensei.app.core.designsystem.theme.N3Spacing
import com.n3sensei.app.core.ui.state.UiState
import com.n3sensei.app.core.ui.state.UiStateContent
import com.n3sensei.app.domain.listening.ListeningSkill
import com.n3sensei.app.domain.listening.skill.MasteryBand
import com.n3sensei.app.domain.listening.skill.SkillProfile
import com.n3sensei.app.domain.listening.skill.SkillState
import com.n3sensei.app.feature.listening.ui.ListeningDimens
import com.n3sensei.app.feature.listening.ui.ListeningSectionHeader
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt

/** The Progress tab's period numbers (null in tests and previews that only show the home's own data). */
class ProgressUi(
    val state: UiState<ListeningProgressStats>,
    val period: ProgressPeriod,
    val onPeriod: (ProgressPeriod) -> Unit,
    val onRetry: () -> Unit,
)

/**
 * The Progress tab: the period, its real numbers and practice-time chart, the skill profile (all history,
 * bands only), improvement ideas from today's plan when the recommender made one, the error diagnosis and
 * the way into the history.
 */
internal fun LazyListScope.progressTab(data: ListeningHomeUiState, c: HomeCallbacks) {
    item("progress-header") { ListeningSectionHeader(stringResource(R.string.listening_section_progress)) }
    val ui = c.progress
    if (ui == null) {
        item("progress") { N3Card(modifier = Modifier.testTag(ListeningTags.PROGRESS)) { ProgressLines(data.attemptCount, data.results) } }
    } else {
        item("period") { PeriodSelector(ui.period, ui.onPeriod) }
        item("progress") {
            Column(Modifier.testTag(ListeningTags.PROGRESS)) {
                if (ui.state is UiState.Loading) {
                    com.n3sensei.app.feature.listening.ui.ListeningLoadingSkeleton(rows = 2)
                } else {
                    UiStateContent(ui.state, onRetry = ui.onRetry) { stats -> PeriodStats(stats) }
                }
            }
        }
        (ui.state as? UiState.Success)?.data?.let { stats -> item("chart") { PracticeChart(stats) } }
    }
    data.skills?.let { s -> item("skills") { SkillProfileCard(s, onOpen = c.onOpenProfile) } }
    val tips = data.plan?.let { p -> p.plan.items.filter { !it.done && it.reasons.isNotEmpty() }.take(3).takeIf { it.isNotEmpty() }?.let { p to it } }
    tips?.let { (plan, items) ->
        item("tips") {
            N3Card(modifier = Modifier.testTag(ListeningTags.PROGRESS_TIPS)) {
                Text(stringResource(R.string.progress_tips_title), style = MaterialTheme.typography.titleSmall, modifier = Modifier.semantics { heading() })
                Caption(stringResource(R.string.progress_tips_note))
                items.forEachIndexed { i, item ->
                    Column(Modifier.fillMaxWidth().testTag(ListeningTags.progressTip(i)), verticalArrangement = Arrangement.spacedBy(N3Spacing.xxs)) {
                        Text(itemTitle(item, plan.titles), style = MaterialTheme.typography.bodyLarge)
                        item.reasons.forEach { Caption("• " + reasonText(it)) }
                        OutlinedButton(onClick = { c.planActions.onOpen(item) }, modifier = Modifier.heightIn(min = ListeningDimens.minTouchTarget)) {
                            Text(stringResource(R.string.plan_open))
                        }
                    }
                }
            }
        }
    }
    c.onOpenHistory?.let { open ->
        item("history") {
            N3Card(modifier = Modifier.testTag(ListeningTags.PROGRESS_HISTORY)) {
                Text(stringResource(R.string.history_title), style = MaterialTheme.typography.titleSmall)
                Caption(stringResource(R.string.history_entry_description))
                OutlinedButton(onClick = open, modifier = Modifier.heightIn(min = ListeningDimens.minTouchTarget).testTag(ListeningTags.PROGRESS_HISTORY_OPEN)) {
                    Text(stringResource(R.string.history_open))
                }
            }
        }
    }
    c.onOpenDiagnosis?.let { open -> item("diagnosis") { DiagnosisEntryCard(open) } }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PeriodSelector(selected: ProgressPeriod, onSelect: (ProgressPeriod) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(N3Spacing.xs), modifier = Modifier.testTag(ListeningTags.PROGRESS_PERIOD)) {
        ProgressPeriod.entries.forEach { p ->
            FilterChip(
                selected = p == selected, onClick = { onSelect(p) },
                label = { Text(stringResource(p.labelRes)) },
                modifier = Modifier.heightIn(min = ListeningDimens.minTouchTarget).testTag(ListeningTags.progressPeriod(p)),
            )
        }
    }
}

@Composable
private fun PeriodStats(s: ListeningProgressStats) {
    if (s.isEmpty) {
        N3Card(modifier = Modifier.testTag(ListeningTags.PROGRESS_EMPTY)) {
            Caption(stringResource(if (s.period == ProgressPeriod.ALL) R.string.listening_progress_none else R.string.progress_empty_period))
        }
        return
    }
    Column(verticalArrangement = Arrangement.spacedBy(N3Spacing.s)) {
        Row(horizontalArrangement = Arrangement.spacedBy(N3Spacing.s)) {
            StatTile(stringResource(R.string.progress_time), practiceTime(s.practiceMs), null, "time", Modifier.weight(1f))
            StatTile(stringResource(R.string.progress_lessons), s.lessons.toString(), stringResource(R.string.progress_answers, s.answers), "lessons", Modifier.weight(1f))
        }
        StatTile(
            stringResource(R.string.progress_accuracy),
            s.accuracy?.let { "${(it * 100).roundToInt()}%" } ?: "—",
            if (s.graded > 0) stringResource(R.string.progress_accuracy_detail, s.correct, s.graded) else stringResource(R.string.progress_accuracy_none),
            "accuracy",
            Modifier.fillMaxWidth(),
        )
        s.firstTryAccuracy?.let {
            Caption(stringResource(R.string.listening_progress_first_try, s.firstTryCorrect, s.firstTryGraded), Modifier.testTag(ListeningTags.PROGRESS + "_first_try"))
        }
    }
}

@Composable
private fun StatTile(label: String, value: String, detail: String?, key: String, modifier: Modifier = Modifier) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh, shape = MaterialTheme.shapes.medium, modifier = modifier.testTag(ListeningTags.PROGRESS + "_" + key)) {
        Column(Modifier.padding(N3Spacing.s), verticalArrangement = Arrangement.spacedBy(N3Spacing.xxs)) {
            Text(value, style = MaterialTheme.typography.headlineSmall)
            Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            detail?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
    }
}

private val dayLabel = DateTimeFormatter.ofPattern("dd/MM")

/** Practice time per day (per week for all time), from the stored answers; an empty period says so. */
@Composable
private fun PracticeChart(s: ListeningProgressStats) {
    N3Card(modifier = Modifier.testTag(ListeningTags.PROGRESS_CHART)) {
        Text(
            stringResource(if (s.weekly) R.string.progress_chart_weekly else R.string.progress_chart_daily),
            style = MaterialTheme.typography.titleSmall,
            modifier = Modifier.semantics { heading() },
        )
        if (s.bars.none { it.practiceMs > 0 }) {
            Caption(stringResource(R.string.progress_chart_empty), Modifier.testTag(ListeningTags.PROGRESS_CHART_EMPTY))
            return@N3Card
        }
        val bars = s.bars.map { BarValue(it.start.format(dayLabel), ((it.practiceMs + 500) / 1000).toInt()) }
        val max = s.bars.maxOf { it.practiceMs }
        val active = s.bars.count { it.practiceMs > 0 }
        DailyBarChart(
            bars = bars,
            description = stringResource(
                if (s.weekly) R.string.progress_chart_description_weekly else R.string.progress_chart_description_daily,
                active, s.bars.size, practiceTime(s.practiceMs), practiceTime(max),
            ),
            maxLabel = stringResource(R.string.progress_chart_max, practiceTime(max)),
            modifier = Modifier.testTag(ListeningTags.PROGRESS_CHART_BARS),
        )
        if (s.weekly && s.bars.size == ListeningProgressStats.MAX_WEEKS) Caption(stringResource(R.string.progress_chart_weeks_note, ListeningProgressStats.MAX_WEEKS))
    }
}

/** "x phút", "x giờ y phút", or "dưới 1 phút" for a few seconds. */
@Composable
internal fun practiceTime(ms: Long): String {
    val minutes = (ms + 30_000) / 60_000
    return when {
        ms <= 0 -> stringResource(R.string.progress_minutes, 0)
        minutes == 0L -> stringResource(R.string.progress_under_minute)
        minutes < 60 -> stringResource(R.string.progress_minutes, minutes.toInt())
        else -> stringResource(R.string.progress_hours_minutes, (minutes / 60).toInt(), (minutes % 60).toInt())
    }
}

/**
 * The eight listening skills as bands with their evidence. The mastery score is not calibrated, so no
 * percentage or probability is shown; a skill without enough answers says "Chưa đủ dữ liệu".
 */
@Composable
fun SkillProfileCard(profile: SkillProfile, modifier: Modifier = Modifier, onOpen: (() -> Unit)? = null) {
    N3Card(modifier = modifier.testTag(ListeningTags.SKILLS)) {
        Text(stringResource(R.string.skill_profile_title), style = MaterialTheme.typography.titleSmall, modifier = Modifier.semantics { heading() })
        Caption(stringResource(R.string.skill_profile_note))
        Caption(stringResource(R.string.progress_profile_all_history))
        ListeningSkill.entries.forEach { SkillLine(profile.state(it)) }
        onOpen?.let {
            OutlinedButton(onClick = it, modifier = Modifier.heightIn(min = ListeningDimens.minTouchTarget).testTag(ListeningTags.SKILLS_OPEN)) { Text(stringResource(R.string.profile_open)) }
        }
    }
}

@Composable
private fun SkillLine(s: SkillState) {
    Column(Modifier.fillMaxWidth().testTag(ListeningTags.skill(s.skill)), verticalArrangement = Arrangement.spacedBy(N3Spacing.xxs)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(N3Spacing.xs)) {
            Text(stringResource(skillRes(s.skill)), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            Tag(
                stringResource(bandRes(s.band)),
                tone = if (s.band == MasteryBand.INSUFFICIENT_DATA) TagTone.Neutral else TagTone.Accent,
                modifier = Modifier.testTag(ListeningTags.skillBand(s.skill)),
            )
        }
        val parts = mutableListOf<String>()
        if (s.observations > 0) {
            parts += stringResource(R.string.skill_evidence, stringResource(evidenceRes(s.confidence)), s.observations)
            s.firstAttemptAccuracy?.let { parts += stringResource(R.string.skill_first_try, percent(it)) }
            s.assistedPerformance?.let { parts += stringResource(R.string.skill_assisted, s.assistedObservations) }
        } else {
            parts += stringResource(R.string.profile_no_answers)
        }
        Caption(parts.joinToString(" · "))
    }
}
