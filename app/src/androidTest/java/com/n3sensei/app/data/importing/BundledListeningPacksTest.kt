package com.n3sensei.app.data.importing

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.n3sensei.app.data.local.N3Database
import com.n3sensei.app.data.repository.OfflineListeningContentRepository
import com.n3sensei.app.domain.listening.LessonScope
import com.n3sensei.app.domain.listening.ListeningLessonFilter
import com.n3sensei.app.domain.listening.ListeningPracticeKind
import com.n3sensei.app.domain.listening.ListeningQuestionType
import com.n3sensei.app.domain.listening.session.LessonProblem
import com.n3sensei.app.domain.repository.ListeningImportReport.Outcome
import com.n3sensei.app.testing.MutableTestClock
import com.n3sensei.app.testing.inMemoryDatabase
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.time.Instant

/**
 * The packs shipped in the debug APK install on their own (no import by hand), offline: the 35-lesson bank with
 * every lesson ready and every file on the device; the mock-tone sample is left for a by-hand install; a second
 * start changes nothing; a deleted file is put back.
 */
@RunWith(AndroidJUnit4::class)
class BundledListeningPacksTest {

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val clock = MutableTestClock(Instant.parse("2026-12-12T02:00:00Z").toEpochMilli())
    private lateinit var db: N3Database
    private lateinit var content: OfflineListeningContentRepository
    private lateinit var sync: BundledListeningPacks
    private lateinit var base: File

    @Before
    fun setUp() {
        db = inMemoryDatabase()
        content = OfflineListeningContentRepository(db.listeningDao(), AndroidListeningMediaFiles(context))
        base = File(context.cacheDir, "bundled-test-${System.nanoTime()}")
        val installer = AndroidListeningArchiveInstaller(
            context,
            ListeningArchiveImporter(File(base, "listening"), ListeningPackImporter(db.listeningDao(), clock), content, allowTestPacks = true),
        )
        sync = BundledListeningPacks(context, installer, content)
    }

    @After
    fun tearDown() {
        db.close()
        base.deleteRecursively()
    }

    @Test
    fun firstStart_installsTheBank_everyLessonReady_mockLeftOut_secondStartIsANoOp() = runTest {
        val first = sync.sync()
        assertTrue(first.toString(), first.all { it.outcome == Outcome.IMPORTED })
        assertEquals(setOf("n3-sensei-listening-seed-001", "qa-nemo-voice"), first.mapNotNull { it.packId }.toSet())
        assertNull("mock tones are not installed on their own", content.pack("sample-listening-mock"))

        val seed = content.lessons(ListeningLessonFilter(packId = "n3-sensei-listening-seed-001", scope = LessonScope.ALL))
        assertEquals(35, seed.size)
        ListeningQuestionType.entries.forEach { t -> assertEquals("$t", 5, seed.count { it.practice == null && it.questionType == t }) }
        ListeningPracticeKind.entries.forEach { k -> assertEquals("$k", 5, seed.count { it.practice == k }) }
        val notReady = content.unavailableLessons()
        assertEquals(notReady.toString(), emptySet<String>(), seed.map { it.id }.toSet().intersect(notReady.keys))
        // JLPT lists never show practice lessons; the practice scope shows exactly them.
        assertEquals(25, content.lessons(ListeningLessonFilter(packId = "n3-sensei-listening-seed-001")).size)
        assertEquals(10, content.lessons(ListeningLessonFilter(packId = "n3-sensei-listening-seed-001", scope = LessonScope.PRACTICE)).size)

        assertEquals(emptyList<Any>(), sync.sync())
    }

    @Test
    fun aDeletedAudioFile_makesTheLessonUnavailable_andTheNextStartRepairsIt() = runTest {
        sync.sync()
        val lesson = content.lesson("n3-expression-01")!!
        val pack = content.pack(lesson.packId)!!
        File(pack.rootPath, lesson.audio.first().path).delete()
        File(pack.rootPath, lesson.images.single().path).delete()
        assertEquals(listOf(LessonProblem.AUDIO_FILE_MISSING, LessonProblem.IMAGE_FILE_MISSING), content.unavailableLessons()["n3-expression-01"])

        val repaired = sync.sync()
        assertEquals(listOf(Outcome.REPAIRED), repaired.map { it.outcome })
        assertNull(content.unavailableLessons()["n3-expression-01"])
    }
}
