package com.n3sensei.app.feature.listening

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.n3sensei.app.domain.listening.LessonScope
import com.n3sensei.app.domain.listening.ListeningAnswer
import com.n3sensei.app.domain.listening.ListeningLesson
import com.n3sensei.app.domain.listening.ListeningLessonFilter
import com.n3sensei.app.domain.listening.ListeningMode
import com.n3sensei.app.domain.listening.ListeningQuestionType
import com.n3sensei.app.domain.listening.ListeningSession
import com.n3sensei.app.domain.listening.ListeningSessionSlot
import com.n3sensei.app.domain.listening.ListeningSessionStatus
import com.n3sensei.app.domain.listening.ListeningSlotState
import com.n3sensei.app.domain.listening.RecordListeningAttemptResult
import com.n3sensei.app.domain.listening.player.ListeningAudioPlayer
import com.n3sensei.app.domain.listening.player.PlaybackItem
import com.n3sensei.app.domain.listening.player.PlaybackSpeed
import com.n3sensei.app.domain.listening.player.PlaybackState
import com.n3sensei.app.domain.listening.player.PlaybackStatus
import com.n3sensei.app.domain.listening.quick.QuickResponseHistory
import com.n3sensei.app.domain.listening.quick.QuickResponseMode
import com.n3sensei.app.domain.listening.quick.QuickResponsePlanner
import com.n3sensei.app.domain.listening.quick.QuickResponseResult
import com.n3sensei.app.domain.listening.quick.QuickResponseSetup
import com.n3sensei.app.domain.listening.quick.QuickResponseStats
import com.n3sensei.app.domain.listening.quick.QuickResponseTimer
import com.n3sensei.app.domain.listening.session.LessonProblem
import com.n3sensei.app.domain.listening.session.ListeningLessonCheck
import com.n3sensei.app.domain.listening.session.ListeningSessionMachine
import com.n3sensei.app.domain.listening.session.ListeningSessionState
import com.n3sensei.app.domain.listening.session.PlannedClip
import com.n3sensei.app.domain.listening.session.SessionConditions
import com.n3sensei.app.domain.listening.session.SessionEffect
import com.n3sensei.app.domain.listening.session.SessionEvent
import com.n3sensei.app.domain.listening.session.SessionPhase
import com.n3sensei.app.domain.listening.session.SlotProgress
import com.n3sensei.app.domain.repository.ListeningContentRepository
import com.n3sensei.app.domain.repository.ListeningProgressRepository
import java.time.Clock
import java.time.Instant
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** What the quick-response screen shows. */
sealed interface QuickResponseUi {
    data object Loading : QuickResponseUi

    data class Failed(val reason: Reason) : QuickResponseUi {
        enum class Reason { NO_LESSONS, NOT_FOUND, LOAD_FAILED }
    }

    data class Active(
        val lesson: ListeningLesson,
        val setup: QuickResponseSetup,
        val machine: ListeningSessionState,
        val playback: PlaybackState,
        val playingSegment: String?,
        val plan: List<PlannedClip>,
        val problems: List<LessonProblem>,
        /** CHALLENGE: the limit of this line; null otherwise. */
        val timeLimitMs: Long?,
        /** CHALLENGE while answering: time left. */
        val remainingMs: Long?,
        val learnerPaused: Boolean,
        /** Lines asked for but not available (the session is shorter). */
        val missing: Int,
    ) : QuickResponseUi {
        val mode: QuickResponseMode get() = setup.mode
        val unusable: Boolean get() = problems.isNotEmpty() || playback.status == PlaybackStatus.ERROR

        /** The spoken option being read now (from the lesson queue or a replayed option). */
        val speakingOptionId: String?
            get() {
                val clip = if (playingSegment != null || playback.itemId == null) null else plan.getOrNull(playback.itemIndex)?.takeIf { it.id == playback.itemId }
                return clip?.optionId ?: playingSegment?.takeIf { it.startsWith(ListeningSessionMachine.OPTION_SEGMENT_PREFIX) && playback.isPlaying }?.drop(1)
            }

        /**
         * One option may be heard on its own now: the engine plays an option segment while answering only when
         * listens are unlimited (ListeningSessionMachine, SessionEvent.PlaySegment); nothing else offers it.
         */
        val canPlayOptionAlone: Boolean
            get() = !learnerPaused && machine.phase == SessionPhase.ANSWERING && machine.rules.maxListens == null

        /** Options may be chosen now (CHALLENGE hides them while paused, so a pause gives no time to think). */
        val canChoose: Boolean
            get() = !learnerPaused && (machine.phase == SessionPhase.ANSWERING || (machine.phase == SessionPhase.PLAYING && machine.rules.canAnswerEarly))
    }

