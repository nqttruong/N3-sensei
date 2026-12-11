package com.n3sensei.app.app.audio

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.n3sensei.app.data.importing.AndroidListeningArchiveInstaller
import com.n3sensei.app.data.importing.ListeningArchiveImporter
import com.n3sensei.app.data.importing.ListeningPackImporter
import com.n3sensei.app.data.local.N3Database
import com.n3sensei.app.data.repository.OfflineListeningContentRepository
import com.n3sensei.app.domain.listening.AudioRole
import com.n3sensei.app.domain.listening.ListeningContentPack
import com.n3sensei.app.domain.listening.ListeningLesson
import com.n3sensei.app.domain.listening.ListeningLessonFilter
import com.n3sensei.app.domain.listening.player.PlaybackItem
import com.n3sensei.app.domain.listening.player.PlaybackSpeed
import com.n3sensei.app.domain.listening.player.PlaybackState
import com.n3sensei.app.domain.listening.player.PlaybackStatus
import com.n3sensei.app.domain.repository.ListeningArchiveSource
import com.n3sensei.app.testing.MutableTestClock
import com.n3sensei.app.testing.inMemoryDatabase
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.time.Instant

/**
 * The real Media3 player on a device, with the debug build's sample pack installed from its archive:
 * the lesson file loads with its duration, plays, changes speed, seeks, plays a clip (an utterance) to
 * its end, reports a missing file as an error that can be retried, and is safe after release.
 * Offline: the files are local.
 */
@RunWith(AndroidJUnit4::class)
class Media3ListeningAudioPlayerTest {

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private lateinit var db: N3Database
    private lateinit var base: File
    private lateinit var pack: ListeningContentPack
    private lateinit var lesson: ListeningLesson
    private lateinit var player: Media3ListeningAudioPlayer

    @Before
    fun setUp() = runBlocking {
        db = inMemoryDatabase()
        val clock = MutableTestClock(Instant.parse("2026-12-11T02:00:00Z").toEpochMilli())
        val content = OfflineListeningContentRepository(db.listeningDao())
        base = File(context.cacheDir, "player-test-${System.nanoTime()}")
        val installer = AndroidListeningArchiveInstaller(
            context,
            ListeningArchiveImporter(File(base, "listening"), ListeningPackImporter(db.listeningDao(), clock), content, allowTestPacks = true),
        )
        installer.install(ListeningArchiveSource.Bundled("sample-listening-mock-v1.n3lpack"), allowSameOrOlderVersion = true) {}
        lesson = content.lesson(content.lessons(ListeningLessonFilter()).first().id)!!
        pack = content.pack(lesson.packId)!!
        instrumentation.runOnMainSync { player = Media3ListeningAudioPlayer(context) }
    }

    @After
    fun tearDown() {
        instrumentation.runOnMainSync { player.release() }
        db.close()
        base.deleteRecursively()
    }

    private fun uri(path: String) = File(pack.rootPath, path).toURI().toString()

    private fun main(block: Media3ListeningAudioPlayer.() -> Unit) = instrumentation.runOnMainSync { player.block() }

