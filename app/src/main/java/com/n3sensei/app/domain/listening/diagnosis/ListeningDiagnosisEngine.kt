package com.n3sensei.app.domain.listening.diagnosis

import com.n3sensei.app.domain.listening.ListeningLesson
import com.n3sensei.app.domain.listening.ListeningMode
import com.n3sensei.app.domain.listening.ListeningQuestionType
import com.n3sensei.app.domain.listening.ListeningSkill
import com.n3sensei.app.domain.listening.chunk.ChunkListeningRecords
import com.n3sensei.app.domain.listening.dictation.DictationRecords
import java.time.Duration
import java.time.Instant

/**
 * Rules → evidence → an explainable status per hypothesis, plus exercises to check it.
 *
 * Status (all thresholds are named constants):
 * - fewer than [MIN_OBSERVATIONS] answers bear on it → INSUFFICIENT_DATA;
 * - share of supporting weight r = S / (S + C): r < [NOT_INDICATED_BELOW] → NOT_INDICATED,
 *   r < [HYPOTHESIS_FROM] → UNCLEAR;
 * - support from fewer than 2 answers or 2 lessons, or weighing less than [MIN_SUPPORT] →
 *   INSUFFICIENT_DATA (never from one wrong answer);
 * - otherwise HYPOTHESIS with a confidence: HIGH needs S ≥ 5, ≥ 4 lessons, r ≥ 0.7 and two kinds of
 *   evidence; MEDIUM needs S ≥ 3, ≥ 3 lessons, r ≥ 0.6; else LOW. Support made only of the learner's
 *   own reports stays LOW until an exercise shows it.
 * Evidence older than [AGE] (relative to the latest answer) counts half.
 */
object ListeningDiagnosisEngine {
    const val VERSION = "rules-1"
    const val MIN_OBSERVATIONS = 4
    const val NOT_INDICATED_BELOW = 0.35
    const val HYPOTHESIS_FROM = 0.55
    const val MIN_SUPPORT = 1.5
    val AGE: Duration = Duration.ofDays(60)
    const val MAX_EXERCISES = 3

    fun empty(h: ListeningHypothesis) =
        ListeningDiagnosis(h, DiagnosisStatus.INSUFFICIENT_DATA, null, 0, emptyList(), emptyList(), 0.0, 0.0, 0, null, emptyList())

    fun diagnose(input: DiagnosisInput, sourceKey: String = ""): DiagnosisReport {
        val rules = DiagnosisRules.of(input)
        val latest = input.attempts.maxOfOrNull { it.answer.completedAt }
        val byHypothesis = rules.signals.groupBy { it.hypothesis }
        val diagnoses = ListeningHypothesis.entries.map { h ->
            val d = assess(h, byHypothesis[h].orEmpty(), rules.comparisons[h], latest)
            if (d.status == DiagnosisStatus.NOT_INDICATED) d
            else d.copy(exercises = DiagnosticExercisePlanner.plan(h, byHypothesis[h].orEmpty().filter { it.supports }.map { it.lessonId }.toSet(), input))
        }
        return DiagnosisReport(VERSION, sourceKey, diagnoses)
    }

    fun assess(h: ListeningHypothesis, signals: List<DiagnosisSignal>, comparison: DiagnosisComparison?, latest: Instant?): ListeningDiagnosis {
        val weighted = signals.map { s -> s to s.weight * if (latest != null && s.at < latest.minus(AGE)) 0.5 else 1.0 }
        fun summary(supports: Boolean) = weighted.filter { it.first.supports == supports }.groupBy { it.first.kind }
            .map { (kind, list) -> EvidenceSummary(kind, list.map { it.first.requestId }.toSet().size, list.sumOf { it.second }) }
            .sortedWith(compareByDescending<EvidenceSummary> { it.weight }.thenBy { it.kind })
        val supporting = summary(true)
        val contradicting = summary(false)
        val s = supporting.sumOf { it.weight }
        val c = contradicting.sumOf { it.weight }
        val observations = signals.map { it.requestId }.toSet().size
        val supportSignals = signals.filter { it.supports }
        val supportItems = supportSignals.map { it.requestId }.toSet().size
        val supportLessons = supportSignals.map { it.lessonId }.toSet().size
        val r = if (s + c > 0) s / (s + c) else 0.0
        val behavioural = supporting.any { it.kind != SignalKind.SELF_REPORT }
        val (status, confidence) = when {
            observations < MIN_OBSERVATIONS -> DiagnosisStatus.INSUFFICIENT_DATA to null
            r < NOT_INDICATED_BELOW -> DiagnosisStatus.NOT_INDICATED to null
            r < HYPOTHESIS_FROM -> DiagnosisStatus.UNCLEAR to null
            supportItems < 2 || supportLessons < 2 || s < MIN_SUPPORT -> DiagnosisStatus.INSUFFICIENT_DATA to null
            behavioural && s >= 5 && supportLessons >= 4 && r >= 0.7 && supporting.size >= 2 -> DiagnosisStatus.HYPOTHESIS to DiagnosisConfidence.HIGH
            behavioural && s >= 3 && supportLessons >= 3 && r >= 0.6 -> DiagnosisStatus.HYPOTHESIS to DiagnosisConfidence.MEDIUM
            else -> DiagnosisStatus.HYPOTHESIS to DiagnosisConfidence.LOW
        }
        return ListeningDiagnosis(h, status, confidence, observations, supporting, contradicting, s, c, supportLessons, comparison, emptyList())
    }
}

/**
 * Picks up to [ListeningDiagnosisEngine.MAX_EXERCISES] items that can confirm or rule out a
 * hypothesis: of the same kind as the evidence, NOT done before in that mode, from lessons other than
 * the supporting ones and from different lessons (different topics first), close to the difficulty
 * the evidence came from. A result of these exercises is an ordinary answer, so it feeds back into
 * the next diagnosis.
 */
