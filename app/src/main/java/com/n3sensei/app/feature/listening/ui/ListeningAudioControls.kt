package com.n3sensei.app.feature.listening.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import com.n3sensei.app.R
import com.n3sensei.app.core.designsystem.component.Caption
import com.n3sensei.app.core.designsystem.theme.N3Spacing
import com.n3sensei.app.domain.listening.player.PlaybackSpeed
import com.n3sensei.app.domain.listening.player.PlaybackState
import com.n3sensei.app.domain.listening.player.PlaybackStatus

/**
 * What the current rules let the learner do with the audio. The screen fills it from its own rules
 * (`ListeningSessionRules`, `DictationConditions`, `QuickResponseMode`…); the controls only obey it.
 */
@Immutable
data class ListeningAudioPermissions(
    val canSeek: Boolean,
    val canReplay: Boolean,
    /** Speeds offered; with one speed (exam: 1.0x) the speed control is hidden. */
    val speeds: List<PlaybackSpeed>,
    /** False when no listen is left (exam limit) or no audio can play: the play button is disabled. */
    val canPlay: Boolean = true,
)

/**
 * Test tags of the controls. A screen that had its own tags (e.g. the JLPT session's `ListeningTags.PLAY`)
 * keeps them, so its tests and the accessibility tree stay the same.
 */
@Immutable
data class ListeningAudioTags(
    val play: String = ListeningUiTags.PLAY_PAUSE,
    val replay: String = ListeningUiTags.REPLAY,
    val seek: String = ListeningUiTags.SEEK,
    val speed: String = ListeningUiTags.SPEED,
    val speedItem: (PlaybackSpeed) -> String = { ListeningUiTags.speed(it.factor) },
)

/**
 * Now Playing controls: the seek bar (real position / duration of the player) above
 * replay · play/pause (64 dp, centre) · speed.
 *
 * Stateless: it draws [playback] (the state of the screen's single [com.n3sensei.app.domain.listening.player.ListeningAudioPlayer],
 * owned by its ViewModel) and reports taps. Hidden controls keep their slot, so the play button never
 * moves between states or rule sets (a moving button caused mis-taps before).
 */
@Composable
fun ListeningAudioControls(
    playback: PlaybackState,
    speed: PlaybackSpeed,
    permissions: ListeningAudioPermissions,
    onPlay: () -> Unit,
    onPause: () -> Unit,
    modifier: Modifier = Modifier,
    onReplay: () -> Unit = {},
    onSeek: (Long) -> Unit = {},
    onSpeed: (PlaybackSpeed) -> Unit = {},
    /** Shown with the error, e.g. `retryAudio`; null hides the retry button. */
    onRetry: (() -> Unit)? = null,
    tags: ListeningAudioTags = ListeningAudioTags(),
    /** TalkBack label of the play button when not playing (e.g. "Nghe lại"); default "Phát". */
    playLabel: String? = null,
    /** False when the screen shows the error itself (with its own actions). */
    showError: Boolean = true,
    /**
     * Whether LOADING means "playing, buffering" (tap pauses) or "preparing, not asked to play" (tap plays).
     * The player reports LOADING in both cases; only the screen knows whether it asked to play.
     */
    loadingPlays: Boolean = true,
    /** Why the bar cannot be moved, for TalkBack; default "Như đề thi: không tua được". */
    seekLockedLabel: String? = null,
) {
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(N3Spacing.xs)) {
        if (playback.status == PlaybackStatus.ERROR && showError) {
            AudioError(playback, onRetry)
        } else {
            ListeningSeekBar(playback, canSeek = permissions.canSeek, onSeek = onSeek, seekTag = tags.seek, lockedLabel = seekLockedLabel)
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                if (permissions.canReplay) ReplayButton(onReplay, enabled = permissions.canPlay, tag = tags.replay)
            }
            val busy = playback.status == PlaybackStatus.PLAYING || (loadingPlays && playback.status == PlaybackStatus.LOADING)
            ListeningPlayPauseButton(
                playback.status, onPlay = onPlay, onPause = onPause, enabled = permissions.canPlay || busy,
                tag = tags.play, playLabel = playLabel, loadingPlays = loadingPlays,
            )
            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) {
                if (permissions.speeds.size > 1) SpeedMenu(speed, permissions.speeds, onSpeed, tags)
            }
        }
    }
}

