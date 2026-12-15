package com.n3sensei.app.data.importing

import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.n3sensei.app.data.local.N3Database
import com.n3sensei.app.data.repository.OfflineListeningContentRepository
import com.n3sensei.app.data.repository.OfflineListeningProgressRepository
import com.n3sensei.app.domain.listening.ListeningAnswer
import com.n3sensei.app.domain.listening.ListeningAssistance
import com.n3sensei.app.domain.listening.ListeningMode
import com.n3sensei.app.domain.listening.validation.ListeningIssueCode
import com.n3sensei.app.domain.repository.ListeningArchiveSource
import com.n3sensei.app.domain.repository.ListeningImportReport.Outcome
import com.n3sensei.app.testing.MutableTestClock
import com.n3sensei.app.testing.countRows
import com.n3sensei.app.testing.inMemoryDatabase
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import java.time.Instant
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Content pack archives end to end on a device: the debug build's bundled sample, local files (file://
 * through the ContentResolver), Room in one transaction, re-import without duplicates, an update that
 * keeps the learner's history and stable ids, a corrupt file that changes nothing, and audio the
 * platform can open (MediaExtractor). Nothing here uses the network.
 */
@RunWith(AndroidJUnit4::class)
class ListeningArchiveInstallTest {

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val clock = MutableTestClock(Instant.parse("2026-12-10T02:00:00Z").toEpochMilli())
    private lateinit var db: N3Database
    private lateinit var content: OfflineListeningContentRepository
    private lateinit var progress: OfflineListeningProgressRepository
    private lateinit var installer: AndroidListeningArchiveInstaller
    private lateinit var base: File
    private val sampleName = "sample-listening-mock-v1.n3lpack"
    private val packId = "sample-listening-mock"
    private val contentTables = listOf("listening_packs", "listening_lessons", "listening_audio", "listening_utterances", "listening_questions", "listening_options")

    @Before
    fun setUp() {
        db = inMemoryDatabase()
        content = OfflineListeningContentRepository(db.listeningDao())
        progress = OfflineListeningProgressRepository(db.listeningDao(), clock)
        base = File(context.cacheDir, "archive-test-${System.nanoTime()}")
        installer = AndroidListeningArchiveInstaller(
            context,
            ListeningArchiveImporter(File(base, "listening"), ListeningPackImporter(db.listeningDao(), clock), content, allowTestPacks = true),
        )
    }

    @After
    fun tearDown() {
        db.close()
        base.deleteRecursively()
    }

    private fun sampleBytes() = context.assets.open("${AndroidListeningArchiveInstaller.BUNDLED_DIR}/$sampleName").use { it.readBytes() }

    private fun counts() = contentTables.associateWith { db.countRows(it) }

    private fun localFile(bytes: ByteArray, name: String): ListeningArchiveSource {
        val f = File(base, name).apply { parentFile!!.mkdirs(); writeBytes(bytes) }
        return ListeningArchiveSource.LocalFile(Uri.fromFile(f).toString())
    }

    private suspend fun answer(lessonId: String, requestId: String) {
        val lesson = content.lesson(lessonId)!!
        val q = lesson.questions.first()
        progress.recordAttempt(
            ListeningAnswer(
                requestId, null, null, lessonId, q.id, null, lesson.revision, lesson.contentHash, lesson.questionType, ListeningMode.EXAM,
                q.correctOptionId, null, true, 1.0, ListeningAssistance.NONE, 3_000, clock.instant().minusSeconds(30), clock.instant(),
            ),
        )
    }

    @Test
    fun bundledSample_installs_withPlayableAudioOnDisk() = runTest {
        // Debug builds ship the mock sample and the real-voice QA pack.
        assertTrue(sampleName in installer.bundledArchives())
        val r = installer.install(ListeningArchiveSource.Bundled(sampleName))
        assertEquals(r.issues.toString(), Outcome.IMPORTED, r.outcome)
        assertEquals(15, r.lessonCount)
        val pack = content.pack(packId)!!
        val lessons = content.lessons()
        assertEquals(15, lessons.size)
        for (summary in lessons) {
            val lesson = content.lesson(summary.id)!!
            val file = File(pack.rootPath, lesson.audio.single().path)
            assertTrue(file.isFile)
            // The platform demuxer opens it and finds one Opus track of the declared length.
            val extractor = MediaExtractor()
            try {
                extractor.setDataSource(file.absolutePath)
                assertEquals(1, extractor.trackCount)
                val format = extractor.getTrackFormat(0)
                assertEquals(MediaFormat.MIMETYPE_AUDIO_OPUS, format.getString(MediaFormat.KEY_MIME))
                val durationMs = format.getLong(MediaFormat.KEY_DURATION) / 1000
                assertTrue("$durationMs vs ${lesson.durationMs}", kotlin.math.abs(durationMs - lesson.durationMs) < 300)
            } finally {
                extractor.release()
            }
        }
    }