object DiagnosticExercisePlanner {

    private data class Candidate(val lesson: ListeningLesson, val exercise: DiagnosticExercise, val preferred: Boolean)

    fun plan(h: ListeningHypothesis, evidenceLessons: Set<String>, input: DiagnosisInput): List<DiagnosticExercise> {
        val lessons = input.lessons.values
        val attempts = input.attempts
        if (h == ListeningHypothesis.CONVERSATIONAL_REFLEX) {
            return if (lessons.any { it.jlptType == ListeningQuestionType.QUICK_RESPONSE }) listOf(DiagnosticExercise(ExerciseKind.QUICK_CHALLENGE)) else emptyList()
        }
        val chunkDone = attempts.filter { it.answer.mode == ListeningMode.CHUNK }.mapNotNull { a -> ChunkListeningRecords.parse(a.questionId)?.let { a.lessonId to it.drillId } }.toSet()
        val dictationDone = attempts.filter { it.answer.mode == ListeningMode.DICTATION }.mapNotNull { a -> DictationRecords.itemOf(a.questionId)?.let { a.lessonId to it } }.toSet()
        val examDone = attempts.filter { it.answer.mode == ListeningMode.EXAM }.map { it.lessonId }.toSet()
        val seen = attempts.map { it.lessonId }.toSet()
        fun tagged(l: ListeningLesson, s: ListeningSkill) = s in l.skillTags || l.questions.any { s in it.skillTags }
        // A practice lesson has no JLPT question: never an exam exercise.
        val exam = { l: ListeningLesson, preferred: Boolean -> listOf(Candidate(l, DiagnosticExercise(ExerciseKind.EXAM_LESSON, l.id), preferred)).filter { l.id !in examDone && l.practice == null } }
        val drills = { l: ListeningLesson, preferred: Boolean ->
            l.chunkDrills.filter { (l.id to it.id) !in chunkDone }.map { Candidate(l, DiagnosticExercise(ExerciseKind.CHUNK_DRILL, l.id, it.id), preferred) }
        }
        val dictations = { l: ListeningLesson, preferred: Boolean ->
            l.dictations.filter { (l.id to it.id) !in dictationDone }.map { Candidate(l, DiagnosticExercise(ExerciseKind.DICTATION, l.id, it.id), preferred) }
        }
        val candidates = lessons.filter { it.id !in evidenceLessons }.flatMap { l ->
            when (h) {
                ListeningHypothesis.VOCABULARY_GAP -> drills(l, l.vocabularyTags.isNotEmpty() || tagged(l, ListeningSkill.VOCABULARY_RECOGNITION))
                ListeningHypothesis.GRAMMAR_GAP -> drills(l, l.grammarTags.isNotEmpty() || tagged(l, ListeningSkill.GRAMMAR_RECOGNITION))
                ListeningHypothesis.LONG_SENTENCE -> l.chunkDrills.filter { (l.id to it.id) !in chunkDone }
                    .map { Candidate(l, DiagnosticExercise(ExerciseKind.CHUNK_DRILL, l.id, it.id), it.relations.isNotEmpty() || tagged(l, ListeningSkill.LONG_SENTENCE_COMPREHENSION)) }
                ListeningHypothesis.SOUND_RECOGNITION -> dictations(l, true)
                ListeningHypothesis.REDUCED_SPEECH -> dictations(l, tagged(l, ListeningSkill.REDUCED_SPEECH_RECOGNITION)) +
                    (if (tagged(l, ListeningSkill.REDUCED_SPEECH_RECOGNITION) && l.questionType != ListeningQuestionType.QUICK_RESPONSE) exam(l, true) else emptyList())
                ListeningHypothesis.PROCESSING_SPEED -> if (l.questionType != ListeningQuestionType.QUICK_RESPONSE) exam(l, true) else emptyList()
                ListeningHypothesis.INFORMATION_RETENTION ->
                    if (l.questionType == ListeningQuestionType.TASK_BASED || tagged(l, ListeningSkill.INFORMATION_RETENTION)) exam(l, true) else emptyList()
                ListeningHypothesis.MAIN_IDEA ->
                    if (l.questionType == ListeningQuestionType.SUMMARY_COMPREHENSION || tagged(l, ListeningSkill.MAIN_IDEA_COMPREHENSION)) exam(l, true) else emptyList()
                ListeningHypothesis.CONVERSATIONAL_REFLEX -> emptyList()
            }
        }
        val evidenceDifficulty = input.lessons.filterKeys { it in evidenceLessons }.values.map { it.difficulty }
            .ifEmpty { input.lessons.filterKeys { it in seen }.values.map { it.difficulty } }
        val target = evidenceDifficulty.sorted().let { if (it.isEmpty()) 3 else it[it.size / 2] }
        val ranked = candidates.sortedWith(
            compareByDescending<Candidate> { it.preferred }
                .thenBy { it.lesson.id in seen }
                .thenBy { kotlin.math.abs(it.lesson.difficulty - target) }
                .thenBy { it.lesson.sortOrder }
                .thenBy { it.lesson.id }
                .thenBy { it.exercise.itemId },
        )
        // Different lessons; different topics first.
        val picked = mutableListOf<Candidate>()
        for (newTopicsOnly in listOf(true, false)) {
            for (c in ranked) {
                if (picked.size >= ListeningDiagnosisEngine.MAX_EXERCISES) break
                if (picked.any { it.lesson.id == c.lesson.id }) continue
                if (newTopicsOnly && picked.any { it.lesson.topic == c.lesson.topic }) continue
                picked += c
            }
        }
        return picked.map { it.exercise }
    }
}
