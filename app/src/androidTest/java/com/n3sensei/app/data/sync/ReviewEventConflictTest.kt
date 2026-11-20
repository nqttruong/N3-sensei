package com.n3sensei.app.data.sync

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.n3sensei.app.data.local.N3Database
import com.n3sensei.app.data.local.entity.ReviewRecordEntity
import com.n3sensei.app.data.local.entity.SyncEventConflictEntity
import com.n3sensei.app.data.local.entity.SyncedReviewEventEntity
import com.n3sensei.app.domain.model.ItemType
import com.n3sensei.app.domain.model.ReviewRating
import com.n3sensei.app.domain.repository.SyncHttpException
import java.io.IOException
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.UUID
import kotlinx.coroutines.test.runTest
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import androidx.room.testing.MigrationTestHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import com.n3sensei.app.data.local.N3Migrations
import org.junit.Test
import org.junit.runner.RunWith

/**
 * HTTP 409 "request_id đã được dùng cho sự kiện khác" on `/sync/push`. The fake server follows
 * backend `router.py` exactly: request_id unique server-wide; a repeat is a duplicate only from the
 * same device with identical fields; any mismatch fails the whole request (rolled back). The feed
 * publishes every android_review_event (to_jsonb timestamps, microseconds, +00:00).
 */
@RunWith(AndroidJUnit4::class)
class ReviewEventConflictTest {
    @get:Rule val helper = MigrationTestHelper(InstrumentationRegistry.getInstrumentation(), N3Database::class.java, emptyList(), FrameworkSQLiteOpenHelperFactory())
    private lateinit var context: Context
    private lateinit var db: N3Database
    private val dbName = "review-event-conflict-test"

    private object NoBackgroundSync : BackgroundSyncScheduler { override fun schedule() = Unit; override fun cancel() = Unit }

    private class Stored(val deviceId: String, val fields: List<Any>, val cursor: Long)

    private inner class Server : SyncTransport {
        val events = linkedMapOf<String, Stored>()
        val devices = mutableMapOf<String, String>() // token -> device id
        val snapshots = SnapshotEndpointFake()
        var feedPublishesEvents = true
        var pushRequests = 0
        var failPushAfter = Int.MAX_VALUE
        private var nextCursor = 0L

        override fun request(url: String, method: String, pairingKey: String?, bearer: String?, body: String?, claimTicket: String?): String {
            val path = url.substringAfter("/api/v1/sync")
            if (path == "/pair") {
                val token = "token-" + UUID.randomUUID(); val device = UUID.randomUUID().toString()
                devices[token] = device
                return JSONObject().put("data", JSONObject().put("device_id", device).put("device_name", "t").put("access_token", token)).toString()
            }
            val device = devices[bearer] ?: throw SyncHttpException(401, "Invalid device credential")
            return when {
                path == "/disconnect" -> { devices.remove(bearer); """{"data":{}}""" }
                path.startsWith("/changes?") -> changes(Regex("cursor=(\\d+)").find(path)!!.groupValues[1].toLong())
                path == "/push" -> push(body!!, device)
                path == "/learning-progress/snapshots" -> snapshots.handle(body!!)
                else -> error("unexpected $path")
            }
        }

        private fun fields(e: JSONObject) = listOf(e.getString("item_type"), e.getString("item_id"), e.getString("rating"),
            Instant.parse(e.getString("reviewed_at")), e.getLong("interval_before_minutes"), e.getLong("interval_after_minutes"),
            Instant.parse(e.getString("due_at_after")))

        private fun push(body: String, device: String): String {
            pushRequests++
            if (pushRequests > failPushAfter) throw IOException("connection reset")
            val incoming = JSONObject(body).getJSONArray("events")
            val accepted = JSONArray(); val duplicates = JSONArray(); val staged = linkedMapOf<String, Stored>()
            for (i in 0 until incoming.length()) {
                val e = incoming.getJSONObject(i); val id = UUID.fromString(e.getString("request_id")).toString()
                val existing = events[id] ?: staged[id]
                if (existing == null) { staged[id] = Stored(device, fields(e), ++nextCursor); accepted.put(id); continue }
                if (existing.deviceId != device || existing.fields != fields(e)) throw SyncHttpException(409, "request_id đã được dùng cho sự kiện khác.")
                duplicates.put(id)
            }
            events.putAll(staged) // committed only when no event conflicted
            return JSONObject().put("data", JSONObject().put("accepted", accepted).put("duplicates", duplicates)).toString()
        }

        private val pg = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSSSSSxxx").withZone(ZoneOffset.UTC)

        private fun changes(cursor: Long): String {
            val page = JSONArray()
            if (feedPublishesEvents) events.entries.filter { it.value.cursor > cursor }.sortedBy { it.value.cursor }.forEach { (id, s) ->
                val f = s.fields
                page.put(JSONObject().put("cursor", s.cursor).put("entity_type", "android_review_event").put("entity_id", UUID.randomUUID().toString())
                    .put("operation", "insert").put("version", 1).put("changed_at", "2026-11-20T00:00:00+00:00").put("schema_version", "1.0")
                    .put("data", JSONObject().put("id", UUID.randomUUID().toString()).put("request_id", id).put("item_type", f[0]).put("item_id", f[1])
                        .put("rating", f[2]).put("reviewed_at", pg.format(f[3] as Instant)).put("interval_before_minutes", f[4])
                        .put("interval_after_minutes", f[5]).put("due_at_after", pg.format(f[6] as Instant))))
            }
            val next = if (page.length() == 0) cursor else page.getJSONObject(page.length() - 1).getLong("cursor")
            return JSONObject().put("data", JSONObject().put("data", page).put("next_cursor", next).put("has_more", false)).toString()
        }

        /** What an earlier pairing of another device stored (different device id). */
        fun seed(record: ReviewRecordEntity, rating: String = record.rating.name) {
            events[record.requestId!!] = Stored("old-device", listOf(record.itemType.name, record.itemId, rating,
                Instant.ofEpochMilli(record.reviewedAt), record.intervalBeforeMinutes, record.intervalAfterMinutes,
                Instant.ofEpochMilli(record.dueAtAfter)), ++nextCursor)
        }
    }

