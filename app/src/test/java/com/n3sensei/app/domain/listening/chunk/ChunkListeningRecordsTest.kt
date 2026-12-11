package com.n3sensei.app.domain.listening.chunk

import com.n3sensei.app.domain.listening.ListeningAssistance
import com.n3sensei.app.domain.listening.ListeningAttempt
import com.n3sensei.app.domain.listening.ListeningMode
import com.n3sensei.app.domain.listening.ListeningTally
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

/** How a drill's items are stored, and which stored results may count as ability. */
class ChunkListeningRecordsTest {

    private val lesson = ChunkTestData.lesson()
    private val plan = ChunkDrillPlan.of(lesson, lesson.chunkDrills.single())
    private var clock = Instant.parse("2026-12-11T01:00:00Z")

    @Test
    fun questionIds_carryTheDrillTheItemAndTheNewSentence() {
        assertEquals("chunk:d1:chunk/2", ChunkListeningRecords.questionId("d1", ChunkItem.chunk(2)))
        assertEquals("chunk:d1:group/0-1", ChunkListeningRecords.questionId("d1", ChunkItem.group(0..1)))
        assertEquals("chunk:d1:transfer:chunk-a#1", ChunkListeningRecords.questionId("d1", ChunkItem.TRANSFER, plan.transfer))
        val ref = ChunkListeningRecords.parse("chunk:d1:transfer:chunk-a#1")!!
        assertEquals(ChunkItem.Kind.TRANSFER, ref.kind)
        assertEquals("chunk-a" to 1, ref.transferLessonId to ref.transferUtterance)
        assertEquals(ChunkItem.Kind.GROUP, ChunkListeningRecords.parse("chunk:d1:group/0-1")?.kind)
        assertNull(ChunkListeningRecords.parse("chunk-a-q1"))
        assertNull(ChunkListeningRecords.parse("chunk:d1:nothing"))
        assertNull(ChunkListeningRecords.parse(null))
    }

    @Test
    fun aSelfRatedChunk_isStoredWithoutRightOrWrong_withListensSpeedAndHelp() {
        val p = ItemProgress(listens = 3, slowestSpeed = 0.75f, meaningShown = true, understanding = Understanding.UNSURE, firstPlayedAt = 1_000)
        val a = ChunkListeningRecords.answer("run:chunk/1", plan, ChunkItem.chunk(1), p, clock)
        assertEquals(ListeningMode.CHUNK, a.mode)
        assertEquals("chunk-a", a.lessonId)
        assertEquals(0, a.utteranceIndex)
        assertEquals("chunk:d1:chunk/1", a.questionId)
        assertNull("a self-rating has no right answer", a.correct)
        assertEquals(0.0, a.score, 0.0)
        assertEquals("UNSURE", a.selectedOptionId)
        assertEquals(ListeningAssistance(3, 0.75f, transcriptShown = false, hintsUsed = 1), a.assistance)
        assertEquals(Instant.ofEpochMilli(1_000), a.startedAt)
        assertEquals(lesson.contentHash, a.contentHash)
    }

    @Test
    fun aCheckedAnswer_isStoredRightOrWrong() {
        val a = ChunkListeningRecords.answer("run:transfer", plan, ChunkItem.TRANSFER, ItemProgress(listens = 1, selectedOptionId = "1", correct = true), clock)
        assertEquals(true, a.correct)
        assertEquals(1.0, a.score, 0.0)
        assertEquals("1", a.selectedOptionId)
        assertEquals("chunk:d1:transfer:chunk-a#1", a.questionId)
        assertEquals(clock, a.startedAt)
    }

