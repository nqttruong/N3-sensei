package com.n3sensei.app.data.local

import android.content.ContentValues
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.room.testing.MigrationTestHelper
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.n3sensei.app.data.importing.ListeningPackImporter
import com.n3sensei.app.data.repository.OfflineListeningProgressRepository
import com.n3sensei.app.domain.listening.ListeningAnswer
import com.n3sensei.app.domain.listening.ListeningAssistance
import com.n3sensei.app.domain.listening.ListeningMode
import com.n3sensei.app.domain.listening.ListeningQuestionType
import com.n3sensei.app.domain.listening.PackStorage
import com.n3sensei.app.domain.listening.RecordListeningAttemptResult
import com.n3sensei.app.domain.model.ItemType
import com.n3sensei.app.domain.repository.ListeningImportReport
import com.n3sensei.app.domain.repository.ListeningPackSource
import com.n3sensei.app.testing.MutableTestClock
import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.security.MessageDigest
import java.time.Instant

/**
 * 21 → 22 (Listening): only the twelve listening_* tables appear, and EVERY row of EVERY v21 table
 * (content, progress, review history, sessions and slots, learner words and edits, reminders, the
 * retained exam / mistake / sync tables, Contrast) is unchanged, compared by SHA-256 per table.
 *
 * The old database is filled from the exported schema itself (schemas/<v>.json): two related rows
 * per table, in foreign-key order, with foreign keys enforced.
 */
@RunWith(AndroidJUnit4::class)
class ListeningMigrationTest {

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val name = "listening-migration"

    @get:Rule
    val helper = MigrationTestHelper(instrumentation, N3Database::class.java, emptyList(), FrameworkSQLiteOpenHelperFactory())

    private data class Fk(val table: String, val columns: List<String>, val referenced: List<String>)
    private data class Table(val name: String, val columns: List<Pair<String, String>>, val fks: List<Fk>)

    private fun schema(version: Int): List<Table> {
        val text = instrumentation.context.assets.open("${N3Database::class.java.name}/$version.json").bufferedReader().use { it.readText() }
        val entities = JSONObject(text).getJSONObject("database").getJSONArray("entities")
        return (0 until entities.length()).map { i ->
            val e = entities.getJSONObject(i)
            val fields = e.getJSONArray("fields")
            val fks = e.optJSONArray("foreignKeys")
            Table(
                e.getString("tableName"),
                (0 until fields.length()).map { fields.getJSONObject(it).let { f -> f.getString("columnName") to f.getString("affinity") } },
                (0 until (fks?.length() ?: 0)).map { k ->
                    val fk = fks!!.getJSONObject(k)
                    Fk(
                        fk.getString("table"),
                        fk.getJSONArray("columns").let { a -> (0 until a.length()).map(a::getString) },
                        fk.getJSONArray("referencedColumns").let { a -> (0 until a.length()).map(a::getString) },
                    )
                },
            )
        }
    }

    private fun inForeignKeyOrder(tables: List<Table>): List<Table> {
        val done = linkedMapOf<String, Table>()
        fun visit(t: Table, path: Set<String>) {
            if (t.name in done || t.name in path) return
            t.fks.forEach { fk -> tables.firstOrNull { it.name == fk.table && it.name != t.name }?.let { visit(it, path + t.name) } }
            done[t.name] = t
        }
        tables.forEach { visit(it, emptySet()) }
        return done.values.toList()
    }

    /** Two related rows per table; FK columns take the values of the parent's row n. */
    private fun fill(db: SupportSQLiteDatabase, tables: List<Table>) {
        val rows = mutableMapOf<String, MutableList<Map<String, Any>>>()
        inForeignKeyOrder(tables).forEach { table ->
            (1..2).forEach { n ->
                val values = linkedMapOf<String, Any>()
                table.columns.forEach { (column, affinity) ->
                    values[column] = when (affinity) {
                        "INTEGER" -> n.toLong()
                        "REAL" -> n + 0.25
                        "BLOB" -> byteArrayOf(n.toByte())
                        else -> "${table.name}.$column.$n"
                    }
                }
                table.fks.forEach { fk ->
                    val parent = rows.getValue(fk.table)[n - 1]
                    fk.columns.zip(fk.referenced).forEach { (child, ref) -> values[child] = parent.getValue(ref) }
                }
                val cv = ContentValues()
                values.forEach { (k, v) ->
                    when (v) {
                        is Long -> cv.put(k, v)
                        is Double -> cv.put(k, v)
                        is ByteArray -> cv.put(k, v)
                        else -> cv.put(k, v as String)
                    }
                }
                db.insert(table.name, SQLiteDatabase.CONFLICT_ABORT, cv)
                rows.getOrPut(table.name) { mutableListOf() } += values
            }
        }
    }