    private val now = System.currentTimeMillis()
    private fun record(i: Int, requestId: String? = UUID.randomUUID().toString()) = ReviewRecordEntity(
        itemType = ItemType.entries[i % 3], itemId = "item-$i", rating = ReviewRating.GOOD, reviewedAt = now - 3_600_000 + i * 1_001L,
        intervalBeforeMinutes = 10, intervalAfterMinutes = 1_440, dueAtAfter = now + 86_400_000 + i, requestId = requestId,
    )

    private suspend fun insert(vararg records: ReviewRecordEntity): List<ReviewRecordEntity> =
        records.map { it.copy(id = db.progressDao().insertRecord(it)) }

    private fun allRecords(): List<List<Any?>> = db.openHelper.readableDatabase.query(
        "SELECT id, item_type, item_id, rating, reviewed_at, interval_before_minutes, interval_after_minutes, due_at_after, request_id FROM review_records ORDER BY id",
    ).use { c -> buildList { while (c.moveToNext()) add((0 until c.columnCount).map { if (c.isNull(it)) null else c.getString(it) }) } }

    private suspend fun client(server: Server, url: String = "https://jlpt.example.test") =
        AndroidSyncClient(context, db, server, NoBackgroundSync).also { if (!it.isPaired()) it.pair(url, "k".repeat(32), "phone") }

    private fun cursor() = context.getSharedPreferences("android_sync", Context.MODE_PRIVATE).getLong("last_review_record_id", 0)

    @Before fun setUp() {
        context = InstrumentationRegistry.getInstrumentation().targetContext
        context.getSharedPreferences("android_sync", Context.MODE_PRIVATE).edit().clear().commit()
        context.deleteDatabase(dbName)
        db = N3Database.create(context, dbName)
    }

    @After fun tearDown() {
        db.close(); context.deleteDatabase(dbName)
        context.getSharedPreferences("android_sync", Context.MODE_PRIVATE).edit().clear().commit()
    }

