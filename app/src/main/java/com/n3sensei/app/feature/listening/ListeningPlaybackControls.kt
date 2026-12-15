package com.n3sensei.app.feature.listening

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import com.n3sensei.app.R
import com.n3sensei.app.core.designsystem.theme.N3Spacing
import com.n3sensei.app.feature.listening.ui.ListeningDimens
import com.n3sensei.app.feature.listening.ui.ListeningIcons
import com.n3sensei.app.feature.listening.ui.ListeningPlaybackStatus
import com.n3sensei.app.feature.listening.ui.ListeningSeekBar
import com.n3sensei.app.core.designsystem.theme.japanese
import com.n3sensei.app.domain.listening.player.ListeningAudioPlayer
import com.n3sensei.app.domain.listening.player.PlaybackState
import com.n3sensei.app.domain.listening.player.PlaybackStatus

/** What one play button (a line, a chunk, an option) shows: its clip is not the one loaded, or how it is. */
enum class SegmentPlayState { IDLE, LOADING, PLAYING, PAUSED, ERROR }

/** State of the button of clip [id] while [current] is the clip loaded in the player (null: the lesson or nothing). */
fun segmentPlayState(id: String, current: String?, playback: PlaybackState): SegmentPlayState =
    if (current != id) {
        SegmentPlayState.IDLE
    } else {
        when (playback.status) {
            PlaybackStatus.LOADING -> SegmentPlayState.LOADING
            PlaybackStatus.PLAYING -> SegmentPlayState.PLAYING
            PlaybackStatus.READY -> SegmentPlayState.PAUSED
            PlaybackStatus.ERROR -> SegmentPlayState.ERROR
            PlaybackStatus.IDLE, PlaybackStatus.ENDED -> SegmentPlayState.IDLE
        }
    }

/**
 * Tapping the button of the clip loaded now pauses it (playing or loading) or resumes it (paused): true when
 * done here; false means "start [id]" (another clip, or this one ended or failed: it is loaded again).
 */
fun ListeningAudioPlayer.toggleCurrent(current: String?, id: String): Boolean {
    if (current != id) return false
    when (state.value.status) {
        PlaybackStatus.PLAYING, PlaybackStatus.LOADING -> pause()
        PlaybackStatus.READY -> play()
        else -> return false
    }
    return true
}

private fun SegmentPlayState.labelOr(idle: Int): Int = when (this) {
    SegmentPlayState.IDLE -> idle
    SegmentPlayState.LOADING -> R.string.listening_audio_loading
    SegmentPlayState.PLAYING -> R.string.listening_pause
    SegmentPlayState.PAUSED -> R.string.listening_segment_resume
    SegmentPlayState.ERROR -> R.string.listening_segment_retry
}

private fun SegmentPlayState.descriptionRes(): Int = when (this) {
    SegmentPlayState.IDLE -> R.string.listening_state_ready
    SegmentPlayState.LOADING -> R.string.listening_audio_loading
    SegmentPlayState.PLAYING -> R.string.listening_segment_playing
    SegmentPlayState.PAUSED -> R.string.listening_state_paused
    SegmentPlayState.ERROR -> R.string.listening_state_error
}

/** Icon of a play button in [state]: pause while it plays (or loads), play otherwise; a spinner on top while loading. */
@Composable
private fun SegmentIcon(state: SegmentPlayState) {
    Box(Modifier.size(ListeningDimens.stateIcon), contentAlignment = Alignment.Center) {
        when (state) {
            SegmentPlayState.LOADING -> CircularProgressIndicator(Modifier.size(ListeningDimens.stateIcon), strokeWidth = 2.dp, color = LocalContentColor.current)
            SegmentPlayState.PLAYING -> Icon(ListeningIcons.Pause, contentDescription = null)
            SegmentPlayState.ERROR -> Icon(ListeningIcons.Replay, contentDescription = null)
            else -> Icon(ListeningIcons.Play, contentDescription = null)
        }
    }
}

/**
 * Button of a line or an option: icon + "Nghe câu" / "Tạm dừng" / "Nghe tiếp"…, with its state for TalkBack.
 * Only the clip loaded in the player shows "playing" ([segmentPlayState]). At least 48 dp high.
 */
