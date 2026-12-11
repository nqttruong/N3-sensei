package com.n3sensei.app.domain.listening.diagnosis

import com.n3sensei.app.domain.listening.ListeningDifficultyReason
import com.n3sensei.app.domain.listening.ListeningQuestionType
import com.n3sensei.app.domain.listening.ListeningQuestionType.POINT_COMPREHENSION
import com.n3sensei.app.domain.listening.ListeningQuestionType.QUICK_RESPONSE
import com.n3sensei.app.domain.listening.ListeningQuestionType.SUMMARY_COMPREHENSION
import com.n3sensei.app.domain.listening.ListeningQuestionType.TASK_BASED
import com.n3sensei.app.domain.listening.ListeningSkill
import com.n3sensei.app.domain.listening.chunk.ChunkItem
import com.n3sensei.app.domain.listening.diagnosis.DiagnosisStatus.HYPOTHESIS
import com.n3sensei.app.domain.listening.diagnosis.DiagnosisStatus.INSUFFICIENT_DATA
import com.n3sensei.app.domain.listening.diagnosis.DiagnosisStatus.NOT_INDICATED
import com.n3sensei.app.domain.listening.diagnosis.DiagnosisStatus.UNCLEAR
import com.n3sensei.app.domain.listening.diagnosis.ListeningHypothesis.CONVERSATIONAL_REFLEX
import com.n3sensei.app.domain.listening.diagnosis.ListeningHypothesis.GRAMMAR_GAP
import com.n3sensei.app.domain.listening.diagnosis.ListeningHypothesis.INFORMATION_RETENTION
import com.n3sensei.app.domain.listening.diagnosis.ListeningHypothesis.LONG_SENTENCE
import com.n3sensei.app.domain.listening.diagnosis.ListeningHypothesis.MAIN_IDEA
import com.n3sensei.app.domain.listening.diagnosis.ListeningHypothesis.PROCESSING_SPEED
import com.n3sensei.app.domain.listening.diagnosis.ListeningHypothesis.REDUCED_SPEECH
import com.n3sensei.app.domain.listening.diagnosis.ListeningHypothesis.SOUND_RECOGNITION
import com.n3sensei.app.domain.listening.diagnosis.ListeningHypothesis.VOCABULARY_GAP
import com.n3sensei.app.domain.listening.dictation.DictationErrorType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

/** Simulated learners with different weaknesses: each should raise its own hypothesis, and only that. */
class ListeningDiagnosisEngineTest {

    private fun DiagnosisReport.status(h: ListeningHypothesis) = of(h).status
    private fun DiagnosisReport.confidence(h: ListeningHypothesis) = of(h).confidence
    private fun DiagnosisReport.hypotheses() = diagnoses.filter { it.status == HYPOTHESIS }.map { it.hypothesis }.toSet()

    // ---- Cold start and too little evidence ----

    @Test
    fun aNewLearner_hasNotEnoughDataForEveryHypothesis_butGetsExercisesToStart() {
        val sim = LearnerSim()
        sim.lesson("a", dictations = 2, drills = 1)
        sim.lesson("b", type = SUMMARY_COMPREHENSION)
        val r = sim.report()
        assertTrue(r.diagnoses.all { it.status == INSUFFICIENT_DATA && it.observations == 0 && it.confidence == null })
        assertEquals(listOf(DiagnosticExercise(ExerciseKind.DICTATION, "a", "x1")), r.of(SOUND_RECOGNITION).exercises)
        assertEquals(listOf(DiagnosticExercise(ExerciseKind.EXAM_LESSON, "b")), r.of(MAIN_IDEA).exercises)
        assertTrue(r.active.isEmpty())
    }

    @Test
    fun oneWrongAnswer_neverMakesAHypothesis_evenWithTheLearnersOwnReason() {
        val sim = LearnerSim()
        sim.lesson("a")
        val a = sim.exam("a", right = false, transcript = true)
        sim.report(a, ListeningDifficultyReason.UNKNOWN_WORD, ListeningDifficultyReason.SOUND_RECOGNITION)
        val r = sim.report()
        assertEquals(INSUFFICIENT_DATA, r.status(VOCABULARY_GAP))
        assertEquals(1, r.of(VOCABULARY_GAP).observations)
        assertTrue(r.active.isEmpty())
    }

