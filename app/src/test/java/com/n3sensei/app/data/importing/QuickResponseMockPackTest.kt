package com.n3sensei.app.data.importing

import com.n3sensei.app.domain.listening.ListeningQuestionType
import com.n3sensei.app.domain.listening.ListeningResponseFunction
import com.n3sensei.app.domain.listening.session.ListeningLessonCheck
import com.n3sensei.app.domain.listening.session.ListeningPlaybackPlan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.zip.ZipFile

/** The debug mock pack's 即時応答 lines: playable, and every situation of Quick Response Training is covered. */
class QuickResponseMockPackTest {

    private val packJson: String = ZipFile(File("src/debug/assets/listening-packs/sample-listening-mock-v1.n3lpack")).use { zip ->
        zip.getInputStream(zip.getEntry("pack.json")).readBytes().decodeToString()
    }

    @Test
    fun everyLine_isPlayable_andEveryFunctionIsCovered() {
        val draft = ListeningPackParser.parse(packJson).draft!!
        val lines = draft.lessons.filter { it.questionType == ListeningQuestionType.QUICK_RESPONSE }
        assertEquals(11, lines.size)
        lines.forEach { l ->
            assertTrue("${l.id}: ${ListeningLessonCheck.problems(l)}", ListeningLessonCheck.problems(l).isEmpty())
            assertTrue(l.id, l.responseFunctions.isNotEmpty())
            // The queue ends with the last option: the response time starts when everything has been heard.
            assertEquals(l.questions.single().options.last().id, ListeningPlaybackPlan.of(l).last().optionId)
        }
        assertEquals(ListeningResponseFunction.entries.toSet(), lines.flatMap { it.responseFunctions }.toSet())
        assertTrue(lines.map { it.difficulty }.toSet().size >= 3)
        assertTrue(draft.lessons.filter { it.questionType != ListeningQuestionType.QUICK_RESPONSE }.all { it.responseFunctions.isEmpty() })
    }
}
