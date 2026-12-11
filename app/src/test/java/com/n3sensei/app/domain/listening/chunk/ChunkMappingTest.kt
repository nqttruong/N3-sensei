package com.n3sensei.app.domain.listening.chunk

import com.n3sensei.app.domain.listening.AudioRange
import com.n3sensei.app.domain.listening.ChunkRelation
import com.n3sensei.app.domain.listening.ChunkTransfer
import com.n3sensei.app.domain.listening.ClauseRelation
import com.n3sensei.app.domain.listening.ListeningChunk
import com.n3sensei.app.domain.listening.ListeningContentHash
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Chunks placed on their sentence (text and timestamps), and drills checked against their lesson. */
class ChunkMappingTest {

    private val sentence = ChunkTestData.sentence

    @Test
    fun chunks_mapToTheirTextAndAudio_inOrder() {
        val map = ChunkMap.of(sentence)
        assertTrue(map.problems.isEmpty())
        assertTrue(map.timed)
        assertEquals(listOf(0, 11, 20, 26), map.chunks.map { it.textStart })
        // Only punctuation is left between the chunks.
        assertFalse(map.partial)
    }

    @Test
    fun aRunOfChunks_isOneClip_fromTheFirstStartToTheLastEnd() {
        val map = ChunkMap.of(sentence)
        assertEquals(AudioRange("main", 10_000, 12_000), map.rangeOf(0..1))
        assertEquals(AudioRange("main", 11_100, 14_000), map.rangeOf(1..3))
        assertNull(map.rangeOf(2..9))
    }

    @Test
    fun highlight_followsTheTimestamps_fromTheClipsStart() {
        val map = ChunkMap.of(sentence)
        // Whole sentence: the clip starts at 10.000 s, positions are from there.
        assertEquals(0, map.chunkAt(10_000, 0))
        assertEquals(0, map.chunkAt(10_000, 999))
        assertNull("the gap 11.000–11.100 belongs to no chunk", map.chunkAt(10_000, 1_050))
        assertEquals(1, map.chunkAt(10_000, 1_100))
        assertEquals(3, map.chunkAt(10_000, 3_999))
        assertNull(map.chunkAt(10_000, 4_000))
        // A run 2–3 (clip from 12.000 s).
        assertEquals(2, map.chunkAt(12_000, 100))
        assertEquals(3, map.chunkAt(12_000, 900))
        // Without timestamps there is no highlight.
        val untimed = ChunkMap.of(sentence.copy(chunks = sentence.chunks.map { it.copy(audio = null) }))
        assertNull(untimed.chunkAt(10_000, 500))
        assertTrue(DrillProblem.CHUNK_WITHOUT_AUDIO in untimed.problems)
    }

    @Test
    fun fillerOutsideTheChunks_isPartial_notAnError() {
        val u = sentence.copy(text = "うーん、" + sentence.text)
        val map = ChunkMap.of(u)
        assertTrue(map.partial)
        assertTrue(map.problems.isEmpty())
    }

    @Test
    fun brokenChunks_areReported() {
        fun problems(chunks: List<ListeningChunk>) = ChunkMap.of(sentence.copy(chunks = chunks)).problems
        val c = sentence.chunks
        assertTrue(DrillProblem.CHUNK_TEXT_NOT_IN_SENTENCE in problems(listOf(c[0], c[1].copy(text = "布団も洗えるから"))))
        assertTrue("swapped text order", DrillProblem.CHUNK_TEXT_NOT_IN_SENTENCE in problems(listOf(c[1], c[0])))
        assertTrue(DrillProblem.CHUNKS_OUT_OF_ORDER in problems(listOf(c[0], c[1].copy(audio = AudioRange("main", 10_500, 12_000)))))
        assertTrue(DrillProblem.CHUNK_OUTSIDE_SENTENCE in problems(listOf(c[0], c[1].copy(audio = AudioRange("main", 13_500, 14_500)))))
        assertTrue(DrillProblem.CHUNK_OUTSIDE_SENTENCE in problems(listOf(c[0], c[1].copy(audio = AudioRange("slow", 11_100, 12_000)))))
        assertTrue(DrillProblem.TOO_FEW_CHUNKS in problems(listOf(c[0])))
        assertTrue(DrillProblem.NO_SENTENCE_AUDIO in ChunkMap.of(sentence.copy(audio = null)).problems)
    }

    // ---- Plan ----

    @Test
    fun plan_defaultGroups_areNeighbourPairs_andTheNewSentenceIsResolved() {
        val lesson = ChunkTestData.lesson()
        val plan = ChunkDrillPlan.of(lesson, lesson.chunkDrills.single())
        assertTrue(plan.usable)
        assertEquals(listOf(0..1, 1..2, 2..3), plan.groups)
        assertEquals(2, plan.relations.size)
        assertEquals("check", plan.check?.id)
        assertEquals(1, plan.transfer?.map?.utterance?.index)
        assertTrue(plan.problems.isEmpty())
    }

