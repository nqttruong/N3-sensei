package com.n3sensei.app.data.importing

import android.content.Context
import android.os.SystemClock
import android.util.Log
import androidx.room.withTransaction
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.n3sensei.app.data.local.N3Database
import com.n3sensei.app.data.repository.OfflineProgressRepository
import com.n3sensei.app.domain.importing.ImportOutcome
import com.n3sensei.app.domain.model.ItemType
import com.n3sensei.app.domain.model.JlptLevel
import java.io.File
import java.security.MessageDigest
import java.time.Clock
import java.time.Instant
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Bundled N3 + N2 packs installed by the real start-up path ([AndroidContentImportRepository]):
 * fresh install, second start, upgrade from an N3-only install with learner data, an import
 * interrupted before commit, and the course-level gate. Prints timings and database sizes (tag
 * N2Import) for the report.
 */
@RunWith(AndroidJUnit4::class)
class N2BundledImportTest {
    private val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private val name = "n2-bundled-import"
    private val n3Packs = listOf(
        AndroidContentImportRepository.BUNDLED_PACK_ASSET, AndroidContentImportRepository.MIMIKARA_PACK_ASSET,
        AndroidContentImportRepository.N3_GRAMMAR_PACK_ASSET, AndroidContentImportRepository.N3_KANJI_PACK_ASSET,
        AndroidContentImportRepository.N2_KANJI_PACK_ASSET,
    )

    @Before fun setUp() { context.deleteDatabase(name) }
    @After fun tearDown() { context.deleteDatabase(name) }

