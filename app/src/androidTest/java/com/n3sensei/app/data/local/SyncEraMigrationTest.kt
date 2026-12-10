package com.n3sensei.app.data.local

import android.content.Context
import androidx.room.testing.MigrationTestHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Migrations 16→17, 17→18 and 18→19 added the sync tables. Sync was removed from the app
 * (2026-12-10) but the migrations stay, so a learner upgrading from an old version still gets every
 * row through. These tests were moved here, unchanged, from the deleted sync test classes.
 */
@RunWith(AndroidJUnit4::class)
class SyncEraMigrationTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context: Context = instrumentation.targetContext

    @get:Rule val helper = MigrationTestHelper(instrumentation, N3Database::class.java, emptyList(), FrameworkSQLiteOpenHelperFactory())

    @Test fun migration16To17KeepsLearnerRows() {
        val name = "progress-migration-16-17"
        context.deleteDatabase(name)
        helper.createDatabase(name, 16).apply {
            execSQL("INSERT INTO learning_progress (item_type, item_id, state, step_index, interval_minutes, due_at, last_reviewed_at, review_count, lapse_count, created_at, updated_at) VALUES ('KANJI', 'k1', 'REVIEW', 2, 1440, 1, 1, 3, 0, 1, 1)")
            execSQL("INSERT INTO review_records (item_type, item_id, rating, reviewed_at, interval_before_minutes, interval_after_minutes, due_at_after, request_id, was_new) VALUES ('KANJI', 'k1', 'GOOD', 1, 0, 1440, 2, NULL, 0)")
            execSQL("INSERT INTO review_sessions (id, started_at, last_activity_at, planned, answered, finished) VALUES ('s1', 1, 2, 5, 5, 1)")
            close()
        }
        val migrated = helper.runMigrationsAndValidate(name, 17, true, N3Migrations.MIGRATION_16_17)
        listOf("learning_progress", "review_records", "review_sessions").forEach { table ->
            assertEquals(table, 1, migrated.query("SELECT COUNT(*) FROM $table").use { it.moveToFirst(); it.getInt(0) })
        }
        assertTrue(migrated.query("SELECT request_id FROM review_records").use { it.moveToFirst(); it.isNull(0) })
        assertEquals(0, migrated.query("SELECT COUNT(*) FROM sync_progress_outbox").use { it.moveToFirst(); it.getInt(0) })
        migrated.close()
        context.deleteDatabase(name)
    }

    @Test fun migration17To18KeepsProgressHistoryAndSnapshotOutbox() {
        val name = "conflict-migration-17-18"
        context.deleteDatabase(name)
        helper.createDatabase(name, 17).apply {
            execSQL("INSERT INTO learning_progress (item_type, item_id, state, step_index, interval_minutes, due_at, last_reviewed_at, review_count, lapse_count, created_at, updated_at) VALUES ('KANJI', 'k1', 'REVIEW', 2, 1440, 1, 1, 3, 0, 1, 1)")
            execSQL("INSERT INTO review_records (item_type, item_id, rating, reviewed_at, interval_before_minutes, interval_after_minutes, due_at_after, request_id, was_new) VALUES ('KANJI', 'k1', 'GOOD', 1, 0, 1440, 2, 'a3c1e7b0-0000-4000-8000-000000000001', 0)")
            execSQL("INSERT INTO sync_progress_outbox (snapshot_id, client_sequence, generated_at, payload_json, fingerprint, item_count, session_count, excluded_count, attempt_count, last_error) VALUES ('s-1', 7, 1, '{\"x\":1}', 'fp', 1, 0, 0, 2, 'timeout')")
            execSQL("INSERT INTO sync_progress_state (id, last_sequence) VALUES (1, 7)")
            close()
        }
        val db18 = helper.runMigrationsAndValidate(name, 18, true, N3Migrations.MIGRATION_17_18)
        fun one(sql: String) = db18.query(sql).use { it.moveToFirst(); it.getString(0) }
        assertEquals("1", one("SELECT COUNT(*) FROM learning_progress"))
        assertEquals("a3c1e7b0-0000-4000-8000-000000000001", one("SELECT request_id FROM review_records"))
        assertEquals("{\"x\":1}", one("SELECT payload_json FROM sync_progress_outbox WHERE client_sequence = 7"))
        assertEquals("7", one("SELECT last_sequence FROM sync_progress_state"))
        assertEquals("0", one("SELECT COUNT(*) FROM sync_event_conflicts"))
        db18.close()
        context.deleteDatabase(name)
    }

    @Test fun migration18To19_keepsAllLearningData_andMarksOldSessionsLegacy() {
        val name = "session-migration-18-19"
        context.deleteDatabase(name)
        helper.createDatabase(name, 18).apply {
            execSQL("INSERT INTO learning_progress (item_type, item_id, state, step_index, interval_minutes, due_at, last_reviewed_at, review_count, lapse_count, created_at, updated_at) VALUES ('KANJI', 'k1', 'REVIEW', 2, 1440, 5, 4, 3, 1, 1, 4)")
            execSQL("INSERT INTO review_records (item_type, item_id, rating, reviewed_at, interval_before_minutes, interval_after_minutes, due_at_after, request_id, was_new) VALUES ('KANJI', 'k1', 'GOOD', 4, 60, 1440, 5, 'a3c1e7b0-0000-4000-8000-000000000001', 0)")
            execSQL("INSERT INTO review_sessions (id, started_at, last_activity_at, planned, answered, finished) VALUES ('old-session', 1, 2, 30, 12, 0)")
            execSQL("INSERT INTO item_marks (item_type, item_id, marked_at) VALUES ('KANJI', 'k1', 3)")
            close()
        }
        val db19 = helper.runMigrationsAndValidate(name, 19, true, N3Migrations.MIGRATION_18_19)
        fun one(sql: String) = db19.query(sql).use { it.moveToFirst(); it.getString(0) }
        assertEquals("REVIEW|2|1440|5|4|3|1", one("SELECT state || '|' || step_index || '|' || interval_minutes || '|' || due_at || '|' || last_reviewed_at || '|' || review_count || '|' || lapse_count FROM learning_progress"))
        assertEquals("a3c1e7b0-0000-4000-8000-000000000001|GOOD|60|1440", one("SELECT request_id || '|' || rating || '|' || interval_before_minutes || '|' || interval_after_minutes FROM review_records"))
        assertEquals("30|12|0|LEGACY|LOCAL_ONLY|0", one("SELECT planned || '|' || answered || '|' || finished || '|' || status || '|' || sync_state || '|' || revision FROM review_sessions WHERE id = 'old-session'"))
        assertEquals("1", one("SELECT COUNT(*) FROM item_marks"))
        assertEquals("0", one("SELECT COUNT(*) FROM review_session_slots"))
        assertEquals("0", one("SELECT COUNT(*) FROM session_sync_outbox"))
        db19.close()
        context.deleteDatabase(name)
    }
}
