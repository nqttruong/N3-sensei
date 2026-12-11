package com.n3sensei.app.domain.listening.diagnosis

import com.n3sensei.app.domain.listening.ListeningAnswer
import com.n3sensei.app.domain.listening.ListeningAssistance
import com.n3sensei.app.domain.listening.ListeningDifficultyReason
import com.n3sensei.app.domain.listening.ListeningMode
import com.n3sensei.app.domain.listening.ListeningQuestionType
import com.n3sensei.app.domain.listening.ListeningTestData
import com.n3sensei.app.feature.listening.FakeListeningStore
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

/** The service over a store: recomputes and stores only when its inputs changed. */
class ListeningDiagnosisServiceTest {

    private val lessons = (1..5).map { ListeningTestData.lesson("l$it", ListeningQuestionType.TASK_BASED, sortOrder = it) }
    private val store = FakeListeningStore(lessons)
    private val service = ListeningDiagnosisService(store, store, store)
    private var n = 0

    private suspend fun answer(lesson: String, correct: Boolean, transcript: Boolean = false) {
        val at = Instant.parse("2026-12-01T00:00:00Z").plusSeconds(60L * ++n)
        store.recordAttempt(
            ListeningAnswer(
                "r$n", null, null, lesson, "$lesson-q1", null, 1, store.lesson(lesson)!!.contentHash, ListeningQuestionType.TASK_BASED,
                ListeningMode.EXAM, "1", null, correct, if (correct) 1.0 else 0.0, ListeningAssistance(1, 1.0f, transcript, 0), 1_000, at, at,
            ),
        )
    }

    @Test
    fun aNewLearner_getsAReport_butNothingIsStored() = runTest {
        val r = service.report()
        assertTrue(r.diagnoses.all { it.status == DiagnosisStatus.INSUFFICIENT_DATA })
        assertEquals(0, store.diagnosisSaves)
    }

    @Test
    fun theReport_isRecomputedOnlyWhenAnswersOrReportsChange() = runTest {
        (1..4).forEach { answer("l$it", correct = false, transcript = true) }
        val first = service.report()
        assertEquals(1, store.diagnosisSaves)
        assertEquals(4, first.of(ListeningHypothesis.VOCABULARY_GAP).observations)
        assertEquals(first, service.report())
        assertEquals(1, store.diagnosisSaves)
        // A self-report added later (same answers) is a change.
        store.saveSelfReport("r1", setOf(ListeningDifficultyReason.UNKNOWN_WORD))
        val second = service.report()
        assertEquals(2, store.diagnosisSaves)
        assertTrue(second.of(ListeningHypothesis.VOCABULARY_GAP).supporting.any { it.kind == SignalKind.SELF_REPORT })
        // Another engine version in the store: recomputed.
        store.diagnoses = second.copy(engineVersion = "old")
        service.report()
        assertEquals(3, store.diagnosisSaves)
        answer("l5", correct = true)
        service.report()
        assertEquals(4, store.diagnosisSaves)
    }
}