/**
 * What the player is doing, as a badge: loading, playing, paused, played to the end, or failed.
 * Nothing while no audio is loaded. Read from [PlaybackState.status] only.
 */
@Composable
fun ListeningPlaybackStatus(playback: PlaybackState, modifier: Modifier = Modifier) {
    val (state, label) = when (playback.status) {
        PlaybackStatus.IDLE -> return
        PlaybackStatus.LOADING -> ListeningVisualState.LOADING to R.string.listening_visual_loading
        PlaybackStatus.PLAYING -> ListeningVisualState.PLAYING to R.string.listening_visual_playing
        PlaybackStatus.READY -> ListeningVisualState.INFO to R.string.listening_state_paused
        PlaybackStatus.ENDED -> ListeningVisualState.CORRECT to R.string.listening_state_ended
        PlaybackStatus.ERROR -> ListeningVisualState.ERROR to R.string.listening_state_error
    }
    ListeningStateBadge(state, label = stringResource(label), modifier = modifier.testTag(ListeningUiTags.PLAYBACK_STATUS))
}

/**
 * The round play/pause button. Same size in every state; the icon and the TalkBack label change.
 * LOADING counts as playing (tap pauses) when [loadingPlays], else it is "preparing" (play icon, tap plays);
 * a spinner shows either way.
 */
@Composable
fun ListeningPlayPauseButton(
    status: PlaybackStatus,
    onPlay: () -> Unit,
    onPause: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    tag: String = ListeningUiTags.PLAY_PAUSE,
    playLabel: String? = null,
    loadingPlays: Boolean = true,
) {
    val playing = status == PlaybackStatus.PLAYING || (loadingPlays && status == PlaybackStatus.LOADING)
    val c = ListeningTheme.colors
    val label = if (playing) stringResource(R.string.listening_pause) else playLabel ?: stringResource(R.string.listening_play)
    val state = stringResource(
        when (status) {
            PlaybackStatus.PLAYING -> R.string.listening_visual_playing
            PlaybackStatus.LOADING -> R.string.listening_visual_loading
            PlaybackStatus.READY -> R.string.listening_state_paused
            PlaybackStatus.ENDED -> R.string.listening_state_ended
            PlaybackStatus.ERROR -> R.string.listening_state_error
            PlaybackStatus.IDLE -> R.string.listening_state_ready
        },
    )
    FilledIconButton(
        onClick = if (playing) onPause else onPlay,
        enabled = enabled,
        shape = CircleShape,
        colors = IconButtonDefaults.filledIconButtonColors(
            containerColor = c.playButton.container,
            contentColor = c.playButton.content,
            disabledContainerColor = c.audioDisabled.container,
            disabledContentColor = c.audioDisabled.content,
        ),
        modifier = modifier
            .size(ListeningDimens.playButton)
            .testTag(tag)
            .semantics {
                contentDescription = label
                stateDescription = state
            },
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(if (playing) ListeningIcons.Pause else ListeningIcons.Play, contentDescription = null, modifier = Modifier.size(32.dp))
            if (status == PlaybackStatus.LOADING) {
                CircularProgressIndicator(Modifier.size(ListeningDimens.playButton - 8.dp), strokeWidth = 2.dp, color = c.playButton.content)
            }
        }
    }
}

@Composable
private fun ReplayButton(onReplay: () -> Unit, enabled: Boolean, tag: String) {
    val c = ListeningTheme.colors
    IconButton(
        onClick = onReplay,
        enabled = enabled,
        // Explicit colours: the controls must not depend on the content colour of whatever hosts them.
        colors = IconButtonDefaults.iconButtonColors(contentColor = MaterialTheme.colorScheme.onSurface, disabledContentColor = c.audioDisabled.content),
        modifier = Modifier.size(ListeningDimens.controlButton).testTag(tag),
    ) {
        Icon(ListeningIcons.Replay, contentDescription = stringResource(R.string.listening_replay))
    }
}