    /** SHA-256 of every row of each table (columns of that version, stable order). */
    private fun digests(db: SupportSQLiteDatabase, tables: List<Table>): Map<String, String> = tables.associate { table ->
        val order = table.columns.joinToString(", ") { "`${it.first}`" }
        val md = MessageDigest.getInstance("SHA-256")
        var count = 0
        db.query("SELECT $order FROM `${table.name}` ORDER BY $order").use { c ->
            while (c.moveToNext()) {
                count++
                (0 until c.columnCount).forEach { i ->
                    val value = when (c.getType(i)) {
                        Cursor.FIELD_TYPE_NULL -> "∅"
                        Cursor.FIELD_TYPE_INTEGER -> "i:${c.getLong(i)}"
                        Cursor.FIELD_TYPE_FLOAT -> "f:${c.getDouble(i)}"
                        Cursor.FIELD_TYPE_BLOB -> "b:${c.getBlob(i).joinToString(",")}"
                        else -> "s:${c.getString(i)}"
                    }
                    md.update("${c.getColumnName(i)}=$value\u001F".toByteArray())
                }
                md.update("\n".toByteArray())
            }
        }
        table.name to "$count:" + md.digest().joinToString("") { "%02x".format(it) }
    }

    private fun count(db: SupportSQLiteDatabase, sql: String) = db.query(sql).use { it.moveToFirst(); it.getInt(0) }

    private val learnerRow = "INSERT INTO learning_progress VALUES ('VOCABULARY','mimikara-n3-v001','REVIEW',3,2880,1800000000000,1700000000000,9,2,1600000000000,1700000000000)"

    @Before
    fun clean() {
        context.deleteDatabase(name)
    }

    @After
    fun tearDown() {
        context.deleteDatabase(name)
    }

    @Test
    fun v21ToV22_addsOnlyListeningTables_andEveryV21RowIsUnchanged() {
        val v21 = schema(21)
        assertEquals(65, v21.size)
        val before = helper.createDatabase(name, 21).use { db ->
            db.execSQL("PRAGMA foreign_keys = ON")
            fill(db, v21)
            assertEquals(0, count(db, "SELECT COUNT(*) FROM pragma_foreign_key_check"))
            digests(db, v21)
        }
        assertTrue("every v21 table holds rows", before.values.none { it.startsWith("0:") })

        helper.runMigrationsAndValidate(name, 22, true, N3Migrations.MIGRATION_21_22).use { db ->
            assertEquals(before, digests(db, v21))
            val added = schema(22).map { it.name } - v21.map { it.name }.toSet()
            assertEquals(
                setOf(
                    "listening_packs", "listening_lessons", "listening_audio", "listening_utterances", "listening_questions", "listening_options",
                    "listening_lesson_tags", "listening_attempts", "listening_sessions", "listening_session_slots", "listening_lesson_states",
                    "listening_skill_states",
                ),
                added.toSet(),
            )
            added.forEach { assertEquals(it, 0, count(db, "SELECT COUNT(*) FROM `$it`")) }
            assertEquals(0, count(db, "SELECT COUNT(*) FROM pragma_foreign_key_check"))
            db.query("PRAGMA integrity_check").use { c -> c.moveToFirst(); assertEquals("ok", c.getString(0)) }
        }
    }

    @Test
    fun v22ToV23_addsTheSelfReportTableAndAnActiveTimeColumn_andEveryV22RowIsUnchanged() {
        val v22 = schema(22)
        val before = helper.createDatabase(name, 22).use { db ->
            db.execSQL("PRAGMA foreign_keys = ON")
            fill(db, v22)
            digests(db, v22)
        }
        assertTrue("every v22 table holds rows", before.values.none { it.startsWith("0:") })

        helper.runMigrationsAndValidate(name, 23, true, N3Migrations.MIGRATION_22_23).use { db ->
            // Only v22's own columns are compared: the new column is checked below.
            assertEquals(before, digests(db, v22))
            assertEquals(setOf("listening_self_reports"), (schema(23).map { it.name } - v22.map { it.name }.toSet()).toSet())
            assertEquals(0, count(db, "SELECT COUNT(*) FROM listening_self_reports"))
            assertEquals(2, count(db, "SELECT COUNT(*) FROM listening_attempts WHERE active_ms IS NULL"))
            assertEquals(0, count(db, "SELECT COUNT(*) FROM pragma_foreign_key_check"))
            db.query("PRAGMA integrity_check").use { c -> c.moveToFirst(); assertEquals("ok", c.getString(0)) }
        }
    }

