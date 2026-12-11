package com.n3sensei.app.domain.listening.session

import com.n3sensei.app.domain.listening.ListeningAssistance
import com.n3sensei.app.domain.listening.player.PlaybackSpeed
import kotlinx.serialization.Serializable

/**
 * Practice or test-like conditions. Stored in the session's options under [OPTION_KEY], so a resumed
 * session keeps its conditions.
 */
enum class SessionConditions {
    /** Replays, slower speeds, seeking, transcript and hints allowed (help is recorded). */
    PRACTICE,

    /** As on the test: heard once at 1.0x, no seeking, no transcript or hint before answering. */
    EXAM,
    ;

    val rules: ListeningSessionRules get() = if (this == PRACTICE) ListeningSessionRules.PRACTICE else ListeningSessionRules.EXAM

    companion object {
        const val OPTION_KEY = "conditions"

        fun fromOptions(options: Map<String, String>): SessionConditions =
            entries.firstOrNull { it.name == options[OPTION_KEY] } ?: PRACTICE
    }
}

/** What the learner may do BEFORE submitting. After submitting (review) everything is allowed and nothing is recorded. */
data class ListeningSessionRules(
    /** Times the lesson audio may be started (null: no limit). */
    val maxListens: Int?,
    val canSeek: Boolean,
    val speeds: Set<PlaybackSpeed>,
    val canShowTranscript: Boolean,
    val canUseHints: Boolean,
    /** Stop listening and answer before the audio ends. */
    val canAnswerEarly: Boolean,
) {
    companion object {
        val PRACTICE = ListeningSessionRules(maxListens = null, canSeek = true, speeds = PlaybackSpeed.entries.toSet(), canShowTranscript = true, canUseHints = true, canAnswerEarly = true)
        val EXAM = ListeningSessionRules(maxListens = 1, canSeek = false, speeds = setOf(PlaybackSpeed.NORMAL), canShowTranscript = false, canUseHints = false, canAnswerEarly = false)
    }
}

/** IDLE → PLAYING → ANSWERING → SUBMITTED → REVIEW → (next slot: IDLE) … → COMPLETED. */
enum class SessionPhase {
    /** The slot's lesson is loaded; the audio has not been started. */
    IDLE,

    /** The lesson audio is being listened to (it may be paused by the learner or an interruption). */
    PLAYING,

    /** The audio was heard; the learner chooses an answer. The response time runs here (foreground only). */
    ANSWERING,

    /** The answer is final and being stored (idempotent: retried until stored). */
    SUBMITTED,

    /** Stored: result, explanation, transcript and free playback. */
    REVIEW,

    /** Every slot done. */
    COMPLETED,
}

/** What the learner did on the current slot. Serializable: kept across process death. */
@Serializable
data class SlotProgress(
    /** Times the lesson audio was started before answering (start + replays). */
    val listenCount: Int = 0,
    /** Slowest speed the lesson audio played at before answering (null: never played). */
    val slowestSpeed: Float? = null,
    val transcriptShown: Boolean = false,
    val hintsUsed: Int = 0,
    /** Foreground time spent answering (ANSWERING phase), ms. */
    val answeringActiveMs: Long = 0,
    val selectedOptionId: String? = null,
    /** Wall clock when the slot was first played (epoch ms). */
    val startedAtEpochMs: Long? = null,
    /** Last known position in the lesson audio, to continue after a restart. */
    val audioPositionMs: Long = 0,
    /** Item of the playback queue [audioPositionMs] is in (question, dialogue, option…). */
    val audioItemIndex: Int = 0,
    /** Foreground time on the slot from the first play to the submit (listening + answering), ms. */
    val activeMs: Long = 0,
    val correct: Boolean? = null,
    val saveFailed: Boolean = false,
    /** The response time limit ran out before an answer (quick-response challenge): stored as unanswered and wrong. */
    val timedOut: Boolean = false,
) {
    fun assistance(): ListeningAssistance =
        ListeningAssistance(listenCount = listenCount.coerceAtLeast(1), playbackSpeed = slowestSpeed ?: 1.0f, transcriptShown = transcriptShown, hintsUsed = hintsUsed)
}

