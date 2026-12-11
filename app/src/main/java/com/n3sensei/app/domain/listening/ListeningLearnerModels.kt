package com.n3sensei.app.domain.listening

import java.time.Instant

// Learner data of the Listening module (docs/LISTENING_ARCHITECTURE.md §6, §12). Stored in tables
// without foreign keys to the content, keyed by stable ids: installing, updating or deleting a pack
// never deletes any of it. Enum names are stored: never rename an entry.

/** How a lesson is practised. */
enum class ListeningMode { EXAM, CHUNK, DICTATION, QUICK_RESPONSE }

enum class ListeningSessionStatus { ACTIVE, PAUSED, COMPLETED, ABANDONED }

/** State of one frozen slot of a session. */
enum class ListeningSlotState {
    PENDING,
    ANSWERED,

    /** The lesson left the bank or its content changed since the session was planned. */
    UNAVAILABLE,
}

/**
 * Help the learner used before answering. Replays and a slower speed are listening conditions,
 * not help; the transcript and hints are help.
 */
data class ListeningAssistance(
    /** Times the audio was played before answering (1 = heard once, as on the test). */
    val listenCount: Int,
    val playbackSpeed: Float,
    val transcriptShown: Boolean,
    val hintsUsed: Int,
) {
    val usedHelp: Boolean get() = transcriptShown || hintsUsed > 0

    /** Heard once, at normal speed, without help: the conditions of the real test. */
    val examConditions: Boolean get() = !usedHelp && listenCount <= 1 && playbackSpeed == 1.0f

    companion object {
        val NONE = ListeningAssistance(listenCount = 1, playbackSpeed = 1.0f, transcriptShown = false, hintsUsed = 0)
    }
}

/** An answer to store: what the learner did. [ListeningAttempt] is the stored, numbered form. */
data class ListeningAnswer(
    /** Idempotency key: a repeated submit with the same id writes nothing. */
    val requestId: String,
    val sessionId: String?,
    /** The session slot answered, if any. */
    val slotPosition: Int?,
    val lessonId: String,
    /** Null for modes without a question (CHUNK, DICTATION of one utterance). */
    val questionId: String?,
    /** DICTATION / CHUNK: the utterance practised. */
    val utteranceIndex: Int?,
    val lessonRevision: Int,
    val contentHash: String,
    val questionType: ListeningQuestionType,
    val mode: ListeningMode,
    val selectedOptionId: String?,
    val typedText: String?,
    /** Null when the mode has no right answer (self-rated chunk). */
    val correct: Boolean?,
    /** 0..1: 1/0 for a choice; similarity for dictation. */
    val score: Double,
    val assistance: ListeningAssistance,
    /** From the end of the audio (or the last option) to the answer; null if not measured. */
    val responseTimeMs: Long?,
    val startedAt: Instant,
    val completedAt: Instant,
    /** Foreground time on the question, from the first play to the answer (listening + answering); null if not measured. */
    val activeMs: Long? = null,
)

/** How an attempt counts: the first, unaided result is kept apart from results after help. */
enum class ListeningAttemptKind {
    /** First attempt at this question, no transcript, no hint. */
    FIRST_TRY,

    /** Answered after seeing the transcript or using a hint (first attempt or not). */
    AFTER_HELP,

    /** A later attempt at the same question, without help. */
    RETRY,
}

/** One stored answer. Immutable: never updated, never deleted. */
data class ListeningAttempt(
    val answer: ListeningAnswer,
    /** 1 for the first attempt ever at (lesson, question, utterance, mode); assigned when stored. */
    val attemptNumber: Int,
) {
    val requestId: String get() = answer.requestId
    val lessonId: String get() = answer.lessonId
    val questionId: String? get() = answer.questionId
    val correct: Boolean? get() = answer.correct

    val kind: ListeningAttemptKind
        get() = when {
            answer.assistance.usedHelp -> ListeningAttemptKind.AFTER_HELP
            attemptNumber == 1 -> ListeningAttemptKind.FIRST_TRY
            else -> ListeningAttemptKind.RETRY
        }
}