    @Test
    fun retriesOfTheSameItem_doNotAddEvidence() {
        val sim = LearnerSim()
        sim.lesson("a")
        repeat(6) { sim.exam("a", right = false, transcript = true) }
        val r = sim.report()
        assertEquals(1, r.of(VOCABULARY_GAP).observations)
        assertEquals(INSUFFICIENT_DATA, r.status(VOCABULARY_GAP))
    }

    @Test
    fun answersToLessonsNoLongerInstalled_areSkipped() {
        val sim = LearnerSim()
        (1..5).forEach { sim.lesson("v$it", tags = setOf(ListeningSkill.VOCABULARY_RECOGNITION), drills = 1); sim.chunk("v$it", "d1", ChunkItem.chunk(0), right = false, transcript = true) }
        val input = sim.input().let { it.copy(lessons = it.lessons.filterKeys { k -> k == "v1" }) }
        assertEquals(1, ListeningDiagnosisEngine.diagnose(input).of(VOCABULARY_GAP).observations)
    }

    // ---- Learners with one weakness each ----

    @Test
    fun vocabularyGap_readButNotUnderstood_withTheLearnersReports() {
        val sim = LearnerSim()
        (1..5).forEach { sim.lesson("v$it", tags = setOf(ListeningSkill.VOCABULARY_RECOGNITION), drills = 1); sim.chunk("v$it", "d1", ChunkItem.chunk(0), right = false, transcript = true) }
        (1..3).forEach { sim.lesson("s$it", drills = 1); sim.chunk("s$it", "d1", ChunkItem.chunk(0), right = true) }
        (1..2).forEach { sim.lesson("e$it"); sim.report(sim.exam("e$it", right = false), ListeningDifficultyReason.UNKNOWN_WORD) }
        val r = sim.report()
        val vocab = r.of(VOCABULARY_GAP)
        assertEquals(HYPOTHESIS, vocab.status)
        assertEquals(DiagnosisConfidence.HIGH, vocab.confidence)
        assertEquals(listOf(SignalKind.TEXT_NOT_UNDERSTOOD, SignalKind.SELF_REPORT), vocab.supporting.map { it.kind })
        assertEquals(listOf(SignalKind.HEARD_CLEARLY), vocab.contradicting.map { it.kind })
        assertEquals(10, vocab.observations)
        // Tagged as vocabulary: grammar gets only a small share, not a hypothesis.
        assertNotEquals(HYPOTHESIS, r.status(GRAMMAR_GAP))
        assertEquals(setOf(VOCABULARY_GAP), r.hypotheses())
        assertEquals(VOCABULARY_GAP, r.active.first().hypothesis)
    }

    @Test
    fun soundRecognition_understoodWhenRead_andDictationMissesSounds() {
        val sim = LearnerSim()
        (1..4).forEach { sim.lesson("c$it", drills = 1); sim.chunk("c$it", "d1", ChunkItem.chunk(0), right = true, transcript = true) }
        (1..4).forEach { sim.lesson("x$it", dictations = 1); sim.dictate("x$it", "x1", listOf(DictationErrorType.SOUND, DictationErrorType.OMISSION)) }
        val r = sim.report()
        assertEquals(HYPOTHESIS, r.status(SOUND_RECOGNITION))
        assertEquals(DiagnosisConfidence.HIGH, r.confidence(SOUND_RECOGNITION))
        assertEquals(5.2, r.of(SOUND_RECOGNITION).supportWeight, 1e-9)
        // Read and understood: the words and the grammar are known.
        assertEquals(NOT_INDICATED, r.status(VOCABULARY_GAP))
        assertEquals(NOT_INDICATED, r.status(GRAMMAR_GAP))
        assertTrue("nothing to check when not indicated", r.of(VOCABULARY_GAP).exercises.isEmpty())
        assertEquals(setOf(SOUND_RECOGNITION), r.hypotheses())
    }

