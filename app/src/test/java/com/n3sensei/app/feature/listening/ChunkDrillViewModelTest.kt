package com.n3sensei.app.feature.listening

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewmodel.CreationExtras
import com.n3sensei.app.core.ui.state.UiState
import com.n3sensei.app.domain.listening.ListeningAssistance
import com.n3sensei.app.domain.listening.ListeningMode
import com.n3sensei.app.domain.listening.chunk.ChunkItem
import com.n3sensei.app.domain.listening.chunk.ChunkStep
import com.n3sensei.app.domain.listening.chunk.ChunkTestData
import com.n3sensei.app.domain.listening.chunk.DrillProblem
import com.n3sensei.app.domain.listening.chunk.Understanding
import com.n3sensei.app.domain.listening.player.PlaybackSpeed
import com.n3sensei.app.testing.MainDispatcherRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

/** A drill end to end with a fake player and store: what is played, what is stored, what counts. */
class ChunkDrillViewModelTest {

    @get:Rule
    val main = MainDispatcherRule()

    private val lesson = ChunkTestData.lesson()
    private val store = FakeListeningStore(listOf(lesson))
    private val players = mutableListOf<RecordingPlayer>()
    private val player get() = players.last()
    private val vmStore = ViewModelStore()
    private var ids = 0
    private val clock = Clock.fixed(Instant.parse("2026-12-11T02:00:00Z"), ZoneOffset.UTC)