data class ListeningSessionState(
    val conditions: SessionConditions,
    val slotIndex: Int,
    val slotCount: Int,
    val phase: SessionPhase,
    val progress: SlotProgress = SlotProgress(),
    val speed: PlaybackSpeed = PlaybackSpeed.NORMAL,
    val foreground: Boolean = true,
    /** Monotonic time when the running ANSWERING interval started; null when the timer is not running. */
    val answeringSince: Long? = null,
    /** Monotonic time when the running slot-activity interval started ([SlotProgress.activeMs]). */
    val activeSince: Long? = null,
    /** Rules of a mode other than [conditions] (quick-response modes); null: the conditions' rules. */
    val customRules: ListeningSessionRules? = null,
) {
    val rules: ListeningSessionRules get() = customRules ?: conditions.rules
    val answered: Boolean get() = phase == SessionPhase.SUBMITTED || phase == SessionPhase.REVIEW || phase == SessionPhase.COMPLETED

    /** Response time so far, counting only foreground time in ANSWERING. */
    fun responseTimeMs(now: Long): Long = progress.answeringActiveMs + (answeringSince?.let { (now - it).coerceAtLeast(0) } ?: 0)

    val canReplay: Boolean
        get() = when (phase) {
            SessionPhase.PLAYING, SessionPhase.ANSWERING -> rules.maxListens.let { it == null || progress.listenCount < it }
            SessionPhase.REVIEW -> true
            else -> false
        }
    val canSeek: Boolean get() = phase == SessionPhase.REVIEW || (rules.canSeek && phase == SessionPhase.PLAYING) || (rules.canSeek && phase == SessionPhase.ANSWERING)
    val canShowTranscript: Boolean get() = answered || rules.canShowTranscript
    val transcriptVisible: Boolean get() = phase == SessionPhase.REVIEW || progress.transcriptShown
    fun allowsSpeed(speed: PlaybackSpeed): Boolean = phase == SessionPhase.REVIEW || speed in rules.speeds

    companion object {
        fun start(conditions: SessionConditions, slotIndex: Int, slotCount: Int, rules: ListeningSessionRules? = null) =
            if (slotCount == 0 || slotIndex >= slotCount) ListeningSessionState(conditions, slotIndex, slotCount, SessionPhase.COMPLETED, customRules = rules)
            else ListeningSessionState(conditions, slotIndex, slotCount, SessionPhase.IDLE, customRules = rules)

        /**
         * After a restart: the saved phase and progress of the slot. The answering timer stays stopped
         * until the screen is in the foreground again; playback restarts paused.
         */
        fun restore(conditions: SessionConditions, slotIndex: Int, slotCount: Int, phase: SessionPhase, progress: SlotProgress, speed: PlaybackSpeed, rules: ListeningSessionRules? = null) =
            ListeningSessionState(
                conditions, slotIndex, slotCount, phase, progress, if (speed in (rules ?: conditions.rules).speeds) speed else PlaybackSpeed.NORMAL,
                foreground = false, customRules = rules,
            )
    }
}

sealed interface SessionEvent {
    /** Start the lesson audio (IDLE). */
    data object Play : SessionEvent

    /** The lesson audio again from the start. */
    data object Replay : SessionEvent

    /** The lesson audio reached its end. */
    data object AudioEnded : SessionEvent

    /** Stop listening and answer now (practice). */
    data object AnswerNow : SessionEvent

    data class Select(val optionId: String) : SessionEvent

    data class SpeedChanged(val speed: PlaybackSpeed) : SessionEvent

    data object ShowTranscript : SessionEvent

    data object UseHint : SessionEvent

    /** Play one utterance / chunk / option clip (from the transcript or the review). */
    data class PlaySegment(val segmentId: String) : SessionEvent

    data class AudioPosition(val positionMs: Long, val itemIndex: Int = 0) : SessionEvent

