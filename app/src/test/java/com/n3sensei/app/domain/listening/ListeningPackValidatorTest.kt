package com.n3sensei.app.domain.listening

import com.n3sensei.app.domain.listening.DictationWord
import com.n3sensei.app.domain.listening.ListeningDictation
import com.n3sensei.app.domain.listening.dictation.DictationTestData
import com.n3sensei.app.domain.listening.validation.ListeningIssueCode.DRILL_TRANSFER_SAME_SENTENCE
import com.n3sensei.app.domain.listening.validation.ListeningIssueCode.DRILL_UNKNOWN_TRANSFER
import com.n3sensei.app.domain.listening.validation.ListeningIssueCode.DRILL_BAD_RELATION
import com.n3sensei.app.domain.listening.validation.ListeningIssueCode.DRILL_BAD_GROUP
import com.n3sensei.app.domain.listening.validation.ListeningIssueCode.DRILL_CHUNK_WITHOUT_AUDIO
import com.n3sensei.app.domain.listening.validation.ListeningIssueCode.DRILL_TOO_FEW_CHUNKS
import com.n3sensei.app.domain.listening.validation.ListeningIssueCode.DRILL_UTTERANCE_OUT_OF_RANGE
import com.n3sensei.app.domain.listening.chunk.ChunkTestData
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

    @Test
    fun chunkDrills_areChecked() {
        fun drillCodes(lesson: ListeningLesson, others: List<ListeningLesson> = emptyList()) =
            ListeningPackValidator.validate(draft.copy(lessons = listOf(lesson) + others)).map { it.code }.toSet()
        val ok = ChunkTestData.lesson()
        assertEquals(emptySet<Any>(), drillCodes(ok))
        val d = ok.chunkDrills.single()
        fun with(vararg drills: com.n3sensei.app.domain.listening.ListeningChunkDrill) = ChunkTestData.lesson(drills = drills)
        assertTrue(DRILL_UTTERANCE_OUT_OF_RANGE in drillCodes(with(d.copy(utteranceIndex = 9))))
        assertTrue(DRILL_TOO_FEW_CHUNKS in drillCodes(ChunkTestData.lesson(utterances = listOf(ChunkTestData.sentence.copy(chunks = ChunkTestData.sentence.chunks.take(1)), ChunkTestData.newSentence))))
        assertTrue(DRILL_CHUNK_WITHOUT_AUDIO in drillCodes(ChunkTestData.lesson(utterances = listOf(ChunkTestData.sentence.copy(chunks = ChunkTestData.sentence.chunks.map { it.copy(audio = null) }), ChunkTestData.newSentence))))
        assertTrue(DRILL_BAD_GROUP in drillCodes(with(d.copy(groups = listOf(2..1)))))
        assertTrue(DRILL_BAD_GROUP in drillCodes(with(d.copy(groups = listOf(0..4)))))
        assertTrue(DRILL_BAD_RELATION in drillCodes(with(d.copy(relations = d.relations + d.relations[0].copy(toChunk = 0)))))
        assertTrue(DRILL_UNKNOWN_TRANSFER in drillCodes(with(d.copy(transfer = d.transfer!!.copy(lessonId = "missing-lesson")))))
        assertTrue(DRILL_TRANSFER_SAME_SENTENCE in drillCodes(with(d.copy(transfer = d.transfer!!.copy(utteranceIndex = 0)))))
        assertTrue(ANSWER_NOT_AN_OPTION in drillCodes(with(d.copy(check = d.check!!.copy(correctOptionId = "9")))))
        assertTrue(DUPLICATE_ID in drillCodes(with(d, d.copy(check = null))))
        assertTrue(INVALID_ID in drillCodes(with(d.copy(id = "Bad:Id"))))
        // The new sentence may sit in another lesson of the same pack.
        val other = ChunkTestData.lesson("chunk-b", drills = emptyArray())
        assertEquals(emptySet<Any>(), drillCodes(with(d.copy(transfer = d.transfer!!.copy(lessonId = "chunk-b"))), listOf(other.copy(questions = other.questions.map { it.copy(id = "chunk-b-q1") }))))
    }

    @Test
    fun responseFunctions_onlyOnQuickResponseLessons() {
        fun codes(lesson: ListeningLesson) = ListeningPackValidator.validate(draft.copy(lessons = listOf(lesson))).map { it.code }.toSet()
        val functions = setOf(ListeningResponseFunction.REQUEST, ListeningResponseFunction.WORK)
        val quick = ListeningTestData.lesson("qr", ListeningQuestionType.QUICK_RESPONSE).copy(responseFunctions = functions)
        assertTrue(ListeningIssueCode.RESPONSE_FUNCTIONS_ON_OTHER_TYPE !in codes(quick))
        val task = ListeningTestData.lesson("tb", ListeningQuestionType.TASK_BASED).copy(responseFunctions = functions)
        assertTrue(ListeningIssueCode.RESPONSE_FUNCTIONS_ON_OTHER_TYPE in codes(task))
        // Without functions a lesson keeps the hash it had before they existed; with them the hash changes.
        val plain = ListeningTestData.lesson("qr", ListeningQuestionType.QUICK_RESPONSE)
        assertEquals(plain.contentHash, ListeningContentHash.of(plain.copy(contentHash = "")))
        assertTrue(plain.contentHash != ListeningContentHash.of(plain.copy(responseFunctions = functions, contentHash = "")))
    }

    @Test
    fun dictations_areChecked() {
        fun codes(lesson: ListeningLesson, others: List<ListeningLesson> = emptyList()) =
            ListeningPackValidator.validate(draft.copy(lessons = listOf(lesson) + others)).map { it.code }.toSet()
        val ok = DictationTestData.lesson(items = arrayOf(DictationTestData.main, DictationTestData.similar))
        assertEquals(emptySet<Any>(), codes(ok))
        val d = DictationTestData.main
        fun with(vararg items: ListeningDictation) = DictationTestData.lesson(items = items)
        assertTrue(ListeningIssueCode.DICTATION_UTTERANCE_OUT_OF_RANGE in codes(with(d.copy(utteranceIndex = 9, similarId = null))))
        assertTrue(ListeningIssueCode.DICTATION_WITHOUT_AUDIO in codes(with(DictationTestData.silent)))
        // Words must appear in order in the line.
        assertTrue(ListeningIssueCode.DICTATION_WORD_NOT_FOUND in codes(with(d.copy(similarId = null, words = listOf(DictationWord("公園", "こうえん"))))))
        assertTrue(ListeningIssueCode.DICTATION_WORD_NOT_FOUND in codes(with(d.copy(similarId = null, words = d.words.reversed()))))
        assertTrue(ListeningIssueCode.DICTATION_BAD_READING in codes(with(d.copy(similarId = null, words = listOf(DictationWord("友達", "tomodachi"))))))
        // A homophone is never also an accepted writing.
        assertTrue(ListeningIssueCode.DICTATION_BAD_WORD in codes(with(d.copy(similarId = null, words = listOf(DictationWord("会う", "あう", variants = listOf("合う"), homophones = listOf("合う")))))))
        assertTrue(ListeningIssueCode.DICTATION_UNKNOWN_SIMILAR in codes(with(d)))
        assertTrue(ListeningIssueCode.DICTATION_SIMILAR_SAME_LINE in codes(with(d.copy(similarId = "d1"))))
        assertTrue(DUPLICATE_ID in codes(with(d.copy(similarId = null), d.copy(similarId = null))))
        assertTrue(INVALID_ID in codes(with(d.copy(id = "Bad Id", similarId = null))))
        // The similar line may sit in another lesson of the same pack.
        val other = DictationTestData.lesson("dict-b", DictationTestData.similar)
        assertEquals(
            emptySet<Any>(),
            codes(with(d.copy(similarLessonId = "dict-b")), listOf(other.copy(questions = other.questions.map { it.copy(id = "dict-b-q1") }))),
        )
    }
}
