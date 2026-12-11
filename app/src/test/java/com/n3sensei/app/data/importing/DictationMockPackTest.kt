package com.n3sensei.app.data.importing

import com.n3sensei.app.domain.listening.dictation.DictationChecker
import com.n3sensei.app.domain.listening.dictation.DictationPlan
import com.n3sensei.app.domain.listening.dictation.JapaneseText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.zip.ZipFile

/** The debug mock pack's dictation items: usable, and their transcript and full-kana forms are accepted. */
class DictationMockPackTest {

    private val packJson: String = ZipFile(File("src/debug/assets/listening-packs/sample-listening-mock-v1.n3lpack")).use { zip ->
        zip.getInputStream(zip.getEntry("pack.json")).readBytes().decodeToString()
    }

    @Test
    fun everyItem_isUsable_andItsTranscriptAndKanaForm_areCorrect() {
        val draft = ListeningPackParser.parse(packJson).draft!!
        val lessons = draft.lessons.associateBy { it.id }
        val items = draft.lessons.flatMap { l -> l.dictations.map { l to it } }
        assertEquals(5, items.size)
        items.forEach { (lesson, item) ->
            val plan = DictationPlan.of(lesson, item, lessons)
            assertTrue("${lesson.id}/${item.id}: ${plan.problems}", plan.usable && plan.problems.isEmpty())
            val target = plan.main!!.target
            assertTrue(DictationChecker.check(target, target.text).correct)
            val kana = target.units.joinToString("") { u -> u.reading?.let(JapaneseText::clean) ?: u.writings.firstOrNull().orEmpty() }
            assertTrue("${item.id}: $kana", DictationChecker.check(target, kana).correct)
        }
        assertEquals(2, items.count { (l, d) -> DictationPlan.of(l, d, lessons).similar != null })
    }
}
