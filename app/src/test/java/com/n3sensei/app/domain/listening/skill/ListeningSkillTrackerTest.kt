package com.n3sensei.app.domain.listening.skill

import com.n3sensei.app.domain.listening.ListeningAnswer
import com.n3sensei.app.domain.listening.ListeningAssistance
import com.n3sensei.app.domain.listening.ListeningMode
import com.n3sensei.app.domain.listening.ListeningQuestionType
import com.n3sensei.app.domain.listening.ListeningSession
import com.n3sensei.app.domain.listening.ListeningSessionStatus
import com.n3sensei.app.domain.listening.ListeningSkill
import com.n3sensei.app.domain.listening.ListeningTestData
import com.n3sensei.app.domain.listening.dictation.DictationRecord
import com.n3sensei.app.feature.listening.FakeListeningStore
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

/** The tracker over a store: recomputes only when needed, from the answers and their lessons. */
class ListeningSkillTrackerTest {

    private val task = ListeningTestData.lesson("task", ListeningQuestionType.TASK_BASED)
    private val quick = ListeningTestData.lesson("quick", ListeningQuestionType.QUICK_RESPONSE, sortOrder = 1)
        .let { l -> l.copy(questions = l.questions.map { it.copy(skillTags = setOf(ListeningSkill.CONVERSATIONAL_RESPONSE, ListeningSkill.PROCESSING_SPEED)) }) }
    private val store = FakeListeningStore(listOf(task, quick))
    private val t0 = Instant.parse("2026-12-01T00:00:00Z")
    private var n = 0

    private suspend fun answer(
        lesson: String = "task", correct: Boolean = true, mode: ListeningMode = ListeningMode.EXAM, session: String? = null,
        transcript: Boolean = false, ms: Long? = 1_000, score: Double = if (correct) 1.0 else 0.0, question: String? = "$lesson-q1",
    ) {
        val at = t0.plusSeconds(60L * ++n)
        val type = if (lesson == "quick") ListeningQuestionType.QUICK_RESPONSE else ListeningQuestionType.TASK_BASED
        store.recordAttempt(
            ListeningAnswer(
                "r$n", session, null, lesson, question, null, 1, "h", type, mode, "1", null, correct, score,
                ListeningAssistance(1, 1.0f, transcript, 0), ms, at, at,
            ),
        )
    }

    @Test
    fun aNewLearner_getsTheEmptyProfile_withoutStoringAnything() = runTest {
        val p = ListeningSkillTracker(store, store).profile()
        assertTrue(ListeningSkill.entries.all { p.state(it).band == MasteryBand.INSUFFICIENT_DATA })
        assertEquals(0, store.trackedSaves)
    }

    @Test
    fun theProfile_isRecomputedOnlyWhenAnswersWereAdded_orTheModelChanged() = runTest {
        val tracker = ListeningSkillTracker(store, store)
        repeat(4) { answer() }
        val first = tracker.profile()
        assertEquals(1, store.trackedSaves)
        assertEquals(4, first.sourceAttempts)
        assertEquals(4, first.state(ListeningSkill.INFORMATION_RETENTION).observations)
        // Nothing new: the stored profile.
        tracker.profile()
        assertEquals(1, store.trackedSaves)
        answer(correct = false)
        assertEquals(5, tracker.profile().state(ListeningSkill.INFORMATION_RETENTION).observations)
        assertEquals(2, store.trackedSaves)
        // Another model version: replayed again from the same answers.
        val other = object : SkillModel by EmaSkillModel() { override val version = "ema-2" }
        assertEquals("ema-2", ListeningSkillTracker(store, store, other).profile().modelVersion)
        assertEquals(3, store.trackedSaves)
    }

    @Test
    fun answers_useTheirSession_dictationRecord_andLesson() = runTest {
        // A timed quick session: the time counts for processing speed.
        store.createSession(ListeningSession("qs", ListeningMode.QUICK_RESPONSE, ListeningQuestionType.QUICK_RESPONSE, ListeningSessionStatus.ACTIVE, t0, t0, null, mapOf("quick_mode" to "CHALLENGE"), emptyList()))
        store.createSession(ListeningSession("qb", ListeningMode.QUICK_RESPONSE, ListeningQuestionType.QUICK_RESPONSE, ListeningSessionStatus.ACTIVE, t0, t0, null, mapOf("quick_mode" to "BEGINNER"), emptyList()))
        answer("quick", mode = ListeningMode.QUICK_RESPONSE, session = "qs", ms = 1_000)
        answer("quick", mode = ListeningMode.QUICK_RESPONSE, session = "qb", ms = 1_000)
        // A dictation: the listening accuracy (0.9) is used, not the spelling-strict score (0.5).
        answer("task", mode = ListeningMode.DICTATION, correct = false, score = 0.5, question = "dictation:d1")
        store.dictationResults += DictationRecord(store.attempts.last().requestId, "task", "d1", 10, 0.5, 0.9, emptyList())
        // An answer to a lesson that is no longer installed: skipped.
        answer("gone")
        // With the transcript: assisted only.
        answer(transcript = true)

        val p = ListeningSkillTracker(store, store).recompute()
        val speed = p.history.filter { it.skill == ListeningSkill.PROCESSING_SPEED }
        assertEquals(2, speed.size)
        // Timed and quick: the bonus; beginner: none (and a retry of the same question counts half).
        assertEquals(SkillScoring.rightValue(3) + 0.05, speed[0].score, 1e-9)
        assertEquals(SkillScoring.rightValue(3), speed[1].score, 1e-9)
        val vocab = p.history.single { it.requestId == "r3" && it.skill == ListeningSkill.VOCABULARY_RECOGNITION }
        assertEquals(SkillScoring.wrongValue(3) + (SkillScoring.rightValue(3) - SkillScoring.wrongValue(3)) * 0.9, vocab.score, 1e-9)
        assertTrue(p.history.none { it.requestId == "r4" })
        assertTrue(p.history.filter { it.requestId == "r5" }.all { it.assisted })
        assertEquals(1, p.state(ListeningSkill.INFORMATION_RETENTION).assistedObservations)
        assertEquals(5, p.sourceAttempts)
    }
}
