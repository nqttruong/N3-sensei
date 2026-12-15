package com.n3sensei.app.feature.listening.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import com.n3sensei.app.R
import com.n3sensei.app.core.designsystem.component.Caption
import com.n3sensei.app.core.designsystem.component.FuriganaText
import com.n3sensei.app.core.designsystem.theme.N3Spacing
import com.n3sensei.app.core.designsystem.theme.japanese
import com.n3sensei.app.feature.listening.SegmentPlayState

/**
 * How an answer option looks. The screen derives it from its own state (machine phase, selected id,
 * correct id); this component never decides what is correct.
 */
enum class ListeningAnswerState(val visual: ListeningVisualState?) {
    NEUTRAL(null),
    SELECTED(ListeningVisualState.SELECTED),
    /** Checked: the learner's choice, correct. */
    CORRECT(ListeningVisualState.CORRECT),
    /** Checked: the learner's choice, wrong. */
    INCORRECT(ListeningVisualState.INCORRECT),
    /** Checked: the right answer the learner did not pick. */
    CORRECT_NOT_CHOSEN(ListeningVisualState.CORRECT),
}

/**
 * One answer option: printed text (課題理解, ポイント理解, beginner quick response) or, with
 * [text] = null, a spoken option shown as "Phương án n". Every non-neutral state shows icon + label
 * + a thicker outline, never colour alone. Disabled options (answer locked, not listened yet) keep
 * their state colours but take no taps.
 */
@Composable
fun ListeningAnswerOption(
    number: Int,
    text: String?,
    state: ListeningAnswerState,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    /** E.g. a play button of a spoken option; drawn after the label. */
    trailing: (@Composable () -> Unit)? = null,
    tag: String = ListeningUiTags.option(number),
) {
    val tokens = ListeningTheme.colors
    val colors = state.visual?.colors(tokens) ?: if (enabled) tokens.answer else tokens.audioDisabled.copy(content = tokens.answer.content)
    val shape = ListeningTheme.shapes.option
    val label = when (state) {
        ListeningAnswerState.NEUTRAL -> null
        ListeningAnswerState.CORRECT_NOT_CHOSEN -> stringResource(R.string.listening_correct_answer)
        else -> stringResource(state.visual!!.labelRes)
    }
    Surface(
        color = colors.container,
        contentColor = colors.content,
        shape = shape,
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = ListeningDimens.minTouchTarget)
            .border(colors.borderStroke(emphasis = state != ListeningAnswerState.NEUTRAL), shape)
            .selectable(
                selected = state == ListeningAnswerState.SELECTED || state == ListeningAnswerState.CORRECT || state == ListeningAnswerState.INCORRECT,
                enabled = enabled,
                role = Role.RadioButton,
                onClick = onClick,
            )
            .semantics { if (label != null) stateDescription = label }
            .testTag(tag),
    ) {
        Row(
            Modifier.padding(horizontal = N3Spacing.m, vertical = N3Spacing.s),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(N3Spacing.m),
        ) {
            Box(
                Modifier.size(32.dp).border(1.dp, colors.content, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                val icon = state.visual?.icon
                if (icon != null) Icon(icon, contentDescription = null, modifier = Modifier.size(ListeningDimens.stateIcon))
                else Text(number.toString(), style = MaterialTheme.typography.labelLarge)
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(N3Spacing.xxs)) {
                if (text != null) {
                    Text(text, style = MaterialTheme.typography.bodyLarge.japanese())
                } else {
                    Text(stringResource(R.string.listening_option_number, number), style = MaterialTheme.typography.bodyLarge)
                }
                if (label != null) Text(label, style = MaterialTheme.typography.labelLarge)
            }
            trailing?.invoke()
        }
    }
}

/**
 * One line of a transcript: speaker, Japanese text (furigana markup `{漢字|かんじ}` allowed),
 * optional translation, and a play button for the line's own clip. [highlighted] marks the line
 * being played (background + "Đang phát", not colour alone).
 */
@Composable
fun ListeningTranscriptItem(
    text: String,
    modifier: Modifier = Modifier,
    speaker: String? = null,
    translation: String? = null,
    highlighted: Boolean = false,
    /** Null: the line has no clip, no button is drawn. */
    playState: SegmentPlayState? = null,
    onPlay: () -> Unit = {},
) {
    val c = ListeningTheme.colors
    val container = if (highlighted) c.audioPlaying.container else MaterialTheme.colorScheme.background
    val content = if (highlighted) c.audioPlaying.content else MaterialTheme.colorScheme.onSurface
    Row(
        modifier
            .fillMaxWidth()
            .background(container, ListeningTheme.shapes.option)
            .padding(horizontal = N3Spacing.m, vertical = N3Spacing.s),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(N3Spacing.s),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(N3Spacing.xxs)) {
            if (speaker != null) Caption(speaker)
            FuriganaText(text, style = MaterialTheme.typography.bodyLarge.japanese(), color = content)
            if (translation != null) {
                Text(translation, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (highlighted) ListeningStateBadge(ListeningVisualState.PLAYING)
        }
        if (playState != null) LinePlayButton(playState, onPlay, content)
    }
}

@Composable
private fun LinePlayButton(state: SegmentPlayState, onClick: () -> Unit, tint: androidx.compose.ui.graphics.Color) {
    val active = state == SegmentPlayState.PLAYING || state == SegmentPlayState.LOADING
    val description = stringResource(
        when (state) {
            SegmentPlayState.PLAYING, SegmentPlayState.LOADING -> R.string.listening_pause
            SegmentPlayState.PAUSED -> R.string.listening_segment_resume
            SegmentPlayState.ERROR -> R.string.listening_segment_retry
            SegmentPlayState.IDLE -> R.string.listening_play_line
        },
    )
    IconButton(
        onClick = onClick,
        colors = IconButtonDefaults.iconButtonColors(contentColor = tint),
        modifier = Modifier.size(ListeningDimens.controlButton),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(if (active) ListeningIcons.Pause else ListeningIcons.Play, contentDescription = description)
            if (state == SegmentPlayState.LOADING) CircularProgressIndicator(Modifier.size(36.dp), strokeWidth = 2.dp, color = tint)
        }
    }
}