    private fun awaitState(timeoutMs: Long = 10_000, what: String, predicate: (PlaybackState) -> Boolean): PlaybackState {
        val end = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < end) {
            val s = player.state.value
            if (predicate(s)) return s
            Thread.sleep(50)
        }
        throw AssertionError("timed out waiting for $what; last state ${player.state.value}")
    }

    @Test
    fun lessonFile_loadsPlaysChangesSpeedAndSeeks() {
        val audio = lesson.audio.first { it.role == AudioRole.MAIN }
        main { setQueue(listOf(PlaybackItem("main", uri(audio.path)))) }
        val ready = awaitState(what = "READY") { it.status == PlaybackStatus.READY && it.durationMs != null }
        assertEquals("main", ready.itemId)
        val duration = ready.durationMs!!
        assertTrue("duration $duration vs ${audio.durationMs}", kotlin.math.abs(duration - audio.durationMs) <= maxOf(250, audio.durationMs / 50))

        main { setSpeed(PlaybackSpeed.X1_25); play() }
        awaitState(what = "position advancing") { it.status == PlaybackStatus.PLAYING && it.positionMs > 300 }
        assertEquals(PlaybackSpeed.X1_25, player.state.value.speed)

        main { pause() }
        awaitState(what = "paused") { it.status == PlaybackStatus.READY }
        main { seekTo(duration / 2) }
        awaitState(what = "seeked") { kotlin.math.abs(it.positionMs - duration / 2) < 500 }
        main { seekTo(duration * 10) } // clamped to the end
        awaitState(what = "clamped") { it.positionMs <= duration }
    }

    @Test
    fun utteranceClip_playsToItsEnd_andReplays() {
        val u = lesson.utterances.first { it.audio != null }
        val range = u.audio!!
        val file = lesson.audio.first { it.id == range.audioId }
        main { setQueue(listOf(PlaybackItem("u0", uri(file.path), range.startMs, range.endMs)), playWhenReady = true) }
        val ended = awaitState(timeoutMs = 15_000, what = "clip ENDED") { it.status == PlaybackStatus.ENDED }
        assertEquals("u0", ended.itemId)
        val clipLength = range.endMs - range.startMs
        assertTrue("clip duration ${ended.durationMs} vs $clipLength", kotlin.math.abs((ended.durationMs ?: 0) - clipLength) <= 250)

        main { replay() }
        awaitState(what = "replaying") { it.status == PlaybackStatus.PLAYING }
        awaitState(timeoutMs = 15_000, what = "ENDED again") { it.status == PlaybackStatus.ENDED }
    }

    @Test
    fun missingFile_isAnError_andReleaseIsFinal() {
        main { setQueue(listOf(PlaybackItem("main", uri("audio/does-not-exist.opus"))), playWhenReady = true) }
        val error = awaitState(what = "ERROR") { it.status == PlaybackStatus.ERROR }
        assertTrue(error.error!!.isNotBlank())

        // Retry with the right file recovers.
        val audio = lesson.audio.first { it.role == AudioRole.MAIN }
        main { setQueue(listOf(PlaybackItem("main", uri(audio.path)))) }
        awaitState(what = "READY after the error") { it.status == PlaybackStatus.READY }

        main {
            release()
            release()
            play()
            seekTo(1_000)
            setSpeed(PlaybackSpeed.X0_75)
        }
        assertEquals(PlaybackStatus.IDLE, player.state.value.status)
    }

    @Test
    fun queueOfClipsAndSilences_playsInOrderToTheEnd_asTheChunkPracticeAndTypeQueues() {
        val u = lesson.utterances.first { it.audio != null }
        val range = u.audio!!
        val file = uri(lesson.audio.first { it.id == range.audioId }.path)
        val clipEnd = range.startMs + minOf(1_500, range.endMs - range.startMs)
        val items = listOf(
            PlaybackItem("c0", file, range.startMs, clipEnd),
            PlaybackItem.silence("c0-repeat", 700),
            PlaybackItem("c1", file, range.startMs, clipEnd),
        )
        main { setQueue(items, playWhenReady = true) }
        val seen = mutableListOf<String>()
        val end = System.currentTimeMillis() + 15_000
        while (System.currentTimeMillis() < end && player.state.value.status != PlaybackStatus.ENDED) {
            player.state.value.itemId?.let { if (seen.lastOrNull() != it) seen += it }
            Thread.sleep(20)
        }
        assertEquals(PlaybackStatus.ENDED, player.state.value.status)
        assertEquals(listOf("c0", "c0-repeat", "c1"), seen)

        // Starting inside the queue (resume at the dialogue, for example).
        main { setQueue(items, playWhenReady = false, startIndex = 2) }
        val ready = awaitState(what = "READY at item 2") { it.status == PlaybackStatus.READY }
        assertEquals("c1", ready.itemId)
        assertEquals(2, ready.itemIndex)
    }
}
