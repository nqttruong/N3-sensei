package com.n3sensei.app.app.audio

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.annotation.OptIn
import androidx.core.net.toUri
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.SilenceMediaSource
import com.n3sensei.app.domain.listening.player.ListeningAudioPlayer
import com.n3sensei.app.domain.listening.player.PauseReason
import com.n3sensei.app.domain.listening.player.PlaybackItem
import com.n3sensei.app.domain.listening.player.PlaybackSpeed
import com.n3sensei.app.domain.listening.player.PlaybackState
import com.n3sensei.app.domain.listening.player.PlaybackStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import java.io.File

/**
 * [ListeningAudioPlayer] on Media3 ExoPlayer (docs/LISTENING_ARCHITECTURE.md §8):
 *
 * - speech audio attributes with `handleAudioFocus = true`: paused when another app takes the focus
 *   (a call), resumed by the learner;
 * - `setHandleAudioBecomingNoisy(true)`: paused when headphones are unplugged;
 * - utterances, chunks and spoken options are clips of the lesson file (`ClippingConfiguration`), so a
 *   queue of clips plays seamlessly; silence items (`SilenceMediaSource`) give reading time and pauses;
 * - speed through `PlaybackParameters` (pitch kept);
 * - position published every [TICK_MS] while playing (ExoPlayer has no position callback);
 * - logcat tag [TAG]: each queue (item ids, URIs, clip ranges), each status change (item, position,
 *   duration) and each error (Media3 error code, the item and its URI), to trace a silent button.
 *
 * Created on and called from the main thread. [release] frees the decoder and the audio focus.
 */
@OptIn(UnstableApi::class)
class Media3ListeningAudioPlayer(context: Context) : ListeningAudioPlayer {

    private val appContext = context.applicationContext