    @Test
    fun sameArchiveTwice_createsNoDuplicates() = runTest {
        assertEquals(Outcome.IMPORTED, installer.install(ListeningArchiveSource.Bundled(sampleName)).outcome)
        val after = counts()
        assertEquals(Outcome.UP_TO_DATE, installer.install(localFile(sampleBytes(), "again.n3lpack")).outcome)
        assertEquals(after, counts())
        // Forced reinstall of the same version: replaced, still no duplicate.
        assertEquals(Outcome.IMPORTED, installer.install(ListeningArchiveSource.Bundled(sampleName), allowSameOrOlderVersion = true).outcome)
        assertEquals(after, counts())
        assertEquals(1, File(base, "listening/packs/$packId").list()!!.size)
    }

    @Test
    fun update_keepsLearnerHistory_andStableIds() = runTest {
        installer.install(ListeningArchiveSource.Bundled(sampleName))
        val ids = content.lessons().map { it.id }.toSet()
        val questionIds = ids.associateWith { content.lesson(it)!!.questions.map { q -> q.id } }
        val lessonId = ids.first()
        answer(lessonId, "r1")
        answer(lessonId, "r2")
        val oldRoot = content.pack(packId)!!.rootPath

        val r = installer.install(localFile(version2(sampleBytes()), "v2.n3lpack"))
        assertEquals(r.issues.toString(), Outcome.IMPORTED, r.outcome)
        assertEquals(1, r.previousVersion)
        assertEquals(2, content.pack(packId)!!.contentVersion)
        assertEquals(ids, content.lessons().map { it.id }.toSet())
        assertEquals(questionIds, ids.associateWith { content.lesson(it)!!.questions.map { q -> q.id } })
        assertEquals(2, progress.attemptsOfLesson(lessonId).size)
        assertEquals(2, db.countRows("listening_attempts"))
        assertFalse(File(oldRoot).exists())
        assertTrue(File(content.pack(packId)!!.rootPath, "pack.json").isFile)
    }

    @Test
    fun corruptArchive_changesNothing() = runTest {
        installer.install(ListeningArchiveSource.Bundled(sampleName))
        answer(content.lessons().first().id, "r1")
        val before = counts()
        val root = content.pack(packId)!!.rootPath

        val entries = unzip(version2(sampleBytes()))
        val audio = entries.keys.first { it.startsWith("audio/") }
        entries[audio] = entries.getValue(audio).copyOf().also { it[100] = (it[100] + 1).toByte() }
        val r = installer.install(localFile(zip(entries), "bad.n3lpack"))
        assertEquals(Outcome.FAILED, r.outcome)
        assertEquals(setOf(ListeningIssueCode.CHECKSUM_MISMATCH), r.issues.map { it.code }.toSet())
        assertEquals(before, counts())
        assertEquals(1, db.countRows("listening_attempts"))
        assertEquals(1, content.pack(packId)!!.contentVersion)
        assertEquals(root, content.pack(packId)!!.rootPath)
        assertTrue(File(root, "pack.json").isFile)
        assertTrue(File(base, "listening/staging").listFiles().orEmpty().isEmpty())
    }

    @Test
    fun releaseBuildsRefuseTestPacks() = runTest {
        val release = AndroidListeningArchiveInstaller(
            context,
            ListeningArchiveImporter(File(base, "release"), ListeningPackImporter(db.listeningDao(), clock), content, allowTestPacks = false),
        )
        val r = release.install(ListeningArchiveSource.Bundled(sampleName))
        assertEquals(setOf(ListeningIssueCode.TEST_PACK_REFUSED), r.issues.map { it.code }.toSet())
        assertEquals(0, db.countRows("listening_lessons"))
    }

    // ---- helpers ----

    /** The sample as content version 2, its manifest checksums recomputed. */
    private fun version2(bytes: ByteArray): ByteArray {
        val entries = unzip(bytes)
        val oldPack = entries.getValue("pack.json")
        val newPack = String(oldPack).replaceFirst("\"contentVersion\": 1", "\"contentVersion\": 2").toByteArray()
        entries["pack.json"] = newPack
        entries["manifest.json"] = String(entries.getValue("manifest.json"))
            .replace("\"contentVersion\": 1", "\"contentVersion\": 2")
            .replace(sha256(oldPack), sha256(newPack))
            .replace(Regex("(\"path\": \"pack\\.json\",\\s*\"bytes\": )\\d+"), "$1${newPack.size}")
            .toByteArray()
        return zip(entries)
    }

    private fun sha256(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }

    private fun unzip(bytes: ByteArray): LinkedHashMap<String, ByteArray> {
        val out = LinkedHashMap<String, ByteArray>()
        ZipInputStream(ByteArrayInputStream(bytes)).use { z ->
            while (true) {
                val e = z.nextEntry ?: break
                out[e.name] = z.readBytes()
            }
        }
        return out
    }

    private fun zip(entries: Map<String, ByteArray>): ByteArray {
        val bos = ByteArrayOutputStream()
        ZipOutputStream(bos).use { z -> entries.forEach { (n, d) -> z.putNextEntry(ZipEntry(n)); z.write(d); z.closeEntry() } }
        return bos.toByteArray()
    }
}
