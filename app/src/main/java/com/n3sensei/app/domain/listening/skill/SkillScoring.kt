package com.n3sensei.app.domain.listening.skill

import com.n3sensei.app.domain.listening.ListeningMode
import com.n3sensei.app.domain.listening.ListeningQuestionType
import com.n3sensei.app.domain.listening.ListeningSkill

/**
 * How strongly an answer is evidence for a skill. Not every tagged skill is assessed equally:
 * - the skill the question type is built to test (問題1 課題理解 → information retention…): 1.0;
 * - another skill the question names: 0.6;
 * - a skill only the lesson names (not the question): 0.3;
 * - anything else: 0 (no update).
 * Modes without a JLPT question scale these down (dictation, chunk drills test narrower things).
 */
object SkillWeights {
    const val PRIMARY = 1.0
    const val QUESTION_TAG = 0.6
    const val LESSON_TAG = 0.3

    /** Processing speed of a quick response where the time is not measured (beginner): weak evidence. */
    const val UNTIMED_SPEED = 0.3

    /** The skill each question type is built to test. */
    val primary: Map<ListeningQuestionType, Set<ListeningSkill>> = mapOf(
        ListeningQuestionType.TASK_BASED to setOf(ListeningSkill.INFORMATION_RETENTION),
        ListeningQuestionType.POINT_COMPREHENSION to setOf(ListeningSkill.LONG_SENTENCE_COMPREHENSION),
        ListeningQuestionType.SUMMARY_COMPREHENSION to setOf(ListeningSkill.MAIN_IDEA_COMPREHENSION),
        ListeningQuestionType.EXPRESSION to setOf(ListeningSkill.CONVERSATIONAL_RESPONSE),
        ListeningQuestionType.QUICK_RESPONSE to setOf(ListeningSkill.CONVERSATIONAL_RESPONSE),
    )

    /** How much a mode's answers count, relative to a JLPT-format question. */
    fun modeFactor(mode: ListeningMode): Double = when (mode) {
        ListeningMode.EXAM, ListeningMode.QUICK_RESPONSE -> 1.0
        ListeningMode.DICTATION -> 0.6
        ListeningMode.CHUNK -> 0.4
    }

    /** Skills a mode tests by nature, even when the lesson does not tag them. */
    private val modeSkills: Map<ListeningMode, Set<ListeningSkill>> = mapOf(
        ListeningMode.DICTATION to setOf(ListeningSkill.VOCABULARY_RECOGNITION),
        ListeningMode.CHUNK to setOf(ListeningSkill.LONG_SENTENCE_COMPREHENSION),
    )

    /** Skills a mode may update at all (a dictation says nothing about main-idea comprehension). */
    private val modeScope: Map<ListeningMode, Set<ListeningSkill>> = mapOf(
        ListeningMode.DICTATION to setOf(ListeningSkill.VOCABULARY_RECOGNITION, ListeningSkill.GRAMMAR_RECOGNITION, ListeningSkill.REDUCED_SPEECH_RECOGNITION),
        ListeningMode.CHUNK to setOf(ListeningSkill.LONG_SENTENCE_COMPREHENSION, ListeningSkill.GRAMMAR_RECOGNITION, ListeningSkill.REDUCED_SPEECH_RECOGNITION),
    )

    /** Weight of [e] for each skill it says something about (skills with weight 0 are absent). */
    fun of(e: SkillEvidence): Map<ListeningSkill, Double> {
        val scope = modeScope[e.mode]
        val out = mutableMapOf<ListeningSkill, Double>()
        for (skill in ListeningSkill.entries) {
            if (scope != null && skill !in scope) continue
            var w = when {
                e.mode == ListeningMode.EXAM || e.mode == ListeningMode.QUICK_RESPONSE ->
                    when {
                        skill in e.questionSkills && e.questionType != null && skill in primary[e.questionType].orEmpty() -> PRIMARY
                        // A timed quick response is built to test speed too.
                        skill == ListeningSkill.PROCESSING_SPEED && e.mode == ListeningMode.QUICK_RESPONSE && skill in e.questionSkills -> if (e.timed) PRIMARY else UNTIMED_SPEED
                        skill in e.questionSkills -> QUESTION_TAG
                        skill in e.lessonSkills -> LESSON_TAG
                        else -> 0.0
                    }
                skill in modeSkills[e.mode].orEmpty() -> PRIMARY
                skill in e.questionSkills -> QUESTION_TAG
                skill in e.lessonSkills -> QUESTION_TAG
                else -> 0.0
            }
            w *= modeFactor(e.mode)
            if (w > 0) out[skill] = w
        }
        return out
    }
}