    /** The reported bug: re-pairing (new device id) under another URL re-sends history the server already has. */
    @Test fun rePairingUnderANewUrlNoLongerFailsWith409() = runTest {
        insert(record(1), record(2), record(3))
        val server = Server()
        val first = client(server, "https://tunnel-one.example.test")
        first.syncNow()
        assertEquals(3, server.events.size)
        first.disconnect()
        val before = allRecords()

        val second = client(server, "https://tunnel-two.example.test") // same server, new URL, new device
        val message = second.syncNow()

        assertTrue(message, message.startsWith("Đồng bộ hoàn tất"))
        assertEquals(3, server.events.size)
        val status = second.status().events
        assertEquals(3, status.synced)
        assertEquals(3, status.sameOnServer) // shown as "đã có từ lần ghép nối trước"
        assertEquals(0, status.conflictsOpen + status.conflictsDifferent)
        assertNull(second.status().lastError)
        assertEquals(before, allRecords()) // no request_id or field changed
    }

    @Test fun withoutServerCopiesTheRefusedEventIsIsolatedAndTheRestIsSent() = runTest {
        val rows = insert(*(1..10).map { record(it) }.toTypedArray())
        val server = Server().apply { feedPublishesEvents = false; seed(rows[6]) } // another device sent row 7 before
        val before = allRecords()
        val sync = client(server)

        val message = sync.syncNow()

        assertTrue(message.contains("1 sự kiện ôn bị máy chủ từ chối"))
        assertEquals(10, server.events.size) // 9 new + the seeded one
        assertEquals("old-device", server.events[rows[6].requestId]!!.deviceId) // not overwritten
        val conflict = db.syncEventConflictDao().conflict(rows[6].requestId!!)!!
        assertNull(conflict.resolution)
        assertEquals(rows[6].id.toString(), conflict.localId)
        assertEquals(rows.last().id, cursor()) // cursor passed the page: every event settled
        assertEquals(before, allRecords())
        assertEquals(9, sync.status().events.synced) // the refused one is not counted as synced
        assertEquals(1, sync.status().events.conflictsOpen)
        assertTrue(sync.status().lastError!!.contains("xung đột")) // not presented as a clean success

        // No loop: the next run does not send the parked event again.
        val requests = server.pushRequests
        sync.syncNow()
        assertEquals(requests, server.pushRequests)
        assertEquals(1, db.syncEventConflictDao().conflict(rows[6].requestId!!)!!.attemptCount)
    }

    @Test fun parkedConflictIsSettledOnceTheServerCopyIsSeenIdentical() = runTest {
        val rows = insert(record(1), record(2))
        val server = Server().apply { feedPublishesEvents = false; seed(rows[0]) }
        val sync = client(server)
        sync.syncNow()
        assertEquals(1, sync.status().events.conflictsOpen)
        server.feedPublishesEvents = true
        context.getSharedPreferences("android_sync", Context.MODE_PRIVATE).edit().remove("event_index_server").commit()
        sync.syncNow()
        val conflict = db.syncEventConflictDao().conflict(rows[0].requestId!!)!!
        assertEquals(SyncEventConflictEntity.RESOLVED_SAME_ON_SERVER, conflict.resolution)
        assertEquals(0, sync.status().events.conflictsOpen)
        assertEquals(1, sync.status().events.sameOnServer)
    }

    @Test fun sameRequestIdWithDifferentContentIsAProvenConflictAndNeverResent() = runTest {
        val rows = insert(record(1), record(2))
        val server = Server().apply { seed(rows[0], rating = "AGAIN") } // server copy differs
        val sync = client(server)
        sync.syncNow()
        val conflict = db.syncEventConflictDao().conflict(rows[0].requestId!!)!!
        assertEquals(SyncEventConflictEntity.CONFIRMED_DIFFERENT, conflict.resolution)
        assertEquals("AGAIN", server.events[rows[0].requestId]!!.fields[2]) // server event untouched
        val status = sync.status().events
        assertEquals(1, status.conflictsDifferent)
        assertTrue(status.latestConflicts.single().proven)
        assertFalse(status.latestConflicts.single().maskedRequestId.contains(rows[0].requestId!!))
        val requests = server.pushRequests
        sync.retryConflicts()
        assertEquals(requests, server.pushRequests) // proven different: no request, even on explicit retry
    }

