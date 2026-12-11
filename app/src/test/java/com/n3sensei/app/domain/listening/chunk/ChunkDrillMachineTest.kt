package com.n3sensei.app.domain.listening.chunk

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The five steps: order, listening first, help and what is saved. */
class ChunkDrillMachineTest {

    private var now = 1_000L
    private var state = ChunkDrillMachine.start(chunkCount = 3, groups = listOf(0..1, 1..2), hasCheck = true, hasTransfer = true)
    private val saved = mutableListOf<String>()

    private fun send(e: ChunkDrillEvent): ChunkDrillResult {
        now += 1_000
        val r = ChunkDrillMachine.reduce(state, e, now)
        state = r.state
        saved += r.effects.filterIsInstance<ChunkDrillEffect.Save>().map { it.key }
        return r
    }

    private fun rejected(e: ChunkDrillEvent) {
        val before = state
        assertTrue("$e should be rejected in ${state.step}", send(e).rejected)
        assertEquals(before, state)
    }

    @Test
    fun theFiveSteps_inOrder_saveEachItemOnce() {
        // 1. Each chunk.
        assertEquals(ChunkStep.CHUNKS, state.step)
        repeat(3) { i ->
            assertEquals(ChunkItem.chunk(i), state.currentItem)
            send(ChunkDrillEvent.Played(1.0f))
            send(ChunkDrillEvent.Rate(Understanding.CLEAR))
        }
        // 2. The runs.
        assertEquals(ChunkStep.COMBINE, state.step)
        assertEquals(ChunkItem.group(0..1), state.currentItem)
        send(ChunkDrillEvent.Played(1.0f)); send(ChunkDrillEvent.Rate(Understanding.CLEAR))
        send(ChunkDrillEvent.Played(1.0f)); send(ChunkDrillEvent.Rate(Understanding.CLEAR))
        // 3. Slower, not needed: skipped.
        assertEquals(ChunkStep.SLOW, state.step)
        assertFalse(state.slowRecommended)
        send(ChunkDrillEvent.Continue)
        // 4. Natural speed, then the check.
        assertEquals(ChunkStep.NATURAL, state.step)
        send(ChunkDrillEvent.Played(1.0f))
        send(ChunkDrillEvent.Answer("1", correct = true))
        assertTrue(state.showingFeedback)
        send(ChunkDrillEvent.Continue)
        // 5. The new sentence.
        assertEquals(ChunkStep.TRANSFER, state.step)
        send(ChunkDrillEvent.Played(1.0f))
        send(ChunkDrillEvent.Answer("2", correct = false))
        send(ChunkDrillEvent.Continue)
        assertEquals(ChunkStep.DONE, state.step)
        assertNull(state.currentItem)

        assertEquals(
            listOf("chunk/0", "chunk/1", "chunk/2", "group/0-1", "group/1-2", ChunkItem.SENTENCE, ChunkItem.TRANSFER),
            saved,
        )
        assertEquals(false, state.item(ChunkItem.TRANSFER).correct)
        assertEquals("2", state.item(ChunkItem.TRANSFER).selectedOptionId)
    }

    @Test
    fun listeningComesFirst_nothingIsRatedOrRevealedBeforeAListen() {
        rejected(ChunkDrillEvent.Rate(Understanding.CLEAR))
        rejected(ChunkDrillEvent.ShowMeaning)
        rejected(ChunkDrillEvent.ShowTranscript)
        rejected(ChunkDrillEvent.Answer("1", true))
        rejected(ChunkDrillEvent.Continue)
        send(ChunkDrillEvent.Played(1.0f))
        assertFalse(send(ChunkDrillEvent.ShowMeaning).rejected)
        assertTrue(state.current.meaningShown)
    }

    @Test
    fun replays_speedsAndHelp_areTrackedPerItem() {
        send(ChunkDrillEvent.Played(1.0f))
        send(ChunkDrillEvent.Played(0.75f))
        send(ChunkDrillEvent.Played(1.0f))
        send(ChunkDrillEvent.ShowTranscript)
        val first = state.current
        send(ChunkDrillEvent.Rate(Understanding.UNSURE))
        val done = state.item(ChunkItem.chunk(0))
        assertEquals(3, done.listens)
        assertEquals(0.75f, done.slowestSpeed)
        assertTrue(done.transcriptShown)
        assertFalse(done.meaningShown)
        assertEquals(Understanding.UNSURE, done.understanding)
        assertEquals(2_000L, first.firstPlayedAt)
        // The next chunk starts clean.
        assertEquals(ItemProgress(), state.current)
    }

