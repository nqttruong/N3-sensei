package com.n3sensei.app.feature.listening

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.n3sensei.app.domain.listening.ListeningLesson
import com.n3sensei.app.domain.listening.dictation.DictationChecker
import com.n3sensei.app.domain.listening.dictation.DictationConditions
import com.n3sensei.app.domain.listening.dictation.DictationEffect
import com.n3sensei.app.domain.listening.dictation.DictationEvent
import com.n3sensei.app.domain.listening.dictation.DictationMachine
import com.n3sensei.app.domain.listening.dictation.DictationPlan
import com.n3sensei.app.domain.listening.dictation.DictationProblem
import com.n3sensei.app.domain.listening.dictation.DictationProgress
import com.n3sensei.app.domain.listening.dictation.DictationRecords
import com.n3sensei.app.domain.listening.dictation.DictationResult
import com.n3sensei.app.domain.listening.dictation.DictationStage
import com.n3sensei.app.domain.listening.dictation.DictationState
import com.n3sensei.app.domain.listening.dictation.DictationTask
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

sealed interface DictationUi {
    data object Loading : DictationUi
    data object NotFound : DictationUi

    /** The item cannot be practised (why: [problems]); nothing was stored. */
    data class Unusable(val title: String, val problems: Set<DictationProblem>) : DictationUi

    data class Ready(
        val plan: DictationPlan,
        val machine: DictationState,
        val playback: PlaybackState,
        /** The line playing (MAIN / SIMILAR), null when nothing plays. */
        val playingLine: DictationStage?,
        val speed: PlaybackSpeed,
        /** What the learner is typing for the current line. */
        val input: String,
        val mainResult: DictationResult?,
        val similarResult: DictationResult?,
        /** Lines whose answer could not be stored yet (retry). */
        val unsaved: Set<DictationStage>,
    ) : DictationUi {
        val playing: Boolean get() = playback.status == PlaybackStatus.PLAYING || playback.status == PlaybackStatus.LOADING

        /** The line in progress (at the end: null). */
        val task: DictationTask?
            get() = when (machine.stage) {
                DictationStage.MAIN -> plan.main
                DictationStage.SIMILAR -> plan.similar
                DictationStage.DONE -> null
            }

        val result: DictationResult?
            get() = when (machine.stage) {
                DictationStage.MAIN -> mainResult
                DictationStage.SIMILAR -> similarResult
                DictationStage.DONE -> null
            }
    }
}

/**
 * One dictation item ([DictationMachine]): plays the line with the shared player within the
 * chosen conditions, compares the typed answer offline ([DictationChecker]), stores each answer
 * with its scores and error evidence, then the similar line the same way. Listening again after
 * an answer is free and records nothing. The run survives process death.
 */
