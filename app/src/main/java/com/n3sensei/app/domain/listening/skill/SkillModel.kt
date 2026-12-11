package com.n3sensei.app.domain.listening.skill

import com.n3sensei.app.domain.listening.ListeningSkill
import java.time.Instant
import kotlin.math.max

/**
 * The tracked state of one skill. [mastery] is a 0..1 score of INDEPENDENT performance (answers without
 * transcript or hints); assisted answers are kept apart. It is not a calibrated probability: show it as a
 * [MasteryBand], never as "x % chance".
 */
data class SkillState(
    val skill: ListeningSkill,
    /** Independent mastery; starts at the prior ([EmaSkillModel.PRIOR]). */
    val mastery: Double,
    /** Sum of the weights of the independent observations behind [mastery] (evidence strength). */
    val evidence: Double = 0.0,
    /** Answers that updated this skill (independent + assisted). */
    val observations: Int = 0,
    /** First attempts at an item, and how many were right (independent or not). */
    val firstAttempts: Int = 0,
    val firstCorrect: Int = 0,
    /** Observation scores of the last independent answers, oldest first (at most [EmaSkillModel.RECENT]). */
    val recent: List<Double> = emptyList(),
    /** Answers per difficulty 1..5 (index 0 = difficulty 1). */
    val difficultyCounts: List<Int> = List(5) { 0 },
    val lastPracticedAt: Instant? = null,
    /** Answers with transcript or hints, and their mean result. */
    val assistedObservations: Int = 0,
    val assistedResultSum: Double = 0.0,
) {
    val firstAttemptAccuracy: Double? get() = if (firstAttempts == 0) null else firstCorrect.toDouble() / firstAttempts
    val recentPerformance: Double? get() = if (recent.isEmpty()) null else recent.average()
    val assistedPerformance: Double? get() = if (assistedObservations == 0) null else assistedResultSum / assistedObservations
    val confidence: EvidenceLevel get() = EvidenceLevel.of(evidence)
    val band: MasteryBand get() = MasteryBand.of(mastery, confidence)
}

/** Evidence strength: how much independent evidence there is (sum of observation weights). */
enum class EvidenceLevel {
    NONE, LOW, MEDIUM, HIGH;

    companion object {
        const val LOW_AT = 1.0
        const val MEDIUM_AT = 3.0
        const val HIGH_AT = 8.0

        fun of(evidence: Double): EvidenceLevel = when {
            evidence >= HIGH_AT -> HIGH
            evidence >= MEDIUM_AT -> MEDIUM
            evidence >= LOW_AT -> LOW
            else -> NONE
        }
    }
}

/**
 * What may be said about a mastery score: a band, and only once there is enough evidence (a new learner
 * is "not enough data", never "weak").
 */
enum class MasteryBand {
    INSUFFICIENT_DATA, EMERGING, DEVELOPING, SOLID, STRONG;

    companion object {
        fun of(mastery: Double, confidence: EvidenceLevel): MasteryBand = when {
            confidence == EvidenceLevel.NONE || confidence == EvidenceLevel.LOW -> INSUFFICIENT_DATA
            mastery < 0.45 -> EMERGING
            mastery < 0.65 -> DEVELOPING
            mastery < 0.80 -> SOLID
            else -> STRONG
        }
    }
}

/**
 * A learner model for one skill: pure and replayable from the stored answers. [EmaSkillModel] is the MVP;
 * Bayesian Knowledge Tracing or IRT can implement this later and the profile is simply recomputed.
 */
interface SkillModel {
    /** Stored with the profile: a different version means the cache is recomputed. */
    val version: String

    fun initial(skill: ListeningSkill): SkillState

    fun update(state: SkillState, o: SkillObservation): SkillState
}

/**
 * Exponential moving average with a prior:
 *
 *     new_mastery = (1 − α) · old_mastery + α · observation_score
 *     α = observation weight × max(1 / (evidence + PRIOR_STRENGTH), MIN_ALPHA)
 *
 * The prior counts as [PRIOR_STRENGTH] observations at [PRIOR] (an average learner of the level), so the
 * first answers move the score gradually instead of jumping to 0 or 1; later the rate settles at
 * [MIN_ALPHA] so recent answers keep mattering. The observation weight (skill weight × repeat factor)
 * keeps weak evidence and retries from moving the score much. Assisted answers (transcript, hints) never
 * change [SkillState.mastery]: they go to the assisted performance.
 */
class EmaSkillModel : SkillModel {
    override val version: String = VERSION

    override fun initial(skill: ListeningSkill) = SkillState(skill, PRIOR)

    override fun update(state: SkillState, o: SkillObservation): SkillState {
        val d = o.difficulty.coerceIn(1, 5) - 1
        val counted = state.copy(
            observations = state.observations + 1,
            firstAttempts = state.firstAttempts + if (o.firstAttempt) 1 else 0,
            firstCorrect = state.firstCorrect + if (o.firstAttempt && o.result >= SkillScoring.CORRECT_AT) 1 else 0,
            difficultyCounts = state.difficultyCounts.mapIndexed { i, n -> if (i == d) n + 1 else n },
            lastPracticedAt = maxOf(state.lastPracticedAt ?: o.at, o.at),
        )
        if (o.assisted) {
            return counted.copy(assistedObservations = counted.assistedObservations + 1, assistedResultSum = counted.assistedResultSum + o.result)
        }
        val alpha = alpha(state.evidence, o.evidence)
        return counted.copy(
            mastery = ((1 - alpha) * state.mastery + alpha * o.score).coerceIn(0.0, 1.0),
            evidence = state.evidence + o.evidence,
            recent = (state.recent + o.score).takeLast(RECENT),
        )
    }

    companion object {
        const val VERSION = "ema-1"
        const val PRIOR = 0.6
        const val PRIOR_STRENGTH = 2.0
        const val MIN_ALPHA = 0.1
        const val RECENT = 10

        fun alpha(evidence: Double, weight: Double): Double =
            (weight.coerceIn(0.0, 1.0) * max(1.0 / (evidence + PRIOR_STRENGTH), MIN_ALPHA)).coerceIn(0.0, 1.0)
    }
}