@Composable
internal fun SpeedMenu(speed: PlaybackSpeed, speeds: List<PlaybackSpeed>, onSpeed: (PlaybackSpeed) -> Unit, tags: ListeningAudioTags) {
    var open by remember { mutableStateOf(false) }
    val label = speedLabel(speed)
    val description = stringResource(R.string.listening_ui_speed, label)
    Box {
        TextButton(
            onClick = { open = true },
            colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.primary),
            modifier = Modifier.heightIn(min = ListeningDimens.minTouchTarget).widthIn(min = ListeningDimens.minTouchTarget)
                .testTag(tags.speed).semantics { contentDescription = description },
        ) {
            Icon(ListeningIcons.Speed, contentDescription = null, modifier = Modifier.size(ListeningDimens.stateIcon))
            Spacer(Modifier.size(N3Spacing.xs))
            Text(label)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            speeds.forEach { s ->
                DropdownMenuItem(
                    text = { Text(speedLabel(s), style = if (s == speed) MaterialTheme.typography.titleSmall else MaterialTheme.typography.bodyLarge) },
                    onClick = {
                        open = false
                        onSpeed(s)
                    },
                    modifier = Modifier.testTag(tags.speedItem(s)).semantics { selected = s == speed },
                )
            }
        }
    }
}

/** Same text as the current speed chips ("0.75x", "1.0x"). */
fun speedLabel(speed: PlaybackSpeed): String = "${speed.factor}x"

/**
 * Real position of the loaded audio. Seekable as a slider when the rules allow it and the duration
 * is known; otherwise a read-only progress bar. There is no waveform: the packs carry no amplitude
 * data, and a drawn waveform would pretend to show the sound.
 */
@Composable
fun ListeningSeekBar(
    playback: PlaybackState,
    canSeek: Boolean,
    onSeek: (Long) -> Unit,
    modifier: Modifier = Modifier,
    seekTag: String = ListeningUiTags.SEEK,
    lockedLabel: String? = null,
) {
    val duration = playback.durationMs?.takeIf { it > 0 }
    val position = playback.positionMs.coerceIn(0, duration ?: Long.MAX_VALUE)
    var dragging by remember { mutableStateOf<Float?>(null) }
    val c = ListeningTheme.colors
    Column(modifier.fillMaxWidth()) {
        if (canSeek && duration != null) {
            val seekLabel = stringResource(R.string.listening_ui_seek)
            Slider(
                value = dragging ?: (position.toFloat() / duration),
                onValueChange = { dragging = it },
                onValueChangeFinished = {
                    dragging?.let { onSeek((it * duration).toLong()) }
                    dragging = null
                },
                colors = SliderDefaults.colors(
                    thumbColor = c.progressIndicator,
                    activeTrackColor = c.progressIndicator,
                    inactiveTrackColor = c.progressTrack,
                ),
                modifier = Modifier.fillMaxWidth().testTag(seekTag).semantics { contentDescription = seekLabel },
            )
        } else {
            // Read-only: indeterminate while loading, else the real fraction.
            val fraction = when {
                playback.status == PlaybackStatus.LOADING && duration == null -> null
                duration == null -> 0f
                else -> position.toFloat() / duration
            }
            Box(Modifier.heightIn(min = ListeningDimens.minTouchTarget), contentAlignment = Alignment.Center) {
                ListeningProgressBar(fraction, contentDescription = if (!canSeek) lockedLabel ?: stringResource(R.string.listening_ui_seek_locked) else null)
            }
        }
        Row(Modifier.fillMaxWidth()) {
            val shown = dragging?.let { (it * (duration ?: 0)).toLong() } ?: position
            Caption(formatTime(shown), Modifier.weight(1f).testTag(ListeningUiTags.TIME_POSITION))
            Caption(duration?.let(::formatTime) ?: "–:––", Modifier.testTag(ListeningUiTags.TIME_DURATION))
        }
    }
}

@Composable
private fun AudioError(playback: PlaybackState, onRetry: (() -> Unit)?) {
    val message = if (playback.fileMissing) {
        stringResource(R.string.listening_audio_file_missing)
    } else {
        stringResource(R.string.listening_audio_error_code, playback.error ?: "?")
    }
    Row(
        Modifier.fillMaxWidth().testTag(ListeningUiTags.AUDIO_ERROR),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(N3Spacing.s),
    ) {
        ListeningStateBadge(ListeningVisualState.ERROR, label = message, modifier = Modifier.weight(1f, fill = false))
        // A missing file does not come back by retrying.
        if (onRetry != null && !playback.fileMissing) {
            TextButton(onClick = onRetry, modifier = Modifier.heightIn(min = ListeningDimens.minTouchTarget)) {
                Text(stringResource(R.string.listening_retry))
            }
        }
    }
}

/** "m:ss", rounded like the lesson list. */
internal fun formatTime(ms: Long): String {
    val seconds = (ms + 500) / 1000
    return "%d:%02d".format(seconds / 60, seconds % 60)
}
