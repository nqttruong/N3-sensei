package com.n3sensei.app.domain.listening

import java.time.Instant

// Enum names are stored in Room: never rename an entry.

/**
 * Why the learner felt a question was hard, chosen by the learner after answering. This is
 * self-report evidence: what the learner thinks, not a measured or confirmed weakness.
 */
enum class ListeningDifficultyReason {
    /** Did not know a word. */
    UNKNOWN_WORD,

    /** Did not understand the grammar. */
    GRAMMAR,

    /** Could not make out the sounds. */
    SOUND_RECOGNITION,

    /** Could not process a long sentence in time. */
    LONG_SENTENCE,

    /** Forgot what was heard. */
    MEMORY,

    /** Misled by a distractor option. */
    DISTRACTOR,
}

/** The reasons the learner picked for one answer (the attempt with [requestId]). */
data class ListeningSelfReport(
    val requestId: String,
    val lessonId: String,
    val sessionId: String?,
    val reasons: Set<ListeningDifficultyReason>,
    val reportedAt: Instant,
)

/**
 * The numbers of a finished (or left) session, computed only from what was recorded: no estimate,
 * no inferred weakness.
 */
data class ListeningSessionSummary(
    val slotCount: Int,
    val answered: Int,
    val correct: Int,
    /** Answers that were the learner's first attempt ever at that question. */
    val firstAttempts: Int,
    val firstAttemptsCorrect: Int,
    /** Slots left without an answer (skipped because of unusable content). */
    val skipped: Int,
    /** Slots whose lesson changed or disappeared after planning. */
    val unavailable: Int,
    val transcriptShown: Int,
    val hintsUsed: Int,
    /** Answers heard more than once before answering. */
    val replayed: Int,
    /** Answers heard slower than 1.0x. */
    val slowed: Int,
    /** Foreground time spent on the answered questions (listening + answering), ms. */
    val practiceMs: Long,
    /** Self-reported reasons, counted over the answers (learner's own view). */
    val reasonCounts: Map<ListeningDifficultyReason, Int>,
) {
    val accuracy: Double? get() = if (answered == 0) null else correct.toDouble() / answered
    val firstAttemptAccuracy: Double? get() = if (firstAttempts == 0) null else firstAttemptsCorrect.toDouble() / firstAttempts

    companion object {
        fun of(session: ListeningSession, attempts: List<ListeningAttempt>, reports: List<ListeningSelfReport>): ListeningSessionSummary {
            // One answer per slot (the first stored), as the session records them.
            val answers = attempts.filter { it.answer.slotPosition != null }.groupBy { it.answer.slotPosition }.values.map { list -> list.minBy { it.answer.completedAt } }
            val reported = reports.filter { r -> answers.any { it.requestId == r.requestId } }
            return ListeningSessionSummary(
                slotCount = session.slots.size,
                answered = answers.size,
                correct = answers.count { it.correct == true },
                firstAttempts = answers.count { it.attemptNumber == 1 },
                firstAttemptsCorrect = answers.count { it.attemptNumber == 1 && it.correct == true },
                skipped = session.slots.count { it.state == ListeningSlotState.PENDING },
                unavailable = session.slots.count { it.state == ListeningSlotState.UNAVAILABLE },
                transcriptShown = answers.count { it.answer.assistance.transcriptShown },
                hintsUsed = answers.sumOf { it.answer.assistance.hintsUsed },
                replayed = answers.count { it.answer.assistance.listenCount > 1 },
                slowed = answers.count { it.answer.assistance.playbackSpeed < 1.0f },
                practiceMs = answers.sumOf { it.answer.activeMs ?: it.answer.responseTimeMs ?: 0L },
                reasonCounts = ListeningDifficultyReason.entries.associateWith { r -> reported.count { r in it.reasons } }.filterValues { it > 0 },
            )
        }
    }
}