class DictationViewModel(
    private val content: ListeningContentRepository,
    private val progress: ListeningProgressRepository,
    createPlayer: () -> ListeningAudioPlayer,
    private val clock: Clock,
    private val saved: SavedStateHandle,
    private val lessonId: String,
    private val itemId: String,
    private val newId: () -> String = { UUID.randomUUID().toString() },
) : ViewModel() {

    private val player = createPlayer()
    private val _ui = MutableStateFlow<DictationUi>(DictationUi.Loading)
    val ui: StateFlow<DictationUi> = _ui.asStateFlow()

    private var plan: DictationPlan? = null
    private val audio = mutableMapOf<DictationStage, ListeningLessonAudio>()
    private var machine: DictationState? = null
    private var playingLine: DictationStage? = null
    private var speed = PlaybackSpeed.NORMAL
    private var input = ""
    private val results = mutableMapOf<DictationStage, DictationResult>()
    private val unsaved = linkedSetOf<DictationStage>()
    private var runId: String = saved[KEY_RUN] ?: newId().also { saved[KEY_RUN] = it }

    init {
        viewModelScope.launch { load() }
        viewModelScope.launch {
            player.state.collect { s ->
                if (s.status == PlaybackStatus.ENDED) playingLine = null
                publish()
            }
        }
    }

    private suspend fun load() {
        try {
            val lesson = content.lesson(lessonId)
            val item = lesson?.dictations?.firstOrNull { it.id == itemId }
            if (lesson == null || item == null) {
                _ui.value = DictationUi.NotFound
                return
            }
            val other: ListeningLesson? = item.similarLessonId?.takeIf { it != lesson.id }?.let { content.lesson(it) }
            val p = DictationPlan.of(lesson, item, listOfNotNull(other).associateBy { it.id })
            if (!p.usable) {
                _ui.value = DictationUi.Unusable(lesson.title, p.problems)
                return
            }
            val main = ListeningLessonAudio(lesson, content.pack(lesson.packId))
            val similar = p.similar?.lesson?.let { if (it.id == lesson.id) main else ListeningLessonAudio(it, content.pack(it.packId)) }
            if (main.filesMissing(player) || similar?.filesMissing(player) == true) {
                _ui.value = DictationUi.Unusable(lesson.title, setOf(DictationProblem.AUDIO_FILE_MISSING))
                return
            }
            plan = p
            audio[DictationStage.MAIN] = main
            similar?.let { audio[DictationStage.SIMILAR] = it }
            restore(saved.get<String>(KEY_STATE))
            if (machine == null) machine = DictationMachine.start(DictationConditions.PRACTICE, p.similar != null)
            publish()
            if (unsaved.isNotEmpty()) retrySave()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            _ui.value = DictationUi.NotFound
        }
    }

    // ---- Playback ----

    /** Plays the current line; before the answer this is a listen, counted and limited by the conditions. */
    fun play() {
        val m = machine ?: return
        if (m.stage == DictationStage.DONE) return
        // Paused in the middle of this line: go on, it is the same listen.
        if (playingLine == m.stage && player.state.value.status == PlaybackStatus.READY) return player.play()
        // A line whose audio cannot be resolved is not counted as heard.
        if (itemOf(m.stage) == null) return
        if (!m.current.submitted && speed !in m.conditions.speeds) applySpeed(PlaybackSpeed.NORMAL)
        val result = DictationMachine.reduce(m, DictationEvent.Played(speed), clock.millis())
        if (result.rejected) return publish()
        machine = result.state
        persist()
        start(m.stage)
    }

    /** After a line was answered (or at the end): plays it again, records nothing. */
    fun playLine(stage: DictationStage) {
        val m = machine ?: return
        val answered = if (stage == DictationStage.SIMILAR) m.similar.submitted else m.main.submitted
        if (!answered) return
        if (player.toggleCurrent(playingLine?.name, stage.name)) return publish()
        start(stage)
    }

    fun pause() = player.pause()

    fun setSpeed(value: PlaybackSpeed) {
        val m = machine ?: return
        if (!m.current.submitted && m.stage != DictationStage.DONE && value !in m.conditions.speeds) return
        applySpeed(value)
        publish()
    }

    private fun applySpeed(value: PlaybackSpeed) {
        speed = value
        player.setSpeed(value)
    }

    private fun itemOf(stage: DictationStage): com.n3sensei.app.domain.listening.player.PlaybackItem? {
        val p = plan ?: return null
        val task = (if (stage == DictationStage.SIMILAR) p.similar else p.main) ?: return null
        return audio[stage]?.clip("dictation/${stage.name.lowercase()}", task.audio)
    }

    private fun start(stage: DictationStage) {
        val item = itemOf(stage) ?: return
        playingLine = stage
        player.setQueue(listOf(item), playWhenReady = true)
        publish()
    }

    // ---- Steps ----

    fun setConditions(conditions: DictationConditions) {
        dispatch(DictationEvent.SetConditions(conditions))
        if (conditions == DictationConditions.TEST) applySpeed(PlaybackSpeed.NORMAL)
        publish()
    }

    fun setInput(text: String) {
        val m = machine ?: return
        if (m.stage == DictationStage.DONE || m.current.submitted) return
        input = text
        persist()
        publish()
    }

    /** Compares the typed text with the line and stores the answer. */
    fun submit() {
        val m = machine ?: return
        val task = taskOf(m.stage) ?: return
        val result = DictationMachine.reduce(m, DictationEvent.Submit(input), clock.millis())
        if (result.rejected) return publish()
        player.pause()
        results[m.stage] = DictationChecker.check(task.target, input)
        machine = result.state
        result.effects.forEach { if (it is DictationEffect.Save) { unsaved += it.stage; save(it.stage) } }
        persist()
        publish()
    }

    /** To the similar line, or to the end. */
    fun next() {
        val m = machine ?: return
        val result = DictationMachine.reduce(m, DictationEvent.Continue, clock.millis())
        if (result.rejected) return publish()
        player.stop()
        playingLine = null
        machine = result.state
        input = ""
        if (result.state.stage == DictationStage.SIMILAR && speed !in result.state.conditions.speeds) applySpeed(PlaybackSpeed.NORMAL)
        persist()
        publish()
    }

    /** A new run of the same item: earlier answers stay; new ones are numbered as repeats. */
    fun restart() {
        val p = plan ?: return
        val conditions = machine?.conditions ?: DictationConditions.PRACTICE
        player.stop()
        playingLine = null
        runId = newId().also { saved[KEY_RUN] = it }
        machine = DictationMachine.start(conditions, p.similar != null)
        input = ""
        results.clear()
        unsaved.clear()
        applySpeed(PlaybackSpeed.NORMAL)
        persist()
        publish()
    }

    fun retrySave() = unsaved.toList().forEach(::save)

    fun onBackground() = player.pause()

    private fun dispatch(event: DictationEvent) {
        val m = machine ?: return
        val result = DictationMachine.reduce(m, event, clock.millis())
        if (!result.rejected) {
            machine = result.state
            persist()
        }
    }

    private fun taskOf(stage: DictationStage): DictationTask? = plan?.let { if (stage == DictationStage.SIMILAR) it.similar else it.main }

    private fun progressOf(stage: DictationStage): DictationProgress? = machine?.let { if (stage == DictationStage.SIMILAR) it.similar else it.main }

    private fun save(stage: DictationStage) {
        val task = taskOf(stage) ?: return
        val p = progressOf(stage) ?: return
        val result = results[stage] ?: return
        val requestId = "$runId:${stage.name.lowercase()}"
        val answer = DictationRecords.answer(requestId, task, p, result, clock.instant())
        val record = DictationRecords.record(requestId, task, result)
        viewModelScope.launch {
            val ok = try {
                progress.recordDictation(answer, record)
                true
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                false
            }
            if (ok) unsaved -= stage
            persist()
            publish()
        }
    }

    private fun publish() {
        val p = plan ?: return
        val m = machine ?: return
        val playback = player.state.value
        val line = playingLine?.takeIf { playback.status != PlaybackStatus.IDLE }
        _ui.value = DictationUi.Ready(p, m, playback, line, speed, input, results[DictationStage.MAIN], results[DictationStage.SIMILAR], unsaved.toSet())
    }

    override fun onCleared() {
        player.release()
    }

    // ---- Saved state (process death) ----

    @Serializable private data class ProgressJson(val listens: Int, val slowest: Float, val firstPlayedAt: Long? = null, val answeredAt: Long? = null, val answer: String? = null)

    @Serializable private data class StateJson(
        val conditions: String, val stage: String, val main: ProgressJson, val similar: ProgressJson, val input: String, val unsaved: List<String>,
    )

    private fun DictationProgress.json() = ProgressJson(listens, slowestSpeed, firstPlayedAt, answeredAt, answer)
    private fun ProgressJson.domain() = DictationProgress(listens, slowest, firstPlayedAt, answeredAt, answer)

    private fun persist() {
        val m = machine ?: return
        saved[KEY_STATE] = codec.encodeToString(
            StateJson.serializer(),
            StateJson(m.conditions.name, m.stage.name, m.main.json(), m.similar.json(), input, unsaved.map { it.name }),
        )
    }

    private fun restore(text: String?) {
        val p = plan ?: return
        val j = text?.let { runCatching { codec.decodeFromString(StateJson.serializer(), it) }.getOrNull() } ?: return
        val conditions = DictationConditions.entries.firstOrNull { it.name == j.conditions } ?: return
        val stage = DictationStage.entries.firstOrNull { it.name == j.stage } ?: return
        val m = DictationState(conditions, p.similar != null, stage, j.main.domain(), j.similar.domain())
        machine = m
        input = j.input
        // Results are recomputed from the stored answers (the comparison is deterministic).
        m.main.answer?.let { a -> p.main?.let { results[DictationStage.MAIN] = DictationChecker.check(it.target, a) } }
        m.similar.answer?.let { a -> p.similar?.let { results[DictationStage.SIMILAR] = DictationChecker.check(it.target, a) } }
        unsaved += j.unsaved.mapNotNull { n -> DictationStage.entries.firstOrNull { it.name == n } }
        if (conditions == DictationConditions.TEST) applySpeed(PlaybackSpeed.NORMAL)
    }

    private companion object {
        const val KEY_RUN = "dictation_run"
        const val KEY_STATE = "dictation_state"
        val codec = Json { ignoreUnknownKeys = true }
    }
}
