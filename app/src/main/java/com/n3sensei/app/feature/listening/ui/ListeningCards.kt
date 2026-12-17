package com.n3sensei.app.feature.listening.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Surface
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import com.n3sensei.app.core.designsystem.theme.japanese
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import com.n3sensei.app.R
import com.n3sensei.app.core.designsystem.component.Caption
import com.n3sensei.app.core.designsystem.component.CardTone
import com.n3sensei.app.core.designsystem.component.GlyphSize
import com.n3sensei.app.core.designsystem.component.GlyphTile
import com.n3sensei.app.core.designsystem.component.N3Card
import com.n3sensei.app.core.designsystem.component.Tag
import com.n3sensei.app.core.designsystem.component.TagTone
import com.n3sensei.app.core.designsystem.theme.N3Spacing

/** A small label on a lesson or card ("Chưa duyệt", "Audio mock", "Đời sống"). */
@Immutable
data class ListeningLabel(val text: String, val tone: TagTone = TagTone.Neutral)

/**
 * "What to do next" from the daily plan. All text comes from the caller (the plan's item and its
 * reasons, already computed by ListeningPlanService); the card only lays it out. The action comes
 * right after the reasons so it stays in the first viewport; [extra] (the rest of the plan, the
 * minutes chips…) follows it.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ListeningCoachCard(
    title: String,
    reasons: List<String>,
    action: ListeningAction?,
    modifier: Modifier = Modifier,
    heading: String? = null,
    note: String? = null,
    labels: List<ListeningLabel> = emptyList(),
    loading: Boolean = false,
    extra: (@Composable ColumnScope.() -> Unit)? = null,
) {
    N3Card(modifier.fillMaxWidth(), tone = CardTone.Emphasis, verticalArrangement = Arrangement.spacedBy(N3Spacing.m)) {
        if (heading != null) {
            Text(heading, style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
        }
        if (note != null) Text(note, style = MaterialTheme.typography.bodySmall)
        if (labels.isNotEmpty()) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(N3Spacing.s), verticalArrangement = Arrangement.spacedBy(N3Spacing.xs)) {
                labels.forEach { Tag(it.text, tone = it.tone) }
            }
        }
        Text(title, style = MaterialTheme.typography.titleLarge)
        reasons.forEach { Text("• $it", style = MaterialTheme.typography.bodyMedium) }
        if (action != null) {
            ListeningPrimaryButton(
                action.label,
                action.onClick,
                enabled = action.enabled,
                loading = loading,
                modifier = Modifier.fillMaxWidth().let { m -> action.testTag?.let { m.testTag(it) } ?: m },
            )
        }
        extra?.invoke(this)
    }
}

/**
 * One listening skill: name, band label ("Khá", "Chưa đủ dữ liệu"…) and, only when the tracker has
 * an estimate, a bar. No number is invented when [progress] is null.
 */
@Composable
fun ListeningSkillCard(
    name: String,
    bandLabel: String,
    modifier: Modifier = Modifier,
    progress: Float? = null,
    detail: String? = null,
    onClick: (() -> Unit)? = null,
) {
    N3Card(modifier.fillMaxWidth(), onClick = onClick) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(name, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            Tag(bandLabel, tone = if (progress == null) TagTone.Neutral else TagTone.Accent)
        }
        if (progress != null) ListeningProgressBar(progress, contentDescription = "$name: $bandLabel")
        if (detail != null) Caption(detail)
    }
}

/**
 * A JLPT question type or a practice mode: glyph, title, one line, count. When it cannot be opened
 * ([enabled] = false) it shows a lock, says why, and takes no taps. [tile] stacks it vertically for
 * a two-column grid.
 */
