package com.n3sensei.app.feature.listening

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.n3sensei.app.domain.listening.LessonScope
import com.n3sensei.app.domain.listening.ListeningAnswer
import com.n3sensei.app.domain.listening.ListeningDifficultyReason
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
import com.n3sensei.app.domain.listening.session.LessonProblem
import com.n3sensei.app.domain.listening.session.ListeningLessonCheck
import com.n3sensei.app.domain.listening.session.ListeningSessionMachine
import com.n3sensei.app.domain.listening.session.ListeningSessionState
import com.n3sensei.app.domain.listening.session.ListeningTypeSpec
import com.n3sensei.app.domain.listening.session.PlannedClip
import com.n3sensei.app.domain.listening.session.SessionConditions
import com.n3sensei.app.domain.listening.session.SessionEffect
import com.n3sensei.app.domain.listening.session.SessionEvent
import com.n3sensei.app.domain.listening.session.SessionPhase
import com.n3sensei.app.domain.listening.session.SessionSetup
import com.n3sensei.app.domain.listening.session.SlotProgress
import com.n3sensei.app.domain.repository.ContentRepository
import com.n3sensei.app.domain.repository.ListeningContentRepository
import com.n3sensei.app.domain.repository.ListeningProgressRepository
import com.n3sensei.app.domain.repository.ListeningSelfReportRepository
import com.n3sensei.app.domain.repository.UserContentRepository
import java.time.Clock
import java.time.Instant
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** What the session screen shows. */
sealed interface ListeningSessionUi {
    data object Loading : ListeningSessionUi

    data class Failed(val reason: Reason) : ListeningSessionUi {
        enum class Reason { NO_LESSONS, NOT_FOUND, LOAD_FAILED }
    }

    data class Active(
        val lesson: ListeningLesson,
        val machine: ListeningSessionState,
        val playback: PlaybackState,
        /** Id of the segment playing, when it is not the lesson queue ("u2", "c2-0", "o1"…). */
        val playingSegment: String?,
        val spec: ListeningTypeSpec = ListeningTypeSpec.of(lesson.questionType),
        /** The lesson's playback queue (question, dialogue, reading time, options…), in order. */
        val plan: List<PlannedClip> = emptyList(),
        /** Why the lesson cannot be practised; empty when it can. */
        val problems: List<LessonProblem> = emptyList(),
        /** file:// or asset:/// URI of the situation picture (from the pack only), null when none. */
        val imageUri: String? = null,
        val imageAlt: String? = null,
        /** Review phase: key words and grammar, self-report. */
        val extras: ReviewExtras = ReviewExtras(),
        val hasChunkAudio: Boolean = false,
        /** Review: the whole question was paused from its button (which then continues it). */
        val reviewLessonPaused: Boolean = false,
        /** The lesson's audio is mock tones (test pack), not speech. */
        val mockAudio: Boolean = false,
    ) : ListeningSessionUi {
        /** The queue item playing (null while a segment plays or nothing is loaded). */
        val currentClip: PlannedClip?
            get() = if (playingSegment != null || playback.itemId == null) null else plan.getOrNull(playback.itemIndex)?.takeIf { it.id == playback.itemId }

        /** The spoken option being read now, to highlight it. */
        val speakingOptionId: String?
            get() = currentClip?.optionId ?: playingSegment?.takeIf { it.startsWith(ListeningSessionMachine.OPTION_SEGMENT_PREFIX) }?.drop(1)

        val unusable: Boolean get() = problems.isNotEmpty() || playback.status == PlaybackStatus.ERROR

        /** The clip playing now when a segment plays (the chunk of the chunk practice, a line, an option). */
        val playingClipId: String?
            get() = if (playingSegment == ListeningLessonAudio.CHUNK_PRACTICE) playback.itemId?.takeIf { playback.isPlaying } else playingSegment

        /** The review's view of this slot (only meaningful once answered). */
        fun review(): AnswerReviewUi = AnswerReviewUi(
            lesson = lesson,
            selectedOptionId = machine.progress.selectedOptionId,
            correct = machine.progress.correct,
            assistance = machine.progress.assistance(),
            responseTimeMs = machine.progress.answeringActiveMs,
            playback = playback,
            lessonPlaying = playingSegment == null && playback.isPlaying,
            playingClipId = playingClipId,
            chunkPracticeOn = playingSegment == ListeningLessonAudio.CHUNK_PRACTICE,
            hasChunkAudio = hasChunkAudio,
            speed = machine.speed,
            extras = extras,
            canReport = machine.phase == SessionPhase.REVIEW,
            playingSegment = playingSegment,
            lessonPaused = reviewLessonPaused,
        )
    }

