package com.n3sensei.app.feature.listening

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.n3sensei.app.domain.listening.AudioRange
import com.n3sensei.app.domain.listening.ListeningLesson
import com.n3sensei.app.domain.listening.ListeningMode
import com.n3sensei.app.domain.listening.chunk.ChunkListeningEvidence
import com.n3sensei.app.domain.listening.chunk.ChunkDrillEffect
import com.n3sensei.app.domain.listening.chunk.ChunkDrillEvent
import com.n3sensei.app.domain.listening.chunk.ChunkDrillMachine
import com.n3sensei.app.domain.listening.chunk.ChunkDrillPlan
import com.n3sensei.app.domain.listening.chunk.ChunkDrillState
import com.n3sensei.app.domain.listening.chunk.ChunkItem
import com.n3sensei.app.domain.listening.chunk.ChunkListeningRecords
import com.n3sensei.app.domain.listening.chunk.ChunkStep
import com.n3sensei.app.domain.listening.chunk.DrillProblem
import com.n3sensei.app.domain.listening.chunk.ItemProgress
import com.n3sensei.app.domain.listening.chunk.Understanding
import com.n3sensei.app.domain.listening.player.ListeningAudioPlayer
import com.n3sensei.app.domain.listening.player.PlaybackSpeed
import com.n3sensei.app.domain.listening.player.PlaybackState
import com.n3sensei.app.domain.listening.player.PlaybackStatus
import com.n3sensei.app.domain.repository.ListeningContentRepository
import com.n3sensei.app.domain.repository.ListeningProgressRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.time.Clock
import java.util.UUID

sealed interface ChunkDrillUi {
    data object Loading : ChunkDrillUi
    data object NotFound : ChunkDrillUi

    /** The drill's content cannot be played (why: [problems]); nothing was stored. */
    data class Unusable(val title: String, val problems: Set<DrillProblem>) : ChunkDrillUi

    data class Ready(
        val plan: ChunkDrillPlan,
        val machine: ChunkDrillState,
        val playback: PlaybackState,
        /** What is playing: an item key ("chunk/0", "group/0-1", "sentence", "transfer"), or "free/<key>" after the drill. */
        val playingClip: String?,
        /** The chunk heard now (timestamps), in the drill's sentence or, for the new sentence, in that one. */
        val highlightedChunk: Int?,
        val speed: PlaybackSpeed,
        /** "Hiện chữ": the Japanese text of an item, once heard. Off by default: listening first. */
        val showText: Boolean,
        /** "Nghĩa tiếng Việt": the meaning of an item, once heard. Off by default. */
        val showMeaning: Boolean,
        /** Items whose result could not be stored yet (retry). */
        val unsaved: Set<String>,
        /** Whether this run's answer to the new sentence counts as ability ([com.n3sensei.app.domain.listening.chunk.ChunkListeningEvidence]); null before it is stored. */
        val transferCounted: Boolean? = null,
    ) : ChunkDrillUi {
        val current: ItemProgress get() = machine.current
        val playing: Boolean get() = playback.status == PlaybackStatus.PLAYING || playback.status == PlaybackStatus.LOADING
    }
}

/**
 * One Chunk Listening drill ([ChunkDrillMachine]): plays each item with the shared player, stores
 * each finished item as a CHUNK attempt ([ChunkListeningRecords]), keeps the run across process
 * death. Help (text, meaning) only opens after a listen and is recorded on the item it helped.
 * Playing anything after the drill ends ("free/…") records nothing.
 */
