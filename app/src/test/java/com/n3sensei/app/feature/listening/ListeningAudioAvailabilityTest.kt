package com.n3sensei.app.feature.listening

import androidx.lifecycle.SavedStateHandle
import com.n3sensei.app.domain.listening.ListeningQuestionType
import com.n3sensei.app.domain.listening.ListeningTestData
import com.n3sensei.app.domain.listening.chunk.ChunkTestData
import com.n3sensei.app.domain.listening.chunk.DrillProblem
import com.n3sensei.app.domain.listening.dictation.DictationProblem
import com.n3sensei.app.domain.listening.dictation.DictationTestData
import com.n3sensei.app.domain.listening.player.PlaybackItem
import com.n3sensei.app.domain.listening.player.PlaybackState
import com.n3sensei.app.domain.listening.player.PlaybackStatus
import com.n3sensei.app.domain.listening.session.LessonProblem
import com.n3sensei.app.domain.listening.session.SessionSetup
import com.n3sensei.app.testing.MainDispatcherRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

/**
 * Audio that is not on the device is said, never offered as a Play button that fails; the play buttons
 * of lines, chunks and options pause and resume their clip.
 */
class ListeningAudioAvailabilityTest {

    @get:Rule
    val main = MainDispatcherRule()

    private val clock = Clock.fixed(Instant.parse("2026-12-12T00:00:00Z"), ZoneOffset.UTC)
    private val players = mutableListOf<RecordingPlayer>()

    private fun session(store: FakeListeningStore, missing: Boolean) = ListeningSessionViewModel(
        store, store, { RecordingPlayer(missing).also { players += it } }, clock, SavedStateHandle(),
        type = null, lessonId = store.lessons.first().id, setup = SessionSetup(), resume = false,
    )

    @Test
    fun session_missingAudioFile_isAContentProblem_andNothingIsLoaded() {
        val vm = session(FakeListeningStore(listOf(ListeningTestData.lesson("a", ListeningQuestionType.TASK_BASED))), missing = true)
        val ui = vm.ui.value as ListeningSessionUi.Active
        assertEquals(listOf(LessonProblem.AUDIO_FILE_MISSING), ui.problems)
        assertTrue(ui.unusable)
        assertTrue(players.single().queue.isEmpty())
        vm.play()
        assertTrue("Play does nothing on a lesson without its file", players.single().queue.isEmpty())
    }

    @Test
    fun session_filesPresent_noProblem_andTheQueueIsLoaded() {
        val vm = session(FakeListeningStore(listOf(ListeningTestData.lesson("a", ListeningQuestionType.TASK_BASED))), missing = false)
        val ui = vm.ui.value as ListeningSessionUi.Active
        assertEquals(emptyList<LessonProblem>(), ui.problems)
        assertTrue(players.single().queue.isNotEmpty())
    }

    @Test
    fun dictation_andChunkDrill_missingAudioFile_areUnusable_withTheReason() {
        val d = DictationViewModel(FakeListeningStore(listOf(DictationTestData.lesson())), FakeListeningStore(), { RecordingPlayer(true) }, clock, SavedStateHandle(), "dict-a", "d1")
        assertEquals(setOf(DictationProblem.AUDIO_FILE_MISSING), (d.ui.value as DictationUi.Unusable).problems)
        val store = FakeListeningStore(listOf(ChunkTestData.lesson()))
        val c = ChunkDrillViewModel(store, store, { RecordingPlayer(true) }, clock, SavedStateHandle(), "chunk-a", "d1")
        assertEquals(setOf(DrillProblem.AUDIO_FILE_MISSING), (c.ui.value as ChunkDrillUi.Unusable).problems)
    }

    @Test
    fun mockAudio_isKnownFromThePacksGenerator() {
        val mock = ListeningTestData.info.copy(generatorJson = """{"tts":[{"provider":"mock","engine":{"engine":"mock-tones"},"credits":[]}]}""")
        val real = ListeningTestData.info.copy(generatorJson = """{"tts":[{"provider":"voicevox","engine":{"product":"VOICEVOX Nemo"},"credits":["VOICEVOX Nemo"]}]}""")
        assertTrue(mock.mockAudio)
        assertFalse(real.mockAudio)
        assertFalse(ListeningTestData.info.copy(generatorJson = "{}").mockAudio)
    }

    @Test
    fun segmentButton_pausesAndResumesItsClip_otherButtonsStartTheirs() {
        val player = RecordingPlayer()
        player.setQueue(listOf(PlaybackItem("u1", "file:/a.opus", 1_000, 2_000)), playWhenReady = true)
        assertEquals(SegmentPlayState.PLAYING, segmentPlayState("u1", "u1", player.state.value))
        assertEquals(SegmentPlayState.IDLE, segmentPlayState("u2", "u1", player.state.value))
        assertTrue(player.toggleCurrent("u1", "u1"))
        assertEquals(PlaybackStatus.READY, player.state.value.status)
        assertEquals(SegmentPlayState.PAUSED, segmentPlayState("u1", "u1", player.state.value))
        assertTrue(player.toggleCurrent("u1", "u1"))
        assertEquals(PlaybackStatus.PLAYING, player.state.value.status)
        assertFalse("another clip is started by the caller", player.toggleCurrent("u1", "u2"))
        player.finish()
        assertFalse("an ended clip starts again", player.toggleCurrent("u1", "u1"))
        assertEquals(SegmentPlayState.ERROR, segmentPlayState("u1", "u1", PlaybackState(status = PlaybackStatus.ERROR, error = "ERROR_CODE_IO_FILE_NOT_FOUND")))
        assertTrue(PlaybackState(status = PlaybackStatus.ERROR, error = "ERROR_CODE_IO_FILE_NOT_FOUND").fileMissing)
        assertFalse(PlaybackState(status = PlaybackStatus.ERROR, error = "ERROR_CODE_DECODING_FAILED").fileMissing)
    }

    @Test
    fun dictation_pauseThenPlay_resumesTheSameListen() {
        val store = FakeListeningStore(listOf(DictationTestData.lesson()))
        val player = RecordingPlayer()
        val vm = DictationViewModel(store, store, { player }, clock, SavedStateHandle(), "dict-a", "d1")
        vm.play()
        assertEquals(1, (vm.ui.value as DictationUi.Ready).machine.main.listens)
        vm.pause()
        assertEquals(PlaybackStatus.READY, player.state.value.status)
        vm.play() // resume: the same listen
        assertEquals(PlaybackStatus.PLAYING, player.state.value.status)
        assertEquals(1, (vm.ui.value as DictationUi.Ready).machine.main.listens)
    }
}