    data class Completed(val answered: Int, val correct: Int, val conditions: SessionConditions, val skipped: Int = 0, val sessionId: String? = null) : ListeningSessionUi
}

/**
 * One listening session (docs/LISTENING_ARCHITECTURE.md §12): a frozen queue of lessons stored in Room
 * (listening_sessions / listening_session_slots), played one slot at a time through
 * [ListeningSessionMachine], with the audio of [ListeningAudioPlayer] (created by [createPlayer],
 * released in [onCleared]).
 *
 * Every question type goes through the same code: [ListeningTypeSpec] gives its option count and
 * presentation, and [ListeningPlaybackPlan] builds its audio queue (question / dialogue / reading time /
 * spoken options) in the type's order from the lesson's timestamps.
 *
 * Resume:
 * - leaving the screen or closing the app: the session stays ACTIVE in Room; "resume" reopens it at the
 *   first slot still PENDING (answered slots are stored, each with its fixed request id);
 * - process death while on the screen: the slot's phase and progress (listens, speed, help, response
 *   time so far, selected option, audio position) are restored from the [SavedStateHandle]; an answer
 *   submitted but not confirmed is stored again (same request id: never twice).
 *
 * Unusable content (missing parts, audio that does not play): the slot shows why and can be skipped;
 * it stays PENDING. Time: the response time runs only in ANSWERING while the screen is started.
 */