@Composable
fun ListeningCategoryCard(
    glyph: String,
    title: String,
    description: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    countLabel: String? = null,
    /** A real figure from stored answers, e.g. "Đã luyện 3 bài"; null shows nothing. */
    stat: (@Composable () -> Unit)? = null,
    enabled: Boolean = true,
    /** Why it is locked, e.g. "Chưa có bài luyện được". */
    disabledReason: String? = null,
    tile: Boolean = false,
) {
    val locked = stringResource(R.string.listening_ui_locked)
    N3Card(
        modifier.fillMaxWidth().heightIn(min = ListeningDimens.minTouchTarget).semantics { if (!enabled) stateDescription = disabledReason ?: locked },
        onClick = if (enabled) onClick else null,
    ) {
        val texts: @Composable ColumnScope.() -> Unit = {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (enabled && countLabel != null) Tag(countLabel, tone = TagTone.Accent)
            stat?.invoke()
        }
        if (tile) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                GlyphTile(glyph, size = GlyphSize.Small, decorative = true)
                Box(Modifier.weight(1f))
                if (!enabled) Icon(Icons.Filled.Lock, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Column(verticalArrangement = Arrangement.spacedBy(N3Spacing.xs), content = texts)
        } else {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(N3Spacing.m)) {
                GlyphTile(glyph, size = GlyphSize.Small, decorative = true)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(N3Spacing.xxs), content = texts)
                if (!enabled) Icon(Icons.Filled.Lock, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        // The reason is real information: readable INFO colours, not the faded disabled ones.
        if (!enabled) ListeningStateBadge(ListeningVisualState.INFO, label = disabledReason ?: locked)
    }
}

/**
 * One lesson (JLPT question, chunk drill, dictation item). An unusable lesson shows why
 * ([unavailableReason]) and no action at all, like the current readiness rule.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ListeningLessonItem(
    title: String,
    modifier: Modifier = Modifier,
    meta: String? = null,
    difficulty: Int? = null,
    labels: List<ListeningLabel> = emptyList(),
    unavailableReason: String? = null,
    actions: List<ListeningAction> = emptyList(),
    /** A second name (e.g. the Vietnamese one under a Japanese title). */
    subtitle: String? = null,
    /** The title is Japanese: set in the Japanese typeface. */
    japaneseTitle: Boolean = false,
    /** The learner's status with the lesson (icon and text), shown next to the title. */
    status: (@Composable () -> Unit)? = null,
    /** The whole card opens the lesson; null when it cannot be opened (then [unavailableReason] says why). */
    onClick: (() -> Unit)? = null,
    /** What a tap does ("Bắt đầu", "Luyện lại"), shown at the bottom of a card that has [onClick]. */
    actionHint: String? = null,
) {
    N3Card(modifier.fillMaxWidth(), onClick = if (unavailableReason == null) onClick else null) {
        Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(N3Spacing.s)) {
            Column(Modifier.weight(1f)) {
                Text(title, style = if (japaneseTitle) MaterialTheme.typography.titleMedium.japanese() else MaterialTheme.typography.titleMedium)
                if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            status?.invoke()
        }
        if (labels.isNotEmpty()) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(N3Spacing.s), verticalArrangement = Arrangement.spacedBy(N3Spacing.xs)) {
                labels.forEach { Tag(it.text, tone = it.tone) }
            }
        }
        if (difficulty != null) ListeningDifficultyIndicator(difficulty)
        if (meta != null) Caption(meta)
        if (unavailableReason != null) {
            ListeningStateBadge(ListeningVisualState.WARNING, label = unavailableReason)
        } else if (onClick != null && actionHint != null) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                Text(actionHint, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
            }
        } else if (actions.isNotEmpty()) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(N3Spacing.s)) {
                actions.forEach { a ->
                    TextButton(
                        onClick = a.onClick,
                        enabled = a.enabled,
                        modifier = Modifier.heightIn(min = ListeningDimens.minTouchTarget).let { m -> a.testTag?.let { m.testTag(it) } ?: m },
                    ) { Text(a.label) }
                }
            }
        }
    }
}

/** "Độ khó 3/5" with dots. The text carries the meaning; the dots are decoration. */
@Composable
fun ListeningDifficultyIndicator(
    level: Int,
    modifier: Modifier = Modifier,
    max: Int = 5,
) {
    val value = level.coerceIn(0, max)
    val text = stringResource(R.string.listening_ui_difficulty, value, max)
    val on = ListeningTheme.colors.progressIndicator
    val off = MaterialTheme.colorScheme.outlineVariant
    Row(
        modifier.clearAndSetSemantics { contentDescription = text },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(N3Spacing.xs),
    ) {
        repeat(max) { i -> Box(Modifier.size(8.dp).background(if (i < value) on else off, CircleShape)) }
        Caption(text, Modifier.padding(start = N3Spacing.xs))
    }
}

/**
 * One figure from stored answers: value large, label under it, optional detail. Used by Progress, the
 * session summary and the practice lists. A figure that cannot be computed is never passed in: the
 * caller shows a sentence instead.
 */
@Composable
fun ListeningStatTile(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    detail: String? = null,
) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh, shape = MaterialTheme.shapes.medium, modifier = modifier) {
        Column(Modifier.padding(N3Spacing.s), verticalArrangement = Arrangement.spacedBy(N3Spacing.xxs)) {
            Text(value, style = MaterialTheme.typography.headlineSmall)
            Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            detail?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
    }
}

/** Two [ListeningStatTile]s side by side (the second may be absent). */
@Composable
fun ListeningStatRow(first: @Composable (Modifier) -> Unit, second: (@Composable (Modifier) -> Unit)? = null) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(N3Spacing.s)) {
        first(Modifier.weight(1f))
        if (second != null) second(Modifier.weight(1f)) else Box(Modifier.weight(1f))
    }
}
