package com.n3sensei.app.domain.listening.diagnosis

import com.n3sensei.app.domain.listening.ListeningAttempt
import com.n3sensei.app.domain.listening.ListeningDifficultyReason
import com.n3sensei.app.domain.listening.ListeningLesson
import com.n3sensei.app.domain.listening.ListeningMode
import com.n3sensei.app.domain.listening.ListeningQuestion
import com.n3sensei.app.domain.listening.ListeningQuestionType
import com.n3sensei.app.domain.listening.ListeningSkill
import com.n3sensei.app.domain.listening.chunk.ChunkItem
import com.n3sensei.app.domain.listening.chunk.ChunkListeningRecords
import com.n3sensei.app.domain.listening.dictation.DictationErrorType
import com.n3sensei.app.domain.listening.diagnosis.ListeningHypothesis.CONVERSATIONAL_REFLEX
import com.n3sensei.app.domain.listening.diagnosis.ListeningHypothesis.GRAMMAR_GAP
import com.n3sensei.app.domain.listening.diagnosis.ListeningHypothesis.INFORMATION_RETENTION
import com.n3sensei.app.domain.listening.diagnosis.ListeningHypothesis.LONG_SENTENCE
import com.n3sensei.app.domain.listening.diagnosis.ListeningHypothesis.MAIN_IDEA
import com.n3sensei.app.domain.listening.diagnosis.ListeningHypothesis.PROCESSING_SPEED
import com.n3sensei.app.domain.listening.diagnosis.ListeningHypothesis.REDUCED_SPEECH
import com.n3sensei.app.domain.listening.diagnosis.ListeningHypothesis.SOUND_RECOGNITION
import com.n3sensei.app.domain.listening.diagnosis.ListeningHypothesis.VOCABULARY_GAP

/**
 * Turns answers into [DiagnosisSignal]s. Every rule is local and readable: what was observed, which
 * hypothesis it bears on, which way and how strongly. Only FIRST attempts at an item are read
 * (a retry follows the explanation, so it shows memory); answers to lessons no longer installed are
 * skipped. Comparisons ("details right, main idea wrong") are made between DIFFERENT items, and only
 * when the reference group has enough answers, is mostly right and is not easier.
 */
object DiagnosisRules {

    // ---- Weights (0..1) ----
    const val SELF_REPORT_WRONG = 0.7
    const val SELF_REPORT_RIGHT = 0.35
    const val TEXT = 0.5
    const val HEARD_SOUND = 0.5
    const val HEARD_WORDS = 0.3
    const val DICTATION_PER_ERROR = 0.4
    const val DICTATION_CONJUGATION_W = 0.5
    const val NO_GAP_W = 0.5
    const val QUICK_TIME_W = 0.5

    // ---- Thresholds ----
    /** A comparison needs at least this many answers on each side. */
    const val MIN_GROUP = 3

    /** ...the reference side must be at least this accurate ("understood when..."). */
    const val REFERENCE_ACCURACY = 0.6

    /** ...and the target side this much less accurate, or there is no difference to explain. */
    const val MIN_GAP = 0.15

    /** ...and the reference no more than this much easier (mean difficulty). */
    const val MAX_EASIER = 1.0

    const val DICTATION_RIGHT = 0.8
    const val DICTATION_CLEAN_ACCURACY = 0.9
    const val QUICK_FAST_MS = 3_000L
    const val QUICK_SLOW_MS = 6_000L

    private val listeningErrors = setOf(DictationErrorType.OMISSION, DictationErrorType.ADDITION, DictationErrorType.PARTICLE, DictationErrorType.SOUND)

    data class Result(val signals: List<DiagnosisSignal>, val comparisons: Map<ListeningHypothesis, DiagnosisComparison>)

    /** One first-try answer judged right or wrong. */
    private data class Outcome(val attempt: ListeningAttempt, val lesson: ListeningLesson, val right: Boolean) {
        val difficulty: Int get() = lesson.difficulty
    }

