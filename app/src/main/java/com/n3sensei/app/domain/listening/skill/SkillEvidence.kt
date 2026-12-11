package com.n3sensei.app.domain.listening.skill

import com.n3sensei.app.domain.listening.ListeningMode
import com.n3sensei.app.domain.listening.ListeningQuestionType
import com.n3sensei.app.domain.listening.ListeningSkill
import java.time.Instant

/**
 * One graded answer, with what the skill tracker needs to know about it. Built from a stored attempt and
 * the lesson it answered (see [SkillEvidenceBuilder]); free of Android, Room and UI, so the tracker can be
 * replayed, tested and replaced (BKT, IRT) without touching the rest of the app.
 */
data class SkillEvidence(
    val requestId: String,
    /** The item answered: a repeat of the same key is a retry (lesson + question or utterance). */
    val itemKey: String,
    val at: Instant,
    val mode: ListeningMode,
    /** Null for modes without a JLPT question type (never for stored attempts today). */
    val questionType: ListeningQuestionType?,
    /** 1..5 (the lesson's). */
    val difficulty: Int,
    /** Skills the question itself is tagged with (strongest evidence). */
    val questionSkills: Set<ListeningSkill>,
    /** Skills of the whole lesson (weaker evidence when the question does not name them). */
    val lessonSkills: Set<ListeningSkill>,
    /** 0..1: 1/0 for a choice; the listening accuracy for dictation. */
    val result: Double,
    val listenCount: Int = 1,
    val playbackSpeed: Float = 1.0f,
    val transcriptShown: Boolean = false,
    val hintsUsed: Int = 0,
    /** Measured from the end of the audio (or last option); used only when [timed]. */
    val responseTimeMs: Long? = null,
    /** The response time means something here (quick-response STANDARD / CHALLENGE). */
    val timed: Boolean = false,
    /** The time limit ran out (no answer). */
    val timedOut: Boolean = false,
) {
    /** Transcript or hint: the answer shows assisted performance, not independent mastery. */
    val assisted: Boolean get() = transcriptShown || hintsUsed > 0
    val correct: Boolean get() = result >= SkillScoring.CORRECT_AT
}

/** Why an observation score is what it is: each step is shown and tested. */
enum class ScoreFactor {
    /** Starting value: correct (or wrong) at this difficulty. */
    RESULT_AT_DIFFICULTY,
    EXTRA_LISTENS,
    SLOWER_SPEED,
    TRANSCRIPT,
    HINTS,
    QUICK_ANSWER,
    SLOW_ANSWER,
    TIMED_OUT,
}

data class ScoreStep(val factor: ScoreFactor, val delta: Double)

/** What one answer says about one skill. */
data class SkillObservation(
    val requestId: String,
    val skill: ListeningSkill,
    val at: Instant,
    /** 0..1: how much the answer is about this skill ([SkillWeights]). */
    val skillWeight: Double,
    /** 1 for the first attempt at the item, less for retries ([SkillScoring.repeatFactor]). */
    val repeatFactor: Double,
    /** 0..1: the observation score fed to the model. */
    val score: Double,
    /** How [score] was built. */
    val steps: List<ScoreStep>,
    /** The raw result (0..1), for accuracies. */
    val result: Double,
    val difficulty: Int,
    val assisted: Boolean,
    val firstAttempt: Boolean,
) {
    /** Weight of this observation in the update: skill weight × repeat factor. */
    val evidence: Double get() = skillWeight * repeatFactor
}