    private fun asset(path: String) = context.assets.open(path).use { it.readBytes() }
    private fun sha(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
    private fun log(message: String) { Log.i("N2Import", message); println("N2Import $message") }

    private fun repository(db: N3Database, paths: List<String> = AndroidContentImportRepository.BUNDLED_PACK_ASSETS) =
        AndroidContentImportRepository(context, ContentPackImporter(db.contentPackDao(), Clock.systemUTC()), bundledAssetPaths = paths)

    private fun N3Database.count(sql: String): Int = openHelper.readableDatabase.query(sql).use { it.moveToFirst(); it.getInt(0) }
    private fun N3Database.rows(sql: String): List<String> = openHelper.readableDatabase.query(sql).use { c ->
        buildList { while (c.moveToNext()) add((0 until c.columnCount).joinToString("|") { if (c.isNull(it)) "∅" else c.getString(it) }) }
    }

    /** Database file size with its WAL folded in. */
    private fun N3Database.sizeBytes(): Long {
        openHelper.writableDatabase.query("PRAGMA wal_checkpoint(TRUNCATE)").use { it.moveToFirst() }
        return File(openHelper.writableDatabase.path!!).length()
    }

    private fun usedHeap(): Long = Runtime.getRuntime().let { it.totalMemory() - it.freeMemory() }

    /** Counts per N2 pack expected from the assets themselves (the normalized dataset). */
    private fun expected(path: String): Map<String, Int> {
        val json = JSONObject(String(asset(path)))
        val lessons = json.getJSONArray("lessons")
        fun sum(key: String) = (0 until lessons.length()).sumOf { lessons.getJSONObject(it).optJSONArray(key)?.length() ?: 0 }
        return mapOf("lessons" to lessons.length(), "vocabulary" to sum("vocabulary"), "grammar" to sum("grammar"), "examples" to json.getJSONArray("examples").length())
    }

    private fun N3Database.packCounts(packId: String): Map<String, Int> = mapOf(
        "lessons" to count("SELECT COUNT(*) FROM lessons WHERE pack_id = '$packId'"),
        "vocabulary" to count("SELECT COUNT(*) FROM vocabulary v JOIN lessons l ON l.id = v.lesson_id WHERE l.pack_id = '$packId'"),
        "grammar" to count("SELECT COUNT(*) FROM grammar g JOIN lessons l ON l.id = g.lesson_id WHERE l.pack_id = '$packId'"),
        "examples" to count("SELECT COUNT(*) FROM example_sentences WHERE pack_id = '$packId'"),
    )

    /** Content of the N3 packs and all learner data, as one fingerprint per table. */
    private fun N3Database.n3AndLearnerFingerprint(): Map<String, Int> = listOf(
        "SELECT * FROM lessons WHERE pack_id != 'n2-vocab' AND pack_id != 'n2-grammar' ORDER BY id",
        "SELECT v.* FROM vocabulary v JOIN lessons l ON l.id = v.lesson_id WHERE l.pack_id NOT IN ('n2-vocab', 'n2-grammar') ORDER BY v.id",
        "SELECT k.* FROM kanji k ORDER BY k.id",
        "SELECT g.* FROM grammar g JOIN lessons l ON l.id = g.lesson_id WHERE l.pack_id NOT IN ('n2-vocab', 'n2-grammar') ORDER BY g.id",
        "SELECT * FROM example_sentences WHERE pack_id NOT IN ('n2-vocab', 'n2-grammar') ORDER BY id",
        "SELECT * FROM learning_progress ORDER BY item_type, item_id",
        "SELECT * FROM review_records ORDER BY id",
        "SELECT * FROM item_marks ORDER BY item_type, item_id",
    ).associateWith { rows(it).hashCode() }

    @Test fun freshInstall_importsN3AndN2_thenSecondStartChangesNothing() = runBlocking {
        val db = N3Database.create(context, name)
        try {
            val empty = db.sizeBytes()
            val heapBefore = usedHeap()
            val started = SystemClock.elapsedRealtime()
            val first = repository(db).installBundledContent()
            val firstMillis = SystemClock.elapsedRealtime() - started
            val heapAfter = usedHeap()
            assertTrue(first.joinToString { "${it.packId}:${it.outcome}" }, first.all { it.outcome == ImportOutcome.IMPORTED })
            for ((path, packId) in listOf(AndroidContentImportRepository.N2_VOCAB_PACK_ASSET to "n2-vocab", AndroidContentImportRepository.N2_GRAMMAR_PACK_ASSET to "n2-grammar")) {
                assertEquals(packId, expected(path), db.packCounts(packId))
                assertEquals(sha(asset(path)), db.rows("SELECT content_sha256 FROM content_packs WHERE id = '$packId'").single())
                assertEquals(listOf("N2"), db.rows("SELECT DISTINCT l.jlpt_level FROM lessons l WHERE l.pack_id = '$packId'"))
            }
            assertEquals(0, db.count("SELECT COUNT(*) FROM content_packs WHERE content_sha256 IS NULL"))
            assertEquals(0, db.count("SELECT COUNT(*) FROM pragma_foreign_key_check"))
            val full = db.sizeBytes()

            val countsAfterFirst = db.rows("SELECT name FROM sqlite_master WHERE type = 'table' AND name NOT LIKE 'sqlite_%'")
                .associateWith { db.count("SELECT COUNT(*) FROM `$it`") }
            val againStarted = SystemClock.elapsedRealtime()
            val second = repository(db).installBundledContent()
            val secondMillis = SystemClock.elapsedRealtime() - againStarted
            assertTrue(second.all { it.outcome == ImportOutcome.UP_TO_DATE })
            assertEquals(countsAfterFirst, countsAfterFirst.keys.associateWith { db.count("SELECT COUNT(*) FROM `$it`") })

            // Before checksums (v20): every start parsed and validated every pack. Measured here.
            val oldStyle = SystemClock.elapsedRealtime()
            val importer = ContentPackImporter(db.contentPackDao(), Clock.systemUTC())
            AndroidContentImportRepository.BUNDLED_PACK_ASSETS.forEach { importer.import(String(asset(it)), onlyIfNewer = true) }
            val oldStyleMillis = SystemClock.elapsedRealtime() - oldStyle
            val n3Only = N3Database.create(context, "$name-n3").let { n3db ->
                repository(n3db, n3Packs).installBundledContent()
                n3db.sizeBytes().also { n3db.close(); context.deleteDatabase("$name-n3") }
            }
            log("fresh install all packs: ${firstMillis} ms; second start: ${secondMillis} ms (checksum skip); old-style start check: ${oldStyleMillis} ms")
            log("database bytes: empty=$empty, N3+Kanji N2 only=$n3Only, N3+all N2=$full (N2 vocab+grammar add ${full - n3Only})")
            log("heap used before/after first install: $heapBefore / $heapAfter")
            log("N2 rows: vocab=${db.packCounts("n2-vocab")}, grammar=${db.packCounts("n2-grammar")}")
        } finally {
            db.close()
        }
    }

    @Test fun upgradeFromN3App_addsN2_keepsN3AndLearnerDataUntouched() = runBlocking {
        val db = N3Database.create(context, name)
        try {
            // The previous app version: N3 packs + Kanji N2, installed without checksums.
            val importer = ContentPackImporter(db.contentPackDao(), Clock.systemUTC())
            n3Packs.forEach { assertEquals(ImportOutcome.IMPORTED, importer.import(String(asset(it)), onlyIfNewer = true).outcome) }
            val sql = db.openHelper.writableDatabase
            sql.execSQL("INSERT INTO learning_progress SELECT 'VOCABULARY', id, 'LEARNING', 1, 60, 1, 1, 2, 0, 1, 1 FROM vocabulary LIMIT 50")
            sql.execSQL("INSERT INTO learning_progress SELECT 'KANJI', id, 'REVIEW', 3, 1440, 1, 1, 4, 1, 1, 1 FROM kanji WHERE id LIKE 'n2k-%' LIMIT 20")
            sql.execSQL("INSERT INTO review_records (item_type, item_id, rating, reviewed_at, interval_before_minutes, interval_after_minutes, due_at_after, request_id, was_new) " +
                "SELECT item_type, item_id, 'GOOD', 1, 0, 60, 2, lower(hex(randomblob(16))), 1 FROM learning_progress")
            sql.execSQL("INSERT INTO item_marks SELECT 'GRAMMAR', id, 5 FROM grammar LIMIT 5")
            val before = db.n3AndLearnerFingerprint()
            assertEquals(5, db.count("SELECT COUNT(*) FROM content_packs WHERE content_sha256 IS NULL"))

            val reports = repository(db).installBundledContent().associateBy { it.packId }
            assertEquals(ImportOutcome.IMPORTED, reports.getValue("n2-vocab").outcome)
            assertEquals(ImportOutcome.IMPORTED, reports.getValue("n2-grammar").outcome)
            assertTrue(n3Packs.size == reports.values.count { it.outcome == ImportOutcome.UP_TO_DATE })
            assertEquals(before, db.n3AndLearnerFingerprint())                                   // N3 + history untouched
            assertEquals(0, db.count("SELECT COUNT(*) FROM content_packs WHERE content_sha256 IS NULL")) // checksums filled
            assertEquals(1228, db.count("SELECT COUNT(*) FROM vocabulary WHERE id LIKE 'n2v-%'"))
        } finally {
            db.close()
        }
    }

    /** A stop before the pack's transaction commits (as a killed process) leaves no partial N2 rows. */
    @Test fun importInterruptedBeforeCommit_leavesNothing_andTheNextStartInstallsItOnce() = runBlocking {
        val db = N3Database.create(context, name)
        try {
            repository(db, n3Packs).installBundledContent()
            val text = String(asset(AndroidContentImportRepository.N2_VOCAB_PACK_ASSET))
            val bundle = ContentPackValidator(importedAt = 0).validate((ContentPackJsonParser.parse(text) as ContentPackJsonParser.Result.Parsed).dto).bundle!!
            try {
                db.withTransaction {
                    db.contentPackDao().replacePack(bundle)               // every row written…
                    throw IllegalStateException("process killed")          // …but never committed
                }
                fail("expected the interruption")
            } catch (_: IllegalStateException) {}
            assertEquals(0, db.count("SELECT COUNT(*) FROM content_packs WHERE id = 'n2-vocab'"))
            assertEquals(0, db.count("SELECT COUNT(*) FROM vocabulary WHERE id LIKE 'n2v-%'"))
            assertEquals(0, db.count("SELECT COUNT(*) FROM example_sentences WHERE id LIKE 'n2v-%'"))

            repository(db).installBundledContent()
            repository(db).installBundledContent()
            assertEquals(1228, db.count("SELECT COUNT(*) FROM vocabulary WHERE id LIKE 'n2v-%'"))
            assertEquals(1509, db.count("SELECT COUNT(*) FROM example_sentences WHERE pack_id = 'n2-vocab'"))
            assertEquals(1, db.count("SELECT COUNT(*) FROM content_packs WHERE id = 'n2-vocab'"))
        } finally {
            db.close()
        }
    }

    /** N2 words and grammar are installed but introduced only when the N2 level is asked for. */
    @Test fun n2Content_staysOutOfTheN3DefaultQueue_untilAskedFor() = runBlocking {
        val db = N3Database.create(context, name)
        try {
            repository(db).installBundledContent()
            val progress = OfflineProgressRepository(db.progressDao(), Clock.systemUTC())
            val defaultWords = progress.getNewItemsOfType(ItemType.VOCABULARY, 5_000)
            val defaultGrammar = progress.getNewItemsOfType(ItemType.GRAMMAR, 5_000)
            assertTrue(defaultWords.isNotEmpty() && defaultWords.none { it.id.startsWith("n2v-") })
            assertTrue(defaultGrammar.isNotEmpty() && defaultGrammar.none { it.id.startsWith("n2g-") })
            assertEquals(1228, progress.getNewItemsOfType(ItemType.VOCABULARY, 5_000, JlptLevel.N2).size)
            assertEquals(138, progress.getNewItemsOfType(ItemType.GRAMMAR, 5_000, JlptLevel.N2).size)
            val overview = progress.observeReviewOverview(Instant.now(), Instant.now(), Instant.now().plusSeconds(86_400)).first()
            assertEquals(defaultWords.size, overview.newByType[ItemType.VOCABULARY])
            assertEquals(defaultGrammar.size, overview.newByType[ItemType.GRAMMAR])
        } finally {
            db.close()
        }
    }
}
