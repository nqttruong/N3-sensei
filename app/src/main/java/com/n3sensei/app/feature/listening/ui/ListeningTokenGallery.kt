package com.n3sensei.app.feature.listening.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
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
import androidx.compose.ui.tooling.preview.Preview
import com.n3sensei.app.R
import com.n3sensei.app.core.designsystem.component.N3ProgressBar
import com.n3sensei.app.core.designsystem.theme.N3SenseiTheme
import com.n3sensei.app.core.designsystem.theme.N3Spacing
import com.n3sensei.app.core.designsystem.theme.japanese

/**
 * Every Listening token on one page, for @Preview and for the Light/Dark screenshot test
 * (ListeningTokenGalleryTest). Never shown by the app: the sample texts are not lessons and the
 * sample controls do nothing.
 */
@Composable
internal fun ListeningTokenGallery(modifier: Modifier = Modifier) {
    val colors = ListeningTheme.colors
    Column(
        modifier = modifier
            .background(colors.background)
            .padding(ListeningDimens.screenPadding),
        verticalArrangement = Arrangement.spacedBy(ListeningDimens.itemGap),
    ) {
        GalleryAnswer(ListeningVisualState.SELECTED, "1. 駅で待ち合わせる")
        GalleryAnswer(null, "2. 電話をかける")
        GalleryAnswer(ListeningVisualState.CORRECT, "3. 資料をコピーする")
        GalleryAnswer(ListeningVisualState.INCORRECT, "4. 会議室を予約する")

        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(N3Spacing.l)) {
            FilledIconButton(
                onClick = {},
                modifier = Modifier.size(ListeningDimens.playButton).testTag(GalleryTags.PLAY),
                shape = CircleShape,
                colors = IconButtonDefaults.filledIconButtonColors(
                    containerColor = colors.playButton.container,
                    contentColor = colors.playButton.content,
                ),
            ) { Icon(ListeningIcons.Pause, contentDescription = stringResource(R.string.listening_pause)) }
            FilledIconButton(
                onClick = {},
                enabled = false,
                modifier = Modifier.size(ListeningDimens.controlButton),
                colors = IconButtonDefaults.filledIconButtonColors(
                    disabledContainerColor = colors.audioDisabled.container,
                    disabledContentColor = colors.audioDisabled.content,
                ),
            ) { Icon(ListeningIcons.Play, contentDescription = stringResource(R.string.listening_play)) }
            ListeningStateBadge(ListeningVisualState.PLAYING)
        }
        N3ProgressBar(progress = 0.4f, color = colors.progressIndicator, trackColor = colors.progressTrack, height = ListeningDimens.progressHeight)

        Row(horizontalArrangement = Arrangement.spacedBy(N3Spacing.s)) {
            ListeningStateBadge(ListeningVisualState.AUDIO_DISABLED)
            ListeningStateBadge(ListeningVisualState.LOADING)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(N3Spacing.s)) {
            ListeningStateBadge(ListeningVisualState.INFO)
            ListeningStateBadge(ListeningVisualState.WARNING)
            ListeningStateBadge(ListeningVisualState.ERROR)
        }
        // Loading skeleton.
        Box(Modifier.fillMaxWidth().height(N3Spacing.l).background(colors.loadingPlaceholder, ListeningTheme.shapes.badge))
        Box(Modifier.width(ListeningDimens.playButton * 3).height(N3Spacing.l).background(colors.loadingPlaceholder, ListeningTheme.shapes.badge))
    }
}

/** A non-neutral option always shows its state as icon + text, never colour alone. */
@Composable
private fun GalleryAnswer(state: ListeningVisualState?, text: String) {
    val colors = state?.colors(ListeningTheme.colors) ?: ListeningTheme.colors.answer
    val shape = ListeningTheme.shapes.option
    Surface(
        color = colors.container,
        contentColor = colors.content,
        shape = shape,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = ListeningDimens.minTouchTarget)
            .border(colors.borderStroke(emphasis = state != null), shape)
            .selectable(selected = state == ListeningVisualState.SELECTED, onClick = {}, role = Role.RadioButton)
            .testTag(GalleryTags.answer(state)),
    ) {
        Row(Modifier.padding(horizontal = N3Spacing.l, vertical = N3Spacing.m), verticalAlignment = Alignment.CenterVertically) {
            if (state != null) {
                Icon(state.icon, contentDescription = null, modifier = Modifier.size(ListeningDimens.stateIcon))
                Spacer(Modifier.width(N3Spacing.s))
            }
            Text(text, style = MaterialTheme.typography.bodyLarge.japanese(), modifier = Modifier.weight(1f))
            if (state != null) Text(stringResource(state.labelRes), style = MaterialTheme.typography.labelLarge)
        }
    }
}

internal object GalleryTags {
    const val PLAY = "listening_gallery_play"
    fun answer(state: ListeningVisualState?) = "listening_gallery_answer_${state?.name ?: "NEUTRAL"}"
}

@Preview(name = "Listening tokens · Light", widthDp = 400)
@Composable
private fun ListeningTokenGalleryLightPreview() = N3SenseiTheme(darkTheme = false) { ListeningTokenGallery() }

@Preview(name = "Listening tokens · Dark", widthDp = 400)
@Composable
private fun ListeningTokenGalleryDarkPreview() = N3SenseiTheme(darkTheme = true) { ListeningTokenGallery() }
