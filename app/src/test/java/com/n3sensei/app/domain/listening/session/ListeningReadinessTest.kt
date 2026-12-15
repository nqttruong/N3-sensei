package com.n3sensei.app.domain.listening.session

import com.n3sensei.app.domain.listening.LessonScope
import com.n3sensei.app.domain.listening.ListeningPracticeKind
import com.n3sensei.app.domain.listening.ListeningQuestionType
import com.n3sensei.app.domain.listening.ListeningTestData
import com.n3sensei.app.domain.listening.chunk.ChunkTestData
import com.n3sensei.app.domain.listening.dictation.DictationTestData
import com.n3sensei.app.feature.listening.FakeListeningStore
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Readiness by kind: each kind has its own needs (a dictation needs no options, a chunk lesson needs timed chunks). */
class ListeningReadinessTest {

    private val chunk = ChunkTestData.lesson("chunk-a").copy(practice = ListeningPracticeKind.CHUNK_LISTENING, questions = emptyList())
    private val dictation = DictationTestData.lesson("dict-a").copy(practice = ListeningPracticeKind.DICTATION, questions = emptyList())

    @Test
    fun everyJlptType_complete_isReady() {
        ListeningQuestionType.entries.forEach { t ->
            assertEquals("$t", emptyList<LessonProblem>(), ListeningLessonCheck.readiness(ListeningTestData.lesson("l", t)))
        }
    }

    @Test
    fun practiceLessons_needNoQuestion_butTheirOwnItems() {
        assertEquals(emptyList<LessonProblem>(), ListeningLessonCheck.readiness(chunk))
        assertEquals(emptyList<LessonProblem>(), ListeningLessonCheck.readiness(dictation))
        // Never a JLPT session slot.
        assertEquals(listOf(LessonProblem.NOT_A_JLPT_QUESTION), ListeningLessonCheck.problems(chunk))
        assertEquals(listOf(LessonProblem.NOT_A_JLPT_QUESTION), ListeningLessonCheck.problems(dictation))
    }

    @Test
    fun chunkLesson_withoutTimedChunks_isNotReady() {
        val untimed = chunk.copy(utterances = chunk.utterances.map { u -> u.copy(chunks = u.chunks.map { it.copy(audio = null) }) })
        assertEquals(listOf(LessonProblem.PRACTICE_ITEM_UNUSABLE), ListeningLessonCheck.readiness(untimed))
        assertEquals(listOf(LessonProblem.PRACTICE_ITEM_UNUSABLE), ListeningLessonCheck.readiness(chunk.copy(chunkDrills = emptyList())))
    }

    @Test
    fun dictation_withoutAudio_isNotReady() {
        val silent = dictation.copy(utterances = dictation.utterances.map { it.copy(audio = null) })
        assertEquals(listOf(LessonProblem.PRACTICE_ITEM_UNUSABLE), ListeningLessonCheck.readiness(silent))
    }

    @Test
    fun expression_needsItsPicture_quick_needsSpokenOptions() {
        val expression = ListeningTestData.lesson("e", ListeningQuestionType.EXPRESSION)
        assertTrue(LessonProblem.NO_SITUATION in ListeningLessonCheck.readiness(expression.copy(images = emptyList())))
        val quick = ListeningTestData.lesson("q", ListeningQuestionType.QUICK_RESPONSE)
        val q = quick.questions.first()
        val noOptionAudio = quick.copy(questions = listOf(q.copy(options = q.options.map { it.copy(audio = null) })))
        assertTrue(LessonProblem.SPOKEN_OPTION_WITHOUT_AUDIO in ListeningLessonCheck.readiness(noOptionAudio))
        val noAnswer = quick.copy(questions = listOf(q.copy(correctOptionId = "nope")))
        assertTrue(LessonProblem.NO_QUESTION in ListeningLessonCheck.readiness(noAnswer))
    }

    @Test
    fun unavailableLessons_combinesContentAndFiles_byScope() = runTest {
        val ready = ListeningTestData.lesson("ok", ListeningQuestionType.POINT_COMPREHENSION)
        val broken = ListeningTestData.lesson("broken", ListeningQuestionType.POINT_COMPREHENSION).copy(audio = emptyList())
        val gone = ListeningTestData.lesson("gone", ListeningQuestionType.SUMMARY_COMPREHENSION)
        val store = FakeListeningStore(listOf(ready, broken, gone, chunk, dictation))
        store.missingMediaOf += "gone"
        val all = store.unavailableLessons()
        assertEquals(setOf("broken", "gone"), all.keys)
        assertTrue(LessonProblem.NO_MAIN_AUDIO in all.getValue("broken"))
        assertEquals(listOf(LessonProblem.AUDIO_FILE_MISSING), all.getValue("gone"))
        assertFalse("chunk-a" in all || "dict-a" in all)
        store.missingMediaOf += "dict-a"
        assertEquals(setOf("dict-a"), store.unavailableLessons(LessonScope.PRACTICE).keys)
    }
}