    @Test fun explicitRetryAndNewPairingTryAnOpenConflictOnce() = runTest {
        val rows = insert(record(1))
        val server = Server().apply { feedPublishesEvents = false; seed(rows[0]) }
        val sync = client(server)
        sync.syncNow()
        val first = server.pushRequests
        sync.retryConflicts()
        assertEquals(first + 1, server.pushRequests)
        assertEquals(2, db.syncEventConflictDao().conflict(rows[0].requestId!!)!!.attemptCount)
        // A new pairing (other credential) earns one automatic try.
        sync.disconnect()
        val again = client(server)
        again.syncNow()
        assertEquals(first + 2, server.pushRequests)
        again.syncNow()
        assertEquals(first + 2, server.pushRequests)
    }

    @Test fun sameDeviceRetryOfSameRequestIsADuplicateNotAConflict() = runTest {
        val rows = insert(record(1))
        val server = Server()
        val sync = client(server)
        sync.syncNow()
        context.getSharedPreferences("android_sync", Context.MODE_PRIVATE).edit().putLong("last_review_record_id", 0).commit()
        context.getSharedPreferences("android_sync", Context.MODE_PRIVATE).edit().remove("event_index_server").commit()
        db.openHelper.writableDatabase.execSQL("DELETE FROM server_review_events")
        server.feedPublishesEvents = false // force a real resend of the same request from the same device
        val requests = server.pushRequests
        sync.syncNow()
        assertEquals(requests + 1, server.pushRequests)
        assertEquals(1, server.events.size)
        assertNull(db.syncEventConflictDao().conflict(rows[0].requestId!!))
    }

    @Test fun networkFailureDuringIsolationKeepsCursorAndResumesAfterRestart() = runTest {
        val rows = insert(*(1..8).map { record(it) }.toTypedArray())
        val server = Server().apply { feedPublishesEvents = false; seed(rows[2]); failPushAfter = 2 }
        runCatching { client(server).syncNow() }.onSuccess { error("expected failure") }
        assertEquals(0L, cursor()) // page not settled: cursor unchanged
        server.failPushAfter = Int.MAX_VALUE
        AndroidSyncClient(context, db, server, NoBackgroundSync).syncNow() // app reopened
        assertEquals(rows.last().id, cursor())
        assertEquals(8, server.events.size)
        assertEquals(1, db.syncEventConflictDao().openConflicts().size)
    }

    @Test fun jlptOutboxConflictDoesNotBlockOtherEvents() = runTest {
        val server = Server().apply { feedPublishesEvents = false }
        val sync = client(server)
        val parked = SyncedReviewEventEntity(UUID.randomUUID().toString(), "JLPT_REVIEW_ITEM", UUID.randomUUID().toString(), "GOOD", now - 1000, 0, 4_320, now + 4_320 * 60_000L, now, null, 0, null)
        val ok = parked.copy(requestId = UUID.randomUUID().toString(), createdAtEpochMillis = now + 1)
        db.syncDao().addEvent(parked); db.syncDao().addEvent(ok)
        server.events[parked.requestId] = Stored("old-device", listOf("JLPT_REVIEW_ITEM", parked.itemId, "GOOD", Instant.ofEpochMilli(parked.reviewedAtEpochMillis), 0L, 4_320L, Instant.ofEpochMilli(parked.dueAtAfterEpochMillis)), 999)
        sync.syncNow()
        assertTrue(server.events.containsKey(ok.requestId))
        assertEquals(1, db.syncDao().pendingCount()) // parked one is still pending locally, not marked uploaded
        assertEquals(0, sync.status().pendingEvents) // shown as a conflict, not also as "waiting"
        assertEquals(1, sync.status().events.conflictsOpen)
        val requests = server.pushRequests
        sync.syncNow()
        assertEquals(requests, server.pushRequests)
    }

