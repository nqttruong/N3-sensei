package com.n3sensei.app.feature.listening.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.n3sensei.app.R
import com.n3sensei.app.core.designsystem.icon.N3Icons
import com.n3sensei.app.core.designsystem.theme.N3Spacing

/*
 * Design tokens of the Listening module (UI redesign phase 1.1, docs/LISTENING_UI_DESIGN_SPEC.md §2).
 *
 * Nothing here is a new colour: every token is a role of the app's MaterialTheme.colorScheme
 * (moss primary, indigo tertiary, vermilion error on paper/ink neutrals), so the tokens follow
 * the brand, Light/Dark and the theme the learner picked in Settings automatically.
 * ListeningColorsContrastTest checks every text and icon pair in both schemes.
 */

/** Colours of one state: a filled area, what is drawn on it, and its outline. */
@Immutable
data class ListeningStateColors(
    val container: Color,
    /** Text and icons on [container]. */
    val content: Color,
    /** Outline, drawn against the screen background (not against [container]). */
    val border: Color,
)

@Immutable
data class ListeningColors(
    /** An answer option nobody has picked yet. */
    val answer: ListeningStateColors,
    /** The option the learner picked, before it is checked. Indigo, so it never reads as "correct". */
    val selected: ListeningStateColors,
    val correct: ListeningStateColors,
    val incorrect: ListeningStateColors,
    /** The main play/pause button. */
    val playButton: ListeningStateColors,
    /** The segment, chunk or line that is playing now. */
    val audioPlaying: ListeningStateColors,
    /** A control that cannot be used (exam rules, listen limit reached, audio missing). */
    val audioDisabled: ListeningStateColors,
    val progressIndicator: Color,
    val progressTrack: Color,
    /** Skeleton blocks while content loads. */
    val loadingPlaceholder: Color,
    val loadingIndicator: Color,
    val info: ListeningStateColors,
    val warning: ListeningStateColors,
    val error: ListeningStateColors,
    /** Screen background the borders are drawn against. */
    val background: Color,
)

/** Derives the Listening tokens from a colour scheme. Pure, so it is unit-tested for contrast. */
fun listeningColorsOf(scheme: ColorScheme): ListeningColors {
    // Material's disabled convention: content at 38 %, container at 12 % of onSurface.
    val disabledContent = scheme.onSurface.copy(alpha = 0.38f).compositeOver(scheme.surface)
    val disabledContainer = scheme.onSurface.copy(alpha = 0.12f).compositeOver(scheme.surface)
    return ListeningColors(
        answer = ListeningStateColors(scheme.surfaceContainerLow, scheme.onSurface, scheme.outline),
        selected = ListeningStateColors(scheme.tertiaryContainer, scheme.onTertiaryContainer, scheme.tertiary),
        correct = ListeningStateColors(scheme.primaryContainer, scheme.onPrimaryContainer, scheme.primary),
        incorrect = ListeningStateColors(scheme.errorContainer, scheme.onErrorContainer, scheme.error),
        playButton = ListeningStateColors(scheme.primary, scheme.onPrimary, scheme.primary),
        audioPlaying = ListeningStateColors(scheme.primaryContainer, scheme.onPrimaryContainer, scheme.primary),
        audioDisabled = ListeningStateColors(disabledContainer, disabledContent, disabledContent),
        progressIndicator = scheme.primary,
        progressTrack = scheme.surfaceContainerHighest,
        loadingPlaceholder = scheme.surfaceContainerHigh,
        loadingIndicator = scheme.primary,
        info = ListeningStateColors(scheme.surfaceContainerHigh, scheme.onSurfaceVariant, scheme.outline),
        // The palette has no amber; warnings use the sage secondary and are told apart by icon and text.
        warning = ListeningStateColors(scheme.secondaryContainer, scheme.onSecondaryContainer, scheme.secondary),
        error = ListeningStateColors(scheme.errorContainer, scheme.onErrorContainer, scheme.error),
        background = scheme.background,
    )
}

/**
 * A state shown to the learner. Colour is never the only signal: each state also has an icon and
 * a label (WCAG 1.4.1), which [ListeningStateBadge] always draws.
 */