    @Test
    fun processingSpeed_understoodSlowed_missedAtNaturalSpeed() {
        val sim = LearnerSim()
        (1..4).forEach { sim.lesson("n$it", POINT_COMPREHENSION); sim.exam("n$it", right = false) }
        sim.lesson("n5", POINT_COMPREHENSION); sim.exam("n5", right = true)
        (1..4).forEach { sim.lesson("s$it", POINT_COMPREHENSION); sim.exam("s$it", right = true, speed = 0.85f) }
        val r = sim.report()
        val speed = r.of(PROCESSING_SPEED)
        assertEquals(HYPOTHESIS, speed.status)
        assertEquals(DiagnosisConfidence.MEDIUM, speed.confidence)
        assertEquals(DiagnosisComparison(1, 5, 4, 4), speed.comparison)
        assertEquals(setOf(PROCESSING_SPEED), r.hypotheses())
        // Every installed lesson was done: nothing new to check with.
        assertTrue(speed.exercises.isEmpty())
    }

    @Test
    fun processingSpeed_isNotRaised_whenSlowingDownDoesNotHelpEither() {
        val sim = LearnerSim()
        (1..4).forEach { sim.lesson("n$it", POINT_COMPREHENSION); sim.exam("n$it", right = false) }
        (1..4).forEach { sim.lesson("s$it", POINT_COMPREHENSION); sim.exam("s$it", right = false, speed = 0.85f) }
        sim.lesson("new", POINT_COMPREHENSION)
        val r = sim.report()
        assertEquals(INSUFFICIENT_DATA, r.status(PROCESSING_SPEED))
        assertEquals(DiagnosisComparison(0, 4, 0, 4), r.of(PROCESSING_SPEED).comparison)
        assertEquals(listOf(DiagnosticExercise(ExerciseKind.EXAM_LESSON, "new")), r.of(PROCESSING_SPEED).exercises)
    }

    @Test
    fun aComparisonWithAnEasierReference_saysNothing() {
        val sim = LearnerSim()
        (1..4).forEach { sim.lesson("n$it", POINT_COMPREHENSION, difficulty = 5); sim.exam("n$it", right = false) }
        (1..4).forEach { sim.lesson("s$it", POINT_COMPREHENSION, difficulty = 2); sim.exam("s$it", right = true, speed = 0.85f) }
        assertEquals(0, sim.report().of(PROCESSING_SPEED).observations)
    }

    @Test
    fun longSentence_everyChunkClear_theWholeSentenceNot() {
        val sim = LearnerSim()
        (1..4).forEach { sim.lesson("l$it", drills = 1); sim.drill("l$it", "d1", chunksClear = true, sentenceClear = false) }
        (1..2).forEach { sim.lesson("e$it"); sim.report(sim.exam("e$it", right = false), ListeningDifficultyReason.LONG_SENTENCE) }
        val r = sim.report()
        assertEquals(HYPOTHESIS, r.status(LONG_SENTENCE))
        assertEquals(DiagnosisConfidence.HIGH, r.confidence(LONG_SENTENCE))
        // Each chunk was heard clearly: not the sounds, not the words.
        assertEquals(NOT_INDICATED, r.status(SOUND_RECOGNITION))
        assertEquals(setOf(LONG_SENTENCE), r.hypotheses())
    }

    @Test
    fun longSentence_isNotIndicated_whenTheSentencesAreUnderstood_andNotJudged_whenTheChunksWereNot() {
        val ok = LearnerSim()
        (1..4).forEach { ok.lesson("l$it", drills = 1); ok.drill("l$it", "d1", chunksClear = true, sentenceClear = true) }
        assertEquals(NOT_INDICATED, ok.report().status(LONG_SENTENCE))
        val lower = LearnerSim()
        (1..4).forEach { lower.lesson("l$it", drills = 1); lower.drill("l$it", "d1", chunksClear = false, sentenceClear = false) }
        assertEquals(0, lower.report().of(LONG_SENTENCE).observations)
    }