@Composable
fun SegmentButton(state: SegmentPlayState, idleLabel: Int, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val description = stringResource(state.descriptionRes())
    val active = state == SegmentPlayState.PLAYING || state == SegmentPlayState.LOADING || state == SegmentPlayState.PAUSED
    val colors = if (active) {
        ButtonDefaults.filledTonalButtonColors()
    } else {
        ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.primary)
    }
    // A fixed minimum width: the label changes (Nghe câu / Tạm dừng / Nghe tiếp) without re-wrapping the line next to it.
    FilledTonalButton(
        onClick = onClick,
        colors = colors,
        contentPadding = ButtonDefaults.TextButtonContentPadding,
        modifier = modifier.widthIn(min = 120.dp).heightIn(min = ListeningDimens.minTouchTarget).semantics { stateDescription = description },
    ) {
        SegmentIcon(state)
        Spacer(Modifier.width(N3Spacing.xs))
        Text(stringResource(state.labelOr(idleLabel)))
    }
}

/** Chip of a chunk: selected (with a play/pause icon) while its clip is loaded (playing, loading or paused). */
@Composable
fun ChunkChip(text: String, state: SegmentPlayState, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val description = stringResource(state.descriptionRes())
    val active = state == SegmentPlayState.PLAYING || state == SegmentPlayState.LOADING || state == SegmentPlayState.PAUSED
    FilterChip(
        selected = active,
        onClick = onClick,
        label = { Text(text, style = MaterialTheme.typography.labelLarge.japanese()) },
        leadingIcon = if (active) ({ SegmentIcon(state) }) else null,
        modifier = modifier.heightIn(min = ListeningDimens.minTouchTarget).semantics { stateDescription = description },
    )
}

/**
 * Main play button of a practice screen (chunk, dictation, quick response, answer review): icon + label,
 * at least 48 dp. [playing]: the pause icon. [loading]: a spinner, still tappable (it pauses).
 */
@Composable
fun ListeningPlayButton(
    text: String,
    playing: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    loading: Boolean = false,
    outlined: Boolean = false,
) {
    val content: @Composable RowScope.() -> Unit = {
        SegmentIcon(
            when {
                loading -> SegmentPlayState.LOADING
                playing -> SegmentPlayState.PLAYING
                else -> SegmentPlayState.IDLE
            },
        )
        Spacer(Modifier.width(N3Spacing.xs))
        Text(text)
    }
    val m = modifier.heightIn(min = ListeningDimens.minTouchTarget)
    if (outlined) OutlinedButton(onClick = onClick, enabled = enabled, modifier = m, content = content)
    else Button(onClick = onClick, enabled = enabled, modifier = m, content = content)
}

/**
 * Progress of what the player holds (a clip or the whole question): the real position on a bar, "0:03" and
 * "0:07" from the player's position and duration, and its state (loading, paused, played to the end), or
 * why it failed. Nothing while no audio is loaded. Read-only: no timer, no waveform.
 */
@Composable
fun PlaybackProgress(playback: PlaybackState, modifier: Modifier = Modifier) {
    if (playback.status == PlaybackStatus.IDLE) return
    Column(modifier.fillMaxWidth().testTag(ListeningTags.PLAYBACK_PROGRESS), verticalArrangement = Arrangement.spacedBy(N3Spacing.xxs)) {
        if (playback.status == PlaybackStatus.ERROR) {
            AudioErrorText(playback)
            return@Column
        }
        ListeningSeekBar(playback, canSeek = false, onSeek = {})
        if (playback.status != PlaybackStatus.PLAYING) ListeningPlaybackStatus(playback)
    }
}

/** Why the audio does not play: the file is missing, or the player's error code. */
@Composable
fun AudioErrorText(playback: PlaybackState, modifier: Modifier = Modifier) {
    Text(
        if (playback.fileMissing) stringResource(R.string.listening_audio_file_missing) else stringResource(R.string.listening_audio_error_code, playback.error ?: "?"),
        color = MaterialTheme.colorScheme.error,
        style = MaterialTheme.typography.bodyMedium,
        modifier = modifier.testTag(ListeningTags.AUDIO_ERROR),
    )
}