enum class ListeningVisualState(@StringRes val labelRes: Int) {
    SELECTED(R.string.listening_visual_selected),
    CORRECT(R.string.listening_result_correct),
    INCORRECT(R.string.listening_result_wrong),
    PLAYING(R.string.listening_visual_playing),
    AUDIO_DISABLED(R.string.listening_visual_audio_disabled),
    LOADING(R.string.listening_visual_loading),
    INFO(R.string.listening_visual_info),
    WARNING(R.string.listening_visual_warning),
    ERROR(R.string.listening_visual_error),
    ;

    val icon: ImageVector
        get() = when (this) {
            SELECTED -> ListeningIcons.Selected
            CORRECT -> Icons.Filled.CheckCircle
            INCORRECT -> Icons.Filled.Close
            PLAYING -> ListeningIcons.Playing
            AUDIO_DISABLED -> ListeningIcons.AudioOff
            LOADING -> ListeningIcons.Hourglass
            INFO -> Icons.Filled.Info
            WARNING -> Icons.Filled.Warning
            ERROR -> ListeningIcons.Error
        }

    fun colors(c: ListeningColors): ListeningStateColors = when (this) {
        SELECTED -> c.selected
        CORRECT -> c.correct
        INCORRECT -> c.incorrect
        PLAYING -> c.audioPlaying
        AUDIO_DISABLED -> c.audioDisabled
        LOADING -> ListeningStateColors(c.loadingPlaceholder, c.info.content, c.info.border)
        INFO -> c.info
        WARNING -> c.warning
        ERROR -> c.error
    }
}

/** Icons the Listening screens need that material-icons-core lacks (paths from Material Icons). */
object ListeningIcons {
    val Play: ImageVector = Icons.Filled.PlayArrow

    val Timer: ImageVector by lazy {
        N3Icons.materialIcon(
            "Timer",
            "M15,1H9v2h6V1zM11,14h2V8h-2v6zM19.03,7.39l1.42,-1.42c-0.43,-0.51 -0.9,-0.99 -1.41,-1.41l-1.42,1.42C16.07,4.74 14.12,4 12,4c-4.97,0 -9,4.03 -9,9s4.02,9 9,9 9,-4.03 9,-9c0,-2.12 -0.74,-4.07 -1.97,-5.61zM12,20c-3.87,0 -7,-3.13 -7,-7s3.13,-7 7,-7 7,3.13 7,7 -3.13,7 -7,7z",
        )
    }
    val Pause: ImageVector by lazy { N3Icons.materialIcon("Pause", "M6,19h4L10,5L6,5v14zM14,5v14h4L18,5h-4z") }

    /** Material "replay". */
    val Replay: ImageVector by lazy {
        N3Icons.materialIcon("Replay", "M12,5V1L7,6l5,5V7c3.31,0 6,2.69 6,6s-2.69,6 -6,6 -6,-2.69 -6,-6H4c0,4.42 3.58,8 8,8s8,-3.58 8,-8 -3.58,-8 -8,-8z")
    }

    /** Material "speed". */
    val Speed: ImageVector by lazy {
        N3Icons.materialIcon(
            "Speed",
            "M20.38,8.57l-1.23,1.85a8,8 0,0 1,-0.22 7.58L5.07,18a8,8 0,0 1,10.58 -11.14l1.85,-1.23A10,10 0,0 0,3.35 19a2,2 0,0 0,1.72 1h13.85a2,2 0,0 0,1.74 -1,10 10,0 0,0 -0.27,-10.44zM10.59,15.41a2,2 0,0 0,2.83 0l5.66,-8.49 -8.49,5.66a2,2 0,0 0,0 2.83z",
        )
    }

    /** Material "graphic_eq". */
    val Playing: ImageVector by lazy {
        N3Icons.materialIcon("GraphicEq", "M7,18h2V6H7v12zM11,22h2V2h-2v20zM3,14h2v-4H3v4zM15,18h2V6h-2v12zM19,10v4h2v-4h-2z")
    }

