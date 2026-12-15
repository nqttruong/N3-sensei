package com.n3sensei.app.domain.listening.session

import com.n3sensei.app.domain.listening.ListeningQuestionType
import com.n3sensei.app.domain.listening.ListeningTestData
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Per question type: the spec matches the test format, a valid lesson plans its audio in the type's order, a broken one is reported. */
class ListeningTypeSpecTest {

    @Test
    fun specs_matchTheTypeFormat() {
        ListeningQuestionType.entries.forEach { t ->
            val spec = ListeningTypeSpec.of(t)
            assertEquals(t.optionCount, spec.optionCount)
            assertEquals(t.optionPresentation, spec.optionPresentation)
        }
    }

    @Test
    fun everyType_validLesson_hasNoProblem_andPlaysInItsOrder() {
        ListeningQuestionType.entries.forEach { t ->
            val lesson = ListeningTestData.lesson("l", t)
            assertEquals("$t", emptyList<LessonProblem>(), ListeningLessonCheck.problems(lesson))
            val parts = ListeningPlaybackPlan.of(lesson).mapNotNull { it.part }.distinct()
            val expected = ListeningTypeSpec.of(t).playback.filter { it != PlaybackPart.READING_TIME || ListeningTypeSpec.of(t).readingTimeMs > 0 }
                .filter { it != PlaybackPart.SPOKEN_OPTIONS || !ListeningTypeSpec.of(t).optionsPrinted }.distinct()
            assertEquals("$t", expected, parts)
            val options = ListeningPlaybackPlan.of(lesson).mapNotNull { it.optionId }
            assertEquals("$t", if (ListeningTypeSpec.of(t).optionsPrinted) emptyList() else lesson.questions.first().options.map { it.id }, options)
        }
    }

    @Test
    fun everyType_brokenLesson_isReported() {
        ListeningQuestionType.entries.forEach { t ->
            val lesson = ListeningTestData.lesson("l", t)
            val q = lesson.questions.first()
            val broken = lesson.copy(questions = listOf(q.copy(options = q.options.dropLast(1))))
            assertTrue("$t", LessonProblem.WRONG_OPTION_COUNT in ListeningLessonCheck.problems(broken))
            assertTrue("$t", LessonProblem.NO_MAIN_AUDIO in ListeningLessonCheck.problems(lesson.copy(audio = emptyList())))
            assertTrue("$t", ListeningPlaybackPlan.of(lesson.copy(audio = emptyList())).isEmpty())
        }
        // 発話表現 needs its picture: a written situation alone is not the item.
        val expression = ListeningTestData.lesson("e", ListeningQuestionType.EXPRESSION).copy(images = emptyList())
        assertTrue(LessonProblem.NO_SITUATION in ListeningLessonCheck.problems(expression))
        val spoken = ListeningTestData.lesson("s", ListeningQuestionType.QUICK_RESPONSE)
        val q = spoken.questions.first()
        assertTrue(LessonProblem.SPOKEN_OPTION_WITHOUT_AUDIO in ListeningLessonCheck.problems(spoken.copy(questions = listOf(q.copy(options = q.options.map { it.copy(audio = null) })))))
    }

    @Test
    fun setup_filtersDifficultyTopicAndCount() {
        val lessons = (1..5).map { d -> ListeningTestData.lesson("l$d", ListeningQuestionType.TASK_BASED) }.mapIndexed { i, l ->
            com.n3sensei.app.domain.listening.ListeningLessonSummary(l.id, l.packId, 1, l.questionType, i + 1, if (i % 2 == 0) "work" else "school", l.title, 1, 1, l.reviewStatus, "h")
        }
        assertEquals(listOf("l4", "l5"), SessionSetup(difficulty = DifficultyBand.HARD).select(lessons).map { it.id })
        assertEquals(listOf("l1", "l3"), SessionSetup(topic = "work", count = 2).select(lessons).map { it.id })
        assertTrue(SessionSetup(difficulty = DifficultyBand.MEDIUM, topic = "school").select(lessons).isEmpty())
    }
}