class ListeningSessionViewModel(
    private val content: ListeningContentRepository,
    private val progress: ListeningProgressRepository,
    createPlayer: () -> ListeningAudioPlayer,
    private val clock: Clock,
    private val saved: SavedStateHandle,
    private val type: ListeningQuestionType?,
    private val lessonId: String?,
    private val setup: SessionSetup,
    private val resume: Boolean,
    private val now: () -> Long = { System.nanoTime() / 1_000_000 },
    private val newId: () -> String = { UUID.randomUUID().toString() },
    dictionary: ContentRepository? = null,
    userContent: UserContentRepository? = null,
    selfReports: ListeningSelfReportRepository? = null,
    /**
     * Speed chosen on the setup screen, applied once when a new session starts, as if the learner chose it on the
     * first question (the same SpeedChanged event: refused under exam conditions, recorded with the answer).
     */
    private val initialSpeed: PlaybackSpeed? = null,
) : ViewModel() {

    private val player = createPlayer()
    private val review = ListeningReviewSupport(viewModelScope, dictionary, userContent, selfReports)
    private val _ui = MutableStateFlow<ListeningSessionUi>(ListeningSessionUi.Loading)
    val ui: StateFlow<ListeningSessionUi> = _ui.asStateFlow()

    private var session: ListeningSession? = null
    private var slots: List<ListeningSessionSlot> = emptyList()
    private var machine: ListeningSessionState? = null
    private var lesson: ListeningLesson? = null
    private var audio: ListeningLessonAudio? = null
    private val plan: List<PlannedClip> get() = audio?.plan.orEmpty()
    private val queue: List<PlaybackItem> get() = audio?.queue.orEmpty()
    private var problems: List<LessonProblem> = emptyList()

    /** The player holds the lesson queue (not a segment). */
    private var lessonLoaded = false
    private var playingSegment: String? = null
    private var lastSaved = -1L to -1
    private var reviewLessonPaused = false
    private val lessonPausedInReview: Boolean
        get() = reviewLessonPaused && playingSegment == null && player.state.value.status == PlaybackStatus.READY
    private var skipped: Int
        get() = saved[KEY_SKIPPED] ?: 0
        set(value) { saved[KEY_SKIPPED] = value }

    init {
        viewModelScope.launch { load() }
        viewModelScope.launch { player.state.collect(::onPlayback) }
        viewModelScope.launch { review.extras.collect { publish() } }
    }

    // ---- Learner actions ----

    fun play() {
        val m = machine ?: return
        if (problems.isNotEmpty()) return
        // While a segment plays, Play goes back to the lesson audio (where it was left).
        val lessonPaused = !player.state.value.isPlaying || playingSegment != null
        if (m.phase == SessionPhase.IDLE || m.phase == SessionPhase.REVIEW || (m.phase == SessionPhase.PLAYING && lessonPaused)) dispatch(SessionEvent.Play)
    }

    fun pause() {
        val m = machine
        // Paused from the review's "Nghe lại toàn bài": the same button continues it.
        if (m?.phase == SessionPhase.REVIEW && playingSegment == null && player.state.value.isPlaying) reviewLessonPaused = true
        player.pause()
    }

    fun replay() = dispatch(SessionEvent.Replay)

    /** Review: the whole question from its start, or on from where the learner paused it here. */
    fun replayAll() {
        val m = machine ?: return
        if (m.phase != SessionPhase.REVIEW) return play()
        val s = player.state.value
        if (reviewLessonPaused && lessonLoaded && playingSegment == null && s.status == PlaybackStatus.READY) {
            reviewLessonPaused = false
            player.play()
        } else {
            reviewLessonPaused = false
            dispatch(SessionEvent.Replay)
        }
    }

    fun seekTo(positionMs: Long) {
        val m = machine ?: return
        if (m.canSeek) player.seekTo(positionMs)
    }

    fun setSpeed(speed: PlaybackSpeed) = dispatch(SessionEvent.SpeedChanged(speed))

    fun answerNow() = dispatch(SessionEvent.AnswerNow)

    fun select(optionId: String) = dispatch(SessionEvent.Select(optionId))

    fun showTranscript() = dispatch(SessionEvent.ShowTranscript)

    /** A line, chunk or option: tapping the one loaded pauses or resumes it, any other starts it. */
    fun playSegment(segmentId: String) {
        if (player.toggleCurrent(playingSegment, segmentId)) return publish()
        reviewLessonPaused = false
        dispatch(SessionEvent.PlaySegment(segmentId))
    }

    fun submit() {
        val m = machine ?: return
        val l = lesson ?: return
        val chosen = m.progress.selectedOptionId ?: return
        dispatch(SessionEvent.Submit(correct = chosen == l.questions.first().correctOptionId))
    }

    fun retrySave() = dispatch(SessionEvent.RetrySave)

    fun next() = dispatch(SessionEvent.Next)

    /** Review: every chunk in turn, with a pause after each to repeat it. */
    fun practiceChunks() = dispatch(SessionEvent.PlaySegment(ListeningLessonAudio.CHUNK_PRACTICE))

    fun toggleReason(reason: ListeningDifficultyReason) = review.toggleReason(reason)

    fun saveWord(text: String) = review.saveWord(text)

    /** Leave a slot whose content or audio is unusable (only offered then). */
    fun skip() {
        val ui = _ui.value as? ListeningSessionUi.Active ?: return
        if (!ui.unusable) return
        skipped++
        dispatch(SessionEvent.Skip)
    }

    /** Retry after a playback error (file missing, decoder): loads the current queue again. */
    fun retryAudio() {
        val m = machine ?: return
        if (queue.isEmpty()) return
        playingSegment = null
        lessonLoaded = true
        player.setQueue(queue, playWhenReady = m.phase == SessionPhase.PLAYING, startPositionMs = m.progress.audioPositionMs, startIndex = m.progress.audioItemIndex)
    }

    fun onForeground() = dispatch(SessionEvent.Foreground)

    fun onBackground() = dispatch(SessionEvent.Background)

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
            val hashes = content.contentHashes(s.slots.map { it.lessonId }.distinct())
            if (progress.markUnavailableSlots(s.id, hashes) > 0) session = progress.session(s.id)
            val current = session!!
            slots = current.slots.filter { it.state != ListeningSlotState.UNAVAILABLE }
            val restored = saved.get<String>(KEY_SLOT)?.let { runCatching { json.decodeFromString(SavedSlot.serializer(), it) }.getOrNull() }
            val restoredIndex = restored?.let { r -> slots.indexOfFirst { it.position == r.position } }?.takeIf { it >= 0 }
            val restoredSlot = restoredIndex?.let { slots[it] }
            when {
                // Process death after submitting: show the stored answer's review, or store it again.
                restored != null && restoredSlot != null && restored.phase in setOf(SessionPhase.SUBMITTED, SessionPhase.REVIEW) -> {
                    val phase = if (restoredSlot.state == ListeningSlotState.ANSWERED) SessionPhase.REVIEW else SessionPhase.SUBMITTED
                    startSlot(restoredIndex, ListeningSessionState.restore(conditions(current), restoredIndex, slots.size, phase, restored.progress, PlaybackSpeed.of(restored.speed)))
                    if (phase == SessionPhase.SUBMITTED) dispatch(SessionEvent.RetrySave)
                }
                restored != null && restoredSlot != null && restoredSlot.state == ListeningSlotState.PENDING && restored.phase != SessionPhase.COMPLETED ->
                    startSlot(restoredIndex, ListeningSessionState.restore(conditions(current), restoredIndex, slots.size, restored.phase, restored.progress, PlaybackSpeed.of(restored.speed)))
                else -> {
                    val index = slots.indexOfFirst { it.state == ListeningSlotState.PENDING }
                    if (index < 0) {
                        complete()
                    } else {
                        startSlot(index, ListeningSessionState.start(conditions(current), index, slots.size))
                        if (plannedNow) initialSpeed?.takeIf { it != PlaybackSpeed.NORMAL }?.let { dispatch(SessionEvent.SpeedChanged(it)) }
                    }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            _ui.value = ListeningSessionUi.Failed(ListeningSessionUi.Failed.Reason.LOAD_FAILED)
        }
    }

    private fun conditions(s: ListeningSession) = SessionConditions.fromOptions(s.options)

    /** True when [openOrPlan] created the session now (not reopened): only then is [initialSpeed] applied. */
    private var plannedNow = false

    private suspend fun openOrPlan(): ListeningSession? {
        saved.get<String>(KEY_SESSION)?.let { id -> progress.session(id)?.let { return it } }
        if (resume) {
            return progress.openSession() ?: run {
                _ui.value = ListeningSessionUi.Failed(ListeningSessionUi.Failed.Reason.NOT_FOUND)
                null
            }
        }
        // A lesson without a question cannot be planned (a slot needs its question id); neither can a lesson that is not
        // ready (content of its type incomplete, files missing on the device, a practice lesson): they are left out
        // before the count is taken, so a session of n questions has n ready lessons when there are that many.
        val notReady = content.unavailableLessons(LessonScope.JLPT)
        val lessons = when {
            lessonId != null -> listOfNotNull(content.lesson(lessonId))
            type != null -> setup.select(content.lessons(ListeningLessonFilter(questionType = type)).filter { it.id !in notReady }).mapNotNull { content.lesson(it.id) }
            else -> emptyList()
        }
        val usable = lessons.filter { it.questions.isNotEmpty() && it.practice == null && it.id !in notReady }
        if (usable.isEmpty()) {
            _ui.value = ListeningSessionUi.Failed(ListeningSessionUi.Failed.Reason.NO_LESSONS)
            return null
        }
        val hashes = content.contentHashes(usable.map { it.id })
        val nowInstant = clock.instant()
        val planned = ListeningSession(
            id = newId(), mode = ListeningMode.EXAM, questionType = type, status = ListeningSessionStatus.ACTIVE,
            startedAt = nowInstant, lastActivityAt = nowInstant, completedAt = null,
            options = setup.toOptions(),
            slots = usable.mapIndexed { i, l ->
                ListeningSessionSlot(i, l.id, l.questions.first().id, null, newId(), hashes[l.id] ?: l.contentHash, ListeningSlotState.PENDING)
            },
        )
        progress.createSession(planned)
        plannedNow = true
        return planned
    }

    private suspend fun startSlot(index: Int, state: ListeningSessionState) {
        val slot = slots[index]
        val l = content.lesson(slot.lessonId) ?: return run { _ui.value = ListeningSessionUi.Failed(ListeningSessionUi.Failed.Reason.LOAD_FAILED) }
        lesson = l
        reviewLessonPaused = false
        audio = ListeningLessonAudio(l, content.pack(l.packId))
        machine = state
        playingSegment = null
        lastSaved = -1L to -1
        problems = ListeningLessonCheck.problems(l)
        if (state.phase == SessionPhase.REVIEW) review.load(l, slot.requestId)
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
        val attempts = progress.attemptsOfSession(s.id)
        val firstPerSlot = attempts.groupBy { it.answer.slotPosition }.values.map { it.first() }
        if (s.status != ListeningSessionStatus.COMPLETED) progress.setSessionStatus(s.id, ListeningSessionStatus.COMPLETED, clock.instant())
        saved.remove<String>(KEY_SLOT)
        player.stop()
        lessonLoaded = false
        _ui.value = ListeningSessionUi.Completed(firstPerSlot.size, firstPerSlot.count { it.correct == true }, conditions(s), skipped, s.id)
    }

    // ---- Machine ----

    private fun dispatch(event: SessionEvent) {
        val m = machine ?: return
        val step = ListeningSessionMachine.reduce(m, event, now(), clock.millis())
        if (step.rejected) return
        machine = step.state
        step.effects.forEach(::run)
        persist()
        publish()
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
                // Slots already answered (e.g. after a skip and a resume) are passed over.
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
        val q = l.questions.first()
        val ok = try {
            val completed = clock.instant()
            val result = progress.recordAttempt(
                ListeningAnswer(
                    requestId = slot.requestId, sessionId = s.id, slotPosition = slot.position, lessonId = l.id, questionId = q.id,
                    utteranceIndex = null, lessonRevision = l.revision, contentHash = l.contentHash, questionType = l.questionType,
                    mode = ListeningMode.EXAM, selectedOptionId = effect.optionId, typedText = null, correct = effect.correct,
                    score = if (effect.correct) 1.0 else 0.0, assistance = effect.assistance, responseTimeMs = effect.responseTimeMs,
                    startedAt = effect.startedAtEpochMs?.let(Instant::ofEpochMilli) ?: completed, completedAt = completed,
                    activeMs = effect.activeMs,
                ),
            )
            // Duplicate: stored before (e.g. before a process death). SlotNotPending: the slot is closed; nothing to store.
            result is RecordListeningAttemptResult.Recorded || result is RecordListeningAttemptResult.Duplicate || result == RecordListeningAttemptResult.SlotNotPending
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            false
        }
        if (ok) {
            slots = slots.map { if (it.position == slot.position) it.copy(state = ListeningSlotState.ANSWERED) else it }
            review.load(l, slot.requestId)
        }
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
            // Keep the position for a restart, about once a second.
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
        _ui.value = ListeningSessionUi.Active(
            l, m, player.state.value, playingSegment,
            plan = plan, problems = problems,
            imageUri = audio?.imageUri, imageAlt = audio?.imageAlt,
            extras = if (m.phase == SessionPhase.REVIEW) review.extras.value else ReviewExtras(),
            hasChunkAudio = audio?.hasChunkAudio == true,
            reviewLessonPaused = lessonPausedInReview,
            mockAudio = audio?.mockAudio == true,
        )
    }

    @Serializable
    private data class SavedSlot(val position: Int, val phase: SessionPhase, val progress: SlotProgress, val speed: Float)

    companion object {
        private const val KEY_SESSION = "listening_session_id"
        private const val KEY_SLOT = "listening_session_slot"
        private const val KEY_SKIPPED = "listening_session_skipped"
        private val json = Json { ignoreUnknownKeys = true }

        fun utteranceSegment(index: Int) = ListeningLessonAudio.utteranceSegment(index)

        fun chunkSegment(utterance: Int, chunk: Int) = ListeningLessonAudio.chunkSegment(utterance, chunk)

        fun optionSegment(optionId: String) = ListeningLessonAudio.optionSegment(optionId)
    }
}
