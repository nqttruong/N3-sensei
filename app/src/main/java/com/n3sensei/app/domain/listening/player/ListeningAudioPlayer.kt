package com.n3sensei.app.domain.listening.player

import kotlinx.coroutines.flow.StateFlow

/** The playback speeds offered (pitch is kept). */
enum class PlaybackSpeed(val factor: Float) {
    X0_75(0.75f),
    X0_8(0.8f),
    X1_0(1.0f),
    X1_1(1.1f),
    X1_25(1.25f),
    ;

    companion object {
        val NORMAL = X1_0

        fun of(factor: Float): PlaybackSpeed = entries.minBy { kotlin.math.abs(it.factor - factor) }
    }
}

/**
 * One thing to play: a whole file, or a clip of it ([startMs] until [endMs]) for an utterance, a
 * chunk or a spoken option. [uri] is a file:// or asset:/// URI of an installed pack's audio.
 * A [silence] item plays [silenceMs] of silence (reading time, a pause between options).
 */
data class PlaybackItem(
    val id: String,
    val uri: String,
    val startMs: Long? = null,
    val endMs: Long? = null,
    val silenceMs: Long? = null,
) {
    val isSilence: Boolean get() = silenceMs != null

    companion object {
        fun silence(id: String, durationMs: Long) = PlaybackItem(id, uri = "", silenceMs = durationMs)
    }
}

enum class PlaybackStatus {
    /** Nothing loaded (or released). */
    IDLE,

    /** Preparing / buffering the current item. */
    LOADING,

    /** Loaded, not playing (paused or not started). */
    READY,
    PLAYING,

    /** The whole queue was played to its end. */
    ENDED,
    ERROR,
}

/** Why playback paused by itself; the screen tells the learner. */
enum class PauseReason {
    /** Headphones unplugged or Bluetooth audio disconnected ("becoming noisy"). */
    AUDIO_BECOMING_NOISY,

    /** Another app took the audio focus (call, navigation, other media). */
    AUDIO_FOCUS_LOSS,
}

data class PlaybackState(
    val status: PlaybackStatus = PlaybackStatus.IDLE,
    /** Id of the queue item playing (or ready), null when nothing is loaded. */
    val itemId: String? = null,
    val itemIndex: Int = 0,
    val queueSize: Int = 0,
    /** Position inside the current item (0 = its start, also for a clip). */
    val positionMs: Long = 0,
    /** Duration of the current item (of the clip for a clip), null while unknown. */
    val durationMs: Long? = null,
    val speed: PlaybackSpeed = PlaybackSpeed.NORMAL,
    /** Set when playback paused by itself, cleared by the next play. */
    val interruption: PauseReason? = null,
    /** Short technical reason when [status] is ERROR. */
    val error: String? = null,
) {
    val isPlaying: Boolean get() = status == PlaybackStatus.PLAYING

    /** The error says the file is not there (deleted pack, file missing from the pack). */
    val fileMissing: Boolean get() = status == PlaybackStatus.ERROR && error in FILE_MISSING_ERRORS

    companion object {
        /** Media3 error code names (and [ListeningAudioPlayer.missingSources]) meaning "no such file". */
        val FILE_MISSING_ERRORS = setOf("ERROR_CODE_IO_FILE_NOT_FOUND", "ERROR_CODE_IO_NO_PERMISSION", "FILE_MISSING")
    }
}

/**
 * Audio player of the Listening screens (docs/LISTENING_ARCHITECTURE.md §8). One instance per screen
 * (ViewModel), [release]d with it. Implementations own audio focus (paused on a focus loss) and pause
 * when headphones are unplugged. No background playback: the screen pauses it when it stops.
 *
 * All calls are made from the main thread.
 */
interface ListeningAudioPlayer {
    val state: StateFlow<PlaybackState>

    /**
     * Replaces the queue (playback stops) and loads item [startIndex] at [startPositionMs];
     * [playWhenReady] starts playing when loaded.
     */
    fun setQueue(items: List<PlaybackItem>, playWhenReady: Boolean = false, startPositionMs: Long = 0, startIndex: Int = 0)

    fun play()

    fun pause()

    /** The current item again from its start (from the first item of the queue when it ended). */
    fun replay()

    /** Position inside the current item, clamped to it. */
    fun seekTo(positionMs: Long)

    fun setSpeed(speed: PlaybackSpeed)

    /** Stops and empties the queue (the player stays usable). */
    fun stop()

    /** Frees the decoder and the audio focus; the player is unusable afterwards. */
    fun release()

    /**
     * URIs among [items] (silence excluded) whose file cannot be read, or is empty: checked before a lesson
     * is offered, so a missing file shows why instead of a Play button that fails. Off the main thread.
     */
    suspend fun missingSources(items: List<PlaybackItem>): Set<String> = emptySet()
}
