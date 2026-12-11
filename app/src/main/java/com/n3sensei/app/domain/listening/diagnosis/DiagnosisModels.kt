package com.n3sensei.app.domain.listening.diagnosis

import com.n3sensei.app.domain.listening.ListeningAttempt
import com.n3sensei.app.domain.listening.ListeningLesson
import com.n3sensei.app.domain.listening.ListeningSelfReport
import com.n3sensei.app.domain.listening.dictation.DictationRecord
import java.time.Instant

// Listening Error Diagnosis (giai đoạn 7.2, docs/LISTENING_ARCHITECTURE.md §13). Rules turn the
// recorded answers into evidence for or against a few possible CAUSES of listening errors. Each
// cause stays a hypothesis: the rules say what makes it more or less plausible, never that it is
// so. Enum names are stored: never rename an entry.

/** A possible cause of listening errors. */
enum class ListeningHypothesis {
    /** Thiếu từ vựng. */
    VOCABULARY_GAP,

    /** Thiếu ngữ pháp. */
    GRAMMAR_GAP,

    /** Khó nhận diện âm thanh. */
    SOUND_RECOGNITION,

    /** Tốc độ xử lý ngôn ngữ thấp. */
    PROCESSING_SPEED,

    /** Khó hiểu câu dài (nhiều mệnh đề). */
    LONG_SENTENCE,

    /** Khó ghi nhớ thông tin. */
    INFORMATION_RETENTION,

    /** Khó xác định ý chính. */
    MAIN_IDEA,

    /** Phản xạ hội thoại chậm. */
    CONVERSATIONAL_REFLEX,

    /** Khó nhận diện cách nói rút gọn. */
    REDUCED_SPEECH,
}

/** What a piece of evidence is; one string per kind explains it. */
enum class SignalKind {
    /** The learner said so after the answer (the learner's view, not a test). */
    SELF_REPORT,

    /** Wrong (or not understood) although the Japanese text was shown. */
    TEXT_NOT_UNDERSTOOD,

    /** The text was shown and still the Vietnamese meaning was needed. */
    MEANING_NEEDED,

    /** Right once the text was shown: the words are known, hearing them was the problem. */
    TEXT_UNDERSTOOD,

    /** A chunk heard and understood at natural speed without any help. */
    HEARD_CLEARLY,

    /** Dictation (first try): sounds, particles or words missed. */
    DICTATION_SOUND_ERRORS,

    /** Dictation (first try): heard almost all of it. */
    DICTATION_CLEAN,

    /** Dictation (first try): a verb or adjective form heard wrong. */
    DICTATION_CONJUGATION,

    /** Dictation (first try): a contraction (てる, ちゃう...) not recognised. */
    DICTATION_CONTRACTION,

    /** Comparisons: wrong in the target group while the reference group is mostly right. */
    TARGET_MISSED,

    /** Comparisons: right in the target group. */
    TARGET_UNDERSTOOD,

    /** Comparisons: the target group does about as well as the reference group. */
    NO_GAP,

    /** Chunk Listening: every chunk understood, the whole sentence not. */
    CHUNKS_CLEAR_SENTENCE_NOT,

    /** Chunk Listening: the whole sentence understood without help. */
    SENTENCE_UNDERSTOOD,

    /** Quick response: no answer in time, or wrong, under the timer. */
    QUICK_MISSED_UNDER_TIME,

    /** Quick response: right but slow (> 6 s). */
    QUICK_SLOW,

    /** Quick response: right and quick (≤ 3 s), or right in 3–6 s under the timer. */
    QUICK_FAST,
}

/** One piece of evidence from one answer. */
data class DiagnosisSignal(
    val hypothesis: ListeningHypothesis,
    val kind: SignalKind,
    val supports: Boolean,
    /** 0..1: how strongly this answer bears on the hypothesis (before the age discount). */
    val weight: Double,
    val requestId: String,
    val lessonId: String,
    val at: Instant,
)

/** Evidence of one kind, totalled. */
data class EvidenceSummary(val kind: SignalKind, val count: Int, val weight: Double)