    @Test
    fun aChunkNotUnderstood_recommendsTheSlowStep_andTheSentenceKeepsItsSlowestSpeed() {
        listOf(Understanding.CLEAR, Understanding.UNSURE, Understanding.CLEAR).forEach { send(ChunkDrillEvent.Played(1.0f)); send(ChunkDrillEvent.Rate(it)) }
        repeat(2) { send(ChunkDrillEvent.Played(1.0f)); send(ChunkDrillEvent.Rate(Understanding.CLEAR)) }
        assertEquals(ChunkStep.SLOW, state.step)
        assertTrue(state.slowRecommended)
        send(ChunkDrillEvent.Played(0.75f))
        send(ChunkDrillEvent.Continue)
        assertEquals(ChunkStep.NATURAL, state.step)
        // Heard slower in step 3 only: step 4 still needs a listen at 1.0x.
        rejected(ChunkDrillEvent.Answer("1", true))
        send(ChunkDrillEvent.Played(0.8f))
        rejected(ChunkDrillEvent.Answer("1", true))
        send(ChunkDrillEvent.Played(1.0f))
        assertTrue(state.naturalHeard)
        send(ChunkDrillEvent.Answer("1", true))
        val sentence = state.item(ChunkItem.SENTENCE)
        assertEquals(3, sentence.listens)
        assertEquals(0.75f, sentence.slowestSpeed)
    }

    @Test
    fun theNewSentence_keepsTextAndMeaningHidden_untilAnswered() {
        state = state.copy(step = ChunkStep.TRANSFER)
        send(ChunkDrillEvent.Played(1.0f))
        rejected(ChunkDrillEvent.ShowTranscript)
        rejected(ChunkDrillEvent.ShowMeaning)
        send(ChunkDrillEvent.Answer("1", true))
        // After answering, everything is free and changes nothing that was stored.
        val stored = state.item(ChunkItem.TRANSFER)
        assertFalse(send(ChunkDrillEvent.ShowTranscript).rejected)
        assertFalse(send(ChunkDrillEvent.Played(0.75f)).rejected)
        assertEquals(stored, state.item(ChunkItem.TRANSFER))
        rejected(ChunkDrillEvent.Answer("2", false))
        assertEquals(listOf(ChunkItem.TRANSFER), saved)
    }

    @Test
    fun withoutCheck_theSentenceIsSelfRated_andWithoutTransfer_theDrillEndsAfterIt() {
        state = ChunkDrillMachine.start(2, listOf(0..1), hasCheck = false, hasTransfer = false).copy(step = ChunkStep.NATURAL)
        send(ChunkDrillEvent.Played(1.0f))
        rejected(ChunkDrillEvent.Answer("1", true))
        send(ChunkDrillEvent.Rate(Understanding.CLEAR))
        assertEquals(ChunkStep.DONE, state.step)
        assertEquals(listOf(ChunkItem.SENTENCE), saved)
    }

    @Test
    fun withoutRuns_step2IsSkipped() {
        state = ChunkDrillMachine.start(2, emptyList(), hasCheck = true, hasTransfer = true)
        repeat(2) { send(ChunkDrillEvent.Played(1.0f)); send(ChunkDrillEvent.Rate(Understanding.CLEAR)) }
        assertEquals(ChunkStep.SLOW, state.step)
    }

    @Test
    fun afterTheEnd_everyEventIsRejected() {
        state = state.copy(step = ChunkStep.DONE)
        listOf(ChunkDrillEvent.Played(1.0f), ChunkDrillEvent.Continue, ChunkDrillEvent.Rate(Understanding.CLEAR), ChunkDrillEvent.ShowMeaning).forEach(::rejected)
    }

    @Test
    fun stepNumber_isOneToFive() {
        assertEquals(listOf(1, 2, 3, 4, 5, 5), ChunkStep.entries.map { state.copy(step = it).stepNumber })
    }
}