class ChunkDrillViewModel(
    private val content: ListeningContentRepository,
    private val progress: ListeningProgressRepository,
    createPlayer: () -> ListeningAudioPlayer,
    private val clock: Clock,
    private val saved: SavedStateHandle,
    private val lessonId: String,
    private val drillId: String,
    private val newId: () -> String = { UUID.randomUUID().toString() },
) : ViewModel() {

    private val player = createPlayer()
    private val _ui = MutableStateFlow<ChunkDrillUi>(ChunkDrillUi.Loading)
    val ui: StateFlow<ChunkDrillUi> = _ui.asStateFlow()

    private var plan: ChunkDrillPlan? = null
    private var drillAudio: ListeningLessonAudio? = null
    private var transferAudio: ListeningLessonAudio? = null
    private var machine: ChunkDrillState? = null
    private var playingClip: String? = null
    private var clipStartMs: Long = 0
    private var speed = PlaybackSpeed.NORMAL
    private var showText = false
    private var showMeaning = false
    private val unsaved = linkedSetOf<String>()
    private var transferCounted: Boolean? = null
    private var runId: String = saved[KEY_RUN] ?: newId().also { saved[KEY_RUN] = it }

    init {
        viewModelScope.launch { load() }
        viewModelScope.launch {
            player.state.collect { s ->
                if (s.status == PlaybackStatus.ENDED) playingClip = null
                publish()
            }
        }
    }

    private suspend fun load() {
        try {
            val lesson = content.lesson(lessonId)
            val drill = lesson?.chunkDrills?.firstOrNull { it.id == drillId }
            if (lesson == null || drill == null) {
                _ui.value = ChunkDrillUi.NotFound
                return
            }
            val transferLesson: ListeningLesson? = drill.transfer?.lessonId?.takeIf { it != lesson.id }?.let { content.lesson(it) }
            val p = ChunkDrillPlan.of(lesson, drill, listOfNotNull(transferLesson).associateBy { it.id })
            if (!p.usable) {
                _ui.value = ChunkDrillUi.Unusable(lesson.title, p.problems)
                return
            }
            val main = ListeningLessonAudio(lesson, content.pack(lesson.packId))
            val transfer = p.transfer?.lesson?.let { if (it.id == lesson.id) main else ListeningLessonAudio(it, content.pack(it.packId)) }
            if (main.filesMissing(player) || transfer?.filesMissing(player) == true) {
                _ui.value = ChunkDrillUi.Unusable(lesson.title, setOf(DrillProblem.AUDIO_FILE_MISSING))
                return
            }
            plan = p
            drillAudio = main
            transferAudio = transfer
            restore(saved.get<String>(KEY_STATE))?.let { (m, text, meaning, pending) ->
                machine = m; showText = text; showMeaning = meaning; unsaved += pending
            }
            if (machine == null) machine = ChunkDrillMachine.start(p.map!!.chunks.size, p.groups, p.check != null, p.transfer != null)
            publish()
            if (unsaved.isNotEmpty()) retrySave()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            _ui.value = ChunkDrillUi.NotFound
        }
    }

    // ---- Playback ----

    /** Plays the current item (step 1–5) and counts the listen. */
    fun play() {
        val m = machine ?: return
        val key = m.currentItem ?: return
        // Paused in the middle of this item: go on, it is the same listen.
        if (playingClip == key && player.state.value.status == PlaybackStatus.READY) return player.play()
        // Step 4 is the natural speed, whatever was chosen before.
        if (m.step == ChunkStep.NATURAL) applySpeed(PlaybackSpeed.NORMAL)
        if (!start(key, key)) return
        dispatch(ChunkDrillEvent.Played(speed.factor))
        // With "Hiện chữ" / "Nghĩa" on, the help opens on this item now that it was heard, and is recorded.
        if (showText) dispatch(ChunkDrillEvent.ShowTranscript)
        if (showMeaning) dispatch(ChunkDrillEvent.ShowMeaning)
    }

    /** After the drill: plays any chunk, run or sentence again; records nothing. */
    fun playFree(key: String) {
        if (machine?.step != ChunkStep.DONE) return
        if (player.toggleCurrent(playingClip, "free/$key")) return publish()
        start(key, "free/$key")
    }

    fun pause() = player.pause()

    fun setSpeed(value: PlaybackSpeed) {
        if (machine?.step == ChunkStep.NATURAL) return
        applySpeed(value)
        publish()
    }

    private fun applySpeed(value: PlaybackSpeed) {
        speed = value
        player.setSpeed(value)
    }

    private fun start(key: String, clipId: String): Boolean {
        val range = rangeOf(key) ?: return false
        val audio = (if (key == ChunkItem.TRANSFER) transferAudio else drillAudio) ?: return false
        val item = audio.clip(clipId, range) ?: return false
        playingClip = clipId
        clipStartMs = range.startMs
        player.setQueue(listOf(item), playWhenReady = true)
        publish()
        return true
    }

    private fun rangeOf(key: String): AudioRange? {
        val p = plan ?: return null
        val map = p.map ?: return null
        return when (ChunkItem.kindOf(key)) {
            ChunkItem.Kind.CHUNK -> map.chunks.getOrNull(key.substringAfter('/').toIntOrNull() ?: -1)?.range
            ChunkItem.Kind.GROUP -> key.substringAfter('/').split('-').mapNotNull { it.toIntOrNull() }.takeIf { it.size == 2 }?.let { (a, b) -> map.rangeOf(a..b) }
            ChunkItem.Kind.SENTENCE -> map.sentence
            ChunkItem.Kind.TRANSFER -> p.transfer?.map?.sentence
            null -> null
        }
    }

    // ---- Steps ----

    fun setShowText(on: Boolean) {
        showText = on
        if (on && machine?.current?.heard == true) dispatch(ChunkDrillEvent.ShowTranscript) else publish()
    }

    fun setShowMeaning(on: Boolean) {
        showMeaning = on
        if (on && machine?.current?.heard == true) dispatch(ChunkDrillEvent.ShowMeaning) else publish()
    }

    fun rate(understanding: Understanding) = dispatch(ChunkDrillEvent.Rate(understanding))

    fun answer(optionId: String) {
        val p = plan ?: return
        val m = machine ?: return
        val q = if (m.step == ChunkStep.TRANSFER) p.transfer?.question else p.check
        q ?: return
        player.pause()
        playingClip = null // a new item or step: Play starts it (and counts it) instead of resuming
        dispatch(ChunkDrillEvent.Answer(optionId, optionId == q.correctOptionId))
    }

    /** Past a question's feedback, or past step 3. Entering step 3 suggests a slower speed. */
    fun next() {
        player.pause()
        playingClip = null // step 4 replays the sentence at 1.0x: never a resume of step 3
        dispatch(ChunkDrillEvent.Continue)
    }

    /** A new run of the same drill: earlier results stay; the new ones are numbered as repeats. */
    fun restart() {
        val p = plan ?: return
        player.stop()
        playingClip = null
        runId = newId().also { saved[KEY_RUN] = it }
        unsaved.clear()
        transferCounted = null
        machine = ChunkDrillMachine.start(p.map!!.chunks.size, p.groups, p.check != null, p.transfer != null)
        applySpeed(PlaybackSpeed.NORMAL)
        persist()
        publish()
    }

    fun retrySave() {
        val keys = unsaved.toList()
        keys.forEach(::save)
    }

    fun onBackground() = player.pause()

    private fun dispatch(event: ChunkDrillEvent) {
        val m = machine ?: return
        val before = m.step
        val result = ChunkDrillMachine.reduce(m, event, clock.millis())
        if (result.rejected) return publish()
        machine = result.state
        if (before != ChunkStep.SLOW && result.state.step == ChunkStep.SLOW && speed.factor >= 1.0f) applySpeed(PlaybackSpeed.X0_75)
        result.effects.forEach { if (it is ChunkDrillEffect.Save) { unsaved += it.key; save(it.key) } }
        persist()
        publish()
    }

    private fun save(key: String) {
        val p = plan ?: return
        val item = machine?.item(key) ?: return
        val answer = ChunkListeningRecords.answer("$runId:$key", p, key, item, clock.instant())
        viewModelScope.launch {
            val ok = try {
                progress.recordAttempt(answer)
                true
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                false
            }
            if (ok) unsaved -= key
            if (ok && key == ChunkItem.TRANSFER) {
                transferCounted = runCatching { answer.requestId in ChunkListeningEvidence.countable(progress.attemptsOfMode(ListeningMode.CHUNK)) }.getOrNull()
            }
            persist()
            publish()
        }
    }

    private fun publish() {
        val p = plan ?: return
        val m = machine ?: return
        val playback = player.state.value
        val clip = playingClip
        val key = clip?.removePrefix("free/")
        val highlighted = when {
            key == null || playback.status == PlaybackStatus.IDLE -> null
            ChunkItem.kindOf(key) == ChunkItem.Kind.CHUNK -> key.substringAfter('/').toIntOrNull()
            key == ChunkItem.TRANSFER -> p.transfer?.map?.chunkAt(clipStartMs, playback.positionMs)
            else -> p.map?.chunkAt(clipStartMs, playback.positionMs)
        }
        _ui.value = ChunkDrillUi.Ready(p, m, playback, clip, highlighted, speed, showText, showMeaning, unsaved.toSet(), transferCounted)
    }

    override fun onCleared() {
        player.release()
    }

    // ---- Saved state (process death) ----

    @Serializable private data class ItemJson(
        val listens: Int, val slowest: Float, val meaning: Boolean, val text: Boolean,
        val understanding: String? = null, val option: String? = null, val correct: Boolean? = null, val firstPlayedAt: Long? = null,
    )

    @Serializable private data class StateJson(
        val step: String, val position: Int, val naturalHeard: Boolean, val feedback: Boolean, val items: Map<String, ItemJson>,
        val showText: Boolean, val showMeaning: Boolean, val unsaved: List<String>,
    )

    private fun persist() {
        val m = machine ?: return
        saved[KEY_STATE] = codec.encodeToString(
            StateJson.serializer(),
            StateJson(
                m.step.name, m.position, m.naturalHeard, m.showingFeedback,
                m.items.mapValues { (_, v) -> ItemJson(v.listens, v.slowestSpeed, v.meaningShown, v.transcriptShown, v.understanding?.name, v.selectedOptionId, v.correct, v.firstPlayedAt) },
                showText, showMeaning, unsaved.toList(),
            ),
        )
    }

    private data class Restored(val machine: ChunkDrillState, val showText: Boolean, val showMeaning: Boolean, val unsaved: List<String>)

    private fun restore(text: String?): Restored? {
        val p = plan ?: return null
        val j = text?.let { runCatching { codec.decodeFromString(StateJson.serializer(), it) }.getOrNull() } ?: return null
        val step = ChunkStep.entries.firstOrNull { it.name == j.step } ?: return null
        val base = ChunkDrillMachine.start(p.map!!.chunks.size, p.groups, p.check != null, p.transfer != null)
        val m = base.copy(
            step = step, position = j.position, naturalHeard = j.naturalHeard, showingFeedback = j.feedback,
            items = j.items.mapValues { (_, v) ->
                ItemProgress(v.listens, v.slowest, v.meaning, v.text, v.understanding?.let { u -> Understanding.entries.firstOrNull { it.name == u } }, v.option, v.correct, v.firstPlayedAt)
            },
        )
        return Restored(m, j.showText, j.showMeaning, j.unsaved)
    }

    private companion object {
        const val KEY_RUN = "chunk_run"
        const val KEY_STATE = "chunk_state"
        val codec = Json { ignoreUnknownKeys = true }
    }
}