    @Test
    fun mainIdea_detailsRight_summaryWrong() {
        val sim = LearnerSim()
        (1..4).forEach { sim.lesson("m$it", SUMMARY_COMPREHENSION); sim.exam("m$it", right = false) }
        (1..4).forEach { sim.lesson("p$it", POINT_COMPREHENSION); sim.exam("p$it", right = true) }
        sim.lesson("t1", TASK_BASED); sim.exam("t1", right = true)
        val r = sim.report()
        assertEquals(HYPOTHESIS, r.status(MAIN_IDEA))
        assertEquals(DiagnosisComparison(0, 4, 5, 5), r.of(MAIN_IDEA).comparison)
        assertEquals(INSUFFICIENT_DATA, r.status(INFORMATION_RETENTION))
        assertEquals(setOf(MAIN_IDEA), r.hypotheses())
    }

    @Test
    fun informationRetention_taskQuestionsMissed_othersRight_withMemoryReports() {
        val sim = LearnerSim()
        val wrong = (1..4).map { sim.lesson("t$it", TASK_BASED); sim.exam("t$it", right = false) }
        (1..4).forEach { sim.lesson("p$it", POINT_COMPREHENSION); sim.exam("p$it", right = true) }
        wrong.take(2).forEach { sim.report(it, ListeningDifficultyReason.MEMORY) }
        val r = sim.report()
        assertEquals(HYPOTHESIS, r.status(INFORMATION_RETENTION))
        assertEquals(DiagnosisConfidence.HIGH, r.confidence(INFORMATION_RETENTION))
        assertEquals(setOf(INFORMATION_RETENTION), r.hypotheses())
    }

    @Test
    fun conversationalReflex_rightWithTime_missedUnderTheTimer() {
        val sim = LearnerSim()
        (1..4).forEach { sim.lesson("u$it", QUICK_RESPONSE); sim.quick("u$it", right = true, ms = 2_000, timer = false) }
        (1..4).forEach { sim.lesson("q$it", QUICK_RESPONSE); sim.quick("q$it", right = false, ms = null, timer = true) }
        val r = sim.report()
        val reflex = r.of(CONVERSATIONAL_REFLEX)
        assertEquals(HYPOTHESIS, reflex.status)
        assertEquals(DiagnosisComparison(0, 4, 4, 4), reflex.comparison)
        assertEquals(listOf(DiagnosticExercise(ExerciseKind.QUICK_CHALLENGE)), reflex.exercises)
        assertEquals(setOf(CONVERSATIONAL_REFLEX), r.hypotheses())
    }

    @Test
    fun conversationalReflex_quickRightReplies_contradictIt_andWrongRepliesWithoutTimeAreNotReflex() {
        val fast = LearnerSim()
        (1..4).forEach { fast.lesson("u$it", QUICK_RESPONSE); fast.quick("u$it", right = true, ms = 2_000, timer = false) }
        (1..4).forEach { fast.lesson("q$it", QUICK_RESPONSE); fast.quick("q$it", right = true, ms = 1_500, timer = true) }
        assertEquals(NOT_INDICATED, fast.report().status(CONVERSATIONAL_REFLEX))
        // Wrong even without a timer: the replies are not known, so slowness says nothing.
        val unknown = LearnerSim()
        (1..4).forEach { unknown.lesson("u$it", QUICK_RESPONSE); unknown.quick("u$it", right = false, ms = 2_000, timer = false) }
        (1..4).forEach { unknown.lesson("q$it", QUICK_RESPONSE); unknown.quick("q$it", right = false, ms = null, timer = true) }
        assertEquals(INSUFFICIENT_DATA, unknown.report().status(CONVERSATIONAL_REFLEX))
    }

