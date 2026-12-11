package com.n3sensei.app.feature.listening

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewmodel.CreationExtras
import com.n3sensei.app.core.ui.state.UiState
import com.n3sensei.app.domain.listening.ListeningMode
import com.n3sensei.app.domain.listening.dictation.DictationConditions
import com.n3sensei.app.domain.listening.dictation.DictationErrorType
import com.n3sensei.app.domain.listening.dictation.DictationProblem
import com.n3sensei.app.domain.listening.dictation.DictationStage
import com.n3sensei.app.domain.listening.dictation.DictationTestData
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

/** A dictation item end to end with a fake player and store. */
class DictationViewModelTest {

    @get:Rule
    val main = MainDispatcherRule()

    private val store = FakeListeningStore(listOf(DictationTestData.lesson()))
    private val players = mutableListOf<RecordingPlayer>()
    private val player get() = players.last()
    private val vmStore = ViewModelStore()
    private var ids = 0
    private val clock = Clock.fixed(Instant.parse("2026-12-11T04:00:00Z"), ZoneOffset.UTC)

    private fun vm(saved: SavedStateHandle = SavedStateHandle(), key: String = "dictation", itemId: String = "d1", lessonId: String = "dict-a"): DictationViewModel =
        ViewModelProvider.create(
            vmStore,
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: kotlin.reflect.KClass<T>, extras: CreationExtras): T =
                    DictationViewModel(store, store, { RecordingPlayer().also { players += it } }, clock, saved, lessonId, itemId, newId = { "run${ids++}" }) as T
            },
        )[key, DictationViewModel::class]

    private val DictationViewModel.ready get() = ui.value as DictationUi.Ready

    @Test
    fun aWholeItem_playsEachLine_comparesOffline_andStoresTheEvidence() {
        val vm = vm()
        assertEquals(DictationStage.MAIN, vm.ready.machine.stage)
        // Nothing to submit before listening.
        vm.setInput("じゃあ")
        vm.submit()
        assertNull(vm.ready.mainResult)

        vm.play()
        assertEquals(listOf(1_000L to 4_000L), player.queue.map { it.startMs to it.endMs })
        assertEquals(DictationStage.MAIN, vm.ready.playingLine)
        assertEquals(1, vm.ready.machine.main.listens)
        vm.setInput("じゃあ友達を会う場所を駅前のレストランに変えます")
        vm.submit()
        val result = vm.ready.mainResult!!
        assertEquals(DictationErrorType.PARTICLE, result.errors.single().type)
        // Stored: one DICTATION attempt with its record.
        val attempt = store.attempts.single()
        assertEquals(ListeningMode.DICTATION, attempt.answer.mode)
        assertEquals("run0:main", attempt.requestId)
        assertEquals("じゃあ友達を会う場所を駅前のレストランに変えます", attempt.answer.typedText)
        assertEquals(DictationErrorType.PARTICLE, store.dictationResults.single().errors.single().type)
        // The input is frozen once answered; replaying is free.
        vm.setInput("changed")
        assertEquals("じゃあ友達を会う場所を駅前のレストランに変えます", vm.ready.input)
        vm.play()
        assertEquals(1, vm.ready.machine.main.listens)

        // The similar line.
        vm.next()
        assertEquals(DictationStage.SIMILAR, vm.ready.machine.stage)
        assertEquals("", vm.ready.input)
        vm.play()
        assertEquals(listOf(5_000L to 7_500L), player.queue.map { it.startMs to it.endMs })
        vm.setInput("あ、それはきのう、おっとがはらってくれたはずです。")
        vm.submit()
        assertTrue(vm.ready.similarResult!!.correct)
        vm.next()
        assertEquals(DictationStage.DONE, vm.ready.machine.stage)
        assertEquals(listOf("dictation:d1", "dictation:d2"), store.attempts.map { it.questionId })
        assertEquals(2, store.dictationResults.size)

        // After the end both lines can be heard again; nothing more is stored.
        vm.playLine(DictationStage.MAIN)
        assertEquals(1_000L, player.queue.single().startMs)
        assertEquals(2, store.attempts.size)
    }

    @Test
    fun testConditions_allowThreeListensAt1x_andLockOnceStarted() {
        val vm = vm()
        vm.setConditions(DictationConditions.TEST)
        vm.setSpeed(PlaybackSpeed.X0_75)
        assertEquals(PlaybackSpeed.NORMAL, vm.ready.speed)
        repeat(3) { vm.play() }
        assertEquals(3, vm.ready.machine.main.listens)
        val queued = player.queue
        players.last().stop()
        vm.play()
        assertEquals(3, vm.ready.machine.main.listens)
        assertEquals(queued, player.queue)
        vm.setConditions(DictationConditions.PRACTICE)
        assertEquals(DictationConditions.TEST, vm.ready.machine.conditions)
        // The answer is stored with the listens used.
        vm.setInput("じゃあ")
        vm.submit()
        assertEquals(3, store.attempts.single().answer.assistance.listenCount)
        assertEquals(1.0f, store.attempts.single().answer.assistance.playbackSpeed)
    }

    @Test
    fun aFailedSave_isKept_andRetriedOnce() {
        store.failRecords = true
        val vm = vm()
        vm.play()
        vm.setInput("じゃあ友達と")
        vm.submit()
        assertEquals(setOf(DictationStage.MAIN), vm.ready.unsaved)
        assertTrue(store.attempts.isEmpty())
        store.failRecords = false
        vm.retrySave()
        assertTrue(vm.ready.unsaved.isEmpty())
        vm.retrySave()
        assertEquals(1, store.attempts.size)
        assertEquals(1, store.dictationResults.size)
    }

    @Test
    fun theRun_survivesProcessDeath() {
        val saved = SavedStateHandle()
        val first = vm(saved, key = "a")
        first.play()
        first.setInput("じゃあ友達と会う場所を駅前のレストランに変えました")
        first.submit()
        first.next()
        first.play()
        first.setInput("あ、それは")

        val second = vm(saved, key = "b")
        assertEquals(DictationStage.SIMILAR, second.ready.machine.stage)
        assertEquals("あ、それは", second.ready.input)
        assertEquals(1, second.ready.machine.similar.listens)
        // The first line's result is recomputed from the stored answer.
        assertEquals(DictationErrorType.CONJUGATION, second.ready.mainResult!!.errors.single().type)
        // Same run: the same request ids.
        second.submit()
        assertEquals(listOf("run0:main", "run0:similar"), store.attempts.map { it.requestId })
    }

    @Test
    fun restart_isANewRun_numberedAsARepeat() {
        val vm = vm()
        vm.play(); vm.setInput("じゃあ"); vm.submit(); vm.next()
        vm.play(); vm.setInput("あ"); vm.submit(); vm.next()
        vm.restart()
        assertEquals(DictationStage.MAIN, vm.ready.machine.stage)
        assertNull(vm.ready.mainResult)
        vm.play(); vm.setInput("じゃあ友達と"); vm.submit()
        val repeat = store.attempts.last()
        assertEquals("run1:main", repeat.requestId)
        assertEquals(2, repeat.attemptNumber)
    }

    @Test
    fun missingOrUnusableItems() {
        assertEquals(DictationUi.NotFound, vm(itemId = "zz", key = "x").ui.value)
        val unusable = vm(itemId = "d3", key = "y").ui.value as DictationUi.Unusable
        assertEquals(setOf(DictationProblem.NO_AUDIO), unusable.problems)
        assertTrue(store.attempts.isEmpty())
    }

    @Test
    fun theList_showsItems_andFirstTryResults_withoutTheLine() {
        val vm = vm()
        vm.play(); vm.setInput("じゃあ友達を会う場所を駅前のレストランに変えます"); vm.submit()
        val list = DictationListViewModel(store, store)
        list.load()
        val data = (list.state.value as UiState.Success).data
        assertEquals(listOf("d1", "d2", "d3"), data.items.map { it.itemId })
        val d1 = data.items.first()
        assertTrue(d1.hasSimilar)
        assertEquals(1, d1.attempts)
        assertEquals(store.dictationResults.single().listeningAccuracy, d1.firstListening!!, 0.0)
        assertFalse(data.items.last().usable)
        assertEquals(1, data.stats.firstTries)
    }
}