/** Result of [com.n3sensei.app.domain.repository.ListeningProgressRepository.recordAttempt]. */
sealed interface RecordListeningAttemptResult {
    data class Recorded(val attempt: ListeningAttempt) : RecordListeningAttemptResult

    /** An attempt with this request id exists: nothing written. */
    data class Duplicate(val existing: ListeningAttempt) : RecordListeningAttemptResult

    /** The session slot already holds another answer (or is unavailable): nothing written. */
    data object SlotNotPending : RecordListeningAttemptResult
}

/** Answered / correct counts. */
data class ListeningTally(val answered: Int, val correct: Int) {
    val accuracy: Double? get() = if (answered == 0) null else correct.toDouble() / answered

    companion object {
        val EMPTY = ListeningTally(0, 0)
    }
}

/** Results split by [ListeningAttemptKind], plus the subset taken in exam conditions. */
data class ListeningResultSummary(
    val firstTry: ListeningTally,
    val afterHelp: ListeningTally,
    val retry: ListeningTally,
    /** First tries heard once at 1.0x (a subset of [firstTry]). */
    val examConditions: ListeningTally,
)

data class ListeningSessionSlot(
    val position: Int,
    val lessonId: String,
    val questionId: String?,
    val utteranceIndex: Int?,
    /** Request id of the answer to this slot, fixed when the session is planned (resume-safe). */
    val requestId: String,
    /** The lesson's content hash when planned; a different hash on resume makes the slot UNAVAILABLE. */
    val contentHash: String,
    val state: ListeningSlotState,
)

/** A practice session with its frozen queue. */
data class ListeningSession(
    val id: String,
    val mode: ListeningMode,
    /** Set when the session practises one question type. */
    val questionType: ListeningQuestionType?,
    val status: ListeningSessionStatus,
    val startedAt: Instant,
    val lastActivityAt: Instant,
    val completedAt: Instant?,
    /** Session options (e.g. "examConditions" -> "true"), kept as strings. */
    val options: Map<String, String>,
    val slots: List<ListeningSessionSlot>,
) {
    val answeredCount: Int get() = slots.count { it.state == ListeningSlotState.ANSWERED }
    val nextPendingSlot: ListeningSessionSlot? get() = slots.firstOrNull { it.state == ListeningSlotState.PENDING }
}

/** Review schedule of a lesson in one mode (written by the listening scheduler, M6). */
data class ListeningLessonState(
    val lessonId: String,
    val mode: ListeningMode,
    val stepIndex: Int,
    val dueAt: Instant?,
    val lastScore: Double,
    val attempts: Int,
    val lapses: Int,
    val updatedAt: Instant,
)

/** Estimated ability on one skill. [rating] is a logit (0 = average N3 item); a cache recomputable from attempts. */
data class ListeningSkillEstimate(
    val skill: ListeningSkill,
    val rating: Double,
    val attempts: Int,
    val correct: Int,
    val updatedAt: Instant?,
) {
    companion object {
        fun initial(skill: ListeningSkill) = ListeningSkillEstimate(skill, rating = 0.0, attempts = 0, correct = 0, updatedAt = null)
    }
}

/** The learner's listening profile: one estimate per [ListeningSkill] (missing skills start at the initial estimate). */
data class ListeningSkillProfile(val estimates: Map<ListeningSkill, ListeningSkillEstimate>) {
    fun estimate(skill: ListeningSkill): ListeningSkillEstimate = estimates[skill] ?: ListeningSkillEstimate.initial(skill)

    val all: List<ListeningSkillEstimate> get() = ListeningSkill.entries.map(::estimate)

    /** Skills with at least one attempt, weakest first. */
    val weakest: List<ListeningSkillEstimate> get() = all.filter { it.attempts > 0 }.sortedBy { it.rating }
}