    @Test
    fun reducedSpeech_missedOnReducedLines_rightOnStandardOnes_andContractionsInDictation() {
        val sim = LearnerSim()
        (1..4).forEach { sim.lesson("r$it", POINT_COMPREHENSION, questionTags = setOf(ListeningSkill.REDUCED_SPEECH_RECOGNITION)); sim.exam("r$it", right = false) }
        (1..4).forEach { sim.lesson("p$it", POINT_COMPREHENSION); sim.exam("p$it", right = true) }
        (1..2).forEach { sim.lesson("x$it", dictations = 1); sim.dictate("x$it", "x1", listOf(DictationErrorType.CONTRACTION)) }
        val r = sim.report()
        assertEquals(HYPOTHESIS, r.status(REDUCED_SPEECH))
        assertEquals(DiagnosisConfidence.HIGH, r.confidence(REDUCED_SPEECH))
        assertEquals(setOf(REDUCED_SPEECH), r.hypotheses())
    }

    @Test
    fun aBalancedLearner_raisesNoHypothesis() {
        val sim = LearnerSim()
        (1..4).forEach { sim.lesson("t$it", TASK_BASED); sim.exam("t$it", right = true) }
        (1..4).forEach { sim.lesson("p$it", POINT_COMPREHENSION); sim.exam("p$it", right = true) }
        (1..4).forEach { sim.lesson("m$it", SUMMARY_COMPREHENSION); sim.exam("m$it", right = true) }
        (1..3).forEach { sim.lesson("s$it", POINT_COMPREHENSION); sim.exam("s$it", right = true, speed = 0.85f) }
        (1..3).forEach { sim.lesson("x$it", dictations = 1); sim.dictate("x$it", "x1") }
        (1..4).forEach { sim.lesson("d$it", drills = 1); sim.drill("d$it", "d1", chunksClear = true, sentenceClear = true) }
        (1..3).forEach { sim.lesson("u$it", QUICK_RESPONSE); sim.quick("u$it", right = true, ms = 2_000, timer = false) }
        (1..3).forEach { sim.lesson("q$it", QUICK_RESPONSE); sim.quick("q$it", right = true, ms = 2_000, timer = true) }
        val r = sim.report()
        assertTrue(r.active.isEmpty())
        listOf(SOUND_RECOGNITION, PROCESSING_SPEED, LONG_SENTENCE, INFORMATION_RETENTION, MAIN_IDEA, CONVERSATIONAL_REFLEX).forEach {
            assertEquals(it.name, NOT_INDICATED, r.status(it))
        }
    }

    @Test
    fun theLearnersOwnReportsAlone_stayAtLowConfidence() {
        val sim = LearnerSim()
        (1..5).forEach { sim.lesson("e$it"); sim.report(sim.exam("e$it", right = false), ListeningDifficultyReason.UNKNOWN_WORD) }
        val vocab = sim.report().of(VOCABULARY_GAP)
        assertEquals(HYPOTHESIS, vocab.status)
        assertEquals(DiagnosisConfidence.LOW, vocab.confidence)
    }

    // ---- The status rule at its edges ----

    private val t = Instant.parse("2026-12-01T00:00:00Z")
    private fun sig(supports: Boolean, w: Double = 1.0, req: String, lesson: String = req, at: Instant = t, kind: SignalKind = SignalKind.TARGET_MISSED) =
        DiagnosisSignal(VOCABULARY_GAP, kind, supports, w, req, lesson, at)
    private fun assess(vararg s: DiagnosisSignal, latest: Instant = t) = ListeningDiagnosisEngine.assess(VOCABULARY_GAP, s.toList(), null, latest)