/**
 * The observation score of one answer for one skill (0..1), built in explicit steps ([ScoreStep]):
 *
 * 1. the result at the item's difficulty: a right answer is worth 0.70 on the easiest items up to 1.00
 *    on the hardest; a wrong one 0.00 on the easiest up to 0.30 on the hardest (missing a hard item says
 *    less about a weakness than missing an easy one). Partial results (dictation) interpolate;
 * 2. easier conditions lower a right answer: −0.10 per extra listen (at most −0.30), −0.15 when played
 *    slower than 1.0x; transcript −0.40, hints −0.15 each (at most −0.30). Help never makes a wrong
 *    answer worse, and a right answer never falls below the wrong value;
 * 3. processing speed only, when the response time means something: a right answer within
 *    [QUICK_MS] +0.05, slower than [SLOW_MS] −0.10; a timeout is a wrong answer.
 */
object SkillScoring {
    const val CORRECT_AT = 0.5
    const val QUICK_MS = 3_000L
    const val SLOW_MS = 6_000L

    fun rightValue(difficulty: Int): Double = 0.70 + 0.075 * (difficulty.coerceIn(1, 5) - 1)
    fun wrongValue(difficulty: Int): Double = 0.075 * (difficulty.coerceIn(1, 5) - 1)

    /** Retries count less: they mostly show memory of the answer. */
    fun repeatFactor(previousAttempts: Int): Double = when {
        previousAttempts <= 0 -> 1.0
        previousAttempts == 1 -> 0.5
        else -> 0.25
    }

    fun score(e: SkillEvidence, skill: ListeningSkill): Pair<Double, List<ScoreStep>> {
        val steps = mutableListOf<ScoreStep>()
        val result = if (e.timedOut) 0.0 else e.result.coerceIn(0.0, 1.0)
        val wrong = wrongValue(e.difficulty)
        val right = rightValue(e.difficulty)
        var s = wrong + (right - wrong) * result
        steps += ScoreStep(ScoreFactor.RESULT_AT_DIFFICULTY, s)
        if (e.timedOut) steps += ScoreStep(ScoreFactor.TIMED_OUT, 0.0)
        // Help only discounts what was achieved above the wrong value.
        fun discount(factor: ScoreFactor, amount: Double) {
            if (amount <= 0) return
            val d = minOf(amount, s - wrong).coerceAtLeast(0.0)
            if (d > 0) {
                s -= d
                steps += ScoreStep(factor, -d)
            }
        }
        discount(ScoreFactor.EXTRA_LISTENS, (0.10 * (e.listenCount - 1)).coerceIn(0.0, 0.30))
        if (e.playbackSpeed < 1.0f) discount(ScoreFactor.SLOWER_SPEED, 0.15)
        if (e.transcriptShown) discount(ScoreFactor.TRANSCRIPT, 0.40)
        discount(ScoreFactor.HINTS, (0.15 * e.hintsUsed).coerceIn(0.0, 0.30))
        if (skill == ListeningSkill.PROCESSING_SPEED && e.timed && !e.timedOut && e.correct) {
            val t = e.responseTimeMs
            if (t != null && t <= QUICK_MS) {
                val up = minOf(0.05, 1.0 - s)
                if (up > 0) { s += up; steps += ScoreStep(ScoreFactor.QUICK_ANSWER, up) }
            } else if (t != null && t > SLOW_MS) {
                discount(ScoreFactor.SLOW_ANSWER, 0.10)
            }
        }
        return s.coerceIn(0.0, 1.0) to steps
    }
}
