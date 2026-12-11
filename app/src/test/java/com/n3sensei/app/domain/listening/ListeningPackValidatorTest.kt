package com.n3sensei.app.domain.listening

import com.n3sensei.app.domain.listening.validation.InstalledListeningContent
import com.n3sensei.app.domain.listening.validation.ListeningIssueCode
import com.n3sensei.app.domain.listening.validation.ListeningIssueCode.ANSWER_NOT_AN_OPTION
import com.n3sensei.app.domain.listening.validation.ListeningIssueCode.AUDIO_RANGE_OUT_OF_BOUNDS
import com.n3sensei.app.domain.listening.validation.ListeningIssueCode.BAD_MEDIA_FILE
import com.n3sensei.app.domain.listening.validation.ListeningIssueCode.DIFFICULTY_OUT_OF_RANGE
import com.n3sensei.app.domain.listening.validation.ListeningIssueCode.DUPLICATE_ID
import com.n3sensei.app.domain.listening.validation.ListeningIssueCode.DUPLICATE_OPTION_ID
import com.n3sensei.app.domain.listening.validation.ListeningIssueCode.EVIDENCE_OUT_OF_RANGE
import com.n3sensei.app.domain.listening.validation.ListeningIssueCode.ID_OF_ANOTHER_PACK
import com.n3sensei.app.domain.listening.validation.ListeningIssueCode.INVALID_ID
import com.n3sensei.app.domain.listening.validation.ListeningIssueCode.LESSON_REMOVED
import com.n3sensei.app.domain.listening.validation.ListeningIssueCode.MISSING_APPROVAL
import com.n3sensei.app.domain.listening.validation.ListeningIssueCode.NO_MAIN_AUDIO
import com.n3sensei.app.domain.listening.validation.ListeningIssueCode.NOT_APPROVED
import com.n3sensei.app.domain.listening.validation.ListeningIssueCode.REVISION_NOT_INCREMENTED
import com.n3sensei.app.domain.listening.validation.ListeningIssueCode.SPOKEN_OPTION_WITHOUT_AUDIO
import com.n3sensei.app.domain.listening.validation.ListeningIssueCode.UNKNOWN_AUDIO
import com.n3sensei.app.domain.listening.validation.ListeningIssueCode.UNKNOWN_SPEAKER
import com.n3sensei.app.domain.listening.validation.ListeningIssueCode.UNSUPPORTED_LEVEL
import com.n3sensei.app.domain.listening.validation.ListeningIssueCode.WRONG_OPTION_COUNT
import com.n3sensei.app.domain.listening.validation.ListeningIssueCode.WRONG_OPTION_PRESENTATION
import com.n3sensei.app.domain.listening.validation.ListeningPackDraft
import com.n3sensei.app.domain.listening.validation.ListeningPackValidator
import com.n3sensei.app.domain.listening.validation.ListeningSeverity
import com.n3sensei.app.domain.listening.validation.ListeningValidationPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ListeningPackValidatorTest {

    private val draft = ListeningTestData.draft()

    private fun codes(d: ListeningPackDraft, policy: ListeningValidationPolicy = ListeningValidationPolicy(), installed: InstalledListeningContent = InstalledListeningContent()) =
        ListeningPackValidator.validate(d, policy, installed).map { it.code }.toSet()

    private fun withLesson(index: Int, change: (ListeningLesson) -> ListeningLesson) =
        draft.copy(lessons = draft.lessons.mapIndexed { i, l -> if (i == index) change(l) else l })

    private fun ListeningLesson.withQuestion(change: (ListeningQuestion) -> ListeningQuestion) = copy(questions = questions.map(change))

    @Test
    fun aValidPackOfAllFiveTypes_hasNoIssue() {
        assertEquals(5, draft.lessons.map { it.questionType }.toSet().size)
        assertEquals(emptyList<Any>(), ListeningPackValidator.validate(draft))
    }

    @Test
    fun packLevel_onlyN3_andIdsFollowThePattern() {
        assertTrue(UNSUPPORTED_LEVEL in codes(draft.copy(info = draft.info.copy(jlptLevel = "N2"))))
        assertTrue(INVALID_ID in codes(draft.copy(info = draft.info.copy(id = "Bad Id"))))
        assertTrue(INVALID_ID in codes(withLesson(0) { it.copy(id = "N3L_UPPER") }))
    }

    @Test
    fun duplicateLessonAndQuestionIds_areErrors() {
        val dupLesson = draft.copy(lessons = draft.lessons + draft.lessons[0].copy(sortOrder = 9))
        assertTrue(DUPLICATE_ID in codes(dupLesson))
        val dupQuestion = withLesson(1) { l -> l.withQuestion { it.copy(id = draft.lessons[0].questions[0].id) } }
        assertTrue(DUPLICATE_ID in codes(dupQuestion))
    }

    @Test
    fun optionCountAndPresentation_followTheQuestionType() {
        // QUICK_RESPONSE has 3 spoken options.
        val quick = draft.lessons.indexOfFirst { it.questionType == ListeningQuestionType.QUICK_RESPONSE }
        assertTrue(WRONG_OPTION_COUNT in codes(withLesson(quick) { l -> l.withQuestion { q -> q.copy(options = q.options.take(2)) } }))
        assertTrue(WRONG_OPTION_PRESENTATION in codes(withLesson(quick) { it.copy(optionPresentation = OptionPresentation.PRINTED) }))
        assertTrue(SPOKEN_OPTION_WITHOUT_AUDIO in codes(withLesson(quick) { l -> l.withQuestion { q -> q.copy(options = q.options.map { it.copy(audio = null) }) } }))
        // TASK_BASED has 4 printed options: audio is optional there.
        val task = draft.lessons.indexOfFirst { it.questionType == ListeningQuestionType.TASK_BASED }
        assertTrue(WRONG_OPTION_COUNT in codes(withLesson(task) { l -> l.withQuestion { q -> q.copy(options = q.options.take(3)) } }))
    }

    @Test
    fun answersAndOptions() {
        assertTrue(ANSWER_NOT_AN_OPTION in codes(withLesson(0) { l -> l.withQuestion { it.copy(correctOptionId = "9") } }))
        assertTrue(DUPLICATE_OPTION_ID in codes(withLesson(0) { l -> l.withQuestion { q -> q.copy(options = q.options.map { it.copy(id = "1") }) } }))
        assertTrue(INVALID_ID in codes(withLesson(0) { l -> l.withQuestion { q -> q.copy(options = q.options.mapIndexed { i, o -> if (i == 0) o.copy(id = "A!") else o }) } }))
        assertTrue(EVIDENCE_OUT_OF_RANGE in codes(withLesson(0) { l -> l.withQuestion { it.copy(evidenceUtterances = listOf(7)) } }))
    }

    @Test
    fun audio_rangesStayInsideTheirFile_andReferenceKnownFiles() {
        val lesson = draft.lessons[0]
        assertTrue(AUDIO_RANGE_OUT_OF_BOUNDS in codes(withLesson(0) { l -> l.copy(utterances = l.utterances.map { it.copy(audio = AudioRange("main", 0, lesson.durationMs + 1)) }) }))
        assertTrue(AUDIO_RANGE_OUT_OF_BOUNDS in codes(withLesson(0) { l -> l.copy(utterances = l.utterances.map { it.copy(audio = AudioRange("main", 500, 500)) }) }))
        assertTrue(UNKNOWN_AUDIO in codes(withLesson(0) { l -> l.withQuestion { it.copy(promptAudio = AudioRange("nope", 0, 10)) } }))
        // A chunk's range is checked too.
        assertTrue(AUDIO_RANGE_OUT_OF_BOUNDS in codes(withLesson(0) { l -> l.copy(utterances = l.utterances.map { u -> u.copy(chunks = u.chunks.map { it.copy(audio = AudioRange("slow", 0, 99_999)) }) }) }))
        assertTrue(NO_MAIN_AUDIO in codes(withLesson(0) { l -> l.copy(audio = l.audio.filter { it.role != AudioRole.MAIN }, utterances = l.utterances.map { it.copy(audio = null, chunks = emptyList()) }, questions = l.questions.map { it.copy(promptAudio = null) }) }))
        assertTrue(BAD_MEDIA_FILE in codes(withLesson(0) { l -> l.copy(audio = l.audio.map { it.copy(path = "../../etc/passwd.opus") }) }))
        assertTrue(BAD_MEDIA_FILE in codes(withLesson(0) { l -> l.copy(audio = l.audio.map { it.copy(sha256 = "abc") }) }))
    }

    @Test
    fun speakersDifficultyAndTags() {
        assertTrue(UNKNOWN_SPEAKER in codes(withLesson(0) { l -> l.copy(utterances = l.utterances.map { it.copy(speakerId = "x") }) }))
        assertTrue(DIFFICULTY_OUT_OF_RANGE in codes(withLesson(0) { it.copy(difficulty = 6) }))
        assertTrue(ListeningIssueCode.NO_SKILL_TAG in codes(withLesson(0) { it.copy(skillTags = emptySet()) }))
        assertTrue(ListeningIssueCode.INVALID_TAG in codes(withLesson(0) { it.copy(grammarTags = setOf(" ")) }))
        assertTrue(ListeningIssueCode.LEVEL_MISMATCH in codes(withLesson(0) { it.copy(jlptLevel = "N2") }))
    }

    @Test
    fun review_releaseNeedsApprovedLessonsWithAReviewer_debugMayImportDrafts() {
        val draftLesson = withLesson(0) { it.copy(reviewStatus = ContentReviewStatus.AI_GENERATED, approval = null) }
        assertTrue(NOT_APPROVED in codes(draftLesson))
        assertEquals(emptySet<ListeningIssueCode>(), codes(draftLesson, ListeningValidationPolicy(requireApproved = false)))
        // "APPROVED" without a reviewer is never accepted.
        val unsigned = withLesson(0) { it.copy(approval = null) }
        assertTrue(MISSING_APPROVAL in codes(unsigned))
        assertTrue(MISSING_APPROVAL in codes(unsigned, ListeningValidationPolicy(requireApproved = false)))
    }

    @Test
    fun againstInstalledContent_idsOfAnotherPackAreErrors_changesWithoutNewRevisionAreWarnings() {
        val lesson = draft.lessons[0]
        val installed = InstalledListeningContent(lessonOwners = mapOf(lesson.id to "another-pack"))
        assertTrue(ID_OF_ANOTHER_PACK in codes(draft, installed = installed))
        val questionTaken = InstalledListeningContent(questionOwners = mapOf(lesson.questions[0].id to "another-pack"))
        assertTrue(ID_OF_ANOTHER_PACK in codes(draft, installed = questionTaken))

        val sameRevisionChanged = InstalledListeningContent(sameIdLessons = mapOf(lesson.id to (1 to "old-hash"), "n3l-gone" to (2 to "h")))
        val issues = ListeningPackValidator.validate(draft, installed = sameRevisionChanged)
        assertEquals(setOf(REVISION_NOT_INCREMENTED, LESSON_REMOVED), issues.map { it.code }.toSet())
        assertTrue(issues.all { it.severity == ListeningSeverity.WARNING })
        // Unchanged content at the same revision: nothing to report.
        assertEquals(emptyList<Any>(), ListeningPackValidator.validate(draft, installed = InstalledListeningContent(sameIdLessons = mapOf(lesson.id to (1 to lesson.contentHash)))))
    }
}