    @Test
    fun v23ToV24_addsTheDrillColumn_withAnEmptyListForEveryLesson_andEveryV23RowIsUnchanged() {
        val v23 = schema(23)
        val before = helper.createDatabase(name, 23).use { db ->
            db.execSQL("PRAGMA foreign_keys = ON")
            fill(db, v23)
            digests(db, v23)
        }
        assertTrue("every v23 table holds rows", before.values.none { it.startsWith("0:") })

        helper.runMigrationsAndValidate(name, 24, true, N3Migrations.MIGRATION_23_24).use { db ->
            assertEquals(before, digests(db, v23))
            assertEquals(schema(23).map { it.name }.toSet(), schema(24).map { it.name }.toSet())
            assertEquals(2, count(db, "SELECT COUNT(*) FROM listening_lessons WHERE chunk_drills_json = '[]'"))
            assertEquals(0, count(db, "SELECT COUNT(*) FROM pragma_foreign_key_check"))
            db.query("PRAGMA integrity_check").use { c -> c.moveToFirst(); assertEquals("ok", c.getString(0)) }
        }
    }

    @Test
    fun v24ToV25_addsDictationItemsAndResults_andEveryV24RowIsUnchanged() {
        val v24 = schema(24)
        val before = helper.createDatabase(name, 24).use { db ->
            db.execSQL("PRAGMA foreign_keys = ON")
            fill(db, v24)
            digests(db, v24)
        }
        assertTrue("every v24 table holds rows", before.values.none { it.startsWith("0:") })

        helper.runMigrationsAndValidate(name, 25, true, N3Migrations.MIGRATION_24_25).use { db ->
            assertEquals(before, digests(db, v24))
            assertEquals(setOf("listening_dictation_results"), (schema(25).map { it.name } - v24.map { it.name }.toSet()).toSet())
            assertEquals(2, count(db, "SELECT COUNT(*) FROM listening_lessons WHERE dictations_json = '[]'"))
            assertEquals(0, count(db, "SELECT COUNT(*) FROM listening_dictation_results"))
            assertEquals(0, count(db, "SELECT COUNT(*) FROM pragma_foreign_key_check"))
            db.query("PRAGMA integrity_check").use { c -> c.moveToFirst(); assertEquals("ok", c.getString(0)) }
        }
    }

    @Test
    fun v25ToV26_addsTheSkillTrackingCache_andEveryV25RowIsUnchanged() {
        val v25 = schema(25)
        val before = helper.createDatabase(name, 25).use { db ->
            db.execSQL("PRAGMA foreign_keys = ON")
            fill(db, v25)
            digests(db, v25)
        }
        helper.runMigrationsAndValidate(name, 26, true, N3Migrations.MIGRATION_25_26).use { db ->
            assertEquals(before, digests(db, v25))
            assertEquals(setOf("listening_skill_profiles", "listening_skill_history"), (schema(26).map { it.name } - v25.map { it.name }.toSet()).toSet())
            assertEquals(0, count(db, "SELECT COUNT(*) FROM listening_skill_profiles"))
            assertEquals(0, count(db, "SELECT COUNT(*) FROM listening_skill_history"))
            assertEquals(0, count(db, "SELECT COUNT(*) FROM pragma_foreign_key_check"))
            db.query("PRAGMA integrity_check").use { c -> c.moveToFirst(); assertEquals("ok", c.getString(0)) }
        }
    }

    @Test
    fun v26ToV27_addsTheDiagnosisCache_andEveryV26RowIsUnchanged() {
        val v26 = schema(26)
        val before = helper.createDatabase(name, 26).use { db ->
            db.execSQL("PRAGMA foreign_keys = ON")
            fill(db, v26)
            digests(db, v26)
        }
        helper.runMigrationsAndValidate(name, 27, true, N3Migrations.MIGRATION_26_27).use { db ->
            assertEquals(before, digests(db, v26))
            assertEquals(setOf("listening_diagnoses"), (schema(27).map { it.name } - v26.map { it.name }.toSet()).toSet())
            assertEquals(0, count(db, "SELECT COUNT(*) FROM listening_diagnoses"))
            assertEquals(0, count(db, "SELECT COUNT(*) FROM pragma_foreign_key_check"))
            db.query("PRAGMA integrity_check").use { c -> c.moveToFirst(); assertEquals("ok", c.getString(0)) }
        }
    }