    /** Leave this slot unanswered (its content or audio is unusable); it stays PENDING in the database. */
    data object Skip : SessionEvent

    data class Submit(val correct: Boolean) : SessionEvent

    /** The response time limit ran out while answering (the caller owns the limit): stored as unanswered and wrong. */
    data object TimeUp : SessionEvent

    data object AnswerSaved : SessionEvent

    data object AnswerSaveFailed : SessionEvent

    data object RetrySave : SessionEvent

    /** Next slot (from REVIEW). */
    data object Next : SessionEvent

    /** The screen stopped (app in background, screen off, another activity). */
    data object Background : SessionEvent

    data object Foreground : SessionEvent
}

/** Work the caller performs after a transition. */
sealed interface SessionEffect {
    data class PlayLesson(val fromStart: Boolean) : SessionEffect

    data object PausePlayback : SessionEffect

    data object StopPlayback : SessionEffect

    data class PlaySegment(val segmentId: String) : SessionEffect

    data class ApplySpeed(val speed: PlaybackSpeed) : SessionEffect

    data class SaveAnswer(
        /** Null when the time ran out without an answer. */
        val optionId: String?,
        val correct: Boolean,
        val assistance: ListeningAssistance,
        val responseTimeMs: Long,
        val startedAtEpochMs: Long?,
        val activeMs: Long = 0,
    ) : SessionEffect

    /** Load the slot at this index (fresh progress). */
    data class LoadSlot(val slotIndex: Int) : SessionEffect

    data object CompleteSession : SessionEffect
}

/** Result of one event: the new state, the work to do, and whether the event was refused by the rules. */
data class SessionStep(val state: ListeningSessionState, val effects: List<SessionEffect> = emptyList(), val rejected: Boolean = false)

/**
 * The session's state machine: pure (time is passed in, from a monotonic clock), so it is unit-tested
 * without Android. It records the listening conditions (listens, slowest speed) and the help used
 * (transcript, hints) before the answer, and the response time from the end of the audio to the
 * answer counting only time the screen was in the foreground.
 */
object ListeningSessionMachine {

    /** Segment ids of spoken options start with this ("o1".."o4"). */
    const val OPTION_SEGMENT_PREFIX = "o"

    private fun nextSlot(s: ListeningSessionState): SessionStep {
        val next = s.slotIndex + 1
        if (next >= s.slotCount) {
            return SessionStep(s.copy(phase = SessionPhase.COMPLETED, slotIndex = next), listOf(SessionEffect.StopPlayback, SessionEffect.CompleteSession))
        }
        // The speed carries over in practice; the next slot's listens start from zero.
        val keep = s.speed in s.rules.speeds
        return SessionStep(
            ListeningSessionState(s.conditions, next, s.slotCount, SessionPhase.IDLE, SlotProgress(), if (keep) s.speed else PlaybackSpeed.NORMAL, s.foreground, customRules = s.customRules),
            listOf(SessionEffect.StopPlayback, SessionEffect.LoadSlot(next)) + if (keep) emptyList() else listOf(SessionEffect.ApplySpeed(PlaybackSpeed.NORMAL)),
        )
    }

    /**
     * One event. Around the transition, the slot-activity clock ([SlotProgress.activeMs]) counts the
     * time spent in PLAYING / ANSWERING while in the foreground; it stops at the submit.
     */
    fun reduce(state: ListeningSessionState, event: SessionEvent, now: Long, wallClockMs: Long = 0): SessionStep {
        val running = state.activeSince
        val counted = if (running == null) state else state.copy(progress = state.progress.copy(activeMs = state.progress.activeMs + (now - running).coerceAtLeast(0)), activeSince = null)
        val step = transition(counted, event, now, wallClockMs)
        if (step.rejected) return SessionStep(state, rejected = true)
        val st = step.state
        val active = st.foreground && (st.phase == SessionPhase.PLAYING || st.phase == SessionPhase.ANSWERING)
        return step.copy(state = st.copy(activeSince = if (active) now else null))
    }

