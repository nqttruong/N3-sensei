package com.n3sensei.app.feature.listening.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import com.n3sensei.app.core.designsystem.component.Caption
import com.n3sensei.app.core.designsystem.component.GlyphSize
import com.n3sensei.app.core.designsystem.component.GlyphTile
import com.n3sensei.app.core.designsystem.component.SectionHeader
import com.n3sensei.app.core.designsystem.theme.N3Spacing

/** A labelled action passed into a component; the component never decides what it does. */
@Immutable
data class ListeningAction(
    val label: String,
    val onClick: () -> Unit,
    val enabled: Boolean = true,
    /** Stable test tag of the button, so screens keep the tags their tests use. */
    val testTag: String? = null,
)

/**
 * Context bar at the top of a practice screen, under the app's own top app bar (which owns the
 * screen title and the Up button and is not replaced): what is being practised, where the learner
 * is ("Câu 2/5"), session progress, and at most one action (e.g. "Bỏ qua", only when allowed).
 */
@Composable
fun ListeningTopBar(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    /** 0..1 of the session; null hides the bar. */
    progress: Float? = null,
    action: ListeningAction? = null,
) {
    Column(modifier.fillMaxWidth().testTag(ListeningUiTags.TOP_BAR), verticalArrangement = Arrangement.spacedBy(N3Spacing.xs)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    title,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onBackground,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.semantics { heading() },
                )
                if (subtitle != null) Caption(subtitle)
            }
            if (action != null) {
                TextButton(
                    onClick = action.onClick,
                    enabled = action.enabled,
                    modifier = Modifier.heightIn(min = ListeningDimens.minTouchTarget).let { m -> action.testTag?.let { m.testTag(it) } ?: m },
                ) { Text(action.label) }
            }
        }
        if (progress != null) ListeningProgressBar(progress)
    }
}

/** The module's own tabs (Tổng quan / Thư viện / Tiến độ). The app's bottom navigation is not touched. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ListeningTabBar(
    tabs: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    /** Test tags of the tabs (defaults to [ListeningUiTags.tab]). */
    tabTags: List<String>? = null,
) {
    PrimaryTabRow(
        selectedTabIndex = selectedIndex,
        modifier = modifier.testTag(ListeningUiTags.TAB_BAR),
        containerColor = MaterialTheme.colorScheme.background,
    ) {
        tabs.forEachIndexed { i, label ->
            Tab(
                selected = i == selectedIndex,
                onClick = { onSelect(i) },
                modifier = Modifier.heightIn(min = ListeningDimens.minTouchTarget).testTag(tabTags?.getOrNull(i) ?: ListeningUiTags.tab(i)),
                text = { Text(label, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall) },
            )
        }
    }
}

/** [SectionHeader] of the app with an optional action on the right ("Xem tất cả"). */
@Composable
fun ListeningSectionHeader(
    title: String,
    modifier: Modifier = Modifier,
    action: ListeningAction? = null,
) {
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        SectionHeader(title, Modifier.weight(1f))
        if (action != null) {
            TextButton(
                onClick = action.onClick,
                enabled = action.enabled,
                modifier = Modifier.heightIn(min = ListeningDimens.minTouchTarget).padding(start = N3Spacing.s)
                    .let { m -> action.testTag?.let { m.testTag(it) } ?: m },
            ) { Text(action.label) }
        }
    }
}

/** Test tags of the shared Listening components. Screens may pass their own tags through [ListeningAction.testTag]. */
object ListeningUiTags {
    const val TOP_BAR = "listening_ui_top_bar"
    const val TAB_BAR = "listening_ui_tab_bar"
    const val PLAY_PAUSE = "listening_ui_play_pause"
    const val REPLAY = "listening_ui_replay"
    const val SPEED = "listening_ui_speed"
    const val SEEK = "listening_ui_seek"
    const val PLAYBACK_STATUS = "listening_ui_playback_status"
    const val TIME_POSITION = "listening_ui_time_position"
    const val TIME_DURATION = "listening_ui_time_duration"
    const val AUDIO_ERROR = "listening_ui_audio_error"
    const val PROGRESS = "listening_ui_progress"
    const val SKELETON = "listening_ui_skeleton"
    const val EMPTY = "listening_ui_empty"
    const val ERROR = "listening_ui_error"
    const val PRIMARY_BUTTON = "listening_ui_primary_button"
    fun tab(index: Int) = "listening_ui_tab_$index"
    fun speed(factor: Float) = "listening_ui_speed_$factor"
    fun option(number: Int) = "listening_ui_option_$number"
}

/**
 * The top of a Listening practice screen under the app bar: the section glyph, what the screen is
 * for, and one line on how it works. The app bar keeps the screen name.
 */
@Composable
fun ListeningScreenHeader(
    glyph: String,
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
) {
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(N3Spacing.m), verticalAlignment = Alignment.Top) {
        GlyphTile(glyph, size = GlyphSize.Small, decorative = true)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(N3Spacing.xxs)) {
            Text(title, style = MaterialTheme.typography.titleLarge, modifier = Modifier.semantics { heading() })
            if (subtitle != null) Caption(subtitle)
        }
    }
}
