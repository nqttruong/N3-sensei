package com.n3sensei.app.data.importing

import com.n3sensei.app.domain.listening.ContentReviewStatus
import com.n3sensei.app.domain.listening.ListeningPracticeKind
import com.n3sensei.app.domain.listening.ListeningQuestionType
import com.n3sensei.app.domain.listening.dictation.DictationChecker
import com.n3sensei.app.domain.listening.dictation.DictationPlan
import com.n3sensei.app.domain.listening.dictation.JapaneseText
import com.n3sensei.app.domain.listening.session.ListeningLessonCheck
import com.n3sensei.app.domain.listening.validation.ListeningIssueCode
import com.n3sensei.app.domain.listening.validation.ListeningPackValidator
import com.n3sensei.app.domain.listening.validation.ListeningSeverity
import com.n3sensei.app.domain.listening.validation.ListeningValidationPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.zip.ZipFile

/**
 * The 35-lesson bank (N3_Sensei_Listening_35_Bai) as the debug build ships it: parsed and validated by the app's own
 * rules, 5 lessons of each kind, every lesson ready in its own mode, every file it names in the archive, and not
 * approved (a test pack until a person reviews it).
 */
class SeedListeningPackTest {

    private val archive = File("src/debug/assets/listening-packs/n3-sensei-listening-seed-001-v1.n3lpack")
    private val entries: Set<String> = ZipFile(archive).use { z -> z.entries().asSequence().map { it.name }.toSet() }
    private val draft = ZipFile(archive).use { zip -> ListeningPackParser.parse(zip.getInputStream(zip.getEntry("pack.json")).readBytes().decodeToString()) }
        .also { assertEquals(emptyList<Any>(), it.issues) }.draft!!
    private val lessons = draft.lessons.associateBy { it.id }

    @Test
    fun validates_withoutError_andOnlyFailsTheApprovalGate() {
        val test = ListeningPackValidator.validate(draft, ListeningValidationPolicy(requireApproved = false))
        assertEquals(emptyList<Any>(), test.filter { it.severity == ListeningSeverity.ERROR })
        val release = ListeningPackValidator.validate(draft).filter { it.severity == ListeningSeverity.ERROR }
        assertTrue(release.isNotEmpty())
        assertTrue(release.all { it.code == ListeningIssueCode.NOT_APPROVED })
        assertTrue(draft.lessons.none { it.reviewStatus == ContentReviewStatus.APPROVED })
    }

    @Test
    fun fiveOfEachKind() {
        assertEquals(35, draft.lessons.size)
        ListeningQuestionType.entries.forEach { t -> assertEquals("$t", 5, draft.lessons.count { it.practice == null && it.questionType == t }) }
        ListeningPracticeKind.entries.forEach { k -> assertEquals("$k", 5, draft.lessons.count { it.practice == k }) }
    }

    @Test
    fun everyLesson_isReady_andEveryFileIsInTheArchive() {
        draft.lessons.forEach { l ->
            assertEquals(l.id, emptyList<Any>(), ListeningLessonCheck.readiness(l, lessons))
            (l.audio.map { it.path } + l.images.map { it.path }).forEach { assertTrue("${l.id}: $it", it in entries) }
        }
        draft.lessons.filter { it.practice == null && it.questionType == ListeningQuestionType.EXPRESSION }.forEach { assertEquals(1, it.images.size) }
    }

    @Test
    fun dictation_acceptsTheTranscriptAndItsKana() {
        val items = draft.lessons.flatMap { l -> l.dictations.map { l to it } }
        assertEquals(5, items.size)
        items.forEach { (lesson, item) ->
            val plan = DictationPlan.of(lesson, item, lessons)
            assertTrue("${lesson.id}: ${plan.problems}", plan.usable)
            val target = plan.main!!.target
            assertTrue(DictationChecker.check(target, target.text).correct)
            val kana = target.units.joinToString("") { u -> u.reading?.let(JapaneseText::clean) ?: u.writings.firstOrNull().orEmpty() }
            assertTrue("${lesson.id}: $kana", DictationChecker.check(target, kana).correct)
        }
    }
}