    private fun transition(state: ListeningSessionState, event: SessionEvent, now: Long, wallClockMs: Long): SessionStep {
        val s = state
        fun reject() = SessionStep(s, rejected = true)
        fun stopTimer(st: ListeningSessionState) =
            if (st.answeringSince == null) st else st.copy(progress = st.progress.copy(answeringActiveMs = st.responseTimeMs(now)), answeringSince = null)
        fun startTimer(st: ListeningSessionState) = if (st.foreground && st.answeringSince == null) st.copy(answeringSince = now) else st
        fun slower(p: SlotProgress, speed: PlaybackSpeed) = p.copy(slowestSpeed = minOf(p.slowestSpeed ?: Float.MAX_VALUE, speed.factor))

        return when (event) {
            SessionEvent.Play -> when (s.phase) {
                SessionPhase.IDLE -> {
                    val p = slower(s.progress.copy(listenCount = s.progress.listenCount + 1, startedAtEpochMs = s.progress.startedAtEpochMs ?: wallClockMs), s.speed)
                    SessionStep(s.copy(phase = SessionPhase.PLAYING, progress = p), listOf(SessionEffect.PlayLesson(fromStart = s.progress.audioPositionMs == 0L && s.progress.audioItemIndex == 0)))
                }
                // Continue after a pause (learner, interruption or restart): not a new listen.
                SessionPhase.PLAYING -> SessionStep(s, listOf(SessionEffect.PlayLesson(fromStart = false)))
                SessionPhase.REVIEW -> SessionStep(s, listOf(SessionEffect.PlayLesson(fromStart = false)))
                else -> reject()
            }

            SessionEvent.Replay -> when (s.phase) {
                SessionPhase.PLAYING, SessionPhase.ANSWERING -> {
                    if (!s.canReplay) return reject()
                    // Stop the answering clock first so the time already counted is kept.
                    val stopped = stopTimer(s)
                    val p = slower(stopped.progress.copy(listenCount = stopped.progress.listenCount + 1, audioPositionMs = 0, audioItemIndex = 0), s.speed)
                    SessionStep(stopped.copy(phase = SessionPhase.PLAYING, progress = p), listOf(SessionEffect.PlayLesson(fromStart = true)))
                }
                SessionPhase.REVIEW -> SessionStep(s, listOf(SessionEffect.PlayLesson(fromStart = true)))
                else -> reject()
            }

            SessionEvent.AudioEnded ->
                if (s.phase == SessionPhase.PLAYING) SessionStep(startTimer(s.copy(phase = SessionPhase.ANSWERING, progress = s.progress.copy(audioPositionMs = 0, audioItemIndex = 0))))
                else SessionStep(s)

            SessionEvent.AnswerNow ->
                if (s.phase == SessionPhase.PLAYING && s.rules.canAnswerEarly) SessionStep(startTimer(s.copy(phase = SessionPhase.ANSWERING)), listOf(SessionEffect.PausePlayback))
                else reject()

            is SessionEvent.Select ->
                if (s.phase == SessionPhase.ANSWERING) SessionStep(s.copy(progress = s.progress.copy(selectedOptionId = event.optionId))) else reject()

            is SessionEvent.SpeedChanged -> {
                if (!s.allowsSpeed(event.speed)) return reject()
                val p = if (s.phase == SessionPhase.PLAYING) slower(s.progress, event.speed) else s.progress
                SessionStep(s.copy(speed = event.speed, progress = p), listOf(SessionEffect.ApplySpeed(event.speed)))
            }

            SessionEvent.ShowTranscript -> when {
                s.answered -> SessionStep(s)
                s.phase == SessionPhase.COMPLETED || !s.rules.canShowTranscript -> reject()
                else -> SessionStep(s.copy(progress = s.progress.copy(transcriptShown = true)))
            }

            SessionEvent.UseHint -> when {
                s.answered -> SessionStep(s)
                !s.rules.canUseHints || s.phase == SessionPhase.IDLE -> reject()
                else -> SessionStep(s.copy(progress = s.progress.copy(hintsUsed = s.progress.hintsUsed + 1)))
            }

            // Segments are played from the transcript: before the answer only once it is shown (help).
            // Practice may also hear one spoken option again while answering (like a replay, not help).
            is SessionEvent.PlaySegment -> when {
                s.phase == SessionPhase.REVIEW -> SessionStep(s, listOf(SessionEffect.PlaySegment(event.segmentId)))
                s.phase == SessionPhase.ANSWERING && s.rules.maxListens == null && event.segmentId.startsWith(OPTION_SEGMENT_PREFIX) ->
                    SessionStep(s, listOf(SessionEffect.PlaySegment(event.segmentId)))
                (s.phase == SessionPhase.PLAYING || s.phase == SessionPhase.ANSWERING) && s.progress.transcriptShown ->
                    SessionStep(s, listOf(SessionEffect.PlaySegment(event.segmentId)))
                else -> reject()
            }

            is SessionEvent.AudioPosition ->
                if (s.phase == SessionPhase.PLAYING) SessionStep(s.copy(progress = s.progress.copy(audioPositionMs = event.positionMs, audioItemIndex = event.itemIndex))) else SessionStep(s)

            SessionEvent.Skip -> {
                if (s.answered) return reject()
                val stopped = stopTimer(s)
                nextSlot(stopped)
            }

            is SessionEvent.Submit -> {
                val option = s.progress.selectedOptionId
                if (s.phase != SessionPhase.ANSWERING || option == null) return reject()
                val stopped = stopTimer(s)
                val p = stopped.progress.copy(correct = event.correct, saveFailed = false)
                SessionStep(
                    stopped.copy(phase = SessionPhase.SUBMITTED, progress = p),
                    listOf(SessionEffect.PausePlayback, SessionEffect.SaveAnswer(option, event.correct, p.assistance(), p.answeringActiveMs, p.startedAtEpochMs, p.activeMs)),
                )
            }

            SessionEvent.TimeUp -> {
                if (s.phase != SessionPhase.ANSWERING) return reject()
                val stopped = stopTimer(s)
                val p = stopped.progress.copy(selectedOptionId = null, correct = false, timedOut = true, saveFailed = false)
                SessionStep(
                    stopped.copy(phase = SessionPhase.SUBMITTED, progress = p),
                    listOf(SessionEffect.PausePlayback, SessionEffect.SaveAnswer(null, false, p.assistance(), p.answeringActiveMs, p.startedAtEpochMs, p.activeMs)),
                )
            }

            SessionEvent.AnswerSaved -> if (s.phase == SessionPhase.SUBMITTED) SessionStep(s.copy(phase = SessionPhase.REVIEW, progress = s.progress.copy(saveFailed = false))) else SessionStep(s)

            SessionEvent.AnswerSaveFailed -> if (s.phase == SessionPhase.SUBMITTED) SessionStep(s.copy(progress = s.progress.copy(saveFailed = true))) else SessionStep(s)

            SessionEvent.RetrySave -> {
                val p = s.progress
                if (s.phase != SessionPhase.SUBMITTED || (p.selectedOptionId == null && !p.timedOut) || p.correct == null) return reject()
                SessionStep(s.copy(progress = p.copy(saveFailed = false)), listOf(SessionEffect.SaveAnswer(p.selectedOptionId, p.correct, p.assistance(), p.answeringActiveMs, p.startedAtEpochMs, p.activeMs)))
            }

            SessionEvent.Next -> {
                if (s.phase != SessionPhase.REVIEW) return reject()
                nextSlot(s)
            }

            SessionEvent.Background -> {
                if (!s.foreground) return SessionStep(s)
                SessionStep(stopTimer(s).copy(foreground = false), listOf(SessionEffect.PausePlayback))
            }

            SessionEvent.Foreground -> {
                if (s.foreground) return SessionStep(s)
                val fg = s.copy(foreground = true)
                SessionStep(if (fg.phase == SessionPhase.ANSWERING) startTimer(fg) else fg)
            }
        }
    }
}