    private fun vm(saved: SavedStateHandle = SavedStateHandle(), key: String = "drill", drillId: String = "d1", lessonId: String = "chunk-a"): ChunkDrillViewModel =
        ViewModelProvider.create(
            vmStore,
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: kotlin.reflect.KClass<T>, extras: CreationExtras): T =
                    ChunkDrillViewModel(store, store, { RecordingPlayer().also { players += it } }, clock, saved, lessonId, drillId, newId = { "run${ids++}" }) as T
            },
        )[key, ChunkDrillViewModel::class]

    private val ChunkDrillViewModel.ready get() = ui.value as ChunkDrillUi.Ready

    private fun ChunkDrillViewModel.doChunksAndRuns(rating: Understanding = Understanding.CLEAR) {
        repeat(4) { play(); rate(rating) }
        repeat(3) { play(); rate(Understanding.CLEAR) }
    }

    @Test
    fun aWholeDrill_playsEachPart_andStoresOneAttemptPerItem() {
        val vm = vm()
        assertEquals(ChunkStep.CHUNKS, vm.ready.machine.step)

        // Step 1: a chunk is its own clip.
        vm.play()
        assertEquals(listOf(10_000L to 11_000L), player.queue.map { it.startMs to it.endMs })
        assertEquals("chunk/0", player.queue.single().id)
        assertEquals(0, vm.ready.highlightedChunk)
        vm.rate(Understanding.CLEAR)
        repeat(3) { vm.play(); vm.rate(Understanding.CLEAR) }

        // Step 2: a run is one clip from its first chunk to its last.
        assertEquals(ChunkStep.COMBINE, vm.ready.machine.step)
        vm.play()
        assertEquals(listOf(10_000L to 12_000L), player.queue.map { it.startMs to it.endMs })
        player.moveTo(0)
        vm.rate(Understanding.CLEAR)
        repeat(2) { vm.play(); vm.rate(Understanding.CLEAR) }

        // Step 3 suggests a slower speed; step 4 is always 1.0x.
        assertEquals(ChunkStep.SLOW, vm.ready.machine.step)
        assertEquals(PlaybackSpeed.X0_75, player.speed)
        vm.play()
        assertEquals(listOf(10_000L to 14_000L), player.queue.map { it.startMs to it.endMs })
        vm.next()
        assertEquals(ChunkStep.NATURAL, vm.ready.machine.step)
        vm.setSpeed(PlaybackSpeed.X0_8) // ignored in step 4
        vm.play()
        assertEquals(PlaybackSpeed.NORMAL, player.speed)
        vm.answer("1")
        assertTrue(vm.ready.machine.showingFeedback)
        vm.next()

        // Step 5: the new sentence.
        assertEquals(ChunkStep.TRANSFER, vm.ready.machine.step)
        vm.play()
        assertEquals(listOf(15_000L to 18_000L), player.queue.map { it.startMs to it.endMs })
        vm.answer("1")
        vm.next()
        assertEquals(ChunkStep.DONE, vm.ready.machine.step)

        val stored = store.attempts
        assertEquals(4 + 3 + 1 + 1, stored.size)
        assertTrue(stored.all { it.answer.mode == ListeningMode.CHUNK && it.lessonId == "chunk-a" && it.answer.utteranceIndex == 0 })
        assertEquals(
            listOf("chunk/0", "chunk/1", "chunk/2", "chunk/3", "group/0-1", "group/1-2", "group/2-3", "sentence", "transfer:chunk-a#1"),
            stored.map { it.questionId!!.removePrefix("chunk:d1:") },
        )
        assertEquals(ListeningAssistance(2, 0.75f, false, 0), stored.first { it.questionId == "chunk:d1:sentence" }.answer.assistance)
        assertEquals(true, stored.first { it.questionId == "chunk:d1:sentence" }.correct)
        assertTrue(vm.ready.unsaved.isEmpty())
        assertEquals("first encounter, no help: counted", true, vm.ready.transferCounted)

        // After the drill, replaying records nothing.
        vm.playFree(ChunkItem.group(1..2))
        assertEquals(listOf(11_100L to 12_800L), player.queue.map { it.startMs to it.endMs })
        assertEquals("free/group/1-2", vm.ready.playingClip)
        assertEquals(9, store.attempts.size)

        // Again: stored as repeats, and the new sentence no longer counts.
        vm.restart()
        assertEquals(ChunkStep.CHUNKS, vm.ready.machine.step)
        vm.doChunksAndRuns()
        vm.next(); vm.play(); vm.answer("1"); vm.next()
        vm.play(); vm.answer("1"); vm.next()
        assertEquals(18, store.attempts.size)
        assertEquals(2, store.attempts.last().attemptNumber)
        assertEquals(false, vm.ready.transferCounted)
        assertEquals(1, ChunkListeningStatsOf(store).newSentences.answered)
    }

    private fun ChunkListeningStatsOf(s: FakeListeningStore) = com.n3sensei.app.domain.listening.chunk.ChunkListeningStats.of(s.attempts)

    @Test
    fun helpToggles_openOnlyAfterAListen_andAreRecordedOnThatItem() {
        val vm = vm()
        vm.setShowMeaning(true)
        assertFalse(vm.ready.current.meaningShown)
        vm.play()
        assertTrue(vm.ready.current.meaningShown)
        vm.rate(Understanding.CLEAR)
        vm.setShowMeaning(false)
        vm.setShowText(true)
        vm.play()
        vm.rate(Understanding.UNSURE)
        val (c0, c1) = store.attempts
        assertEquals(1, c0.answer.assistance.hintsUsed)
        assertFalse(c0.answer.assistance.transcriptShown)
        assertTrue(c1.answer.assistance.transcriptShown)
        assertEquals(0, c1.answer.assistance.hintsUsed)
        assertEquals(0.0, c1.answer.score, 0.0)
    }

    @Test
    fun theNewSentence_staysHidden_andHelpBeforeItsAnswerIsNotRecorded() {
        val vm = vm()
        vm.doChunksAndRuns()
        vm.next(); vm.play(); vm.answer("1"); vm.next()
        vm.setShowText(true)
        vm.setShowMeaning(true)
        vm.play()
        assertFalse(vm.ready.current.transcriptShown)
        assertFalse(vm.ready.current.meaningShown)
        vm.answer("2")
        val t = store.attempts.last()
        assertEquals(false, t.correct)
        assertFalse(t.answer.assistance.usedHelp)
    }

    @Test
    fun aFailedSave_isKept_andRetried_withoutDuplicates() {
        val vm = vm()
        store.failRecords = true
        vm.play(); vm.rate(Understanding.CLEAR)
        assertEquals(setOf("chunk/0"), vm.ready.unsaved)
        assertTrue(store.attempts.isEmpty())
        // The drill goes on meanwhile.
        assertEquals(ChunkItem.chunk(1), vm.ready.machine.currentItem)
        store.failRecords = false
        vm.retrySave()
        vm.retrySave()
        assertTrue(vm.ready.unsaved.isEmpty())
        assertEquals(1, store.attempts.size)
    }

    @Test
    fun processDeath_resumesTheRunWhereItWas() {
        val saved = SavedStateHandle()
        val first = vm(saved, key = "a")
        repeat(2) { first.play(); first.rate(Understanding.CLEAR) }
        first.play() // heard, not rated
        first.setShowText(true)

        val again = vm(saved, key = "b")
        val r = again.ready
        assertEquals(ChunkItem.chunk(2), r.machine.currentItem)
        assertEquals(1, r.current.listens)
        assertTrue(r.showText)
        again.rate(Understanding.CLEAR)
        // Same run: request ids continue, no second copy of the first chunks.
        assertEquals(listOf("run0:chunk/0", "run0:chunk/1", "run0:chunk/2"), store.attempts.map { it.requestId })
    }

    @Test
    fun brokenOrMissingDrills_areShownAsSuch_andStoreNothing() {
        val broken = ChunkTestData.lesson("chunk-x", ChunkTestData.drill("bad").copy(utteranceIndex = 9))
        store.lessons += broken
        val vm = vm(key = "x", lessonId = "chunk-x", drillId = "bad")
        assertEquals(ChunkDrillUi.Unusable(broken.title, setOf(DrillProblem.NO_UTTERANCE)), vm.ui.value)
        vm.play()
        assertEquals(ChunkDrillUi.NotFound, vm(key = "y", drillId = "nope").ui.value)
        assertEquals(ChunkDrillUi.NotFound, vm(key = "z", lessonId = "gone").ui.value)
        assertTrue(store.attempts.isEmpty())
    }

    @Test
    fun clearing_releasesThePlayer() {
        vm()
        vmStore.clear()
        assertTrue(player.released)
    }

    // ---- List ----

    @Test
    fun list_showsEachDrillWithoutItsSentence_andTheCountedResult() {
        store.lessons += ChunkTestData.lesson("chunk-b", ChunkTestData.drill("d1", transfer = null))
        val list = ChunkListeningListViewModel(store, store)
        list.load()
        val data = (list.state.value as UiState.Success).data
        assertEquals(listOf("chunk-a" to "d1", "chunk-b" to "d1"), data.drills.map { it.lessonId to it.drillId })
        assertEquals(4, data.drills[0].chunkCount)
        assertFalse(data.drills[1].hasTransfer)
        assertEquals(0, data.drills[0].finishedRuns)
        assertNull(data.drills[0].newSentenceResult)
        assertEquals(0, data.stats.drillsPractised)

        val vm = vm()
        vm.doChunksAndRuns()
        vm.next(); vm.play(); vm.answer("1"); vm.next(); vm.play(); vm.answer("2"); vm.next()
        list.load()
        val after = (list.state.value as UiState.Success).data
        assertEquals(1, after.drills[0].finishedRuns)
        assertEquals(false, after.drills[0].newSentenceResult)
        assertEquals(1, after.stats.drillsPractised)
    }

    @Test
    fun list_withoutDrills_isEmpty() {
        val empty = FakeListeningStore()
        val list = ChunkListeningListViewModel(empty, empty)
        list.load()
        assertEquals(UiState.Empty, list.state.value)
    }
}