    @Test
    fun plan_keepsValidPackGroups_andLeavesOutBrokenOptionalParts() {
        val drill = ChunkTestData.drill(
            groups = listOf(0..2, 1..3, 2..7, 3..3),
            relations = listOf(ChunkRelation(0, 9, ClauseRelation.REASON, "x"), ChunkRelation(1, 3, ClauseRelation.REASON, "から")),
            check = ChunkTestData.check.copy(correctOptionId = "9"),
        )
        val lesson = ChunkTestData.lesson(drills = arrayOf(drill))
        val plan = ChunkDrillPlan.of(lesson, drill)
        assertTrue("optional parts never block", plan.usable)
        assertEquals(listOf(0..2, 1..3), plan.groups)
        assertEquals(listOf(1 to 3), plan.relations.map { it.fromChunk to it.toChunk })
        assertNull(plan.check)
        assertEquals(setOf(DrillProblem.BAD_GROUP, DrillProblem.BAD_RELATION, DrillProblem.BAD_CHECK_QUESTION), plan.problems)
    }

    @Test
    fun plan_newSentence_mustExistHaveAudioAndDiffer() {
        fun problemsOf(transfer: ChunkTransfer, others: Map<String, com.n3sensei.app.domain.listening.ListeningLesson> = emptyMap()): Pair<TransferPlan?, Set<DrillProblem>> {
            val d = ChunkTestData.drill(transfer = transfer)
            val l = ChunkTestData.lesson(drills = arrayOf(d))
            return ChunkDrillPlan.of(l, d, others).let { it.transfer to it.problems }
        }
        val q = ChunkTestData.transferQuestion
        assertEquals(setOf(DrillProblem.NO_TRANSFER_SENTENCE), problemsOf(ChunkTransfer("other", 0, null, q)).second)
        assertEquals(setOf(DrillProblem.NO_TRANSFER_SENTENCE), problemsOf(ChunkTransfer(null, 7, null, q)).second)
        assertEquals(setOf(DrillProblem.TRANSFER_SAME_SENTENCE), problemsOf(ChunkTransfer(null, 0, null, q)).second)
        assertEquals(setOf(DrillProblem.BAD_TRANSFER_QUESTION), problemsOf(ChunkTransfer(null, 1, null, q.copy(options = q.options.take(1)))).second)

        // In another lesson of the pack.
        val other = ChunkTestData.lesson("chunk-b", drills = emptyArray())
        val (plan, problems) = problemsOf(ChunkTransfer("chunk-b", 1, null, q), mapOf("chunk-b" to other))
        assertEquals("chunk-b", plan?.lesson?.id)
        assertTrue(problems.isEmpty())
        // The same text in another lesson is not new.
        val (same, sameProblems) = problemsOf(ChunkTransfer("chunk-b", 0, null, q), mapOf("chunk-b" to other))
        assertNull(same)
        assertEquals(setOf(DrillProblem.TRANSFER_SAME_SENTENCE), sameProblems)
        // Without audio it cannot be heard.
        val silent = ChunkTestData.lesson("chunk-c", drills = emptyArray(), utterances = listOf(ChunkTestData.sentence, ChunkTestData.newSentence.copy(audio = null)))
        assertEquals(setOf(DrillProblem.TRANSFER_WITHOUT_AUDIO), problemsOf(ChunkTransfer("chunk-c", 1, null, q), mapOf("chunk-c" to silent)).second)
    }

    @Test
    fun plan_ofAMissingOrUnchunkedSentence_isUnusable_withoutCrashing() {
        val d = ChunkTestData.drill().copy(utteranceIndex = 5)
        val l = ChunkTestData.lesson(drills = arrayOf(d))
        val plan = ChunkDrillPlan.of(l, d)
        assertFalse(plan.usable)
        assertEquals(setOf(DrillProblem.NO_UTTERANCE), plan.problems)

        val unchunked = ChunkTestData.lesson(utterances = listOf(ChunkTestData.sentence.copy(chunks = emptyList()), ChunkTestData.newSentence))
        assertFalse(ChunkDrillPlan.of(unchunked, unchunked.chunkDrills.single()).usable)
    }

    @Test
    fun drills_areInTheContentHash_onlyWhenPresent() {
        val with = ChunkTestData.lesson()
        val without = with.copy(chunkDrills = emptyList())
        assertNotEquals(ListeningContentHash.of(with), ListeningContentHash.of(without))
        assertNotEquals(ListeningContentHash.of(with), ListeningContentHash.of(with.copy(chunkDrills = listOf(ChunkTestData.drill(check = null)))))
    }
}
