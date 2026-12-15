package com.n3sensei.app.feature.listening

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import com.n3sensei.app.R
import com.n3sensei.app.core.designsystem.component.Caption
import com.n3sensei.app.core.designsystem.component.N3Card
import com.n3sensei.app.core.designsystem.component.Tag
import com.n3sensei.app.core.designsystem.component.TagTone
import com.n3sensei.app.feature.listening.ui.ListeningAction
import com.n3sensei.app.feature.listening.ui.ListeningCoachCard
import com.n3sensei.app.feature.listening.ui.ListeningLabel
import com.n3sensei.app.feature.listening.ui.ListeningStateBadge
import com.n3sensei.app.feature.listening.ui.ListeningVisualState
import com.n3sensei.app.core.designsystem.theme.N3Spacing
import com.n3sensei.app.domain.listening.recommend.DailyListeningPlan
import com.n3sensei.app.domain.listening.recommend.ListeningPlanSettings
import com.n3sensei.app.domain.listening.recommend.PlanBlock
import com.n3sensei.app.domain.listening.recommend.PlanItem
import com.n3sensei.app.domain.listening.recommend.PracticeKind
import com.n3sensei.app.domain.listening.recommend.Reason
import com.n3sensei.app.domain.listening.recommend.ReasonCode

/** Today's plan as shown: the plan, lesson titles, the topics that can be chosen, the settings. */
data class PlanUi(val plan: DailyListeningPlan, val titles: Map<String, String>, val topics: List<String>, val settings: ListeningPlanSettings)

class PlanActions(
    val onMinutes: (Int) -> Unit = {},
    val onTopic: (String) -> Unit = {},
    val onRenew: () -> Unit = {},
    val onOpen: (PlanItem) -> Unit = {},
)

/**
 * "AI đề xuất hôm nay" as the coach card of the Listening home: the next item of today's plan with its
 * reasons and the start button first, then the rest of the plan and its settings. Everything shown is
 * computed on the device by ListeningPlanService (a rule-based recommender): no score, time or comment
 * is made up here.
 *
 * @param newLearner no answer stored yet: says that the suggestions get closer after a few answers.
 * @param onStartBasic when the plan has no item (nothing to recommend yet): opens a question type that
 *   has lessons; null hides the button.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DailyPlanCard(
    ui: PlanUi,
    actions: PlanActions,
    modifier: Modifier = Modifier,
    newLearner: Boolean = false,
    onStartBasic: (() -> Unit)? = null,
    /** False where the progress line is already shown (the home's daily goal card). */
    showTotal: Boolean = true,
) {
    val plan = ui.plan
    val next = plan.next
    val nextIndex = next?.let { plan.items.indexOf(it) } ?: -1
    val card = modifier.testTag(PlanTags.CARD)
    val settings: @Composable ColumnScope.() -> Unit = { PlanSettings(ui, actions) }
    when {
        plan.items.isEmpty() -> ListeningCoachCard(
            heading = stringResource(R.string.plan_title),
            note = stringResource(R.string.plan_note),
            title = stringResource(R.string.plan_starter_title),
            reasons = emptyList(),
            action = onStartBasic?.let { ListeningAction(stringResource(R.string.plan_starter_action), it) },
            modifier = card,
        ) {
            Text(stringResource(R.string.plan_starter_text), style = MaterialTheme.typography.bodyMedium)
            Caption(stringResource(R.string.plan_empty), Modifier.testTag(PlanTags.EMPTY))
            settings()
        }
        next == null -> ListeningCoachCard(
            heading = stringResource(R.string.plan_title),
            note = stringResource(R.string.plan_note),
            title = stringResource(R.string.plan_total, plan.items.count { it.done }, plan.items.size, plan.plannedMinutes),
            reasons = emptyList(),
            action = null,
            modifier = card,
        ) {
            ListeningStateBadge(ListeningVisualState.CORRECT, label = stringResource(R.string.plan_complete), modifier = Modifier.testTag(PlanTags.COMPLETE))
            plan.items.forEachIndexed { i, item -> PlanRow(i, item, ui.titles, actions) }
            settings()
        }
        else -> ListeningCoachCard(
            heading = stringResource(R.string.plan_title),
            note = stringResource(R.string.plan_note),
            labels = listOf(
                ListeningLabel(stringResource(blockRes(next.block)), TagTone.Info),
                ListeningLabel(stringResource(R.string.plan_item_minutes, next.minutes)),
            ),
            title = itemTitle(next, ui.titles),
            reasons = next.reasons.map { reasonText(it) },
            action = ListeningAction(
                stringResource(if (plan.items.any { it.done }) R.string.plan_continue else R.string.plan_start),
                { actions.onOpen(next) },
                testTag = PlanTags.START,
            ),
            modifier = card,
        ) {
            if (newLearner) Caption(stringResource(R.string.plan_new_learner))
            if (showTotal) Caption(stringResource(R.string.plan_total, plan.items.count { it.done }, plan.items.size, plan.plannedMinutes))
            val rest = plan.items.withIndex().filter { it.index != nextIndex }
            if (rest.isNotEmpty()) {
                HorizontalDivider()
                Text(stringResource(R.string.plan_rest), style = MaterialTheme.typography.labelLarge)
                rest.forEach { (i, item) -> PlanRow(i, item, ui.titles, actions) }
            }
            settings()
        }
    }
}

