package com.n3sensei.app.domain.listening.skill

import com.n3sensei.app.domain.listening.ListeningAttempt
import com.n3sensei.app.domain.listening.ListeningLesson
import com.n3sensei.app.domain.listening.ListeningMode
import com.n3sensei.app.domain.listening.ListeningSkill
import java.time.Instant

/** One step of a skill's score evolution: the state after an answer. */
data class SkillPoint(
    val skill: ListeningSkill,
    val requestId: String,
    val at: Instant,
    val mastery: Double,
    val evidence: Double,
    val score: Double,
    val assisted: Boolean,
)

/** The learner's eight skills and how they evolved, as computed by one model version. */
data class SkillProfile(
    val modelVersion: String,
    val skills: Map<ListeningSkill, SkillState>,
    val history: List<SkillPoint>,
    /** Answers the profile was computed from (to know when to recompute). */
    val sourceAttempts: Int,
) {
    fun state(skill: ListeningSkill): SkillState = skills[skill] ?: SkillState(skill, EmaSkillModel.PRIOR)

    /** Skills with enough evidence, weakest first. */
    val weakest: List<SkillState>
        get() = ListeningSkill.entries.map(::state).filter { it.band != MasteryBand.INSUFFICIENT_DATA }.sortedBy { it.mastery }

    companion object {
        fun empty(model: SkillModel = EmaSkillModel()) = SkillProfile(model.version, ListeningSkill.entries.associateWith(model::initial), emptyList(), 0)
    }
}

/**
 * Replays every graded answer, in time order, through a [SkillModel]. Pure: the profile is a function of
 * the immutable answer history, so it can be recomputed whenever the formula or the model changes.
 */
class SkillTrackingEngine(private val model: SkillModel = EmaSkillModel()) {

    /** The observations one answer produces (one per skill it says something about). */
    fun observe(e: SkillEvidence, previousAttempts: Int): List<SkillObservation> =
        SkillWeights.of(e).map { (skill, weight) ->
            val (score, steps) = SkillScoring.score(e, skill)
            SkillObservation(
                requestId = e.requestId, skill = skill, at = e.at, skillWeight = weight,
                repeatFactor = SkillScoring.repeatFactor(previousAttempts), score = score, steps = steps,
                result = if (e.timedOut) 0.0 else e.result.coerceIn(0.0, 1.0), difficulty = e.difficulty,
                assisted = e.assisted, firstAttempt = previousAttempts == 0,
            )
        }

    fun replay(evidence: List<SkillEvidence>, sourceAttempts: Int = evidence.size): SkillProfile {
        val states = ListeningSkill.entries.associateWith(model::initial).toMutableMap()
        val seen = mutableMapOf<String, Int>()
        val history = mutableListOf<SkillPoint>()
        for (e in evidence.sortedWith(compareBy({ it.at }, { it.requestId }))) {
            val previous = seen[e.itemKey] ?: 0
            seen[e.itemKey] = previous + 1
            for (o in observe(e, previous)) {
                val next = model.update(states.getValue(o.skill), o)
                states[o.skill] = next
                history += SkillPoint(o.skill, o.requestId, o.at, next.mastery, next.evidence, o.score, o.assisted)
            }
        }
        return SkillProfile(model.version, states, history, sourceAttempts)
    }
}

/** Builds [SkillEvidence] from stored attempts and the lessons they answered. */
object SkillEvidenceBuilder {

    /**
     * Null when the answer is not graded (self-rated chunk) or its lesson is gone (its skills and
     * difficulty are unknown). [dictationListening]: the listening accuracy of a dictation (spelling
     * mistakes do not count against listening skills). [timed]: the response time is meaningful.
     */
    fun of(attempt: ListeningAttempt, lesson: ListeningLesson?, dictationListening: Double? = null, timed: Boolean = false): SkillEvidence? {
        val a = attempt.answer
        val l = lesson ?: return null
        val result = when {
            a.mode == ListeningMode.DICTATION -> dictationListening ?: a.score
            a.correct == null -> return null
            a.correct -> 1.0
            else -> 0.0
        }
        val question = l.questions.firstOrNull { it.id == a.questionId }
        return SkillEvidence(
            requestId = a.requestId,
            itemKey = listOf(a.lessonId, a.questionId.orEmpty(), a.utteranceIndex?.toString().orEmpty()).joinToString("|"),
            at = a.completedAt,
            mode = a.mode,
            questionType = a.questionType,
            difficulty = l.difficulty,
            questionSkills = question?.skillTags.orEmpty(),
            lessonSkills = l.skillTags,
            result = result,
            listenCount = a.assistance.listenCount,
            playbackSpeed = a.assistance.playbackSpeed,
            transcriptShown = a.assistance.transcriptShown,
            hintsUsed = a.assistance.hintsUsed,
            responseTimeMs = a.responseTimeMs,
            timed = timed,
            timedOut = a.mode == ListeningMode.QUICK_RESPONSE && a.selectedOptionId == null,
        )
    }
}