    @Test
    fun v27ToV28_addsTheDailyPlanTable_andEveryV27RowIsUnchanged() {
        val v27 = schema(27)
        val before = helper.createDatabase(name, 27).use { db ->
            db.execSQL("PRAGMA foreign_keys = ON")
            fill(db, v27)
            digests(db, v27)
        }
        helper.runMigrationsAndValidate(name, 28, true, N3Migrations.MIGRATION_27_28).use { db ->
            assertEquals(before, digests(db, v27))
            assertEquals(setOf("listening_daily_plans"), (schema(28).map { it.name } - v27.map { it.name }.toSet()).toSet())
            assertEquals(0, count(db, "SELECT COUNT(*) FROM listening_daily_plans"))
            db.query("PRAGMA integrity_check").use { c -> c.moveToFirst(); assertEquals("ok", c.getString(0)) }
        }
    }

    /** 28 → 29: one nullable column (practice lessons); every installed lesson stays a JLPT question, every row unchanged. */
    @Test
    fun v28ToV29_addsThePracticeKindColumn_nullForEveryLesson_andEveryV28RowIsUnchanged() {
        val v28 = schema(28)
        val before = helper.createDatabase(name, 28).use { db ->
            db.execSQL("PRAGMA foreign_keys = ON")
            fill(db, v28)
            digests(db, v28)
        }
        assertTrue("every v28 table holds rows", before.filterKeys { it != "listening_daily_plans" }.values.none { it.startsWith("0:") })
        helper.runMigrationsAndValidate(name, 29, true, N3Migrations.MIGRATION_28_29).use { db ->
            assertEquals(before, digests(db, v28))
            assertEquals(v28.map { it.name }.toSet(), schema(29).map { it.name }.toSet())
            assertTrue(count(db, "SELECT COUNT(*) FROM listening_lessons") > 0)
            assertEquals(0, count(db, "SELECT COUNT(*) FROM listening_lessons WHERE practice_kind IS NOT NULL"))
            assertEquals(0, count(db, "SELECT COUNT(*) FROM pragma_foreign_key_check"))
            db.query("PRAGMA integrity_check").use { c -> c.moveToFirst(); assertEquals("ok", c.getString(0)) }
        }
    }

    @Test
    fun v16ToV22_theWholeChainRuns_andKeepsTheV16Rows() {
        val v16 = schema(16)
        val before = helper.createDatabase(name, 16).use { db ->
            db.execSQL("PRAGMA foreign_keys = ON")
            fill(db, v16)
            digests(db, v16)
        }
        helper.runMigrationsAndValidate(name, 22, true, *N3Migrations.ALL).use { db ->
            // Only v16's own columns are compared: later migrations add columns, never change these.
            assertEquals(before, digests(db, v16))
            assertEquals(0, count(db, "SELECT COUNT(*) FROM listening_attempts"))
        }
    }

    @Test
    fun theMigratedDatabase_opensWithRoom_oldRowsReadable_listeningUsable() = runTest {
        val v21 = schema(21)
        helper.createDatabase(name, 21).use { db ->
            db.execSQL("PRAGMA foreign_keys = ON")
            fill(db, v21)
            db.execSQL(learnerRow)
        }
        val before = helper.runMigrationsAndValidate(name, 22, true, N3Migrations.MIGRATION_21_22).use { digests(it, v21) }

        val room = Room.databaseBuilder(context, N3Database::class.java, name).addMigrations(*N3Migrations.ALL).build()
        try {
            val progress = room.progressDao().get(ItemType.VOCABULARY, "mimikara-n3-v001")!!
            assertEquals(2880L to 9, progress.intervalMinutes to progress.reviewCount)

            val clock = MutableTestClock(Instant.parse("2026-12-10T02:00:00Z").toEpochMilli())
            val sample = instrumentation.context.assets.open("listening-pack.sample.json").bufferedReader().use { it.readText() }
            val report = ListeningPackImporter(room.listeningDao(), clock).import(sample, ListeningPackSource(PackStorage.ASSET, "listening/n3-listening-sample"))
            assertEquals(ListeningImportReport.Outcome.IMPORTED, report.outcome)
            val recorded = OfflineListeningProgressRepository(room.listeningDao(), clock).recordAttempt(
                ListeningAnswer(
                    "r1", null, null, "n3l-sample-task-0001", "n3l-sample-task-0001-q1", null, 1, "h", ListeningQuestionType.TASK_BASED,
                    ListeningMode.EXAM, "2", null, true, 1.0, ListeningAssistance.NONE, 3_000, clock.instant(), clock.instant(),
                ),
            )
            assertTrue(recorded is RecordListeningAttemptResult.Recorded)
            // Writing Listening data leaves every older row as it was.
            assertEquals(before, digests(room.openHelper.writableDatabase, v21))
        } finally {
            room.close()
        }
    }
}