    @Test fun backfilledIdsAreDistinctStableAndSerializationIsDeterministic() = runTest {
        insert(*(1..50).map { record(it, requestId = null) }.toTypedArray())
        db.syncProgressDao().backfillRequestIds { UUID.randomUUID().toString() }
        val ids = allRecords().map { it[8] as String }
        assertEquals(50, ids.toSet().size)
        db.syncProgressDao().backfillRequestIds { UUID.randomUUID().toString() }
        assertEquals(ids, allRecords().map { it[8] })
        val row = db.syncEventConflictDao().reviewRecords(listOf(1L)).single()
        assertEquals(ReviewEventUploader.of(row).json.toString(), ReviewEventUploader.of(row).json.toString())
        // The server's copy (microseconds, +00:00) has the same fingerprint as the local row.
        val pg = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSSSSSxxx").withZone(ZoneOffset.UTC)
        val serverCopy = JSONObject().put("request_id", row.requestId!!.uppercase()).put("item_type", row.itemType.name).put("item_id", row.itemId)
            .put("rating", row.rating.name).put("reviewed_at", pg.format(Instant.ofEpochMilli(row.reviewedAt)))
            .put("interval_before_minutes", row.intervalBeforeMinutes).put("interval_after_minutes", row.intervalAfterMinutes)
            .put("due_at_after", pg.format(Instant.ofEpochMilli(row.dueAtAfter)))
        ReviewEventUploader(db) { Instant.now() }.rememberServerEvent(serverCopy, 1)
        assertEquals(ReviewEventUploader.of(row).fingerprint, db.syncEventConflictDao().serverEvents(listOf(row.requestId!!)).single().payloadFingerprint)
    }

    @Test fun restoringABackupAfterSyncAddsNoDuplicateHistory() = runTest {
        insert(record(1, requestId = null))
        val server = Server()
        client(server).syncNow()
        val keys = db.backupDao().localKeys()
        assertEquals(1, keys.requestIds.size)
        assertEquals(1, keys.recordKeys.size) // a backup copy without request id is recognised
        assertEquals(1, allRecords().size)
    }

    /** PostgreSQL to_jsonb() trims trailing fraction zeros and may use another offset: all must match. */
    @Test fun fingerprintMatchesEveryServerTimestampSpelling() = runTest {
        val row = insert(record(1).copy(reviewedAt = 1_763_611_200_120L, dueAtAfter = 1_763_697_600_000L)).single()
        val local = ReviewEventUploader.of(row).fingerprint
        val uploader = ReviewEventUploader(db) { Instant.now() }
        listOf(
            "2025-11-20T04:00:00.12+00:00" to "2025-11-21T04:00:00+00:00",
            "2025-11-20T04:00:00.120000+00:00" to "2025-11-21T04:00:00.000000+00:00",
            "2025-11-20T11:00:00.12+07:00" to "2025-11-21T11:00:00+07:00",
            "2025-11-20T04:00:00.12Z" to "2025-11-21T04:00:00Z",
        ).forEach { (reviewed, due) ->
            uploader.rememberServerEvent(JSONObject().put("request_id", row.requestId).put("item_type", row.itemType.name).put("item_id", row.itemId)
                .put("rating", row.rating.name).put("reviewed_at", reviewed).put("interval_before_minutes", 10).put("interval_after_minutes", 1440)
                .put("due_at_after", due), 1)
            assertEquals(reviewed, local, db.syncEventConflictDao().serverEvents(listOf(row.requestId!!)).single().payloadFingerprint)
        }
        // A missing field or unparsable time never produces a match.
        db.openHelper.writableDatabase.execSQL("DELETE FROM server_review_events")
        uploader.rememberServerEvent(JSONObject().put("request_id", row.requestId).put("item_type", row.itemType.name), 1)
        assertTrue(db.syncEventConflictDao().serverEvents(listOf(row.requestId!!)).isEmpty())
    }

    @Test fun interruptedFeedScanIsNotTreatedAsComplete() = runTest {
        insert(record(1))
        val server = object : SyncTransport {
            val inner = Server()
            override fun request(url: String, method: String, pairingKey: String?, bearer: String?, body: String?, claimTicket: String?): String =
                if (url.contains("/changes?") && url.contains("limit=500")) throw IOException("feed interrupted") else inner.request(url, method, pairingKey, bearer, body, claimTicket)
        }
        val sync = AndroidSyncClient(context, db, server, NoBackgroundSync).also { it.pair("https://jlpt.example.test", "k".repeat(32), "p") }
        runCatching { sync.syncNow() }
        assertNull(context.getSharedPreferences("android_sync", Context.MODE_PRIVATE).getString("event_index_server", null))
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
}