/** A comparison behind a hypothesis (e.g. main idea vs details): right / total of both groups. */
data class DiagnosisComparison(val targetRight: Int, val targetTotal: Int, val referenceRight: Int, val referenceTotal: Int) {
    val targetAccuracy: Double? get() = if (targetTotal == 0) null else targetRight.toDouble() / targetTotal
    val referenceAccuracy: Double? get() = if (referenceTotal == 0) null else referenceRight.toDouble() / referenceTotal

    operator fun plus(o: DiagnosisComparison) =
        DiagnosisComparison(targetRight + o.targetRight, targetTotal + o.targetTotal, referenceRight + o.referenceRight, referenceTotal + o.referenceTotal)
}

enum class DiagnosisStatus {
    /** Too few answers bear on it: nothing is said. */
    INSUFFICIENT_DATA,

    /** The evidence mostly speaks against it. */
    NOT_INDICATED,

    /** Evidence both ways. */
    UNCLEAR,

    /** The evidence mostly speaks for it; [ListeningDiagnosis.confidence] says how strongly. */
    HYPOTHESIS,
}

enum class DiagnosisConfidence { LOW, MEDIUM, HIGH }

/** What can be practised; the diagnostic ones are concrete items the learner has not done. */
enum class ExerciseKind {
    /** A Chunk Listening drill ([DiagnosticExercise.lessonId], [DiagnosticExercise.itemId] = drill). */
    CHUNK_DRILL,

    /** A dictation line ([DiagnosticExercise.itemId] = item). */
    DICTATION,

    /** One lesson in exam conditions (heard once, 1.0x, no help). */
    EXAM_LESSON,

    /** Quick response, Challenge mode (timed). */
    QUICK_CHALLENGE,
}

data class DiagnosticExercise(val kind: ExerciseKind, val lessonId: String? = null, val itemId: String? = null)

/** The assessment of one hypothesis, with everything it was based on. */
data class ListeningDiagnosis(
    val hypothesis: ListeningHypothesis,
    val status: DiagnosisStatus,
    /** Only with [DiagnosisStatus.HYPOTHESIS]. */
    val confidence: DiagnosisConfidence?,
    /** Answers that bear on it (for or against). */
    val observations: Int,
    val supporting: List<EvidenceSummary>,
    val contradicting: List<EvidenceSummary>,
    val supportWeight: Double,
    val contradictWeight: Double,
    /** Distinct lessons the supporting evidence comes from. */
    val supportLessons: Int,
    val comparison: DiagnosisComparison?,
    /** Equivalent items not done yet, from other lessons, to confirm or rule out the hypothesis. */
    val exercises: List<DiagnosticExercise>,
) {
    val ratio: Double? get() = (supportWeight + contradictWeight).takeIf { it > 0 }?.let { supportWeight / it }
}

data class DiagnosisReport(
    val engineVersion: String,
    /** What it was computed from (counts of answers and reports, installed content); a new key means recompute. */
    val sourceKey: String,
    val diagnoses: List<ListeningDiagnosis>,
) {
    fun of(h: ListeningHypothesis): ListeningDiagnosis = diagnoses.firstOrNull { it.hypothesis == h } ?: ListeningDiagnosisEngine.empty(h)

    /** The hypotheses that currently have support, strongest first. */
    val active: List<ListeningDiagnosis>
        get() = diagnoses.filter { it.status == DiagnosisStatus.HYPOTHESIS }
            .sortedWith(compareByDescending<ListeningDiagnosis> { it.confidence }.thenByDescending { it.supportWeight }.thenBy { it.hypothesis })
}

/** Everything the rules read. */
data class DiagnosisInput(
    val attempts: List<ListeningAttempt>,
    /** Installed lessons by id (answers to lessons no longer installed are skipped). */
    val lessons: Map<String, ListeningLesson>,
    /** Dictation records by request id. */
    val dictation: Map<String, DictationRecord> = emptyMap(),
    val selfReports: List<ListeningSelfReport> = emptyList(),
    /** Quick-response sessions with a timer (Challenge). */
    val timedSessions: Set<String> = emptySet(),
)
