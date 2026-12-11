package com.n3sensei.app.domain.listening.dictation

import com.n3sensei.app.domain.listening.ListeningAnswer
import com.n3sensei.app.domain.listening.ListeningAssistance
import com.n3sensei.app.domain.listening.ListeningAttempt
import com.n3sensei.app.domain.listening.ListeningMode
import java.time.Instant

/** What is stored with a dictation attempt besides the attempt row: the scores and the error evidence. */
data class DictationRecord(
    val requestId: String,
    val lessonId: String,
    val itemId: String,
    val expectedLength: Int,
    val accuracy: Double,
    val listeningAccuracy: Double,
    val errors: List<DictationError>,
)

/**
 * A dictation answer as a [ListeningAttempt] (mode DICTATION, question id `dictation:<item>`, the
 * typed text, score = exact accuracy, correct = no error) plus its [DictationRecord].
 */
object DictationRecords {
    private const val PREFIX = "dictation:"

    fun questionId(itemId: String) = "$PREFIX$itemId"

    fun itemOf(questionId: String?): String? = questionId?.takeIf { it.startsWith(PREFIX) }?.removePrefix(PREFIX)

    fun answer(requestId: String, task: DictationTask, progress: DictationProgress, result: DictationResult, completedAt: Instant): ListeningAnswer {
        val started = progress.firstPlayedAt?.let(Instant::ofEpochMilli) ?: completedAt
        return ListeningAnswer(
            requestId = requestId,
            sessionId = null,
            slotPosition = null,
            lessonId = task.lesson.id,
            questionId = questionId(task.item.id),
            utteranceIndex = task.item.utteranceIndex,
            lessonRevision = task.lesson.revision,
            contentHash = task.lesson.contentHash,
            questionType = task.lesson.questionType,
            mode = ListeningMode.DICTATION,
            selectedOptionId = null,
            typedText = progress.answer ?: result.answer,
            correct = result.correct,
            score = result.accuracy,
            // Replays and a slower speed are listening conditions, not help; no text is shown before the answer.
            assistance = ListeningAssistance(progress.listens, progress.slowestSpeed, transcriptShown = false, hintsUsed = 0),
            responseTimeMs = null,
            startedAt = started,
            completedAt = completedAt,
            activeMs = progress.firstPlayedAt?.let { f -> progress.answeredAt?.let { (it - f).coerceAtLeast(0) } },
        )
    }

    fun record(requestId: String, task: DictationTask, result: DictationResult) =
        DictationRecord(requestId, task.lesson.id, task.item.id, result.expectedLength, result.accuracy, result.listeningAccuracy, result.errors)
}

/**
 * Dictation progress. Averages use FIRST attempts only: writing a line again after seeing its
 * correction shows memory, not listening, so repeats never raise them.
 */
data class DictationStats(
    val linesPractised: Int,
    val attempts: Int,
    val firstTries: Int,
    /** Mean listening accuracy (writing errors excluded) of first attempts; null without any. */
    val averageListening: Double?,
    val averageAccuracy: Double?,
    /** Errors of first attempts by type. */
    val errorsByType: Map<DictationErrorType, Int>,
) {
    companion object {
        val EMPTY = DictationStats(0, 0, 0, null, null, emptyMap())

        fun of(attempts: List<ListeningAttempt>, records: List<DictationRecord>): DictationStats {
            val dictation = attempts.filter { it.answer.mode == ListeningMode.DICTATION }
            if (dictation.isEmpty()) return EMPTY
            val byId = records.associateBy { it.requestId }
            val first = dictation.filter { it.attemptNumber == 1 }.mapNotNull { byId[it.requestId] }
            return DictationStats(
                linesPractised = dictation.map { it.lessonId to it.questionId }.toSet().size,
                attempts = dictation.size,
                firstTries = first.size,
                averageListening = first.takeIf { it.isNotEmpty() }?.map { it.listeningAccuracy }?.average(),
                averageAccuracy = first.takeIf { it.isNotEmpty() }?.map { it.accuracy }?.average(),
                errorsByType = first.flatMap { it.errors }.groupingBy { it.type }.eachCount(),
            )
        }
    }
}
