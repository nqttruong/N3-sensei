package com.n3sensei.app.feature.listening

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import com.n3sensei.app.R
import com.n3sensei.app.core.designsystem.component.Caption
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

/** Text button of a line or an option: "Nghe câu" / "Tạm dừng" / "Nghe tiếp"…, with its state for TalkBack. */
@Composable
fun SegmentButton(state: SegmentPlayState, idleLabel: Int, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val description = stringResource(state.descriptionRes())
    // A fixed minimum width: the label changes (Nghe câu / Tạm dừng / Nghe tiếp) without re-wrapping the line next to it.
    TextButton(onClick = onClick, modifier = modifier.widthIn(min = 120.dp).semantics { stateDescription = description }) {
        Text(stringResource(state.labelOr(idleLabel)))
    }
}

/** Chip of a chunk: selected while its clip is loaded (playing, loading or paused). */
@Composable
fun ChunkChip(text: String, state: SegmentPlayState, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val description = stringResource(state.descriptionRes())
    FilterChip(
        selected = state == SegmentPlayState.PLAYING || state == SegmentPlayState.LOADING || state == SegmentPlayState.PAUSED,
        onClick = onClick,
        label = { Text(text, style = MaterialTheme.typography.labelLarge.japanese()) },
        modifier = modifier.semantics { stateDescription = description },
    )
}

/**
 * Progress of what the player holds (a clip or the whole question): a bar and "0:03 / 0:07" from the
 * player's real position and duration, "loading", or why it failed. Nothing while no audio is loaded.
 */
@Composable
fun PlaybackProgress(playback: PlaybackState, modifier: Modifier = Modifier) {
    if (playback.status == PlaybackStatus.IDLE) return
    Column(modifier.fillMaxWidth().testTag(ListeningTags.PLAYBACK_PROGRESS)) {
        if (playback.status == PlaybackStatus.ERROR) {
            AudioErrorText(playback)
            return@Column
        }
        val duration = playback.durationMs
        LinearProgressIndicator(
            progress = { if (duration == null || duration <= 0) 0f else (playback.positionMs.toFloat() / duration).coerceIn(0f, 1f) },
            modifier = Modifier.fillMaxWidth(),
        )
        Row {
            Caption(formatDuration(playback.positionMs) + " / " + (duration?.let(::formatDuration) ?: "–:––"), Modifier.weight(1f))
            when (playback.status) {
                PlaybackStatus.LOADING -> Caption(stringResource(R.string.listening_audio_loading))
                PlaybackStatus.READY -> Caption(stringResource(R.string.listening_state_paused))
                PlaybackStatus.ENDED -> Caption(stringResource(R.string.listening_state_ended))
                else -> Unit
            }
        }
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
