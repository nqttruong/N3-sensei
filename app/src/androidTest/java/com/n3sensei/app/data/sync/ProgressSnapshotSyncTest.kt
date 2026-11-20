package com.n3sensei.app.data.sync

import android.content.Context
import androidx.room.testing.MigrationTestHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.n3sensei.app.data.local.N3Database
import com.n3sensei.app.data.local.N3Migrations
import com.n3sensei.app.domain.repository.SyncHttpException
import java.time.Instant
import java.util.UUID
import kotlinx.coroutines.test.runTest
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Progress snapshot + history backfill against in-memory endpoints that follow the JLPT AI Review
 * contract (`docs/android-learning-progress-sync.md`, `router.py`). Fixture rows live only in a
 * throwaway test database.
 */
@RunWith(AndroidJUnit4::class)
class ProgressSnapshotSyncTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    @get:Rule val helper = MigrationTestHelper(instrumentation, N3Database::class.java, emptyList(), FrameworkSQLiteOpenHelperFactory())

    private val base = "https://jlpt.example.test"
    private val dbName = "progress-snapshot-test"
    private lateinit var context: Context
    private lateinit var db: N3Database
    private val now = System.currentTimeMillis()

    private object NoBackgroundSync : BackgroundSyncScheduler { override fun schedule() = Unit; override fun cancel() = Unit }

    private inner class Server : SyncTransport {
        val snapshots = SnapshotEndpointFake()
        val history = linkedMapOf<String, JSONObject>()
        var revoked = false
        var reject422 = false
        override fun request(url: String, method: String, pairingKey: String?, bearer: String?, body: String?, claimTicket: String?): String {
            val path = url.removePrefix("$base/api/v1/sync")
            if (path == "/pair") return """{"data":{"device_id":"d","device_name":"t","access_token":"device-credential-for-test"}}"""
            if (revoked) throw SyncHttpException(401, "Thiết bị không còn được cấp quyền đồng bộ.")
            check(bearer == "device-credential-for-test")
            return when {
                path.startsWith("/changes?") -> """{"data":{"data":[],"next_cursor":0,"has_more":false}}"""
                path == "/push" -> {
                    val events = JSONObject(body!!).getJSONArray("events")
                    val accepted = JSONArray(); val duplicates = JSONArray()
                    for (i in 0 until events.length()) {
                        val e = events.getJSONObject(i); val id = UUID.fromString(e.getString("request_id")).toString()
                        if (history.put(id, e) == null) accepted.put(id) else duplicates.put(id)
                    }
                    JSONObject().put("data", JSONObject().put("accepted", accepted).put("duplicates", duplicates)).toString()
                }
                path == "/learning-progress/snapshots" -> {
                    if (reject422) throw SyncHttpException(422, "Timestamp của snapshot hoặc bản ghi học tập không hợp lệ.")
                    snapshots.handle(body!!)
                }
                else -> error("unexpected $method $path")
            }
        }
    }

    private suspend fun pairedClient(server: Server) = AndroidSyncClient(context, db, server, NoBackgroundSync).also {
        if (!it.isPaired()) it.pair(base, "k".repeat(32), "test")
    }

    private fun sql(statement: String, vararg args: Any?) = db.openHelper.writableDatabase.execSQL(statement, args)

    /** One source, pack, lesson and vocabulary row, so the snapshot can attach a stable lesson ID. */
    private fun contentFixture() {
        sql("INSERT INTO content_sources (id, name, url, license, attribution, license_verified) VALUES ('src', 'Test', NULL, 'test', NULL, 1)")
        sql("INSERT INTO content_packs (id, title, version, source_id, is_seed, imported_at) VALUES ('pack', 'Pack', 1, 'src', 0, 0)")
        sql("INSERT INTO lessons (id, pack_id, number, title, jlpt_level, description) VALUES ('n3v-l01', 'pack', 1, 'Bài 1', 'N3', NULL)")
        sql("INSERT INTO vocabulary (id, lesson_id, source_id, expression, reading, furigana, meaning_vi, part_of_speech, jlpt_level, sort_order, note, search_text) VALUES ('n3v-v001', 'n3v-l01', 'src', '経験', 'けいけん', NULL, 'kinh nghiệm', NULL, 'N3', 1, NULL, '')")
    }

    private fun progress(type: String, id: String, state: String = "REVIEW", created: Long = now - 86_400_000, updated: Long = now - 60_000) =
        sql("INSERT INTO learning_progress (item_type, item_id, state, step_index, interval_minutes, due_at, last_reviewed_at, review_count, lapse_count, created_at, updated_at) VALUES (?, ?, ?, 3, 1440, ?, ?, 4, 1, ?, ?)",
            type, id, state, now + 86_400_000, updated, created, updated)

    private fun record(id: String, requestId: String?) =
        sql("INSERT INTO review_records (item_type, item_id, rating, reviewed_at, interval_before_minutes, interval_after_minutes, due_at_after, request_id, was_new) VALUES ('VOCABULARY', ?, 'GOOD', ?, 0, 1440, ?, ?, 0)",
            id, now - 3_600_000, now + 86_400_000, requestId)

    private fun requestIds(): List<String?> = db.openHelper.readableDatabase.query("SELECT request_id FROM review_records ORDER BY id").use { c ->
        buildList { while (c.moveToNext()) add(if (c.isNull(0)) null else c.getString(0)) }
    }

    @Before fun setUp() {
        context = instrumentation.targetContext
        context.getSharedPreferences("android_sync", Context.MODE_PRIVATE).edit().clear().commit()
        context.deleteDatabase(dbName)
        db = N3Database.create(context, dbName)
    }

    @After fun tearDown() {
        db.close()
        context.deleteDatabase(dbName)
        context.getSharedPreferences("android_sync", Context.MODE_PRIVATE).edit().clear().commit()
    }

    @Test fun freshInstallSendsOneEmptySnapshotThenNothingUntilRoomChanges() = runTest {
        val server = Server()
        val client = pairedClient(server)
        client.syncNow()
        assertEquals(1, server.snapshots.applied.size)
        assertEquals(0, server.snapshots.applied.single().getJSONArray("items").length())
        client.syncNow()
        assertEquals(1, server.snapshots.requests) // unchanged: no new sequence, no request
        progress("KANJI", "n3k-001")
        client.syncNow()
        val second = server.snapshots.applied.last()
        assertEquals(2L, second.getLong("client_sequence"))
        assertEquals(1, second.getJSONArray("items").length())
    }

    @Test fun existingLearningDataBeforePairingIsUploadedWithStableIdsAndBackfilledRequestIds() = runTest {
        contentFixture()
        progress("VOCABULARY", "n3v-v001")
        progress("KANJI", "kanji-without-content", state = "LEARNING")
        record("n3v-v001", null)
        record("n3v-v001", null)
        val existing = UUID.randomUUID().toString()
        record("n3v-v001", existing)
        sql("INSERT INTO review_sessions (id, started_at, last_activity_at, planned, answered, finished) VALUES ('session-1', ?, ?, 10, 8, 0)", now - 600_000, now - 120_000)
        val server = Server()
        val client = pairedClient(server)

        client.syncNow()

        val snapshot = server.snapshots.applied.single()
        val items = snapshot.getJSONArray("items")
        val kanji = items.getJSONObject(0); val vocab = items.getJSONObject(1)
        assertEquals("KANJI", kanji.getString("item_type"))
        assertTrue(kanji.isNull("lesson_id"))
        assertEquals("LEARNING", kanji.getString("state"))
        assertEquals("n3v-v001", vocab.getString("item_id"))
        assertEquals("n3v-l01", vocab.getString("lesson_id"))
        assertEquals(Instant.ofEpochMilli(now - 60_000).toString(), vocab.getString("updated_at"))
        assertEquals(1440, vocab.getInt("interval_minutes"))
        val session = snapshot.getJSONArray("sessions").getJSONObject(0)
        assertEquals("session-1", session.getString("session_id"))
        assertEquals(8, session.getInt("answered"))
        assertTrue(!session.has("duration") && !session.has("active_minutes"))

        val ids = requestIds()
        assertTrue(ids.all { it != null && UUID.fromString(it).toString() == it })
        assertEquals(existing, ids[2])
        assertEquals(ids.toSet(), server.history.keys)

        // Another run neither re-assigns request ids nor duplicates history.
        client.syncNow()
        assertEquals(ids, requestIds())
        assertEquals(3, server.history.size)
        assertEquals(0, client.status().pendingHistory)
    }

    @Test fun legacyRowsBehindTheCursorAreStillSentOnce() = runTest {
        record("a", null)                          // written before database v3
        record("b", UUID.randomUUID().toString())
        val server = Server()
        val client = pairedClient(server)
        // The previous client version skipped null rows but advanced its cursor past row 2.
        context.getSharedPreferences("android_sync", Context.MODE_PRIVATE).edit().putLong("last_review_record_id", 2L).commit()
        client.syncNow()
        assertEquals(2, server.history.size)      // a under its new UUID; b re-sent and acknowledged as duplicate
        client.syncNow()
        assertEquals(2, server.history.size)
        assertEquals(0, client.status().pendingHistory)
    }

    @Test fun networkFailureKeepsSnapshotAndRetryAfterRestartSendsSameIdSequenceAndBytes() = runTest {
        progress("GRAMMAR", "n3g-001")
        val server = Server().apply { snapshots.failNext = 3 } // all bounded retries of this run fail
        runCatching { pairedClient(server).syncNow() }.onSuccess { error("expected failure") }
        val pending = db.syncProgressDao().oldestPending()!!
        assertEquals(1L, pending.clientSequence)
        assertEquals(1, pending.attemptCount)
        assertEquals(0, server.snapshots.applied.size)

        // New client instance on the same database = app closed and reopened.
        val reopened = AndroidSyncClient(context, db, server, NoBackgroundSync)
        reopened.syncNow()
        val applied = server.snapshots.applied.single()
        assertEquals(pending.snapshotId, applied.getString("snapshot_id"))
        assertEquals(1L, applied.getLong("client_sequence"))
        assertEquals(JSONObject(pending.payloadJson).toString(), applied.toString())
        assertNull(db.syncProgressDao().oldestPending())
        assertEquals(1L, db.syncProgressDao().state()!!.lastSequence)
    }

    @Test fun lostResponseIsAcknowledgedAsDuplicateOnRetry() = runTest {
        progress("VOCABULARY", "v1")
        val server = Server().apply { snapshots.loseNextResponse = true }
        val client = pairedClient(server)
        client.syncNow()
        assertEquals(1, server.snapshots.applied.size)
        assertEquals("duplicate", db.syncProgressDao().state()!!.ackedStatus)
        assertNull(db.syncProgressDao().oldestPending())
    }

    @Test fun olderSequenceIsAcknowledgedAsStale() = runTest {
        progress("VOCABULARY", "v1")
        val server = Server()
        // The server already applied sequence 10 for this device (e.g. from a newer run).
        server.snapshots.handle(JSONObject().put("snapshot_id", UUID.randomUUID().toString()).put("client_sequence", 10)
            .put("generated_at", Instant.now().toString()).put("items", JSONArray()).put("sessions", JSONArray()).toString())
        pairedClient(server).syncNow()
        val state = db.syncProgressDao().state()!!
        assertEquals("stale", state.ackedStatus)
        assertEquals(1L, state.ackedSequence)
        assertNull(db.syncProgressDao().oldestPending())
    }

    @Test fun mismatchedAcknowledgementAndSchemaErrorKeepTheSnapshot() = runTest {
        progress("VOCABULARY", "v1")
        val server = Server().apply { snapshots.corruptNextAck = true }
        val client = pairedClient(server)
        runCatching { client.syncNow() }.onSuccess { error("expected failure") }
        assertNotNull(db.syncProgressDao().oldestPending())
        server.reject422 = true
        val error = runCatching { client.syncNow() }.exceptionOrNull()
        assertTrue(error is SyncHttpException && error.code == 422)
        val pending = db.syncProgressDao().oldestPending()!!
        assertEquals(1L, pending.clientSequence)
        assertTrue(client.status().progress.pendingError!!.contains("HTTP 422"))
    }

    @Test fun revokedCredentialStopsAllStepsAndKeepsLocalQueues() = runTest {
        progress("VOCABULARY", "v1")
        record("v1", UUID.randomUUID().toString())
        val server = Server()
        val client = pairedClient(server)
        server.revoked = true
        val error = runCatching { client.syncNow() }.exceptionOrNull()
        assertTrue(error is SyncHttpException && error.code == 401)
        assertEquals(0, server.snapshots.requests)
        assertEquals(1, client.status().pendingHistory)
        assertEquals(1, db.progressDao().countSyncEventsAfter(0))
    }

    @Test fun invalidRowsAreLeftOutNotAltered() = runTest {
        progress("VOCABULARY", "ok")
        progress("VOCABULARY", "created-after-updated", created = now, updated = now - 1_000)
        sql("INSERT INTO review_sessions (id, started_at, last_activity_at, planned, answered, finished) VALUES ('bad', ?, ?, 2, 5, 1)", now - 1_000, now)
        val server = Server()
        pairedClient(server).syncNow()
        val snapshot = server.snapshots.applied.single()
        assertEquals(1, snapshot.getJSONArray("items").length())
        assertEquals(0, snapshot.getJSONArray("sessions").length())
        assertEquals(2, db.openHelper.readableDatabase.query("SELECT COUNT(*) FROM learning_progress").use { it.moveToFirst(); it.getInt(0) })
    }

    @Test fun restoringAnOldBackupAfterBackfillDoesNotDuplicateHistory() = runTest {
        record("v1", null)
        db.syncProgressDao().backfillRequestIds { UUID.randomUUID().toString() }
        val keys = db.backupDao().localKeys()
        assertEquals(1, keys.recordKeys.size) // the backup's request-id-less copy of this answer is recognised
    }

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
}
