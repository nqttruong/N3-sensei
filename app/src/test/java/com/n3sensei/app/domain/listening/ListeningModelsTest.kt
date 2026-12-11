package com.n3sensei.app.domain.listening

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class ListeningModelsTest {

    @Test
    fun questionTypes_followTheN3ListeningSection() {
        val expected = mapOf(
            ListeningQuestionType.TASK_BASED to Triple("課題理解", 4, OptionPresentation.PRINTED),
            ListeningQuestionType.POINT_COMPREHENSION to Triple("ポイント理解", 4, OptionPresentation.PRINTED),
            ListeningQuestionType.SUMMARY_COMPREHENSION to Triple("概要理解", 4, OptionPresentation.SPOKEN),
            ListeningQuestionType.EXPRESSION to Triple("発話表現", 3, OptionPresentation.SPOKEN),
            ListeningQuestionType.QUICK_RESPONSE to Triple("即時応答", 3, OptionPresentation.SPOKEN),
        )
        assertEquals(expected, ListeningQuestionType.entries.associateWith { Triple(it.jlptName, it.optionCount, it.optionPresentation) })
        // A full N3 listening section: 6 + 6 + 3 + 4 + 9 = 28 questions.
        assertEquals(listOf(6, 6, 3, 4, 9), ListeningQuestionType.entries.map { it.examQuestionCount })
    }

    @Test
    fun theEightSkills_areStoredByTheseNames() {
        assertEquals(
            listOf(
                "VOCABULARY_RECOGNITION", "GRAMMAR_RECOGNITION", "LONG_SENTENCE_COMPREHENSION", "PROCESSING_SPEED",
                "INFORMATION_RETENTION", "MAIN_IDEA_COMPREHENSION", "CONVERSATIONAL_RESPONSE", "REDUCED_SPEECH_RECOGNITION",
            ),
            ListeningSkill.entries.map { it.name },
        )
    }

    @Test
    fun assistance_transcriptAndHintsAreHelp_replaysAndSpeedAreConditions() {
        assertFalse(ListeningAssistance.NONE.usedHelp)
        assertTrue(ListeningAssistance.NONE.examConditions)

        val replayedSlow = ListeningAssistance(listenCount = 3, playbackSpeed = 0.85f, transcriptShown = false, hintsUsed = 0)
        assertFalse(replayedSlow.usedHelp)
        assertFalse(replayedSlow.examConditions)

        assertTrue(ListeningAssistance.NONE.copy(transcriptShown = true).usedHelp)
        assertTrue(ListeningAssistance.NONE.copy(hintsUsed = 1).usedHelp)
        assertFalse(ListeningAssistance.NONE.copy(hintsUsed = 1).examConditions)
    }

    @Test
    fun attemptKind_separatesFirstTryFromResultsAfterHelp() {
        val plain = ListeningTestData.answer("r1")
        assertEquals(ListeningAttemptKind.FIRST_TRY, ListeningAttempt(plain, attemptNumber = 1).kind)
        assertEquals(ListeningAttemptKind.RETRY, ListeningAttempt(plain, attemptNumber = 2).kind)

        val helped = plain.copy(assistance = ListeningAssistance.NONE.copy(transcriptShown = true))
        // Help wins over the attempt number: a first attempt made with the transcript is not a first try.
        assertEquals(ListeningAttemptKind.AFTER_HELP, ListeningAttempt(helped, attemptNumber = 1).kind)
        assertEquals(ListeningAttemptKind.AFTER_HELP, ListeningAttempt(helped, attemptNumber = 3).kind)
    }

    @Test
    fun session_countsAnsweredSlots_andFindsTheNextPendingOne() {
        val t = Instant.parse("2026-12-10T01:00:00Z")
        fun slot(p: Int, s: ListeningSlotState) = ListeningSessionSlot(p, "l$p", "l$p-q1", null, "req-$p", "h", s)
        val session = ListeningSession(
            "s", ListeningMode.EXAM, null, ListeningSessionStatus.ACTIVE, t, t, null, emptyMap(),
            listOf(slot(0, ListeningSlotState.ANSWERED), slot(1, ListeningSlotState.UNAVAILABLE), slot(2, ListeningSlotState.PENDING)),
        )
        assertEquals(1, session.answeredCount)
        assertEquals(2, session.nextPendingSlot?.position)
        assertNull(session.copy(slots = session.slots.take(2)).nextPendingSlot)
    }

    @Test
    fun skillProfile_missingSkillsStartAtZero_weakestListsOnlyPractisedSkills() {
        val t = Instant.parse("2026-12-10T01:00:00Z")
        val profile = ListeningSkillProfile(
            mapOf(
                ListeningSkill.PROCESSING_SPEED to ListeningSkillEstimate(ListeningSkill.PROCESSING_SPEED, -0.4, 10, 4, t),
                ListeningSkill.VOCABULARY_RECOGNITION to ListeningSkillEstimate(ListeningSkill.VOCABULARY_RECOGNITION, 0.7, 12, 10, t),
            ),
        )
        assertEquals(8, profile.all.size)
        assertEquals(ListeningSkillEstimate.initial(ListeningSkill.MAIN_IDEA_COMPREHENSION), profile.estimate(ListeningSkill.MAIN_IDEA_COMPREHENSION))
        assertEquals(listOf(ListeningSkill.PROCESSING_SPEED, ListeningSkill.VOCABULARY_RECOGNITION), profile.weakest.map { it.skill })
    }

    @Test
    fun tally_accuracy() {
        assertNull(ListeningTally.EMPTY.accuracy)
        assertEquals(0.75, ListeningTally(4, 3).accuracy!!, 1e-9)
    }

    @Test
    fun contentHash_isStable_andIgnoresPackPlacementAndReview() {
        val lesson = ListeningTestData.lesson("n3l-a", ListeningQuestionType.TASK_BASED)
        assertEquals(64, lesson.contentHash.length)
        assertEquals(lesson.contentHash, ListeningContentHash.of(lesson))
        val moved = lesson.copy(packId = "other", sortOrder = 9, revision = 5, reviewStatus = ContentReviewStatus.IN_REVIEW, approval = null)
        assertEquals(lesson.contentHash, ListeningContentHash.of(moved))
    }

    @Test
    fun contentHash_changesWithWhatTheLearnerSeesOrHears() {
        val lesson = ListeningTestData.lesson("n3l-a", ListeningQuestionType.TASK_BASED)
        val q = lesson.questions.single()
        val changes = listOf(
            lesson.copy(difficulty = 4),
            lesson.copy(utterances = lesson.utterances.map { it.copy(text = it.text + "ね") }),
            lesson.copy(utterances = lesson.utterances.map { it.copy(audio = it.audio?.copy(endMs = it.audio!!.endMs + 1)) }),
            lesson.copy(audio = lesson.audio.map { it.copy(sha256 = "f".repeat(64)) }),
            lesson.copy(questions = listOf(q.copy(correctOptionId = "2"))),
            lesson.copy(questions = listOf(q.copy(options = q.options.reversed()))),
            lesson.copy(grammarTags = lesson.grammarTags + "〜ながら"),
            lesson.copy(skillTags = lesson.skillTags + ListeningSkill.PROCESSING_SPEED),
            // Field boundaries are length-prefixed: moving text between fields changes the hash.
            lesson.copy(topic = lesson.topic + lesson.title, title = ""),
        )
        changes.forEach { assertNotEquals(lesson.contentHash, ListeningContentHash.of(it)) }
        assertEquals(changes.size, changes.map { ListeningContentHash.of(it) }.toSet().size)
    }
}