    @Test
    fun statusRule_boundaries() {
        // 3 observations: not enough, however one-sided.
        assertEquals(INSUFFICIENT_DATA, assess(sig(true, req = "1"), sig(true, req = "2"), sig(true, req = "3")).status)
        // r = 0.25 → not indicated; r = 0.5 → unclear; r = 0.55 → a hypothesis.
        assertEquals(NOT_INDICATED, assess(sig(true, req = "1"), sig(false, req = "2"), sig(false, req = "3"), sig(false, req = "4")).status)
        assertEquals(UNCLEAR, assess(sig(true, req = "1"), sig(true, req = "2"), sig(false, req = "3"), sig(false, req = "4")).status)
        val edge = assess(sig(true, 1.1, "1"), sig(true, 1.1, "2"), sig(false, 0.9, "3"), sig(false, 0.9, "4"))
        assertEquals(0.55, edge.ratio!!, 1e-9)
        assertEquals(HYPOTHESIS, edge.status)
        assertEquals(DiagnosisConfidence.LOW, edge.confidence)
        // All support from one lesson: not enough, never a hypothesis.
        assertEquals(INSUFFICIENT_DATA, assess(*Array(4) { sig(true, req = "$it", lesson = "same") }).status)
        // Support too light (S < 1.5).
        assertEquals(INSUFFICIENT_DATA, assess(*Array(4) { sig(true, 0.3, req = "$it") }).status)
        // MEDIUM: S ≥ 3, 3 lessons, r ≥ 0.6; HIGH also needs 2 kinds of evidence and 4 lessons.
        assertEquals(DiagnosisConfidence.MEDIUM, assess(*Array(5) { sig(true, req = "$it") }).confidence)
        val high = assess(*Array(4) { sig(true, req = "$it") }, sig(true, req = "x", kind = SignalKind.SELF_REPORT))
        assertEquals(DiagnosisConfidence.HIGH, high.confidence)
        assertNull(assess().confidence)
        assertEquals(0, assess().observations)
    }

    @Test
    fun oldEvidence_countsHalf() {
        val late = t.plus(ListeningDiagnosisEngine.AGE).plusSeconds(1)
        val d = assess(sig(true, req = "old"), sig(true, req = "new", at = late), sig(false, req = "a", at = late), sig(false, req = "b", at = late), latest = late)
        assertEquals(1.5, d.supportWeight, 1e-9)
        assertEquals(2.0, d.contradictWeight, 1e-9)
    }

    // ---- Diagnostic exercises ----

    @Test
    fun exercises_areNewEquivalentItems_fromOtherLessonsAndTopics() {
        val sim = LearnerSim()
        sim.lesson("e1", dictations = 2, topic = "t0")
        sim.lesson("e2", dictations = 1, topic = "t0")
        (1..3).forEach { sim.dictate(if (it < 3) "e1" else "e2", if (it == 2) "x2" else "x1", listOf(DictationErrorType.SOUND, DictationErrorType.SOUND, DictationErrorType.SOUND)) }
        sim.lesson("done", dictations = 1, topic = "t9"); sim.dictate("done", "x1", listOf(DictationErrorType.SOUND))
        sim.lesson("a", dictations = 1, topic = "t1")
        sim.lesson("b", dictations = 1, topic = "t1")
        sim.lesson("c", dictations = 1, topic = "t2", difficulty = 5)
        sim.lesson("f", dictations = 1, topic = "t3")
        sim.lesson("none", topic = "t4")
        val ex = sim.report().of(SOUND_RECOGNITION).exercises
        // Not the evidence lessons, not a line already written, one per lesson, new topics first.
        assertEquals(listOf("a", "f", "c"), ex.map { it.lessonId })
        assertTrue(ex.all { it.kind == ExerciseKind.DICTATION && it.itemId == "x1" })
    }

    @Test
    fun exercises_forMainIdea_areSummaryLessonsNotDoneYet() {
        val sim = LearnerSim()
        (1..4).forEach { sim.lesson("m$it", SUMMARY_COMPREHENSION); sim.exam("m$it", right = false) }
        (1..4).forEach { sim.lesson("p$it", POINT_COMPREHENSION); sim.exam("p$it", right = true) }
        sim.lesson("new-summary", SUMMARY_COMPREHENSION)
        sim.lesson("new-point", POINT_COMPREHENSION)
        assertEquals(listOf(DiagnosticExercise(ExerciseKind.EXAM_LESSON, "new-summary")), sim.report().of(MAIN_IDEA).exercises)
    }

    @Test
    fun everyHypothesisIsAssessed_inOrder() {
        assertEquals(ListeningHypothesis.entries.toList(), LearnerSim().report().diagnoses.map { it.hypothesis })
        assertEquals(ListeningQuestionType.entries.size, 5)
    }
}