    private val player: ExoPlayer = ExoPlayer.Builder(context.applicationContext)
        .setAudioAttributes(
            AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_SPEECH).build(),
            /* handleAudioFocus = */ true,
        )
        .setHandleAudioBecomingNoisy(true)
        .build()

    private val sources = DefaultMediaSourceFactory(context.applicationContext)
    private val _state = MutableStateFlow(PlaybackState())
    override val state: StateFlow<PlaybackState> = _state.asStateFlow()

    private var items: List<PlaybackItem> = emptyList()
    private var released = false
    private val handler = Handler(Looper.getMainLooper())
    private val ticker = object : Runnable {
        override fun run() {
            publish()
            if (player.isPlaying) handler.postDelayed(this, TICK_MS)
        }
    }

    private val listener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) = publish()

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            handler.removeCallbacks(ticker)
            if (isPlaying) handler.post(ticker)
        }

        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            val interruption = when {
                playWhenReady -> null
                reason == Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_BECOMING_NOISY -> PauseReason.AUDIO_BECOMING_NOISY
                reason == Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_FOCUS_LOSS -> PauseReason.AUDIO_FOCUS_LOSS
                else -> _state.value.interruption
            }
            _state.update { it.copy(interruption = interruption) }
        }

        override fun onPlayerError(error: PlaybackException) {
            val item = items.getOrNull(player.currentMediaItemIndex)
            Log.e(TAG, "error ${error.errorCodeName} on ${item?.id} ${item?.uri}: ${error.cause?.message ?: error.message}")
            _state.update { it.copy(status = PlaybackStatus.ERROR, error = error.errorCodeName) }
        }
    }

    init {
        player.addListener(listener)
    }

    override fun setQueue(items: List<PlaybackItem>, playWhenReady: Boolean, startPositionMs: Long, startIndex: Int) {
        if (released) return
        this.items = items
        Log.i(TAG, "queue ${items.size} item(s) from #$startIndex at ${startPositionMs}ms play=$playWhenReady: " + items.joinToString(limit = 6) { it.describe() })
        _state.update { it.copy(error = null, interruption = null) }
        val index = startIndex.coerceIn(0, (items.size - 1).coerceAtLeast(0))
        player.setMediaSources(items.map(::mediaSource), index, startPositionMs.coerceAtLeast(0))
        player.playWhenReady = playWhenReady
        player.prepare()
        publish()
    }

    override fun play() {
        if (released || items.isEmpty()) return
        if (player.playbackState == Player.STATE_IDLE) player.prepare() // after an error: retry
        if (player.playbackState == Player.STATE_ENDED) player.seekTo(0, 0)
        _state.update { it.copy(interruption = null) }
        player.play()
    }

    override fun pause() {
        if (!released) player.pause()
    }

    override fun replay() {
        if (released || items.isEmpty()) return
        val index = if (player.playbackState == Player.STATE_ENDED) 0 else player.currentMediaItemIndex
        player.seekTo(index, 0)
        play()
    }

    override fun seekTo(positionMs: Long) {
        if (released || items.isEmpty()) return
        val duration = player.duration.takeIf { it != C.TIME_UNSET }
        player.seekTo(positionMs.coerceIn(0, duration ?: Long.MAX_VALUE))
        publish()
    }

    override fun setSpeed(speed: PlaybackSpeed) {
        if (released) return
        player.playbackParameters = PlaybackParameters(speed.factor)
        _state.update { it.copy(speed = speed) }
    }

    override fun stop() {
        if (released) return
        player.stop()
        player.clearMediaItems()
        items = emptyList()
        publish()
    }

    override fun release() {
        if (released) return
        released = true
        handler.removeCallbacks(ticker)
        player.removeListener(listener)
        player.release()
        items = emptyList()
        _state.value = PlaybackState(speed = _state.value.speed)
    }

    override suspend fun missingSources(items: List<PlaybackItem>): Set<String> = withContext(Dispatchers.IO) {
        items.filterNot { it.isSilence }.map { it.uri }.distinct().filterNot(::readable).toSet()
            .also { if (it.isNotEmpty()) Log.w(TAG, "missing audio: ${it.joinToString()}") }
    }

    /** The file behind a pack URI exists and is not empty (asset:/// from the APK, file: from the app's storage). */
    private fun readable(uri: String): Boolean = runCatching {
        val parsed = uri.toUri()
        when (parsed.scheme) {
            "asset" -> appContext.assets.open(parsed.path.orEmpty().trimStart('/')).use { it.read() >= 0 }
            "file" -> File(parsed.path.orEmpty()).let { it.isFile && it.length() > 0 }
            else -> false
        }
    }.getOrDefault(false)

    private var lastLogged: Pair<PlaybackStatus, String?>? = null

    private fun PlaybackItem.describe(): String =
        if (isSilence) "$id(silence ${silenceMs}ms)" else "$id(${uri.substringAfterLast('/')} ${startMs ?: 0}-${endMs ?: "end"}ms)"

    private fun publish() {
        if (released) return
        val status = when {
            _state.value.status == PlaybackStatus.ERROR && player.playerError != null -> PlaybackStatus.ERROR
            items.isEmpty() -> PlaybackStatus.IDLE
            player.playbackState == Player.STATE_BUFFERING -> PlaybackStatus.LOADING
            player.playbackState == Player.STATE_IDLE -> if (player.playerError != null) PlaybackStatus.ERROR else PlaybackStatus.LOADING
            player.playbackState == Player.STATE_ENDED -> PlaybackStatus.ENDED
            player.isPlaying -> PlaybackStatus.PLAYING
            else -> PlaybackStatus.READY
        }
        val index = player.currentMediaItemIndex.coerceIn(0, (items.size - 1).coerceAtLeast(0))
        val duration = player.duration.takeIf { it != C.TIME_UNSET && it >= 0 }
        _state.update {
            it.copy(
                status = status,
                itemId = items.getOrNull(index)?.id,
                itemIndex = index,
                queueSize = items.size,
                positionMs = if (status == PlaybackStatus.ENDED) duration ?: player.currentPosition else player.currentPosition.coerceAtLeast(0),
                durationMs = duration,
                error = if (status == PlaybackStatus.ERROR) it.error ?: player.playerError?.errorCodeName else null,
            )
        }
        val s = _state.value
        if (lastLogged != s.status to s.itemId) {
            lastLogged = s.status to s.itemId
            Log.i(TAG, "${s.status} ${s.itemId ?: "-"} #${s.itemIndex}/${s.queueSize} at ${s.positionMs}/${s.durationMs ?: "?"}ms x${s.speed.factor}" + (s.error?.let { " $it" } ?: ""))
        }
    }

    private fun mediaSource(item: PlaybackItem): MediaSource =
        item.silenceMs?.let { SilenceMediaSource.Factory().setDurationUs(it.coerceAtLeast(1) * 1_000).setTag(item.id).createMediaSource() }
            ?: sources.createMediaSource(mediaItem(item))

    private fun mediaItem(item: PlaybackItem): MediaItem {
        val builder = MediaItem.Builder().setMediaId(item.id).setUri(Uri.parse(item.uri))
        if (item.startMs != null || item.endMs != null) {
            builder.setClippingConfiguration(
                MediaItem.ClippingConfiguration.Builder()
                    .setStartPositionMs(item.startMs ?: 0)
                    .setEndPositionMs(item.endMs ?: C.TIME_END_OF_SOURCE)
                    .build(),
            )
        }
        return builder.build()
    }

    companion object {
        const val TAG = "N3Audio"
        private const val TICK_MS = 100L
    }
}
