package com.n3sensei.app.domain.listening.diagnosis

import com.n3sensei.app.domain.listening.DrillOption
import com.n3sensei.app.domain.listening.DrillQuestion
import com.n3sensei.app.domain.listening.ListeningAnswer
import com.n3sensei.app.domain.listening.ListeningAssistance
import com.n3sensei.app.domain.listening.ListeningAttempt
import com.n3sensei.app.domain.listening.ListeningChunkDrill
import com.n3sensei.app.domain.listening.ListeningDictation
import com.n3sensei.app.domain.listening.ListeningDifficultyReason
import com.n3sensei.app.domain.listening.ListeningLesson
import com.n3sensei.app.domain.listening.ListeningMode
import com.n3sensei.app.domain.listening.ListeningQuestionType
import com.n3sensei.app.domain.listening.ListeningSelfReport
import com.n3sensei.app.domain.listening.ListeningSkill
import com.n3sensei.app.domain.listening.ListeningTestData
import com.n3sensei.app.domain.listening.chunk.ChunkItem
import com.n3sensei.app.domain.listening.chunk.ChunkListeningRecords
import com.n3sensei.app.domain.listening.dictation.DictationError
import com.n3sensei.app.domain.listening.dictation.DictationErrorType
import com.n3sensei.app.domain.listening.dictation.DictationEvidence
import com.n3sensei.app.domain.listening.dictation.DictationRecord
import com.n3sensei.app.domain.listening.dictation.DictationRecords
import java.time.Instant

/** Builds a simulated learner: lessons, and answers as the app stores them. */
class LearnerSim(private val t0: Instant = Instant.parse("2026-12-01T00:00:00Z")) {
    val lessons = linkedMapOf<String, ListeningLesson>()
    val attempts = mutableListOf<ListeningAttempt>()
    val dictation = mutableMapOf<String, DictationRecord>()
    val reports = mutableListOf<ListeningSelfReport>()
    val timed = mutableSetOf<String>()
    private var n = 0
    private val numbers = mutableMapOf<String, Int>()

    fun lesson(
        id: String, type: ListeningQuestionType = ListeningQuestionType.TASK_BASED, difficulty: Int = 3, topic: String = "topic-$id",
        tags: Set<ListeningSkill> = emptySet(), questionTags: Set<ListeningSkill> = emptySet(), drills: Int = 0, dictations: Int = 0,
    ): ListeningLesson {
        val base = ListeningTestData.lesson(id, type, sortOrder = lessons.size)
        val check = DrillQuestion("c", "?", null, listOf(DrillOption("1", "a", null), DrillOption("2", "b", null)), "1", "")
        val l = base.copy(
            difficulty = difficulty, topic = topic, skillTags = tags,
            questions = base.questions.map { it.copy(skillTags = questionTags) },
            chunkDrills = (1..drills).map { ListeningChunkDrill("d$it", 0, emptyList(), emptyList(), check, null) },
            dictations = (1..dictations).map { ListeningDictation("x$it", 0) },
        )
        lessons[id] = l
        return l
    }

    private fun add(
        lessonId: String, mode: ListeningMode, question: String?, correct: Boolean?, score: Double,
        speed: Float = 1f, transcript: Boolean = false, hints: Int = 0, ms: Long? = null, session: String? = null, option: String? = "1",
    ): ListeningAttempt {
        val l = lessons.getValue(lessonId)
        val at = t0.plusSeconds(60L * ++n)
        val key = "$lessonId|$question|$mode"
        val number = (numbers[key] ?: 0) + 1
        numbers[key] = number
        val answer = ListeningAnswer(
            "r$n", session, null, lessonId, question, 0, 1, l.contentHash, l.questionType, mode, option, null, correct, score,
            ListeningAssistance(1, speed, transcript, hints), ms, at, at,
        )
        return ListeningAttempt(answer, number).also { attempts += it }
    }

    fun exam(lessonId: String, right: Boolean, speed: Float = 1f, transcript: Boolean = false) =
        add(lessonId, ListeningMode.EXAM, "$lessonId-q1", right, if (right) 1.0 else 0.0, speed, transcript)

    /** A chunk-drill item; [right] is a self-rating (CLEAR / UNSURE). */
    fun chunk(lessonId: String, drill: String, key: String, right: Boolean, transcript: Boolean = false, meaning: Boolean = false, speed: Float = 1f) =
        add(lessonId, ListeningMode.CHUNK, ChunkListeningRecords.questionId(drill, key), null, if (right) 1.0 else 0.0, speed, transcript, if (meaning) 1 else 0, option = if (right) "CLEAR" else "UNSURE")

    /** A whole drill: every chunk / the sentence as given. */
    fun drill(lessonId: String, drill: String, chunksClear: Boolean, sentenceClear: Boolean) {
        chunk(lessonId, drill, ChunkItem.chunk(0), chunksClear)
        chunk(lessonId, drill, ChunkItem.chunk(1), chunksClear)
        chunk(lessonId, drill, ChunkItem.SENTENCE, sentenceClear)
    }

    fun dictate(lessonId: String, item: String, errors: List<DictationErrorType> = emptyList(), listening: Double = if (errors.isEmpty()) 1.0 else 0.6, speed: Float = 1f): ListeningAttempt {
        val a = add(lessonId, ListeningMode.DICTATION, DictationRecords.questionId(item), errors.isEmpty(), listening, speed)
        dictation[a.requestId] = DictationRecord(a.requestId, lessonId, item, 10, listening, listening, errors.map { DictationError(it, DictationEvidence.MISSING_TEXT, "あ", "", 0, 1, 0, 0) })
        return a
    }

    fun quick(lessonId: String, right: Boolean, ms: Long?, timer: Boolean): ListeningAttempt {
        val session = if (timer) "timed" else "untimed"
        if (timer) timed += session
        return add(lessonId, ListeningMode.QUICK_RESPONSE, "$lessonId-q1", right, if (right) 1.0 else 0.0, ms = ms, session = session, option = if (right || ms != null) "1" else null)
    }

    fun report(a: ListeningAttempt, vararg reasons: ListeningDifficultyReason) {
        reports += ListeningSelfReport(a.requestId, a.lessonId, null, reasons.toSet(), a.answer.completedAt)
    }

    fun input() = DiagnosisInput(attempts.toList(), lessons.toMap(), dictation.toMap(), reports.toList(), timed.toSet())

    fun report(): DiagnosisReport = ListeningDiagnosisEngine.diagnose(input())
}