    private fun attempt(requestId: String, key: String, number: Int = 1, correct: Boolean? = true, help: Boolean = false, drillId: String = "d1", lessonId: String = "chunk-a", utterance: Int = 0, transfer: String = "chunk-a#1"): ListeningAttempt {
        clock = clock.plusSeconds(60)
        val p = ItemProgress(
            listens = 1, meaningShown = help, selectedOptionId = if (correct != null) "1" else null, correct = correct,
            understanding = if (correct == null) Understanding.CLEAR else null,
        )
        val base = ChunkListeningRecords.answer(requestId, plan, key, p, clock)
        val qid = if (key == ChunkItem.TRANSFER) "chunk:$drillId:transfer:$transfer" else "chunk:$drillId:$key"
        return ListeningAttempt(base.copy(lessonId = lessonId, questionId = qid, utteranceIndex = utterance), number)
    }

    @Test
    fun onlyTheFirstUnaidedAnswerToANewSentence_counts() {
        val first = attempt("r1", ChunkItem.TRANSFER, number = 1)
        val again = attempt("r2", ChunkItem.TRANSFER, number = 2)
        val helped = attempt("r3", ChunkItem.TRANSFER, number = 1, help = true, drillId = "d2", transfer = "chunk-a#5")
        val selfRated = attempt("r4", ChunkItem.chunk(0), correct = null)
        val sentence = attempt("r5", ChunkItem.SENTENCE)
        assertEquals(setOf("r1"), ChunkListeningEvidence.countable(listOf(again, helped, first, selfRated, sentence)))
    }

    @Test
    fun aNewSentenceMetBefore_doesNotCount_evenFromAnotherDrill() {
        val viaD1 = attempt("r1", ChunkItem.TRANSFER, drillId = "d1", transfer = "chunk-b#2")
        val viaD2 = attempt("r2", ChunkItem.TRANSFER, drillId = "d2", transfer = "chunk-b#2")
        assertEquals(setOf("r1"), ChunkListeningEvidence.countable(listOf(viaD2, viaD1)))
    }

    @Test
    fun aNewSentenceThatWasPractisedAsADrillSentence_isMemory_notTransfer() {
        // chunk-b#2 was the sentence of a drill the learner did before.
        val practised = attempt("p1", ChunkItem.chunk(0), correct = null, drillId = "b1", lessonId = "chunk-b", utterance = 2)
        val transfer = attempt("t1", ChunkItem.TRANSFER, transfer = "chunk-b#2")
        assertTrue(ChunkListeningEvidence.countable(listOf(practised, transfer)).isEmpty())
        // The other way round (transfer first, drill later), the transfer did count.
        val later = attempt("p2", ChunkItem.chunk(0), correct = null, drillId = "b1", lessonId = "chunk-b", utterance = 2)
        assertEquals(setOf("t1"), ChunkListeningEvidence.countable(listOf(transfer.copy(answer = transfer.answer.copy(completedAt = Instant.EPOCH)), later)))
    }

    @Test
    fun stats_separateTheLearnersViewFromWhatCounts() {
        val attempts = listOf(
            attempt("c0", ChunkItem.chunk(0), correct = null),
            attempt("c1", ChunkItem.chunk(1), correct = null).let { it.copy(answer = it.answer.copy(score = 0.0, assistance = ListeningAssistance(3, 0.75f, false, 0))) },
            attempt("g0", ChunkItem.group(0..1), correct = null),
            attempt("s", ChunkItem.SENTENCE),
            attempt("t", ChunkItem.TRANSFER, correct = false),
            attempt("t2", ChunkItem.TRANSFER, number = 2, correct = true),
        )
        val stats = ChunkListeningStats.of(attempts)
        assertEquals(1, stats.drillsPractised)
        assertEquals(ListeningTally(2, 1), stats.chunks)
        assertEquals(ListeningTally(1, 1), stats.groups)
        assertEquals("the repeat answered right does not raise it", ListeningTally(1, 0), stats.newSentences)
        assertEquals(1, stats.newSentencesNotCounted)
        assertEquals(1, stats.slowedItems)
        assertEquals(8.0 / 6, stats.averageListens!!, 1e-9)
        assertEquals(ChunkListeningStats.EMPTY, ChunkListeningStats.of(emptyList()))
    }
}