    /** Material "radio_button_checked". */
    val Selected: ImageVector by lazy {
        N3Icons.materialIcon(
            "RadioButtonChecked",
            "M12,7c-2.76,0 -5,2.24 -5,5s2.24,5 5,5 5,-2.24 5,-5 -2.24,-5 -5,-5zM12,2C6.48,2 2,6.48 2,12s4.48,10 10,10 10,-4.48 10,-10S17.52,2 12,2zM12,20c-4.42,0 -8,-3.58 -8,-8s3.58,-8 8,-8 8,3.58 8,8 -3.58,8 -8,8z",
        )
    }

    /** Material "volume_off". */
    val AudioOff: ImageVector by lazy {
        N3Icons.materialIcon(
            "VolumeOff",
            "M16.5,12c0,-1.77 -1.02,-3.29 -2.5,-4.03v2.21l2.45,2.45c0.03,-0.2 0.05,-0.41 0.05,-0.63zM19,12c0,0.94 -0.2,1.82 -0.54,2.64l1.51,1.51C20.63,14.91 21,13.5 21,12c0,-4.28 -2.99,-7.86 -7,-8.77v2.06c2.89,0.86 5,3.54 5,6.71zM4.27,3L3,4.27 7.73,9L3,9v6h4l5,5v-6.73l4.25,4.25c-0.67,0.52 -1.42,0.93 -2.25,1.18v2.06c1.38,-0.31 2.63,-0.95 3.69,-1.81L19.73,21 21,19.73l-9,-9L4.27,3zM12,4L9.91,6.09 12,8.18L12,4z",
        )
    }

    /** Material "hourglass_empty". */
    val Hourglass: ImageVector by lazy {
        N3Icons.materialIcon(
            "HourglassEmpty",
            "M6,2v6h0.01L6,8.01 10,12l-4,4 0.01,0.01H6V22h12v-5.99h-0.01L18,16l-4,-4 4,-3.99 -0.01,-0.01H18V2H6zM16,16.5V20H8v-3.5l4,-4 4,4zM12,11.5l-4,-4V4h8v3.5l-4,4z",
        )
    }

    /** Material "error". */
    val Error: ImageVector by lazy {
        N3Icons.materialIcon(
            "Error",
            "M12,2C6.48,2 2,6.48 2,12s4.48,10 10,10 10,-4.48 10,-10S17.52,2 12,2zM13,17h-2v-2h2v2zM13,13h-2L11,7h2v6z",
        )
    }
}

/** Sizes of the Listening module. Spacing, shapes and elevation come from the app theme. */
object ListeningDimens {
    /** Minimum touch target of every interactive element (Material / Android accessibility). */
    val minTouchTarget: Dp = 48.dp

    /** The main play/pause button of the Now Playing panel. */
    val playButton: Dp = 64.dp

    /** Secondary player controls (replay, speed). */
    val controlButton: Dp = 48.dp

    val stateIcon: Dp = 20.dp
    val progressHeight: Dp = 6.dp

    /** Outline of answer options; a picked or checked option gets the thicker one. */
    val border: Dp = 1.dp
    val emphasisBorder: Dp = 2.dp

    /** Cards are flat with an outline, like N3Card: no shadows in the app. */
    val elevation: Dp = 0.dp

    val screenPadding: Dp = N3Spacing.screen
    val sectionGap: Dp = N3Spacing.xl
    val itemGap: Dp = N3Spacing.m
    val contentPadding: Dp = N3Spacing.l
}

/** Entry point: `ListeningTheme.colors.correct.container`, `ListeningTheme.shapes.player`. */
object ListeningTheme {
    val colors: ListeningColors
        @Composable get() {
            val scheme = MaterialTheme.colorScheme
            return remember(scheme) { listeningColorsOf(scheme) }
        }

    val shapes: ListeningShapes
        @Composable @ReadOnlyComposable get() = MaterialTheme.shapes.let {
            ListeningShapes(player = it.extraLarge, card = it.large, option = it.medium, badge = it.small)
        }
}

@Immutable
data class ListeningShapes(val player: Shape, val card: Shape, val option: Shape, val badge: Shape)

/** Outline of a state: thicker for a picked or checked answer, so the change is not colour alone. */
fun ListeningStateColors.borderStroke(emphasis: Boolean): BorderStroke =
    BorderStroke(if (emphasis) ListeningDimens.emphasisBorder else ListeningDimens.border, border)