/** Minutes for today, a new plan, favourite topics: the plan's own settings (ListeningPlanSettings). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PlanSettings(ui: PlanUi, actions: PlanActions) {
    var topicsOpen by rememberSaveable { mutableStateOf(false) }
    HorizontalDivider()
    FlowRow(horizontalArrangement = Arrangement.spacedBy(N3Spacing.xs)) {
        ListeningPlanSettings.MINUTES.forEach { m ->
            FilterChip(
                selected = ui.settings.minutes == m, onClick = { actions.onMinutes(m) },
                label = { Text(stringResource(R.string.plan_minutes, m)) }, modifier = Modifier.testTag(PlanTags.minutes(m)),
            )
        }
    }
    FlowRow(verticalArrangement = Arrangement.Center, horizontalArrangement = Arrangement.spacedBy(N3Spacing.s)) {
        TextButton(onClick = actions.onRenew, modifier = Modifier.testTag(PlanTags.RENEW)) { Text(stringResource(R.string.plan_renew)) }
        if (ui.topics.isNotEmpty()) {
            TextButton(onClick = { topicsOpen = !topicsOpen }, modifier = Modifier.testTag(PlanTags.TOPICS)) {
                Text(stringResource(R.string.plan_topics, ui.settings.favoriteTopics.count { it in ui.topics }))
            }
        }
    }
    if (topicsOpen) {
        Caption(stringResource(R.string.plan_topics_note))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(N3Spacing.xs)) {
            ui.topics.forEach { t ->
                FilterChip(selected = t in ui.settings.favoriteTopics, onClick = { actions.onTopic(t) }, label = { Text(topicLabel(t)) }, modifier = Modifier.testTag(PlanTags.topic(t)))
            }
        }
    }
}

@Composable
private fun PlanRow(index: Int, item: PlanItem, titles: Map<String, String>, actions: PlanActions) {
    Column(Modifier.fillMaxWidth().testTag(PlanTags.item(index)), verticalArrangement = Arrangement.spacedBy(N3Spacing.xxs)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(N3Spacing.xs)) {
            Tag(stringResource(blockRes(item.block)))
            Text(stringResource(R.string.plan_item_minutes, item.minutes), style = MaterialTheme.typography.labelMedium)
            if (item.done) Text(stringResource(R.string.plan_done), style = MaterialTheme.typography.labelMedium, modifier = Modifier.testTag(PlanTags.done(index)))
        }
        Text(itemTitle(item, titles), style = MaterialTheme.typography.bodyMedium)
        item.reasons.forEach { Caption("• " + reasonText(it)) }
        if (!item.done) {
            OutlinedButton(onClick = { actions.onOpen(item) }, modifier = Modifier.testTag(PlanTags.open(index))) { Text(stringResource(R.string.plan_open)) }
        }
    }
}

@Composable
internal fun itemTitle(item: PlanItem, titles: Map<String, String>): String {
    val title = item.item.lessonId?.let { titles[it] ?: it }.orEmpty()
    return when (item.item.kind) {
        PracticeKind.LESSON -> stringResource(if (item.item.exam) R.string.plan_kind_lesson_exam else R.string.plan_kind_lesson, title)
        PracticeKind.CHUNK_DRILL -> stringResource(R.string.diag_ex_chunk, title)
        PracticeKind.DICTATION -> stringResource(R.string.diag_ex_dictation, title)
        PracticeKind.QUICK_SESSION -> stringResource(R.string.plan_kind_quick, stringResource(modeRes(item.item.quickMode ?: com.n3sensei.app.domain.listening.quick.QuickResponseMode.STANDARD)), item.item.count)
    }
}

@Composable
internal fun reasonText(r: Reason): String {
    val skill = r.skill?.let { stringResource(skillRes(it)) }.orEmpty()
    val hypothesis = r.hypothesis?.let { stringResource(hypothesisRes(it)) }.orEmpty()
    return when (r.code) {
        ReasonCode.WEAK_SKILL -> stringResource(R.string.plan_reason_weak, skill)
        ReasonCode.NOT_PRACTISED_RECENTLY -> stringResource(R.string.plan_reason_review, r.number ?: 0, skill)
        ReasonCode.NEEDS_DATA -> stringResource(R.string.plan_reason_needs_data, skill)
        ReasonCode.CHECK_HYPOTHESIS -> stringResource(R.string.plan_reason_check, hypothesis)
        ReasonCode.ADDRESSES_HYPOTHESIS -> stringResource(R.string.plan_reason_hypothesis, hypothesis)
        ReasonCode.NEW_CONTENT -> stringResource(R.string.plan_reason_new)
        ReasonCode.DIFFICULTY_FIT -> stringResource(R.string.plan_reason_difficulty, r.number ?: 0)
        ReasonCode.REVIEW_MISSED -> stringResource(R.string.plan_reason_missed, r.number ?: 0)
        ReasonCode.SIMILAR_STRUCTURE -> stringResource(R.string.plan_reason_structure, r.text.orEmpty())
        ReasonCode.FAVORITE_TOPIC -> stringResource(R.string.plan_reason_topic, topicLabel(r.text.orEmpty()))
        ReasonCode.SUBSTITUTE -> stringResource(R.string.plan_reason_substitute)
    }
}

@StringRes
internal fun blockRes(b: PlanBlock): Int = when (b) {
    PlanBlock.DIAGNOSTIC -> R.string.plan_block_diagnostic
    PlanBlock.FOCUS -> R.string.plan_block_focus
    PlanBlock.CONSOLIDATION -> R.string.plan_block_consolidation
    PlanBlock.TRANSFER -> R.string.plan_block_transfer
}

object PlanTags {
    const val CARD = "plan_card"
    const val EMPTY = "plan_empty"
    const val START = "plan_start"
    const val COMPLETE = "plan_complete"
    const val RENEW = "plan_renew"
    const val TOPICS = "plan_topics"
    fun minutes(m: Int) = "plan_minutes_$m"
    fun topic(t: String) = "plan_topic_$t"
    fun item(i: Int) = "plan_item_$i"
    fun open(i: Int) = "plan_open_$i"
    fun done(i: Int) = "plan_done_$i"
}
