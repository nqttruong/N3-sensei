package com.n3sensei.app.data.local

import android.content.Context
import androidx.room.Room
import androidx.room.testing.MigrationTestHelper
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.n3sensei.app.data.importing.AndroidContentImportRepository
import com.n3sensei.app.data.importing.ContentPackImporter
import com.n3sensei.app.domain.importing.ImportOutcome
import com.n3sensei.app.domain.model.ItemType
import java.security.MessageDigest
import java.time.Clock
import java.util.UUID
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Room v20 (several JLPT levels). The main case builds a v19 database from the packs bundled
 * with the app (N3 vocabulary/kanji/grammar + Kanji N2, real ids), adds learning history, a
 * stored review session and its outbox, then migrates and checks that every row, key and value
 * survives, levels are filled, and the level queries see each item at its lesson's level.
 */
@RunWith(AndroidJUnit4::class)
class MultiLevelMigrationTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    @get:Rule val helper = MigrationTestHelper(instrumentation, N3Database::class.java, emptyList(), FrameworkSQLiteOpenHelperFactory())

    private lateinit var context: Context
    private val name = "multi-level-migration"
    private val now = 1_790_000_000_000L

    @Before fun setUp() {
        context = instrumentation.targetContext
        context.deleteDatabase(name)
    }

    @After fun tearDown() {
        context.deleteDatabase(name)
    }

    // ---- helpers ----------------------------------------------------------------------------------

    private fun asset(path: String) = context.assets.open(path).use { it.readBytes().toString(Charsets.UTF_8) }

    private fun SupportSQLiteDatabase.exec(sql: String, vararg args: Any?) = execSQL(sql, args)

    private fun SupportSQLiteDatabase.count(sql: String): Int = query(sql).use { it.moveToFirst(); it.getInt(0) }

    private fun SupportSQLiteDatabase.strings(sql: String): List<String> = query(sql).use { c ->
        buildList { while (c.moveToNext()) add((0 until c.columnCount).joinToString("|") { if (c.isNull(it)) "∅" else c.getString(it) }) }
    }

    /** Row count of every table (Room's own tables and FTS shadows excluded). */
    private fun SupportSQLiteDatabase.tableCounts(): Map<String, Int> =
        strings("SELECT name FROM sqlite_master WHERE type = 'table' AND name NOT LIKE 'sqlite_%' AND name NOT IN ('room_master_table', 'android_metadata') ORDER BY name")
            .associateWith { count("SELECT COUNT(*) FROM `$it`") }

    private fun sha(rows: List<String>) = MessageDigest.getInstance("SHA-256").digest(rows.joinToString("\n").toByteArray()).joinToString("") { "%02x".format(it) }

    /** The learner's data, v19 columns only: must be identical after the migration. */
    private fun SupportSQLiteDatabase.learnerData(): Map<String, String> = mapOf(
        "learning_progress" to sha(strings("SELECT * FROM learning_progress ORDER BY item_type, item_id")),
        "review_records" to sha(strings("SELECT * FROM review_records ORDER BY id")),
        "item_marks" to sha(strings("SELECT * FROM item_marks ORDER BY item_type, item_id")),
        "review_sessions" to sha(strings("SELECT id, started_at, last_activity_at, planned, answered, finished, scope_key, status, ladder, time_zone, revision, sync_state, sync_server, remote_status, sync_error, manifest_hash FROM review_sessions ORDER BY id")),
        "review_session_slots" to sha(strings("SELECT * FROM review_session_slots ORDER BY session_id, position")),
        "session_sync_outbox" to sha(strings("SELECT * FROM session_sync_outbox ORDER BY operation_id")),
        "lessons" to sha(strings("SELECT * FROM lessons ORDER BY id")),
        "vocabulary" to sha(strings("SELECT * FROM vocabulary ORDER BY id")),
        "kanji" to sha(strings("SELECT * FROM kanji ORDER BY id")),
        "grammar" to sha(strings("SELECT * FROM grammar ORDER BY id")),
        "example_sentences" to sha(strings("SELECT * FROM example_sentences ORDER BY id")),
    )

    private fun JSONObject.str(key: String): String? = if (isNull(key) || !has(key)) null else getString(key)
    private fun JSONArray.strings(): List<String> = (0 until length()).map { getString(it) }

    /** Inserts a bundled pack with v19 SQL (as the importer of that version stored it). Returns its item ids by type. */
    private fun SupportSQLiteDatabase.insertPack(path: String): Map<ItemType, List<String>> {
        val json = JSONObject(asset(path))
        val pack = json.getJSONObject("pack")
        val packId = pack.getString("id")
        val defaultSource = pack.getString("defaultSourceId")
        val level = pack.optString("jlptLevel", "N3")
        val sources = json.getJSONArray("sources")
        for (i in 0 until sources.length()) {
            val s = sources.getJSONObject(i)
            exec("INSERT OR IGNORE INTO content_sources VALUES (?, ?, ?, ?, ?, ?)", s.getString("id"), s.getString("name"), s.str("url"),
                s.getString("license"), s.str("attribution"), if (s.optBoolean("licenseVerified")) 1 else 0)
        }
        exec("INSERT INTO content_packs VALUES (?, ?, ?, ?, 0, ?)", packId, pack.getString("title"), pack.getInt("version"), defaultSource, now)
        val examples = json.optJSONArray("examples") ?: JSONArray()
        val exampleIds = mutableSetOf<String>()
        for (i in 0 until examples.length()) {
            val e = examples.getJSONObject(i)
            exec("INSERT OR IGNORE INTO example_sentences VALUES (?, ?, ?, ?, ?, ?)", e.getString("id"), packId, e.str("sourceId") ?: defaultSource,
                e.getString("japanese"), e.str("furigana"), e.getString("translationVi"))
            exampleIds += e.getString("id")
        }
        val ids = mutableMapOf<ItemType, MutableList<String>>()
        val lessons = json.getJSONArray("lessons")
        for (i in 0 until lessons.length()) {
            val l = lessons.getJSONObject(i)
            val lessonId = l.getString("id")
            exec("INSERT INTO lessons VALUES (?, ?, ?, ?, ?, ?)", lessonId, packId, l.getInt("number"), l.optString("title"), level, l.str("description"))
            fun refs(item: JSONObject, table: String, column: String) {
                item.optJSONArray("examples")?.strings()?.filter { it in exampleIds }?.forEachIndexed { n, ref ->
                    exec("INSERT OR IGNORE INTO $table ($column, example_id, sort_order) VALUES (?, ?, ?)", item.getString("id"), ref, n)
                }
            }
            val vocab = l.optJSONArray("vocabulary") ?: JSONArray()
            for (j in 0 until vocab.length()) {
                val v = vocab.getJSONObject(j)
                exec("INSERT OR IGNORE INTO vocabulary VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, '')", v.getString("id"), lessonId, v.str("sourceId") ?: defaultSource,
                    v.getString("expression"), v.getString("reading"), v.str("furigana"), v.getString("meaningVi"), v.str("partOfSpeech"), level, j, v.str("note"))
                refs(v, "vocabulary_examples", "vocabulary_id")
                ids.getOrPut(ItemType.VOCABULARY) { mutableListOf() } += v.getString("id")
            }
            val kanji = l.optJSONArray("kanji") ?: JSONArray()
            for (j in 0 until kanji.length()) {
                val k = kanji.getJSONObject(j)
                exec("INSERT OR IGNORE INTO kanji VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, '')", k.getString("id"), lessonId, k.str("sourceId") ?: defaultSource,
                    k.getString("character"), StringListCodec.encode(k.optJSONArray("onReadings")?.strings().orEmpty()),
                    StringListCodec.encode(k.optJSONArray("kunReadings")?.strings().orEmpty()), k.str("hanViet"), k.getString("meaningVi"),
                    if (k.isNull("strokeCount") || !k.has("strokeCount")) null else k.getInt("strokeCount"), j, k.str("note"))
                refs(k, "kanji_examples", "kanji_id")
                ids.getOrPut(ItemType.KANJI) { mutableListOf() } += k.getString("id")
            }
            val grammar = l.optJSONArray("grammar") ?: JSONArray()
            for (j in 0 until grammar.length()) {
                val g = grammar.getJSONObject(j)
                exec("INSERT OR IGNORE INTO grammar VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, '')", g.getString("id"), lessonId, g.str("sourceId") ?: defaultSource,
                    g.getString("pattern"), g.optString("structure"), g.getString("meaningVi"), g.optString("usage"), g.str("cautionNote"), j)
                refs(g, "grammar_examples", "grammar_id")
                ids.getOrPut(ItemType.GRAMMAR) { mutableListOf() } += g.getString("id")
            }
        }
        return ids
    }

    /** Learner history over [items]: progress (half of it due), one review record each, a mark. */
    private fun SupportSQLiteDatabase.study(type: ItemType, items: List<String>) {
        items.forEachIndexed { n, id ->
            val due = if (n % 2 == 0) now - 3_600_000 else now + 86_400_000
            exec("INSERT INTO learning_progress VALUES (?, ?, 'LEARNING', 1, 60, ?, ?, 2, 0, ?, ?)", type.name, id, due, now - 7_200_000, now - 86_400_000, now - 7_200_000)
            exec("INSERT INTO review_records (item_type, item_id, rating, reviewed_at, interval_before_minutes, interval_after_minutes, due_at_after, request_id, was_new) VALUES (?, ?, 'GOOD', ?, 20, 60, ?, ?, 0)",
                type.name, id, now - 7_200_000 + n, due, UUID.nameUUIDFromBytes("$type:$id".toByteArray()).toString())
            if (n % 10 == 0) exec("INSERT INTO item_marks VALUES (?, ?, ?)", type.name, id, now)
        }
    }

    // ---- tests ------------------------------------------------------------------------------------

    @Test fun upgradeFromABundledN3Database_keepsEveryRowAndKey_andFillsLevels() = runTest {
        lateinit var ids: Map<String, Map<ItemType, List<String>>>
        lateinit var countsBefore: Map<String, Int>
        lateinit var learnerBefore: Map<String, String>
        helper.createDatabase(name, 19).apply {
            ids = PRE_N2_PACKS.associateWith { insertPack(it) }
            val n3Vocab = ids.getValue(AndroidContentImportRepository.MIMIKARA_PACK_ASSET).getValue(ItemType.VOCABULARY)
            val n3Kanji = ids.getValue(AndroidContentImportRepository.N3_KANJI_PACK_ASSET).getValue(ItemType.KANJI)
            val n2Kanji = ids.getValue(AndroidContentImportRepository.N2_KANJI_PACK_ASSET).getValue(ItemType.KANJI)
            val n3Grammar = ids.getValue(AndroidContentImportRepository.N3_GRAMMAR_PACK_ASSET).getValue(ItemType.GRAMMAR)
            study(ItemType.VOCABULARY, n3Vocab.take(40))
            study(ItemType.KANJI, n3Kanji.take(40) + n2Kanji.take(30))
            study(ItemType.GRAMMAR, n3Grammar.take(20))
            // A pre-v19 session (no queue) and a v19 session with its frozen queue and outbox.
            exec("INSERT INTO review_sessions (id, started_at, last_activity_at, planned, answered, finished) VALUES ('legacy', 1, 2, 30, 12, 0)")
            exec("INSERT INTO review_sessions (id, started_at, last_activity_at, planned, answered, finished, scope_key, status, ladder, time_zone, revision, sync_state, sync_server) VALUES ('s19', ?, ?, 3, 1, 0, 'SCHEDULED:ALL', 'ACTIVE', '20m,1h,1d', 'Asia/Ho_Chi_Minh', 2, 'SYNCED', 'https://jlpt.example.test')", now, now)
            listOf(ItemType.VOCABULARY to n3Vocab[0], ItemType.KANJI to n2Kanji[0], ItemType.GRAMMAR to n3Grammar[0]).forEachIndexed { pos, (type, id) ->
                exec("INSERT INTO review_session_slots (session_id, position, slot_id, request_id, item_type, item_id, source_pack_id, content_hash, reason, outcome, conflict, srs_divergent) VALUES ('s19', ?, ?, ?, ?, ?, 'p', ?, 'DUE', ?, 0, 0)",
                    pos, "slot-$pos", "req-$pos", type.name, id, "0".repeat(64), if (pos == 0) "ANSWERED" else "PENDING")
            }
            exec("INSERT INTO session_sync_outbox (operation_id, session_id, kind, position, payload_json, created_at, state, attempt_count) VALUES ('op-1', 's19', 'ANSWER', 0, '{}', ?, 'PENDING', 1)", now)
            countsBefore = tableCounts()
            learnerBefore = learnerData()
            close()
        }

        val db = helper.runMigrationsAndValidate(name, 20, true, N3Migrations.MIGRATION_19_20)
        assertEquals(countsBefore, db.tableCounts())          // no row added or removed anywhere
        assertEquals(learnerBefore, db.learnerData())         // progress, history, sessions, outbox, content: identical
        assertEquals(
            listOf("mimikara-n3-vocab|N3", "n2-kanji|N2", "n3-grammar|N3", "n3-kanji|N3", "n3sensei-illustration|N3"),
            db.strings("SELECT id, jlpt_level FROM content_packs ORDER BY id"),
        )
        assertEquals(listOf("legacy|∅", "s19|∅"), db.strings("SELECT id, jlpt_level FROM review_sessions ORDER BY id"))
        assertEquals(0, db.count("SELECT COUNT(*) FROM pragma_foreign_key_check"))
        assertEquals(listOf("ok"), db.strings("PRAGMA integrity_check"))
        assertEquals(0, db.count("SELECT COUNT(*) FROM (SELECT item_type, item_id FROM learning_progress GROUP BY 1, 2 HAVING COUNT(*) > 1)"))
        db.close()

        // The app's own DAOs on the migrated file: each item answers at its lesson's level.
        val room = Room.databaseBuilder(context, N3Database::class.java, name).addMigrations(*N3Migrations.ALL).build()
        try {
            val levels = room.contentDao().observeLevelSummaries().first().associateBy { it.level }
            assertEquals(setOf("N3", "N2"), levels.keys)
            assertEquals(448, levels.getValue("N2").kanji)
            assertEquals(0, levels.getValue("N2").vocabulary + levels.getValue("N2").grammar)
            assertEquals(ids.values.sumOf { it[ItemType.VOCABULARY]?.size ?: 0 }, levels.getValue("N3").vocabulary)
            val dueN2 = room.progressDao().getDueRefs(now, 1_000, "N2")
            val dueN3 = room.progressDao().getDueRefs(now, 1_000, "N3")
            val dueAll = room.progressDao().getDueRefs(now, 1_000)
            assertTrue(dueN2.isNotEmpty() && dueN2.all { it.itemId.startsWith("n2k-") })
            assertTrue(dueN3.none { it.itemId.startsWith("n2k-") })
            assertEquals(dueAll.toSet(), (dueN2 + dueN3).toSet())
            // New items: easiest level first, then each level alone.
            val newKanji = room.progressDao().getNewRefsOfType(ItemType.KANJI, 2_000)
            assertTrue(newKanji.first().itemId.startsWith("n3k-") && newKanji.last().itemId.startsWith("n2k-"))
            assertTrue(room.progressDao().getNewRefsOfType(ItemType.KANJI, 2_000, "N2").all { it.itemId.startsWith("n2k-") })
            assertTrue(room.progressDao().getNewRefsOfType(ItemType.VOCABULARY, 10, "N2").isEmpty())
            val n2Kanji = room.contentDao().observeKanjiItems(null, null, false, null, null, -1, "N2").first()
            assertEquals(448, n2Kanji.size)
            assertEquals(levels.getValue("N3").grammar, room.contentDao().observeGrammarItems(null, null, false, null, null, -1, "N3").first().size)
            assertEquals(0, room.contentDao().observeGrammarItems(null, null, false, null, null, -1, "N2").first().size)
        } finally {
            room.close()
        }
    }

    @Test fun levelCodesInAnotherCase_areNormalized_unknownTextIsLeft_packTakesItsLessonsLevel() {
        helper.createDatabase(name, 19).apply {
            exec("INSERT INTO content_sources VALUES ('s', 'S', NULL, 'x', NULL, 1)")
            listOf("mixed", "lower", "empty", "odd", "nolessons").forEach { exec("INSERT INTO content_packs VALUES (?, ?, 1, 's', 0, 0)", it, it) }
            exec("INSERT INTO lessons VALUES ('m1', 'mixed', 1, 't', 'N2', NULL)")
            exec("INSERT INTO lessons VALUES ('m2', 'mixed', 2, 't', 'N2', NULL)")
            exec("INSERT INTO lessons VALUES ('m3', 'mixed', 3, 't', 'N3', NULL)")
            exec("INSERT INTO lessons VALUES ('l1', 'lower', 1, 't', ' n2 ', NULL)")
            exec("INSERT INTO lessons VALUES ('e1', 'empty', 1, 't', '', NULL)")
            exec("INSERT INTO lessons VALUES ('o1', 'odd', 1, 't', 'JLPT N2', NULL)")
            close()
        }
        val db = helper.runMigrationsAndValidate(name, 20, true, N3Migrations.MIGRATION_19_20)
        assertEquals(listOf("e1|N3", "l1|N2", "m1|N2", "m2|N2", "m3|N3", "o1|JLPT N2"), db.strings("SELECT id, jlpt_level FROM lessons ORDER BY id"))
        assertEquals(listOf("empty|N3", "lower|N2", "mixed|N2", "nolessons|N3", "odd|JLPT N2"), db.strings("SELECT id, jlpt_level FROM content_packs ORDER BY id"))
        db.close()
    }

    /** An older supported database (v16) goes through every later migration and keeps its data. */
    @Test fun upgradeFromV16_throughEveryMigrationTo20() {
        helper.createDatabase(name, 16).apply {
            exec("INSERT INTO content_sources VALUES ('s', 'S', NULL, 'x', NULL, 1)")
            exec("INSERT INTO content_packs VALUES ('n3-kanji', 'K', 1, 's', 0, 0)")
            exec("INSERT INTO lessons VALUES ('n3k-l01', 'n3-kanji', 1, 'Bài 1', 'N3', NULL)")
            exec("INSERT INTO kanji VALUES ('n3k-k06c34', 'n3k-l01', 's', '水', '', '', 'THỦY', 'nước', 4, 0, NULL, '')")
            exec("INSERT INTO learning_progress VALUES ('KANJI', 'n3k-k06c34', 'REVIEW', 3, 1440, 5, 4, 3, 1, 1, 4)")
            exec("INSERT INTO review_records (item_type, item_id, rating, reviewed_at, interval_before_minutes, interval_after_minutes, due_at_after, request_id, was_new) VALUES ('KANJI', 'n3k-k06c34', 'GOOD', 4, 60, 1440, 5, 'a3c1e7b0-0000-4000-8000-000000000001', 0)")
            exec("INSERT INTO review_sessions VALUES ('old', 1, 2, 30, 12, 0)")
            close()
        }
        val db = helper.runMigrationsAndValidate(name, 20, true,
            N3Migrations.MIGRATION_16_17, N3Migrations.MIGRATION_17_18, N3Migrations.MIGRATION_18_19, N3Migrations.MIGRATION_19_20)
        assertEquals(listOf("KANJI|n3k-k06c34|REVIEW|3|1440|5|4|3|1|1|4"), db.strings("SELECT * FROM learning_progress"))
        assertEquals(listOf("a3c1e7b0-0000-4000-8000-000000000001|GOOD"), db.strings("SELECT request_id, rating FROM review_records"))
        assertEquals(listOf("old|30|12|LEGACY|LOCAL_ONLY|∅"), db.strings("SELECT id, planned, answered, status, sync_state, jlpt_level FROM review_sessions"))
        assertEquals(listOf("n3-kanji|N3"), db.strings("SELECT id, jlpt_level FROM content_packs"))
        assertEquals(0, db.count("SELECT COUNT(*) FROM pragma_foreign_key_check"))
        db.close()
    }

    /** Fresh install: the real importer stores each bundled pack with its level; ids never collide. */
    @Test fun freshInstall_importsBundledPacksWithTheirLevels() = runTest {
        val db = N3Database.create(context, name)
        try {
            val importer = ContentPackImporter(db.contentPackDao(), Clock.systemUTC())
            for (path in AndroidContentImportRepository.BUNDLED_PACK_ASSETS) {
                assertEquals(path, ImportOutcome.IMPORTED, importer.import(asset(path)).outcome)
            }
            val sql = db.openHelper.readableDatabase
            assertEquals(
                listOf("mimikara-n3-vocab|N3", "n2-grammar|N2", "n2-kanji|N2", "n2-vocab|N2", "n3-grammar|N3", "n3-kanji|N3", "n3sensei-illustration|N3"),
                sql.strings("SELECT id, jlpt_level FROM content_packs ORDER BY id"),
            )
            assertEquals(0, sql.count("SELECT COUNT(*) FROM content_packs p JOIN lessons l ON l.pack_id = p.id WHERE l.jlpt_level != p.jlpt_level"))
            assertEquals(0, sql.count("SELECT COUNT(*) FROM pragma_foreign_key_check"))
            val n2 = db.contentDao().observeLevelSummaries().first().single { it.level == "N2" }
            assertEquals(Triple(448, 1228, 138), Triple(n2.kanji, n2.vocabulary, n2.grammar))
        } finally {
            db.close()
        }
    }

    /** v21: the checksum column only; packs installed before have none until the next start fills it. */
    @Test fun migration20To21_addsTheChecksumColumn_only() {
        helper.createDatabase(name, 20).apply {
            exec("INSERT INTO content_sources VALUES ('s', 'S', NULL, 'x', NULL, 1)")
            exec("INSERT INTO content_packs VALUES ('n3-kanji', 'K', 3, 's', 0, 7, 'N3')")
            exec("INSERT INTO learning_progress VALUES ('KANJI', 'n3k-k06c34', 'REVIEW', 3, 1440, 5, 4, 3, 1, 1, 4)")
            close()
        }
        val db = helper.runMigrationsAndValidate(name, 21, true, N3Migrations.MIGRATION_20_21)
        assertEquals(listOf("n3-kanji|3|7|N3|∅"), db.strings("SELECT id, version, imported_at, jlpt_level, content_sha256 FROM content_packs"))
        assertEquals(listOf("KANJI|n3k-k06c34|REVIEW|3|1440|5|4|3|1|1|4"), db.strings("SELECT * FROM learning_progress"))
        db.close()
    }

    private companion object {
        /** The packs bundled before Từ vựng / Ngữ pháp N2: what a v19 install holds. */
        val PRE_N2_PACKS = listOf(
            AndroidContentImportRepository.BUNDLED_PACK_ASSET, AndroidContentImportRepository.MIMIKARA_PACK_ASSET,
            AndroidContentImportRepository.N3_GRAMMAR_PACK_ASSET, AndroidContentImportRepository.N3_KANJI_PACK_ASSET,
            AndroidContentImportRepository.N2_KANJI_PACK_ASSET,
        )
    }
}
