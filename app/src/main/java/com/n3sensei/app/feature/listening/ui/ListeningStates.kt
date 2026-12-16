package com.n3sensei.app.feature.listening.ui

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.n3sensei.app.R
import com.n3sensei.app.core.designsystem.component.GlyphSize
import com.n3sensei.app.core.designsystem.component.GlyphTile
import com.n3sensei.app.core.designsystem.component.N3ProgressBar
import com.n3sensei.app.core.designsystem.theme.LocalReduceMotion
import com.n3sensei.app.core.designsystem.theme.N3Motion
import com.n3sensei.app.core.designsystem.theme.N3Spacing

/**
 * Progress with the Listening tokens. [progress] is 0..1; null shows an indeterminate bar
 * (something is loading and its length is not known). Reuses [N3ProgressBar] (reduce-motion aware).
 */
@Composable
fun ListeningProgressBar(
    progress: Float?,
    modifier: Modifier = Modifier,
    /** What the bar measures, for TalkBack; defaults to "Tiến độ n%". */
    contentDescription: String? = null,
) {
    val colors = ListeningTheme.colors
    if (progress == null) {
        val loading = stringResource(R.string.listening_visual_loading)
        LinearProgressIndicator(
            modifier = modifier.fillMaxWidth().height(ListeningDimens.progressHeight).testTag(ListeningUiTags.PROGRESS)
                .semantics { this.contentDescription = contentDescription ?: loading },
            color = colors.progressIndicator,
            trackColor = colors.progressTrack,
        )
        return
    }
    val value = progress.coerceIn(0f, 1f)
    val description = contentDescription ?: stringResource(R.string.listening_ui_progress, (value * 100).toInt())
    N3ProgressBar(
        progress = value,
        color = colors.progressIndicator,
        trackColor = colors.progressTrack,
        height = ListeningDimens.progressHeight,
        modifier = modifier.testTag(ListeningUiTags.PROGRESS).clearAndSetSemantics {
            this.contentDescription = description
            progressBarRangeInfo = ProgressBarRangeInfo(value, 0f..1f)
        },
    )
}

/**
 * The main call to action of a Listening screen. While [loading] it shows a spinner, says so to
 * TalkBack and ignores taps (no double start). At least 48 dp high; text wraps at large font sizes.
 */
@Composable
fun ListeningPrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    loading: Boolean = false,
    icon: ImageVector? = null,
    /** Secondary emphasis (outlined) for the second action next to a primary one. */
    outlined: Boolean = false,
) {
    val loadingText = stringResource(R.string.listening_visual_loading)
    val m = modifier
        .heightIn(min = ListeningDimens.minTouchTarget)
        .testTag(ListeningUiTags.PRIMARY_BUTTON)
        .semantics { if (loading) stateDescription = loadingText }
    val content: @Composable () -> Unit = {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(N3Spacing.s)) {
            when {
                loading -> CircularProgressIndicator(Modifier.size(ListeningDimens.stateIcon), strokeWidth = 2.dp, color = androidx.compose.material3.LocalContentColor.current)
                icon != null -> Icon(icon, contentDescription = null, modifier = Modifier.size(ListeningDimens.stateIcon))
            }
            Text(text, textAlign = TextAlign.Center)
        }
    }
    if (outlined) {
        OutlinedButton(onClick = onClick, enabled = enabled && !loading, modifier = m) { content() }
    } else {
        val c = ListeningTheme.colors
        Button(
            onClick = onClick,
            enabled = enabled && !loading,
            modifier = m,
            colors = ButtonDefaults.buttonColors(
                containerColor = c.playButton.container,
                contentColor = c.playButton.content,
                disabledContainerColor = c.audioDisabled.container,
                disabledContentColor = c.audioDisabled.content,
            ),
        ) { content() }
    }
}

/**
 * Nothing to show yet (no pack installed, no practicable lesson, no history). [action] only when
 * there is a real thing to do (import a pack); never a placeholder button.
 */