    fun of(input: DiagnosisInput): Result {
        val out = mutableListOf<DiagnosisSignal>()
        val comparisons = mutableMapOf<ListeningHypothesis, DiagnosisComparison>()
        val first = input.attempts.filter { it.attemptNumber == 1 && it.lessonId in input.lessons }
        fun lesson(a: ListeningAttempt) = input.lessons.getValue(a.lessonId)
        fun signal(h: ListeningHypothesis, kind: SignalKind, supports: Boolean, w: Double, a: ListeningAttempt) {
            out += DiagnosisSignal(h, kind, supports, w, a.requestId, a.lessonId, a.answer.completedAt)
        }
        fun compare(h: ListeningHypothesis, target: List<Outcome>, reference: List<Outcome>, missed: SignalKind = SignalKind.TARGET_MISSED, understood: SignalKind = SignalKind.TARGET_UNDERSTOOD) {
            val c = DiagnosisComparison(target.count { it.right }, target.size, reference.count { it.right }, reference.size)
            if (c.targetTotal + c.referenceTotal > 0) comparisons[h] = (comparisons[h]?.plus(c) ?: c)
            if (!comparable(target, reference)) return
            val gap = c.referenceAccuracy!! - c.targetAccuracy!!
            target.forEach { o ->
                when {
                    gap < MIN_GAP -> signal(h, SignalKind.NO_GAP, false, NO_GAP_W, o.attempt)
                    o.right -> signal(h, understood, false, 1.0, o.attempt)
                    else -> signal(h, missed, true, 1.0, o.attempt)
                }
            }
        }

        val timed = { a: ListeningAttempt -> a.answer.sessionId != null && a.answer.sessionId in input.timedSessions }
        val independent = first.filter { !it.answer.assistance.usedHelp }

        // Answers with a right option: exam lessons, and quick responses without a timer.
        val graded = independent.filter { (it.answer.mode == ListeningMode.EXAM || (it.answer.mode == ListeningMode.QUICK_RESPONSE && !timed(it))) && it.correct != null }
            .map { Outcome(it, lesson(it), it.correct == true) }
        val exam = graded.filter { it.attempt.answer.mode == ListeningMode.EXAM }

        // 1–2. Read but not understood → words or grammar; read and understood → the sounds.
        first.filter { it.answer.assistance.transcriptShown && (it.answer.mode == ListeningMode.EXAM || it.answer.mode == ListeningMode.QUICK_RESPONSE) && it.correct != null }
            .forEach { a ->
                val l = lesson(a)
                if (a.correct == true) textUnderstood(a, ::signal) else textNotUnderstood(a, tagsOf(l, question(l, a)), SignalKind.TEXT_NOT_UNDERSTOOD, ::signal)
            }
        val chunkItems = first.filter { it.answer.mode == ListeningMode.CHUNK }.mapNotNull { a -> ChunkListeningRecords.parse(a.questionId)?.let { a to it } }
        chunkItems.forEach { (a, ref) ->
            val help = a.answer.assistance
            val right = chunkRight(a)
            when {
                help.transcriptShown && help.hintsUsed > 0 -> textNotUnderstood(a, lesson(a).skillTags, SignalKind.MEANING_NEEDED, ::signal)
                help.transcriptShown && right -> textUnderstood(a, ::signal)
                help.transcriptShown -> textNotUnderstood(a, lesson(a).skillTags, SignalKind.TEXT_NOT_UNDERSTOOD, ::signal)
                help.hintsUsed == 0 && right && help.playbackSpeed >= 1.0f && ref.kind in setOf(ChunkItem.Kind.CHUNK, ChunkItem.Kind.GROUP) -> {
                    signal(SOUND_RECOGNITION, SignalKind.HEARD_CLEARLY, false, HEARD_SOUND, a)
                    signal(VOCABULARY_GAP, SignalKind.HEARD_CLEARLY, false, HEARD_WORDS, a)
                    signal(GRAMMAR_GAP, SignalKind.HEARD_CLEARLY, false, HEARD_WORDS, a)
                }
            }
        }

        // 3, 9. Dictation: which sounds were missed.
        val dictationFirst = first.filter { it.answer.mode == ListeningMode.DICTATION }
        dictationFirst.forEach { a ->
            val record = input.dictation[a.requestId] ?: return@forEach
            val listening = record.errors.count { it.type in listeningErrors }
            if (listening > 0) signal(SOUND_RECOGNITION, SignalKind.DICTATION_SOUND_ERRORS, true, (DICTATION_PER_ERROR * listening).coerceAtMost(1.0), a)
            else if (record.listeningAccuracy >= DICTATION_CLEAN_ACCURACY) signal(SOUND_RECOGNITION, SignalKind.DICTATION_CLEAN, false, 1.0, a)
            if (record.errors.any { it.type == DictationErrorType.CONJUGATION }) signal(GRAMMAR_GAP, SignalKind.DICTATION_CONJUGATION, true, DICTATION_CONJUGATION_W, a)
            if (record.errors.any { it.type == DictationErrorType.CONTRACTION }) signal(REDUCED_SPEECH, SignalKind.DICTATION_CONTRACTION, true, 1.0, a)
        }

        // 4. Understood when slowed down, not at natural speed: compared within each kind of exercise.
        val chunkOutcomes = chunkItems.filter { (a, ref) -> !a.answer.assistance.usedHelp && ref.kind != ChunkItem.Kind.TRANSFER }.map { (a, _) -> Outcome(a, lesson(a), chunkRight(a)) }
        val dictationOutcomes = dictationFirst.map { a -> Outcome(a, lesson(a), (input.dictation[a.requestId]?.listeningAccuracy ?: a.answer.score) >= DICTATION_RIGHT) }
        listOf(graded, chunkOutcomes, dictationOutcomes).forEach { group ->
            val (natural, slow) = group.partition { it.attempt.answer.assistance.playbackSpeed >= 1.0f }
            compare(PROCESSING_SPEED, natural, slow)
        }

        // 5. Each chunk understood, the whole sentence not.
        chunkItems.groupBy { (a, ref) -> a.lessonId to ref.drillId }.values.forEach { items ->
            val parts = items.filter { it.second.kind == ChunkItem.Kind.CHUNK || it.second.kind == ChunkItem.Kind.GROUP }.map { it.first }
            val sentence = items.firstOrNull { it.second.kind == ChunkItem.Kind.SENTENCE }?.first ?: return@forEach
            if (sentence.answer.assistance.usedHelp) return@forEach
            when {
                chunkRight(sentence) -> signal(LONG_SENTENCE, SignalKind.SENTENCE_UNDERSTOOD, false, 1.0, sentence)
                parts.isNotEmpty() && parts.all { chunkRight(it) && !it.answer.assistance.usedHelp } ->
                    signal(LONG_SENTENCE, SignalKind.CHUNKS_CLEAR_SENTENCE_NOT, true, 1.0, sentence)
            }
        }

        // 6, 7. Kinds of question compared with the others (different lessons, same exam conditions).
        val retention = { o: Outcome -> o.lesson.questionType == ListeningQuestionType.TASK_BASED || ListeningSkill.INFORMATION_RETENTION in tagsOf(o.lesson, question(o.lesson, o.attempt)) }
        val mainIdea = { o: Outcome -> o.lesson.questionType == ListeningQuestionType.SUMMARY_COMPREHENSION || ListeningSkill.MAIN_IDEA_COMPREHENSION in tagsOf(o.lesson, question(o.lesson, o.attempt)) }
        compare(INFORMATION_RETENTION, exam.filter(retention), exam.filter { !retention(it) && !mainIdea(it) })
        compare(MAIN_IDEA, exam.filter(mainIdea), exam.filter { !mainIdea(it) && (it.lesson.questionType == ListeningQuestionType.POINT_COMPREHENSION || it.lesson.questionType == ListeningQuestionType.TASK_BASED) })

        // 9. Lines with reduced speech compared with the others.
        val reduced = { o: Outcome -> ListeningSkill.REDUCED_SPEECH_RECOGNITION in tagsOf(o.lesson, question(o.lesson, o.attempt)) }
        compare(REDUCED_SPEECH, graded.filter(reduced), graded.filter { !reduced(it) })

        // 8. Quick response: under the timer, and how long a right reply took.
        val quick = independent.filter { it.answer.mode == ListeningMode.QUICK_RESPONSE }
        val (underTimer, untimed) = quick.partition(timed)
        val untimedGraded = untimed.filter { it.correct != null }
        val reflex = DiagnosisComparison(underTimer.count { it.correct == true }, underTimer.size, untimedGraded.count { it.correct == true }, untimedGraded.size)
        if (reflex.targetTotal + reflex.referenceTotal > 0) comparisons[CONVERSATIONAL_REFLEX] = reflex
        // The replies are known when there is time: only then is slowness about reflex.
        if (untimedGraded.size >= MIN_GROUP && untimedGraded.count { it.correct == true }.toDouble() / untimedGraded.size >= REFERENCE_ACCURACY) {
            underTimer.forEach { a ->
                val ms = a.answer.responseTimeMs
                when {
                    a.correct != true -> signal(CONVERSATIONAL_REFLEX, SignalKind.QUICK_MISSED_UNDER_TIME, true, 1.0, a)
                    ms == null -> Unit
                    ms <= QUICK_FAST_MS -> signal(CONVERSATIONAL_REFLEX, SignalKind.QUICK_FAST, false, 1.0, a)
                    ms <= QUICK_SLOW_MS -> signal(CONVERSATIONAL_REFLEX, SignalKind.QUICK_FAST, false, QUICK_TIME_W, a)
                    else -> signal(CONVERSATIONAL_REFLEX, SignalKind.QUICK_SLOW, true, QUICK_TIME_W, a)
                }
            }
            untimedGraded.filter { it.correct == true }.forEach { a ->
                val ms = a.answer.responseTimeMs ?: return@forEach
                if (ms > QUICK_SLOW_MS) signal(CONVERSATIONAL_REFLEX, SignalKind.QUICK_SLOW, true, QUICK_TIME_W, a)
                else if (ms <= QUICK_FAST_MS) signal(CONVERSATIONAL_REFLEX, SignalKind.QUICK_FAST, false, QUICK_TIME_W, a)
            }
        }

        // What the learner said (any attempt; weaker when the answer was right anyway).
        val byId = input.attempts.associateBy { it.requestId }
        input.selfReports.filter { it.lessonId in input.lessons }.forEach { r ->
            val a = byId[r.requestId] ?: return@forEach
            val w = if (a.correct == true) SELF_REPORT_RIGHT else SELF_REPORT_WRONG
            r.reasons.forEach { reason ->
                val h = when (reason) {
                    ListeningDifficultyReason.UNKNOWN_WORD -> VOCABULARY_GAP
                    ListeningDifficultyReason.GRAMMAR -> GRAMMAR_GAP
                    ListeningDifficultyReason.SOUND_RECOGNITION -> SOUND_RECOGNITION
                    ListeningDifficultyReason.LONG_SENTENCE -> LONG_SENTENCE
                    ListeningDifficultyReason.MEMORY -> INFORMATION_RETENTION
                    ListeningDifficultyReason.DISTRACTOR -> null
                }
                if (h != null) signal(h, SignalKind.SELF_REPORT, true, w, a)
            }
        }
        return Result(out, comparisons)
    }

