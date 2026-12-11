package com.n3sensei.app.domain.listening.skill

import com.n3sensei.app.domain.listening.ListeningAnswer
import com.n3sensei.app.domain.listening.ListeningAssistance
import com.n3sensei.app.domain.listening.ListeningAttempt
import com.n3sensei.app.domain.listening.ListeningMode
import com.n3sensei.app.domain.listening.ListeningQuestionType
import com.n3sensei.app.domain.listening.ListeningSkill
import com.n3sensei.app.domain.listening.ListeningSkill.CONVERSATIONAL_RESPONSE
import com.n3sensei.app.domain.listening.ListeningSkill.GRAMMAR_RECOGNITION
import com.n3sensei.app.domain.listening.ListeningSkill.INFORMATION_RETENTION
import com.n3sensei.app.domain.listening.ListeningSkill.MAIN_IDEA_COMPREHENSION
import com.n3sensei.app.domain.listening.ListeningSkill.PROCESSING_SPEED
import com.n3sensei.app.domain.listening.ListeningSkill.VOCABULARY_RECOGNITION
import com.n3sensei.app.domain.listening.ListeningTestData
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class SkillTrackingEngineTest {

    private val engine = SkillTrackingEngine()
    private val t0: Instant = Instant.parse("2026-12-01T00:00:00Z")
    private var n = 0

    /** A 課題理解 answer: INFORMATION_RETENTION is its primary skill; VOCABULARY tagged on the question. */
    private fun task(
        correct: Boolean = true, item: String = "item${n}", difficulty: Int = 3, listens: Int = 1, speed: Float = 1.0f,
        transcript: Boolean = false, hints: Int = 0, lessonOnly: Set<ListeningSkill> = setOf(GRAMMAR_RECOGNITION),
    ) = SkillEvidence(
        requestId = "r${n++}", itemKey = item, at = t0.plusSeconds(60L * n), mode = ListeningMode.EXAM,
        questionType = ListeningQuestionType.TASK_BASED, difficulty = difficulty,
        questionSkills = setOf(INFORMATION_RETENTION, VOCABULARY_RECOGNITION), lessonSkills = setOf(INFORMATION_RETENTION, VOCABULARY_RECOGNITION) + lessonOnly,
        result = if (correct) 1.0 else 0.0, listenCount = listens, playbackSpeed = speed, transcriptShown = transcript, hintsUsed = hints,
    )

    private fun quick(correct: Boolean = true, timed: Boolean = true, ms: Long? = 2_000, timedOut: Boolean = false) = SkillEvidence(
        requestId = "q${n++}", itemKey = "quick${n}", at = t0.plusSeconds(60L * n), mode = ListeningMode.QUICK_RESPONSE,
        questionType = ListeningQuestionType.QUICK_RESPONSE, difficulty = 3, questionSkills = setOf(CONVERSATIONAL_RESPONSE, PROCESSING_SPEED),
        lessonSkills = setOf(CONVERSATIONAL_RESPONSE, PROCESSING_SPEED), result = if (correct) 1.0 else 0.0, responseTimeMs = ms, timed = timed, timedOut = timedOut,
    )

    private fun SkillProfile.of(skill: ListeningSkill) = state(skill)

    // ---- Cold start ----

    @Test
    fun aNewLearner_isNotEnoughData_atAReasonablePrior_notLow() {
        val empty = engine.replay(emptyList())
        ListeningSkill.entries.forEach { s ->
            val st = empty.of(s)
            assertEquals(EmaSkillModel.PRIOR, st.mastery, 0.0)
            assertEquals(MasteryBand.INSUFFICIENT_DATA, st.band)
            assertEquals(EvidenceLevel.NONE, st.confidence)
            assertNull(st.firstAttemptAccuracy)
            assertNull(st.recentPerformance)
            assertNull(st.lastPracticedAt)
        }
        assertTrue(empty.history.isEmpty())
        assertTrue(empty.weakest.isEmpty())
        // One wrong answer moves the score but says nothing definite yet.
        val one = engine.replay(listOf(task(correct = false))).of(INFORMATION_RETENTION)
        assertEquals((EmaSkillModel.PRIOR + SkillScoring.wrongValue(3)) / 2, one.mastery, 1e-9) // α = 1 / (0 + 2)
        assertEquals(MasteryBand.INSUFFICIENT_DATA, one.band)
    }

    // ---- Right and wrong ----

    @Test
    fun rightAnswers_raiseMastery_wrongOnes_lowerIt_andTheBandFollowsTheEvidence() {
        val right = engine.replay(List(10) { task() }).of(INFORMATION_RETENTION)
        assertTrue(right.mastery > EmaSkillModel.PRIOR)
        // Right at difficulty 3 scores 0.85; the prior (2 × 0.6) still weighs: (1.2 + 8 × 0.85) / 10, then α = 0.1.
        assertTrue(right.mastery in 0.8..0.85)
        assertEquals(MasteryBand.STRONG, right.band)
        assertEquals(EvidenceLevel.HIGH, right.confidence)
        assertEquals(1.0, right.firstAttemptAccuracy!!, 0.0)
        val wrong = engine.replay(List(10) { task(correct = false) }).of(INFORMATION_RETENTION)
        assertTrue(wrong.mastery < EmaSkillModel.PRIOR)
        assertEquals(MasteryBand.EMERGING, wrong.band)
        assertEquals(0.0, wrong.firstAttemptAccuracy!!, 0.0)
        assertEquals(10, wrong.observations)
    }

    @Test
    fun difficulty_weighsTheResult() {
        // A hard item: right is worth more, wrong costs less.
        assertTrue(SkillScoring.rightValue(5) > SkillScoring.rightValue(1))
        assertTrue(SkillScoring.wrongValue(5) > SkillScoring.wrongValue(1))
        val missedHard = engine.replay(listOf(task(correct = false, difficulty = 5))).of(INFORMATION_RETENTION).mastery
        val missedEasy = engine.replay(listOf(task(correct = false, difficulty = 1))).of(INFORMATION_RETENTION).mastery
        assertTrue(missedHard > missedEasy)
        val dist = engine.replay(listOf(task(difficulty = 1), task(difficulty = 5), task(difficulty = 5))).of(INFORMATION_RETENTION).difficultyCounts
        assertEquals(listOf(1, 0, 0, 0, 2), dist)
    }

    // ---- Help ----

    @Test
    fun transcriptOrHints_goToAssistedPerformance_notIndependentMastery() {
        val independent = engine.replay(listOf(task())).of(INFORMATION_RETENTION)
        val assisted = engine.replay(listOf(task(transcript = true), task(hints = 1, correct = false))).of(INFORMATION_RETENTION)
        assertEquals(EmaSkillModel.PRIOR, assisted.mastery, 0.0)
        assertEquals(0.0, assisted.evidence, 0.0)
        assertEquals(2, assisted.assistedObservations)
        assertEquals(0.5, assisted.assistedPerformance!!, 0.0)
        assertEquals(2, assisted.observations)
        assertTrue(independent.mastery > assisted.mastery)
        assertNull(independent.assistedPerformance)
    }

    @Test
    fun easierConditions_lowerARightAnswer_neverAWrongOne() {
        val clean = SkillScoring.score(task(), INFORMATION_RETENTION).first
        val (helped, steps) = SkillScoring.score(task(listens = 3, speed = 0.75f), INFORMATION_RETENTION)
        assertEquals(clean - 0.20 - 0.15, helped, 1e-9)
        assertEquals(listOf(ScoreFactor.RESULT_AT_DIFFICULTY, ScoreFactor.EXTRA_LISTENS, ScoreFactor.SLOWER_SPEED), steps.map { it.factor })
        // Capped: ten listens cost no more than three extra.
        assertEquals(clean - 0.30, SkillScoring.score(task(listens = 10), INFORMATION_RETENTION).first, 1e-9)
        // Everything at once never goes below the wrong value; a wrong answer with help is just wrong.
        assertEquals(SkillScoring.wrongValue(3), SkillScoring.score(task(listens = 9, speed = 0.5f, transcript = true, hints = 4), INFORMATION_RETENTION).first, 1e-9)
        assertEquals(SkillScoring.wrongValue(3), SkillScoring.score(task(correct = false, listens = 4, speed = 0.5f), INFORMATION_RETENTION).first, 1e-9)
        // Replays still count as independent (lower score), unlike the transcript.
        val replayed = engine.replay(listOf(task(listens = 3))).of(INFORMATION_RETENTION)
        assertTrue(replayed.evidence > 0)
        assertTrue(replayed.mastery < engine.replay(listOf(task())).of(INFORMATION_RETENTION).mastery)
    }

    // ---- Several skills ----

    @Test
    fun taggedSkills_areNotAllAssessedEqually() {
        val e = task(lessonOnly = setOf(GRAMMAR_RECOGNITION))
        val weights = SkillWeights.of(e)
        assertEquals(SkillWeights.PRIMARY, weights.getValue(INFORMATION_RETENTION), 0.0)
        assertEquals(SkillWeights.QUESTION_TAG, weights.getValue(VOCABULARY_RECOGNITION), 0.0)
        assertEquals(SkillWeights.LESSON_TAG, weights.getValue(GRAMMAR_RECOGNITION), 0.0)
        assertFalse(MAIN_IDEA_COMPREHENSION in weights)
        val p = engine.replay(List(3) { task(lessonOnly = setOf(GRAMMAR_RECOGNITION)) })
        val primary = p.of(INFORMATION_RETENTION)
        val tagged = p.of(VOCABULARY_RECOGNITION)
        val lessonTag = p.of(GRAMMAR_RECOGNITION)
        assertTrue(primary.mastery > tagged.mastery && tagged.mastery > lessonTag.mastery && lessonTag.mastery > EmaSkillModel.PRIOR)
        assertEquals(3.0, primary.evidence, 1e-9)
        assertEquals(0.9, lessonTag.evidence, 1e-9)
        // Untouched skills stay at the prior, unknown.
        assertEquals(MasteryBand.INSUFFICIENT_DATA, p.of(MAIN_IDEA_COMPREHENSION).band)
        assertEquals(0, p.of(MAIN_IDEA_COMPREHENSION).observations)
    }

    @Test
    fun processingSpeed_usesTheTimeOnlyWhenItMeansSomething_andNeverRewardsAFastWrongAnswer() {
        val fast = SkillScoring.score(quick(ms = 1_200), PROCESSING_SPEED)
        assertEquals(ScoreFactor.QUICK_ANSWER, fast.second.last().factor)
        assertEquals(SkillScoring.rightValue(3) + 0.05, fast.first, 1e-9)
        assertEquals(SkillScoring.rightValue(3) - 0.10, SkillScoring.score(quick(ms = 8_000), PROCESSING_SPEED).first, 1e-9)
        // The bonus is for speed only, not for the conversational skill.
        assertEquals(SkillScoring.rightValue(3), SkillScoring.score(quick(ms = 1_200), CONVERSATIONAL_RESPONSE).first, 1e-9)
        assertEquals(SkillScoring.wrongValue(3), SkillScoring.score(quick(correct = false, ms = 300), PROCESSING_SPEED).first, 1e-9)
        assertEquals(SkillScoring.wrongValue(3), SkillScoring.score(quick(correct = true, timedOut = true, ms = 7_000), PROCESSING_SPEED).first, 1e-9)
        // Untimed (beginner): no time effect, weak evidence for speed.
        assertEquals(SkillScoring.rightValue(3), SkillScoring.score(quick(timed = false, ms = 500), PROCESSING_SPEED).first, 1e-9)
        assertEquals(SkillWeights.UNTIMED_SPEED, SkillWeights.of(quick(timed = false)).getValue(PROCESSING_SPEED), 0.0)
        assertEquals(SkillWeights.PRIMARY, SkillWeights.of(quick()).getValue(PROCESSING_SPEED), 0.0)
        // Many fast wrong answers: speed goes down, not up.
        assertTrue(engine.replay(List(10) { quick(correct = false, ms = 400) }).of(PROCESSING_SPEED).mastery < EmaSkillModel.PRIOR)
    }

    // ---- Retries ----

    @Test
    fun redoingTheSameItem_movesTheScoreLittle() {
        val sameItem = engine.replay(List(10) { task(item = "same") }).of(INFORMATION_RETENTION)
        val newItems = engine.replay(List(10) { task() }).of(INFORMATION_RETENTION)
        assertEquals(1.0 + 0.5 + 8 * 0.25, sameItem.evidence, 1e-9)
        assertTrue(sameItem.mastery < newItems.mastery)
        assertEquals(1, sameItem.firstAttempts)
        assertEquals(10, sameItem.observations)
        // Wrong first, then right on the retries: the first-attempt accuracy keeps the miss.
        val learned = engine.replay(listOf(task(item = "x", correct = false)) + List(5) { task(item = "x") }).of(INFORMATION_RETENTION)
        assertEquals(0.0, learned.firstAttemptAccuracy!!, 0.0)
        assertEquals(listOf(1.0, 0.5, 0.25, 0.25), (0..3).map(SkillScoring::repeatFactor))
        // Retries across modes are retries too (same lesson and question).
        val obs = engine.observe(task(item = "x"), previousAttempts = 1).single { it.skill == INFORMATION_RETENTION }
        assertEquals(0.5, obs.evidence, 0.0)
        assertFalse(obs.firstAttempt)
    }

    // ---- Boundaries ----

    @Test
    fun boundaries_areClamped() {
        assertEquals(SkillScoring.rightValue(1), SkillScoring.rightValue(-3), 0.0)
        assertEquals(1.0, SkillScoring.rightValue(99), 1e-9)
        assertEquals(0.0, SkillScoring.wrongValue(0), 0.0)
        val odd = task().copy(result = 7.0, listenCount = 0, difficulty = 12)
        val (score, _) = SkillScoring.score(odd, INFORMATION_RETENTION)
        assertEquals(1.0, score, 1e-9)
        assertEquals(listOf(0, 0, 0, 0, 1), engine.replay(listOf(odd)).of(INFORMATION_RETENTION).difficultyCounts)
        assertEquals(0.0, SkillScoring.score(task().copy(result = -2.0, difficulty = 1), INFORMATION_RETENTION).first, 0.0)
        // α stays in 0..1 and never below the floor once there is a lot of evidence.
        assertEquals(0.5, EmaSkillModel.alpha(0.0, 1.0), 0.0)
        assertEquals(EmaSkillModel.MIN_ALPHA, EmaSkillModel.alpha(1_000.0, 1.0), 0.0)
        assertEquals(0.5, EmaSkillModel.alpha(0.0, 3.0), 0.0) // weight above 1 counts as 1
        assertEquals(0.0, EmaSkillModel.alpha(0.0, -1.0), 0.0)
        // Hundreds of answers: the score stays in 0..1 and settles near the observation score.
        val many = engine.replay(List(300) { task(correct = false, difficulty = 1) }).of(INFORMATION_RETENTION)
        assertTrue(many.mastery in 0.0..0.01)
        assertEquals(EmaSkillModel.RECENT, many.recent.size)
        assertEquals(0.0, many.recentPerformance!!, 0.0)
        // Partial results (dictation-like) interpolate.
        assertEquals((SkillScoring.wrongValue(3) + SkillScoring.rightValue(3)) / 2, SkillScoring.score(task().copy(result = 0.5), INFORMATION_RETENTION).first, 1e-9)
    }

    @Test
    fun bands_needEvidence_beforeSayingAnything() {
        assertEquals(MasteryBand.INSUFFICIENT_DATA, MasteryBand.of(0.1, EvidenceLevel.LOW))
        assertEquals(MasteryBand.EMERGING, MasteryBand.of(0.1, EvidenceLevel.MEDIUM))
        assertEquals(MasteryBand.DEVELOPING, MasteryBand.of(0.5, EvidenceLevel.MEDIUM))
        assertEquals(MasteryBand.SOLID, MasteryBand.of(0.7, EvidenceLevel.HIGH))
        assertEquals(MasteryBand.STRONG, MasteryBand.of(0.9, EvidenceLevel.HIGH))
        assertEquals(EvidenceLevel.NONE, EvidenceLevel.of(0.99))
        assertEquals(EvidenceLevel.MEDIUM, EvidenceLevel.of(3.0))
    }

    // ---- Evolution ----

    @Test
    fun theScoreEvolution_isKept_inAnswerOrder() {
        val answers = listOf(task(), task(correct = false), task(transcript = true), task())
        val p = engine.replay(answers.reversed()) // input order does not matter: time order does
        val points = p.history.filter { it.skill == INFORMATION_RETENTION }
        assertEquals(answers.map { it.requestId }, points.map { it.requestId })
        assertEquals(points.last().mastery, p.of(INFORMATION_RETENTION).mastery, 0.0)
        assertTrue(points[1].mastery < points[0].mastery)
        assertTrue(points[2].assisted)
        assertEquals(points[1].mastery, points[2].mastery, 0.0) // assisted: unchanged
        assertEquals(answers.last().at, p.of(INFORMATION_RETENTION).lastPracticedAt)
        assertEquals(EmaSkillModel.VERSION, p.modelVersion)
        // Deterministic: the same answers give the same profile.
        assertEquals(p, engine.replay(answers))
    }

    // ---- From stored attempts ----

    private fun attempt(mode: ListeningMode, correct: Boolean?, option: String? = "1", score: Double = 1.0, questionId: String? = "a-q1") = ListeningAttempt(
        ListeningAnswer(
            "req", null, null, "a", questionId, null, 1, "h", ListeningQuestionType.TASK_BASED, mode, option, null, correct,
            score, ListeningAssistance(2, 1.0f, false, 0), 1_000, t0, t0,
        ),
        1,
    )

    @Test
    fun evidence_isBuiltFromStoredAnswers() {
        val lesson = ListeningTestData.lesson("a", ListeningQuestionType.TASK_BASED)
        val e = SkillEvidenceBuilder.of(attempt(ListeningMode.EXAM, true), lesson)!!
        assertEquals(1.0, e.result, 0.0)
        assertEquals(2, e.listenCount)
        assertEquals(lesson.questions[0].skillTags, e.questionSkills)
        assertEquals("a|a-q1|", e.itemKey)
        // Dictation: the listening accuracy (spelling does not count against listening).
        assertEquals(0.9, SkillEvidenceBuilder.of(attempt(ListeningMode.DICTATION, false, score = 0.6, questionId = "dictation:d1"), lesson, dictationListening = 0.9)!!.result, 0.0)
        assertEquals(0.6, SkillEvidenceBuilder.of(attempt(ListeningMode.DICTATION, false, score = 0.6, questionId = "dictation:d1"), lesson)!!.result, 0.0)
        // Not graded (self-rated chunk) or lesson gone: nothing to learn from.
        assertNull(SkillEvidenceBuilder.of(attempt(ListeningMode.CHUNK, null), lesson))
        assertNull(SkillEvidenceBuilder.of(attempt(ListeningMode.EXAM, true), null))
        // A quick response without an option ran out of time.
        assertTrue(SkillEvidenceBuilder.of(attempt(ListeningMode.QUICK_RESPONSE, false, option = null), lesson, timed = true)!!.timedOut)
        // Dictation only updates the skills it can show.
        val d = SkillEvidenceBuilder.of(attempt(ListeningMode.DICTATION, false, score = 1.0, questionId = "dictation:d1"), lesson)!!
        assertEquals(setOf(VOCABULARY_RECOGNITION), SkillWeights.of(d).keys)
        assertEquals(0.6, SkillWeights.of(d).getValue(VOCABULARY_RECOGNITION), 1e-9)
    }
}