    data class Completed(
        val setup: QuickResponseSetup,
        val stats: QuickResponseStats,
        val skipped: Int,
        val sessionId: String,
    ) : QuickResponseUi
}

/**
 * Quick Response Training (docs/LISTENING_ARCHITECTURE.md §12): a short session (5, 10 or 20 lines) of
 * 即時応答 lessons in a reflex mode ([QuickResponseMode]), stored like every session (listening_sessions,
 * mode QUICK_RESPONSE, its own open session, so an exam session in progress is kept) and played through
 * the shared [ListeningSessionMachine] with the mode's rules.
 *
 * Response time: from the end of the last option (everything needed has been heard), foreground only;
 * a learner pause or the app in background stops it. CHALLENGE ends the answer when its limit runs out
 * ([SessionEvent.TimeUp]): stored as unanswered and wrong. BEGINNER shows no timer at all.
 */
class QuickResponseViewModel(
    private val content: ListeningContentRepository,
    private val progress: ListeningProgressRepository,
    createPlayer: () -> ListeningAudioPlayer,
    private val clock: Clock,
    private val saved: SavedStateHandle,
    private val requested: QuickResponseSetup,
    private val resume: Boolean,
    private val now: () -> Long = { System.nanoTime() / 1_000_000 },
    private val newId: () -> String = { UUID.randomUUID().toString() },
    /** How often the CHALLENGE limit is checked; null: only by [tick] (tests). */
    private val tickMs: Long? = 200,
) : ViewModel() {

    private val player = createPlayer()
    private val _ui = MutableStateFlow<QuickResponseUi>(QuickResponseUi.Loading)
    val ui: StateFlow<QuickResponseUi> = _ui.asStateFlow()

    private var session: ListeningSession? = null
    private var setup: QuickResponseSetup = requested
    private var slots: List<ListeningSessionSlot> = emptyList()
    private var machine: ListeningSessionState? = null
    private var lesson: ListeningLesson? = null
    private var audio: ListeningLessonAudio? = null
    private val queue: List<PlaybackItem> get() = audio?.queue.orEmpty()
    private var problems: List<LessonProblem> = emptyList()
    private var lessonLoaded = false
    private var playingSegment: String? = null
    private var lastSaved = -1L to -1
    private var started = true
    private var ticker: Job? = null

    private var learnerPaused: Boolean
        get() = saved[KEY_PAUSED] ?: false
        set(value) { saved[KEY_PAUSED] = value }
    private var skipped: Int
        get() = saved[KEY_SKIPPED] ?: 0
        set(value) { saved[KEY_SKIPPED] = value }

    init {
        viewModelScope.launch { load() }
        viewModelScope.launch { player.state.collect(::onPlayback) }
    }

    // ---- Learner actions ----

    fun play() {
        val m = machine ?: return
        if (problems.isNotEmpty() || learnerPaused) return
        val lessonPaused = !player.state.value.isPlaying || playingSegment != null
        if (m.phase == SessionPhase.IDLE || m.phase == SessionPhase.REVIEW || (m.phase == SessionPhase.PLAYING && lessonPaused)) dispatch(SessionEvent.Play)
    }

    /** Pauses the audio only (review). Pausing the session is [pauseSession]. */
    fun pause() = player.pause()

    fun replay() = dispatch(SessionEvent.Replay)

    fun setSpeed(speed: PlaybackSpeed) = dispatch(SessionEvent.SpeedChanged(speed))

    /** Chooses an option: in a one-tap mode this is the answer; BEGINNER confirms with [submit]. */
    fun select(optionId: String) {
        val ui = _ui.value as? QuickResponseUi.Active ?: return
        if (!ui.canChoose) return
        if (ui.machine.phase == SessionPhase.PLAYING) dispatch(SessionEvent.AnswerNow)
        dispatch(SessionEvent.Select(optionId))
        if (setup.mode.oneTap) submit()
    }

    fun submit() {
        val m = machine ?: return
        val l = lesson ?: return
        if (learnerPaused) return
        val chosen = m.progress.selectedOptionId ?: return
        dispatch(SessionEvent.Submit(correct = chosen == l.questions.first().correctOptionId))
    }

    fun next() = dispatch(SessionEvent.Next)

    fun retrySave() = dispatch(SessionEvent.RetrySave)

    /** Review: one line or one option again ("u0", "o2"…). */
    /** A line or option: tapping the one loaded pauses or resumes it, any other starts it. */
    fun playSegment(segmentId: String) {
        if (player.toggleCurrent(playingSegment, segmentId)) return publish()
        dispatch(SessionEvent.PlaySegment(segmentId))
    }

    /** Leave a line whose content or audio is unusable (only offered then). */
    fun skip() {
        val ui = _ui.value as? QuickResponseUi.Active ?: return
        if (!ui.unusable) return
        skipped++
        dispatch(SessionEvent.Skip)
    }

    /** Pauses the audio and the response time (CHALLENGE also hides the options until [resumeSession]). */
    fun pauseSession() {
        val m = machine ?: return
        if (learnerPaused || (m.phase != SessionPhase.PLAYING && m.phase != SessionPhase.ANSWERING)) return
        learnerPaused = true
        dispatch(SessionEvent.Background)
        publish()
    }

    fun resumeSession() {
        if (!learnerPaused) return
        learnerPaused = false
        if (started) dispatch(SessionEvent.Foreground)
        if (machine?.phase == SessionPhase.PLAYING) dispatch(SessionEvent.Play)
        publish()
    }

    fun onForeground() {
        started = true
        if (!learnerPaused) dispatch(SessionEvent.Foreground)
    }

    fun onBackground() {
        started = false
        dispatch(SessionEvent.Background)
    }

    /** Checks the CHALLENGE limit (called by the ticker; tests call it directly). */
    fun tick() {
        val m = machine ?: return
        if (QuickResponseTimer.expired(m, limit(), now())) dispatch(SessionEvent.TimeUp) else publish()
    }

    override fun onCleared() {
        player.release()
        super.onCleared()
    }

    // ---- Loading ----

    private suspend fun load() {
        try {
            val s = openOrPlan() ?: return
            session = s
            saved[KEY_SESSION] = s.id
            setup = QuickResponseSetup.fromOptions(s.options)
            val hashes = content.contentHashes(s.slots.map { it.lessonId }.distinct())
            val current = if (progress.markUnavailableSlots(s.id, hashes) > 0) progress.session(s.id) ?: s else s
            session = current
            slots = current.slots.filter { it.state != ListeningSlotState.UNAVAILABLE }
            val restored = saved.get<String>(KEY_SLOT)?.let { runCatching { json.decodeFromString(SavedSlot.serializer(), it) }.getOrNull() }
            val index = restored?.let { r -> slots.indexOfFirst { it.position == r.position } }?.takeIf { it >= 0 }
            val slot = index?.let { slots[it] }
            when {
                restored != null && slot != null && restored.phase in setOf(SessionPhase.SUBMITTED, SessionPhase.REVIEW) -> {
                    val phase = if (slot.state == ListeningSlotState.ANSWERED) SessionPhase.REVIEW else SessionPhase.SUBMITTED
                    startSlot(index, restoreState(index, phase, restored))
                    if (phase == SessionPhase.SUBMITTED) dispatch(SessionEvent.RetrySave)
                }
                restored != null && slot != null && slot.state == ListeningSlotState.PENDING && restored.phase != SessionPhase.COMPLETED ->
                    startSlot(index, restoreState(index, restored.phase, restored))
                else -> {
                    val first = slots.indexOfFirst { it.state == ListeningSlotState.PENDING }
                    if (first < 0) complete() else startSlot(first, ListeningSessionState.start(SessionConditions.PRACTICE, first, slots.size, setup.mode.rules))
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            _ui.value = QuickResponseUi.Failed(QuickResponseUi.Failed.Reason.LOAD_FAILED)
        }
    }

    private fun restoreState(index: Int, phase: SessionPhase, r: SavedSlot) =
        ListeningSessionState.restore(SessionConditions.PRACTICE, index, slots.size, phase, r.progress, PlaybackSpeed.of(r.speed), setup.mode.rules)

    private suspend fun openOrPlan(): ListeningSession? {
        saved.get<String>(KEY_SESSION)?.let { id -> progress.session(id)?.let { return it } }
        if (resume) {
            return progress.openSession(ListeningMode.QUICK_RESPONSE) ?: run {
                _ui.value = QuickResponseUi.Failed(QuickResponseUi.Failed.Reason.NOT_FOUND)
                null
            }
        }
        // Only lines that can be practised: content complete and files on the device.
        val notReady = content.unavailableLessons(LessonScope.JLPT)
        val lessons = content.lessons(ListeningLessonFilter(questionType = ListeningQuestionType.QUICK_RESPONSE))
            .filter { it.id !in notReady }.mapNotNull { content.lesson(it.id) }
        val history = progress.attemptsOfMode(ListeningMode.QUICK_RESPONSE).groupBy { it.lessonId }
            .mapValues { (_, list) -> QuickResponseHistory(list.size, list.last().correct) }
        val chosen = QuickResponsePlanner.select(lessons, requested, history)
        if (chosen.isEmpty()) {
            _ui.value = QuickResponseUi.Failed(QuickResponseUi.Failed.Reason.NO_LESSONS)
            return null
        }
        val hashes = content.contentHashes(chosen.map { it.id })
        val t = clock.instant()
        val planned = ListeningSession(
            id = newId(), mode = ListeningMode.QUICK_RESPONSE, questionType = ListeningQuestionType.QUICK_RESPONSE,
            status = ListeningSessionStatus.ACTIVE, startedAt = t, lastActivityAt = t, completedAt = null,
            options = requested.toOptions(),
            slots = chosen.mapIndexed { i, l -> ListeningSessionSlot(i, l.id, l.questions.first().id, null, newId(), hashes[l.id] ?: l.contentHash, ListeningSlotState.PENDING) },
        )
        progress.createSession(planned)
        return planned
    }

    private suspend fun startSlot(index: Int, state: ListeningSessionState) {
        val l = content.lesson(slots[index].lessonId) ?: return run { _ui.value = QuickResponseUi.Failed(QuickResponseUi.Failed.Reason.LOAD_FAILED) }
        lesson = l
        audio = ListeningLessonAudio(l, content.pack(l.packId))
        machine = state
        playingSegment = null
        lastSaved = -1L to -1
        problems = ListeningLessonCheck.problems(l)
        if (queue.isEmpty() && LessonProblem.NO_MAIN_AUDIO !in problems) problems = problems + LessonProblem.NO_MAIN_AUDIO
        if (problems.isEmpty() && audio?.filesMissing(player) == true) problems = problems + LessonProblem.AUDIO_FILE_MISSING
        player.setSpeed(state.speed)
        if (problems.isEmpty()) {
            lessonLoaded = true
            player.setQueue(queue, playWhenReady = false, startPositionMs = state.progress.audioPositionMs, startIndex = state.progress.audioItemIndex)
        } else {
            lessonLoaded = false
            player.stop()
        }
        persist()
        publish()
    }

    private suspend fun complete() {
        val s = session ?: return
        ticker?.cancel()
        if (s.status != ListeningSessionStatus.COMPLETED) progress.setSessionStatus(s.id, ListeningSessionStatus.COMPLETED, clock.instant())
        saved.remove<String>(KEY_SLOT)
        player.stop()
        lessonLoaded = false
        val lessons = mutableMapOf<String, ListeningLesson?>()
        val results = progress.attemptsOfSession(s.id).groupBy { it.answer.slotPosition }.values.map { it.first() }.mapNotNull { a ->
            val l = lessons.getOrPut(a.lessonId) { content.lesson(a.lessonId) }
            QuickResponseResult.of(a, setup.mode, l?.difficulty, l?.responseFunctions.orEmpty())
        }
        _ui.value = QuickResponseUi.Completed(setup, QuickResponseStats.of(results), skipped, s.id)
    }

    // ---- Machine ----

    private fun limit(): Long? = lesson?.let { setup.mode.timeLimitMs(it.difficulty) }

    private fun dispatch(event: SessionEvent) {
        val m = machine ?: return
        val step = ListeningSessionMachine.reduce(m, event, now(), clock.millis())
        if (step.rejected) return
        machine = step.state
        step.effects.forEach(::run)
        persist()
        publish()
        watchLimit()
    }

    /** Runs the ticker while a CHALLENGE answer is being timed. */
    private fun watchLimit() {
        val m = machine ?: return
        val timing = limit() != null && m.phase == SessionPhase.ANSWERING && m.answeringSince != null
        if (!timing) {
            ticker?.cancel()
            ticker = null
            return
        }
        val every = tickMs ?: return
        if (ticker?.isActive == true) return
        ticker = viewModelScope.launch {
            while (isActive) {
                delay(every)
                tick()
            }
        }
    }

    private fun run(effect: SessionEffect) {
        when (effect) {
            is SessionEffect.PlayLesson -> {
                if (queue.isEmpty()) return
                val p = machine!!.progress
                if (effect.fromStart || !lessonLoaded || playingSegment != null) {
                    playingSegment = null
                    lessonLoaded = true
                    val (index, position) = if (effect.fromStart) 0 to 0L else p.audioItemIndex to p.audioPositionMs
                    player.setQueue(queue, playWhenReady = true, startPositionMs = position, startIndex = index)
                } else {
                    player.play()
                }
            }
            SessionEffect.PausePlayback -> player.pause()
            SessionEffect.StopPlayback -> {
                playingSegment = null
                lessonLoaded = false
                player.stop()
            }
            is SessionEffect.PlaySegment -> audio?.segment(effect.segmentId)?.takeIf { it.isNotEmpty() }?.let {
                playingSegment = effect.segmentId
                lessonLoaded = false
                player.setQueue(it, playWhenReady = true)
            }
            is SessionEffect.ApplySpeed -> player.setSpeed(effect.speed)
            is SessionEffect.SaveAnswer -> viewModelScope.launch { save(effect) }
            is SessionEffect.LoadSlot -> viewModelScope.launch {
                val index = (effect.slotIndex until slots.size).firstOrNull { slots[it].state == ListeningSlotState.PENDING }
                if (index == null) complete() else startSlot(index, machine!!.copy(slotIndex = index))
            }
            SessionEffect.CompleteSession -> viewModelScope.launch { complete() }
        }
    }

    private suspend fun save(effect: SessionEffect.SaveAnswer) {
        val s = session ?: return
        val l = lesson ?: return
        val slot = slots[machine!!.slotIndex]
        val ok = try {
            val completed = clock.instant()
            val result = progress.recordAttempt(
                ListeningAnswer(
                    requestId = slot.requestId, sessionId = s.id, slotPosition = slot.position, lessonId = l.id, questionId = l.questions.first().id,
                    utteranceIndex = null, lessonRevision = l.revision, contentHash = l.contentHash, questionType = l.questionType,
                    mode = ListeningMode.QUICK_RESPONSE, selectedOptionId = effect.optionId, typedText = null, correct = effect.correct,
                    score = if (effect.correct) 1.0 else 0.0, assistance = effect.assistance, responseTimeMs = effect.responseTimeMs,
                    startedAt = effect.startedAtEpochMs?.let(Instant::ofEpochMilli) ?: completed, completedAt = completed, activeMs = effect.activeMs,
                ),
            )
            result is RecordListeningAttemptResult.Recorded || result is RecordListeningAttemptResult.Duplicate || result == RecordListeningAttemptResult.SlotNotPending
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            false
        }
        if (ok) slots = slots.map { if (it.position == slot.position) it.copy(state = ListeningSlotState.ANSWERED) else it }
        dispatch(if (ok) SessionEvent.AnswerSaved else SessionEvent.AnswerSaveFailed)
    }

    private fun onPlayback(state: PlaybackState) {
        val m = machine ?: return
        if (state.status == PlaybackStatus.ENDED && playingSegment != null) playingSegment = null
        if (lessonLoaded && playingSegment == null && m.phase == SessionPhase.PLAYING) {
            if (state.status == PlaybackStatus.ENDED) {
                dispatch(SessionEvent.AudioEnded)
                return
            }
            val mark = state.positionMs / 1000 to state.itemIndex
            if (state.itemId != null && mark != lastSaved) {
                lastSaved = mark
                dispatch(SessionEvent.AudioPosition(state.positionMs, state.itemIndex))
                return
            }
        }
        publish()
    }

    private fun persist() {
        val m = machine ?: return
        if (m.phase == SessionPhase.COMPLETED) return
        val position = slots.getOrNull(m.slotIndex)?.position ?: return
        saved[KEY_SLOT] = json.encodeToString(SavedSlot.serializer(), SavedSlot(position, m.phase, m.progress, m.speed.factor))
    }

    private fun publish() {
        val m = machine ?: return
        val l = lesson ?: return
        if (m.phase == SessionPhase.COMPLETED) return
        val limit = limit()
        _ui.value = QuickResponseUi.Active(
            lesson = l, setup = setup, machine = m, playback = player.state.value, playingSegment = playingSegment,
            plan = audio?.plan.orEmpty(), problems = problems, timeLimitMs = limit,
            remainingMs = QuickResponseTimer.remainingMs(m, limit, now()), learnerPaused = learnerPaused,
            missing = (setup.count - (session?.slots?.size ?: setup.count)).coerceAtLeast(0),
        )
    }

    @Serializable
    private data class SavedSlot(val position: Int, val phase: SessionPhase, val progress: SlotProgress, val speed: Float)

    companion object {
        private const val KEY_SESSION = "quick_session_id"
        private const val KEY_SLOT = "quick_session_slot"
        private const val KEY_PAUSED = "quick_session_paused"
        private const val KEY_SKIPPED = "quick_session_skipped"
        private val json = Json { ignoreUnknownKeys = true }
    }
}