    /** Enough answers on both sides, the reference mostly right and not easier. */
    private fun comparable(target: List<Outcome>, reference: List<Outcome>): Boolean {
        if (target.size < MIN_GROUP || reference.size < MIN_GROUP) return false
        if (reference.count { it.right }.toDouble() / reference.size < REFERENCE_ACCURACY) return false
        return reference.map { it.difficulty }.average() >= target.map { it.difficulty }.average() - MAX_EASIER
    }

    private fun chunkRight(a: ListeningAttempt): Boolean = a.correct ?: (a.answer.score >= 1.0)

    private fun question(l: ListeningLesson, a: ListeningAttempt): ListeningQuestion? = l.questions.firstOrNull { it.id == a.questionId }

    private fun tagsOf(l: ListeningLesson, q: ListeningQuestion?): Set<ListeningSkill> = q?.skillTags?.takeIf { it.isNotEmpty() } ?: l.skillTags

    private fun textUnderstood(a: ListeningAttempt, signal: (ListeningHypothesis, SignalKind, Boolean, Double, ListeningAttempt) -> Unit) {
        signal(SOUND_RECOGNITION, SignalKind.TEXT_UNDERSTOOD, true, TEXT, a)
        signal(VOCABULARY_GAP, SignalKind.TEXT_UNDERSTOOD, false, TEXT, a)
        signal(GRAMMAR_GAP, SignalKind.TEXT_UNDERSTOOD, false, TEXT, a)
    }

    /** Split between words and grammar; tilted by the item's tags when only one of them is tagged. */
    private fun textNotUnderstood(a: ListeningAttempt, tags: Set<ListeningSkill>, kind: SignalKind, signal: (ListeningHypothesis, SignalKind, Boolean, Double, ListeningAttempt) -> Unit) {
        val v = ListeningSkill.VOCABULARY_RECOGNITION in tags
        val g = ListeningSkill.GRAMMAR_RECOGNITION in tags
        val (wv, wg) = when {
            v && !g -> 0.8 to 0.2
            g && !v -> 0.2 to 0.8
            else -> TEXT to TEXT
        }
        signal(VOCABULARY_GAP, kind, true, wv, a)
        signal(GRAMMAR_GAP, kind, true, wg, a)
    }
}