@Composable
fun ListeningEmptyState(
    title: String,
    message: String,
    modifier: Modifier = Modifier,
    /** A Japanese glyph as the illustration, e.g. "聴". */
    glyph: String? = null,
    action: ListeningAction? = null,
) {
    Column(
        modifier.fillMaxWidth().padding(vertical = N3Spacing.xl).testTag(ListeningUiTags.EMPTY),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(N3Spacing.m),
    ) {
        if (glyph != null) GlyphTile(glyph, size = GlyphSize.Medium, decorative = true)
        Text(title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onBackground, textAlign = TextAlign.Center, modifier = Modifier.semantics { heading() })
        Text(message, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
        if (action != null) {
            ListeningPrimaryButton(action.label, action.onClick, enabled = action.enabled, modifier = action.testTag?.let { Modifier.testTag(it) } ?: Modifier)
        }
    }
}

/** Something failed (loading the list, the lesson, the audio). Icon + title + text: never colour alone. */
@Composable
fun ListeningErrorState(
    title: String,
    modifier: Modifier = Modifier,
    message: String? = null,
    onRetry: (() -> Unit)? = null,
    retryLabel: String = stringResource(R.string.common_retry),
) {
    val c = ListeningTheme.colors.error
    Column(
        modifier.fillMaxWidth().padding(vertical = N3Spacing.xl).testTag(ListeningUiTags.ERROR),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(N3Spacing.m),
    ) {
        Box(Modifier.size(ListeningDimens.minTouchTarget).background(c.container, ListeningTheme.shapes.option), contentAlignment = Alignment.Center) {
            Icon(ListeningVisualState.ERROR.icon, contentDescription = null, tint = c.content)
        }
        Text(title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onBackground, textAlign = TextAlign.Center, modifier = Modifier.semantics { heading() })
        if (message != null) {
            Text(message, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
        }
        if (onRetry != null) ListeningPrimaryButton(retryLabel, onRetry, outlined = true)
    }
}

/**
 * Grey blocks in the shape of the content while it loads. Pulses gently unless the learner turned
 * animations off. TalkBack hears "Đang tải" once instead of the blocks.
 */
@Composable
fun ListeningLoadingSkeleton(
    modifier: Modifier = Modifier,
    rows: Int = 3,
) {
    val color = ListeningTheme.colors.loadingPlaceholder
    val alpha = if (LocalReduceMotion.current) {
        1f
    } else {
        val pulse by rememberInfiniteTransition(label = "skeleton").animateFloat(
            initialValue = 1f,
            targetValue = 0.55f,
            animationSpec = infiniteRepeatable(tween(N3Motion.LONG * 3), RepeatMode.Reverse),
            label = "skeletonAlpha",
        )
        pulse
    }
    val loading = stringResource(R.string.listening_visual_loading)
    Column(
        modifier.fillMaxWidth().testTag(ListeningUiTags.SKELETON).clearAndSetSemantics { contentDescription = loading }.alpha(alpha),
        verticalArrangement = Arrangement.spacedBy(ListeningDimens.itemGap),
    ) {
        repeat(rows) {
            Column(
                Modifier.fillMaxWidth().background(color, ListeningTheme.shapes.card).padding(ListeningDimens.contentPadding),
                verticalArrangement = Arrangement.spacedBy(N3Spacing.s),
            ) {
                val bar = MaterialTheme.colorScheme.surfaceContainerHighest
                Box(Modifier.fillMaxWidth(0.6f).height(N3Spacing.l).background(bar, ListeningTheme.shapes.badge))
                Box(Modifier.fillMaxWidth().height(N3Spacing.m).background(bar, ListeningTheme.shapes.badge))
                Box(Modifier.fillMaxWidth(0.4f).height(N3Spacing.m).background(bar, ListeningTheme.shapes.badge))
            }
        }
    }
}

/** A Listening screen while its content loads: the skeleton at the screen margins (spec §4.12). */
@Composable
fun ListeningScreenSkeleton(modifier: Modifier = Modifier, rows: Int = 3) {
    ListeningLoadingSkeleton(modifier.padding(horizontal = N3Spacing.screen, vertical = N3Spacing.m), rows = rows)
}
