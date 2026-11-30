package com.n3sensei.app.data.sync

import android.content.Context
import androidx.room.testing.MigrationTestHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.n3sensei.app.data.importing.ContentPackImporter
import com.n3sensei.app.data.local.N3Database
import com.n3sensei.app.data.local.N3Migrations
import com.n3sensei.app.data.local.entity.SessionSyncOutboxEntity
import com.n3sensei.app.data.repository.ContentPinResolver
import com.n3sensei.app.data.repository.OfflineProgressRepository
import com.n3sensei.app.data.repository.OfflineReviewSessionRepository
import com.n3sensei.app.domain.model.ItemRef
import com.n3sensei.app.domain.model.ItemType
import com.n3sensei.app.domain.model.ReviewRating
import com.n3sensei.app.domain.model.SubmitOutcome
import com.n3sensei.app.domain.repository.SyncHttpException
import com.n3sensei.app.domain.session.AnswerOrigin
import com.n3sensei.app.domain.session.NewSession
import com.n3sensei.app.domain.session.NewSessionSlot
import com.n3sensei.app.domain.session.SessionManifest
import com.n3sensei.app.domain.session.SessionStatus
import com.n3sensei.app.domain.session.SessionSyncState
import com.n3sensei.app.domain.session.SlotOutcome
import com.n3sensei.app.domain.session.SlotReason
import com.n3sensei.app.domain.srs.DailyLimits
import com.n3sensei.app.domain.srs.ReviewLadder
import com.n3sensei.app.domain.srs.ReviewSettings
import com.n3sensei.app.domain.srs.SubmitReviewUseCase
import java.io.IOException
import java.security.MessageDigest
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.util.UUID
import kotlinx.coroutines.test.runTest
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Android → Web → Android session continuity against [SessionEndpointFake] (Web Alembic 0016
 * semantics) on a real Room database. Fixture rows exist only in a throwaway test database.
 */
@RunWith(AndroidJUnit4::class)
class SessionContinuitySyncTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    @get:Rule val helper = MigrationTestHelper(instrumentation, N3Database::class.java, emptyList(), FrameworkSQLiteOpenHelperFactory())

    private val base = "https://jlpt.example.test"
    private val newBase = "https://new-tunnel.example.test"
    private val dbName = "session-continuity-test"
    private val zone = ZoneId.of("Asia/Ho_Chi_Minh")
    private val start = Instant.now().minusSeconds(4 * 3600)
    private var minute = 0L
    private lateinit var context: Context
    private lateinit var db: N3Database
    private lateinit var sessions: OfflineReviewSessionRepository
    private val settings = ReviewSettings(limits = DailyLimits(newVocabulary = 100, newKanji = 100, newGrammar = 100, reviewsPerDay = 500))

    private object NoBackgroundSync : BackgroundSyncScheduler { override fun schedule() = Unit; override fun cancel() = Unit }

    private inner class Server : SyncTransport {
        val snapshots = SnapshotEndpointFake()
        val history = linkedMapOf<String, Triple<String, String, String>>()
        val learning = SessionEndpointFake({ history }, { snapshots.applied.isNotEmpty() })
        var offline = false
        var revoked = false
        /** Fail the next N answer posts with HTTP 503 (bounded retries use 3). */
        var failAnswers = 0
        /** Commit the next session write, then lose the network for good. */
        var goOfflineAfterNextSessionWrite = false
        var sessionRequests = 0
        /** Addresses that currently reach this server (a Cloudflare quick tunnel URL can change). */
        val reachable = mutableSetOf(base, newBase)

        override fun request(url: String, method: String, pairingKey: String?, bearer: String?, body: String?, claimTicket: String?): String {
            if (offline) throw IOException("network unreachable")
            val host = listOf(base, newBase).firstOrNull { url.startsWith(it) } ?: throw IOException("unknown host")
            if (host !in reachable) throw IOException("Unable to resolve host")
            val path = url.removePrefix("$host/api/v1/sync")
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
                        if (history.put(id, Triple("d", e.getString("item_type"), e.getString("item_id"))) == null) accepted.put(id) else duplicates.put(id)
                    }
                    JSONObject().put("data", JSONObject().put("accepted", accepted).put("duplicates", duplicates)).toString()
                }
                path == "/learning-progress/snapshots" -> snapshots.handle(body!!)
                path.startsWith("/learning-sessions") -> {
                    sessionRequests++
                    val rest = path.removePrefix("/learning-sessions")
                    if (method == "POST" && rest.endsWith("/answers") && failAnswers > 0) { failAnswers--; throw SyncHttpException(503, "unavailable") }
                    val out = learning.handle(method, rest, body, "d")
                    if (goOfflineAfterNextSessionWrite && method != "GET") { goOfflineAfterNextSessionWrite = false; offline = true; throw IOException("connection reset") }
                    out
                }
                else -> error("unexpected $method $path")
            }
        }
    }

    private fun sha(text: String) = MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }
    private val pins = ContentPinResolver { type, id -> "pack-${type.name.lowercase()}" to sha(id) }
    private fun at(): Instant = start.plusSeconds(60 * ++minute)

    @Before fun setUp() {
        context = instrumentation.targetContext
        context.getSharedPreferences("android_sync", Context.MODE_PRIVATE).edit().clear().commit()
        context.deleteDatabase(dbName)
        open()
    }

    private fun open() {
        db = N3Database.create(context, dbName)
        sessions = OfflineReviewSessionRepository(db.reviewSessionDao(), db.sessionContinuityDao(), db, pins)
    }

    @After fun tearDown() {
        db.close()
        context.deleteDatabase(dbName)
        context.getSharedPreferences("android_sync", Context.MODE_PRIVATE).edit().clear().commit()
    }

    private suspend fun client(server: Server) = AndroidSyncClient(context, db, server, NoBackgroundSync).also {
        if (!it.isPaired()) it.pair(base, "k".repeat(32), "test")
    }

    /** A stored session of [size] new vocabulary cards, every item present on Web with the same hash. */
    private suspend fun newSession(server: Server, size: Int = 30): SessionManifest {
        val refs = (1..size).map { ItemRef(ItemType.VOCABULARY, "v%02d".format(it)) }
        refs.forEach { server.learning.webContent[Triple("vocabulary", "pack-vocabulary", it.id)] = sha(it.id) }
        val id = UUID.randomUUID().toString()
        assertTrue(sessions.startWithQueue(NewSession(id, "SCHEDULED:ALL", at(), ReviewLadder.DEFAULT.encode(), zone.id,
            refs.map { NewSessionSlot(it, SlotReason.NEW, UUID.randomUUID().toString()) }, refs.map { UUID.randomUUID().toString() })))
        return sessions.manifest(id)!!
    }

    /** What the review screen does for one card: answer through the SRS use case, then settle the slot. */
    private suspend fun answerLocally(session: SessionManifest, position: Int, rating: ReviewRating = ReviewRating.GOOD): Instant {
        val slot = session.slots[position]
        val time = at()
        val outcome = SubmitReviewUseCase(OfflineProgressRepository(db.progressDao(), Clock.systemUTC()))(slot.item, slot.requestId, rating, settings, time, zone)
        sessions.settleSlot(session.id, position, if (outcome == SubmitOutcome.NEW_LIMIT_REACHED) SlotOutcome.SKIPPED_LIMIT else SlotOutcome.ANSWERED, time)
        return time
    }

    private fun count(sql: String, vararg args: Any?): Int = db.openHelper.readableDatabase.query(sql, args).use { it.moveToFirst(); it.getInt(0) }
    private fun outbox(sessionId: String) = db.openHelper.readableDatabase.query("SELECT kind, state, error_code, position FROM session_sync_outbox WHERE session_id = ? ORDER BY created_at, rowid", arrayOf(sessionId)).use { c ->
        buildList { while (c.moveToNext()) add(listOf(c.getString(0), c.getString(1), c.getString(2), if (c.isNull(3)) null else c.getInt(3).toString())) }
    }

    private suspend fun syncedAfterTwelve(server: Server, client: AndroidSyncClient): SessionManifest {
        val session = newSession(server)
        repeat(12) { answerLocally(session, it) }
        client.syncNow()
        return sessions.manifest(session.id)!!
    }

    // 1
    @Test fun android12of30_syncs_andWebResumesAtSlot13() = runTest {
        val server = Server(); val client = client(server)
        val session = syncedAfterTwelve(server, client)

        val remote = server.learning.sessions.getValue(session.id)
        assertEquals(30, remote.slots.size)
        assertEquals(12, remote.slots.count { it.status == "answered" })
        assertEquals(12, server.learning.nextPosition(session.id)) // 0-based 12 = the 13th card
        assertEquals("active", remote.status)
        assertTrue(remote.srsReady)
        assertEquals(session.slots.map { it.slotId }, remote.slots.map { it.slotId })          // same frozen order
        assertEquals(session.slots.map { it.requestId }, remote.slots.map { it.requestId })
        assertEquals(SessionSyncState.SYNCED, session.syncState)
        assertEquals(listOf(listOf("MANIFEST", "ACKED", null, null)), outbox(session.id))
        assertEquals(0, server.learning.transitions) // linked to the pushed events, not re-scheduled
    }

    // 2 + 14
    @Test fun webAnswersSlot13_androidPullsIt_andContinuesAtSlot14_withoutDoubleSrs() = runTest {
        val server = Server(); val client = client(server)
        val session = syncedAfterTwelve(server, client)
        val slot13 = session.slots[12]
        server.learning.webAnswerCurrent(session.id, "GOOD", at())

        client.syncNow()
        val after = sessions.manifest(session.id)!!
        assertEquals(SlotOutcome.ANSWERED, after.slots[12].outcome)
        assertEquals(AnswerOrigin.WEB, after.slots[12].answerOrigin)
        assertEquals(13, sessions.findResumable("SCHEDULED:ALL")!!.pending.first().position) // the 14th card
        assertEquals(1, count("SELECT COUNT(*) FROM review_records WHERE request_id = ?", slot13.requestId))
        assertEquals(1, count("SELECT review_count FROM learning_progress WHERE item_id = ?", slot13.item.id))
        // The Web answer is not sent back as an Android event.
        assertFalse(server.history.containsKey(slot13.requestId))
        assertEquals(1, server.learning.transitions)

        // Pulling again, even replaying the whole feed, changes nothing.
        client.syncNow()
        db.openHelper.writableDatabase.execSQL("UPDATE session_sync_cursor SET cursor = 0")
        client.syncNow()
        assertEquals(1, count("SELECT COUNT(*) FROM review_records WHERE request_id = ?", slot13.requestId))
        assertEquals(1, count("SELECT review_count FROM learning_progress WHERE item_id = ?", slot13.item.id))

        // Android answers the 14th card: one /push event (history) and one session answer, one server transition.
        answerLocally(after, 13)
        client.syncNow()
        assertTrue(server.history.containsKey(after.slots[13].requestId))
        assertEquals(2, server.learning.transitions)
        assertEquals(14, server.learning.nextPosition(session.id))
        assertEquals(0, client.status().sessions.pendingOperations)
    }

    // 3
    @Test fun manifestRetry_afterLostResponse_isNotDuplicated() = runTest {
        val server = Server(); val client = client(server)
        val session = newSession(server)
        answerLocally(session, 0)
        server.learning.loseNextResponse = true
        client.syncNow() // the bounded retry of the same run gets "duplicate"
        client.syncNow()
        assertEquals(1, server.learning.sessions.size)
        assertEquals(listOf(listOf("MANIFEST", "ACKED", "duplicate", null)), outbox(session.id))
        assertEquals(1, server.learning.changes.count { it.entityType == "session" && it.operation == "insert" })
    }

    // 4
    @Test fun answerRetry_afterLostResponse_isNotDuplicated() = runTest {
        val server = Server(); val client = client(server)
        val session = syncedAfterTwelve(server, client)
        answerLocally(session, 12)
        server.learning.loseNextResponse = true
        client.syncNow()
        val request = session.slots[12].requestId
        assertEquals(1, server.learning.answers.values.count { it.requestId == request })
        assertEquals(1, server.learning.transitions)
        assertEquals(listOf("ANSWER", "ACKED", "duplicate", "12"), outbox(session.id).last())
    }

    // 5
    @Test fun sessionCompletedOnWeb_acceptsNoMoreAnswers_andIsNotResumable() = runTest {
        val server = Server(); val client = client(server)
        val session = newSession(server, size = 3)
        answerLocally(session, 0)
        client.syncNow()
        answerLocally(session, 1, ReviewRating.HARD)           // offline on Android…
        server.learning.webAnswerCurrent(session.id, "GOOD", at()) // …Web answers the same slot,
        server.learning.webAnswerCurrent(session.id, "EASY", at()) // and the last one: completed.

        client.syncNow()
        val after = sessions.manifest(session.id)!!
        assertEquals(SessionStatus.COMPLETED, after.status)
        assertEquals("completed", after.remoteStatus)
        assertNull(sessions.findResumable("SCHEDULED:ALL"))
        assertFalse(after.resumable)
        val request = session.slots[1].requestId
        assertEquals("web", server.learning.answers.getValue(request).actor) // only the Web answer exists there
        assertEquals("HARD", db.sessionContinuityDao().record(request)!!.rating.name) // local answer kept
        assertTrue(after.slots[1].conflict)
    }

    // 6
    @Test fun networkLostAfterAnswerCommit_beforeAck_retriesAfterRestartAsDuplicate() = runTest {
        val server = Server(); val client = client(server)
        val session = syncedAfterTwelve(server, client)
        answerLocally(session, 12)
        server.goOfflineAfterNextSessionWrite = true
        try { client.syncNow(); fail("expected the network failure") } catch (_: IOException) {}
        val pending = outbox(session.id).last()
        assertEquals(listOf("ANSWER", "PENDING"), pending.take(2))
        assertEquals(1, server.learning.transitions) // committed on the server

        server.offline = false
        val requestsBefore = server.learning.requests
        AndroidSyncClient(context, db, server, NoBackgroundSync).syncNow() // app reopened
        // The pull finds the committed answer in the feed: acknowledged, not sent a second time.
        assertEquals(listOf("ANSWER", "ACKED", "acknowledged_by_feed", "12"), outbox(session.id).last())
        assertEquals(1, server.learning.requests - requestsBefore) // the feed page only
        assertEquals(1, server.learning.answers.values.count { it.requestId == session.slots[12].requestId })
        assertEquals(1, server.learning.transitions)
    }

    // 7
    @Test fun androidOfflineWhileWebAnswers_thenPullsAll_andContinuesAfterThem() = runTest {
        val server = Server(); val client = client(server)
        val session = syncedAfterTwelve(server, client)
        server.offline = true
        runCatching { client.syncNow() }.onSuccess { fail("expected offline failure") }
        assertEquals(12, sessions.manifest(session.id)!!.answered) // nothing lost locally
        server.offline = false
        repeat(3) { server.learning.webAnswerCurrent(session.id, "GOOD", at()) }

        client.syncNow()
        val after = sessions.manifest(session.id)!!
        assertEquals(15, after.answered)
        assertEquals(3, after.answeredOnWeb)
        assertEquals(15, sessions.findResumable("SCHEDULED:ALL")!!.pending.first().position)
        answerLocally(after, 15)
        client.syncNow()
        assertEquals(16, server.learning.nextPosition(session.id))
    }

    // 8
    @Test fun twoDevicesAnswerTheSameSlot_firstServerCommitWins_localAnswerKept() = runTest {
        val server = Server(); val client = client(server)
        val session = syncedAfterTwelve(server, client)
        val slot = session.slots[12]
        server.offline = true
        answerLocally(session, 12, ReviewRating.AGAIN)
        runCatching { client.syncNow() }
        val localProgress = db.progressDao().get(slot.item.type, slot.item.id)!!
        server.offline = false
        server.learning.webAnswerCurrent(session.id, "EASY", at())

        client.syncNow()
        val after = sessions.manifest(session.id)!!
        assertTrue(after.slots[12].conflict)
        assertEquals(localProgress, db.progressDao().get(slot.item.type, slot.item.id)) // local SRS not overwritten
        assertEquals("AGAIN", db.sessionContinuityDao().record(slot.requestId)!!.rating.name)
        assertEquals("web", server.learning.answers.getValue(slot.requestId).actor)
        assertEquals(1, client.status().sessions.slotConflicts)
        assertEquals(1, client.acknowledgeSessionConflicts())
        assertEquals(0, client.status().sessions.slotConflicts)
        assertTrue(sessions.manifest(session.id)!!.slots[12].conflict) // still visible as history
    }

    // 9
    @Test fun changedContentVersion_isUnavailableOnWeb_inPlace_andLaterSlotsStillSync() = runTest {
        val server = Server(); val client = client(server)
        val session = newSession(server, size = 5)
        server.learning.webContent[Triple("vocabulary", "pack-vocabulary", session.slots[1].item.id)] = sha("another version")
        answerLocally(session, 0)
        client.syncNow()
        assertEquals("unavailable", server.learning.sessions.getValue(session.id).slots[1].status)
        assertEquals(2, server.learning.nextPosition(session.id))

        answerLocally(session, 1) // still fine on this device
        answerLocally(session, 2)
        client.syncNow()
        val slots = db.sessionContinuityDao().slots(session.id)
        assertEquals("NOT_SENDABLE", slots[1].answerSync)
        assertEquals("content_version_mismatch", slots[1].serverReason)
        assertEquals("ACKED", slots[2].answerSync)
        assertEquals("answered", server.learning.sessions.getValue(session.id).slots[2].status)
        assertEquals(5, server.learning.sessions.getValue(session.id).slots.size) // nothing shifted
    }

    // 10
    @Test fun appRestart_keepsQueuePositionsAndRequestIds() = runTest {
        val server = Server()
        val session = newSession(server, size = 6)
        answerLocally(session, 0); answerLocally(session, 1)
        db.close()
        open()
        val resumed = sessions.findResumable("SCHEDULED:ALL")!!
        assertEquals(session.id, resumed.id)
        assertEquals(session.slots.map { it.requestId }, resumed.slots.map { it.requestId })
        assertEquals(session.slots.map { it.item }, resumed.slots.map { it.item })
        assertEquals(2, resumed.pending.first().position)
    }

    // 10b: a stop between the answer's transaction and the slot update is repaired from the record.
    @Test fun answerRecordedButSlotNotSettled_isRepairedOnResume() = runTest {
        val server = Server()
        val session = newSession(server, size = 3)
        val slot = session.slots[0]
        SubmitReviewUseCase(OfflineProgressRepository(db.progressDao(), Clock.systemUTC()))(slot.item, slot.requestId, ReviewRating.GOOD, settings, at(), zone)
        assertEquals(SlotOutcome.PENDING, sessions.manifest(session.id)!!.slots[0].outcome)
        assertEquals(1, sessions.findResumable("SCHEDULED:ALL")!!.pending.first().position)
        // The slot cannot be marked answered without its record.
        assertEquals(0, db.sessionContinuityDao().markAnswered(session.id, 2, "ANDROID", 1L))
    }

    // 11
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

    // 12
    @Test fun revokedCredential_stopsSync_butKeepsLocalSessionAndOutbox() = runTest {
        val server = Server(); val client = client(server)
        val session = syncedAfterTwelve(server, client)
        answerLocally(session, 12)
        server.failAnswers = 3
        runCatching { client.syncNow() }.onSuccess { fail("expected 503") }
        assertEquals(listOf("ANSWER", "PENDING"), outbox(session.id).last().take(2))

        server.revoked = true
        try { client.syncNow(); fail("expected 401") } catch (e: SyncHttpException) { assertEquals(401, e.code) }
        assertTrue(client.isPaired()) // credential untouched
        assertEquals(listOf("ANSWER", "PENDING"), outbox(session.id).last().take(2))
        assertEquals(13, sessions.manifest(session.id)!!.answered)
        assertEquals(13, count("SELECT COUNT(*) FROM review_records"))

        server.revoked = false
        client.syncNow()
        assertEquals(listOf("ANSWER", "ACKED"), outbox(session.id).last().take(2))
    }

    // 13
    @Test fun legacySessionWithoutQueue_isNeverResumedNorUploaded() = runTest {
        db.openHelper.writableDatabase.execSQL("INSERT INTO review_sessions (id, started_at, last_activity_at, planned, answered, finished) VALUES ('old', 1, 2, 30, 12, 0)")
        assertNull(sessions.findResumable("SCHEDULED:ALL"))
        assertNull(sessions.manifest("old"))
        assertFalse(db.sessionContinuityDao().hasSessionWork(base))
        val server = Server(); val client = client(server)
        client.syncNow()
        assertEquals(0, server.sessionRequests)
        // Still reported in the progress snapshot as session metadata, as before.
        assertEquals("old", server.snapshots.applied.single().getJSONArray("sessions").getJSONObject(0).getString("session_id"))
    }

    // Manifest waits for the snapshot/history of its answers.
    @Test fun manifestWaitsUntilItsAnswersWereUploaded() = runTest {
        val server = Server(); val client = client(server)
        val session = newSession(server, size = 4)
        answerLocally(session, 0)
        server.snapshots.failNext = 3
        runCatching { client.syncNow() }
        assertTrue(server.learning.sessions.isEmpty())
        assertEquals(SessionSyncState.PENDING_UPLOAD, sessions.manifest(session.id)!!.syncState)
        client.syncNow()
        assertNotNull(server.learning.sessions[session.id])
    }

    // Pause on Android reaches the server after the manifest; Web can resume it.
    @Test fun pauseIsQueued_andSentAfterTheManifest() = runTest {
        val server = Server(); val client = client(server)
        val session = newSession(server, size = 4)
        answerLocally(session, 0)
        sessions.pause(session.id, at())
        client.syncNow()
        assertEquals("paused", server.learning.sessions.getValue(session.id).status)
        assertEquals(listOf("PAUSE", "MANIFEST"), outbox(session.id).map { it[0]!! }.sorted().reversed())
        assertTrue(outbox(session.id).all { it[1] == SessionSyncOutboxEntity.ACKED })
        // Android continues it: resumed on the server before the next answer.
        sessions.resume(session.id, at())
        answerLocally(sessions.manifest(session.id)!!, 1)
        client.syncNow()
        assertEquals("active", server.learning.sessions.getValue(session.id).status)
        assertEquals("answered", server.learning.sessions.getValue(session.id).slots[1].status)
    }

    // Cloudflare URL changed: same server, same credential; sessions keep syncing, nothing re-uploaded.
    @Test fun changeServerUrl_keepsCredentialHistoryAndSessions() = runTest {
        val server = Server(); val client = client(server)
        val session = syncedAfterTwelve(server, client)
        val historyBefore = server.history.size
        server.reachable.remove(base) // the old tunnel is gone
        runCatching { client.syncNow() }.onSuccess { fail("old URL must fail") }

        assertTrue(client.changeServerUrl(newBase).contains(newBase))
        assertEquals(newBase, client.serverUrl())
        assertTrue(client.isPaired())
        assertEquals(newBase, db.sessionContinuityDao().session(session.id)!!.syncServer)
        assertNotNull(db.sessionContinuityDao().cursor(newBase))

        answerLocally(sessions.manifest(session.id)!!, 12)
        client.syncNow()
        assertEquals(historyBefore + 1, server.history.size) // only the new answer, no full re-upload
        assertEquals(13, server.learning.nextPosition(session.id))
        assertEquals(0, client.status().sessions.pendingOperations)
    }

    @Test fun changeServerUrl_withARefusedCredential_changesNothing() = runTest {
        val server = Server(); val client = client(server)
        server.revoked = true
        try { client.changeServerUrl(newBase); fail("expected 401") } catch (e: SyncHttpException) { assertEquals(401, e.code) }
        assertEquals(base, client.serverUrl())
    }

    // ---- PR 8: N2 is studied offline only; N3 sync is unchanged ---------------------------------

    /** Two tiny packs: N3 words p3-v1..3 and N2 words p2-v1..3 (lesson levels from the pack). */
    private suspend fun installLevelPacks() {
        val importer = ContentPackImporter(db.contentPackDao(), Clock.systemUTC())
        for ((level, prefix) in listOf("N3" to "p3", "N2" to "p2")) {
            val words = (1..3).joinToString(",") { """{ "id": "$prefix-v$it", "expression": "語$it", "reading": "ご$it", "meaningVi": "từ $it" }""" }
            val report = importer.import(
                """{ "format": "n3sensei-content-pack", "formatVersion": 1,
                  "pack": { "id": "pr8-$prefix", "title": "Gói $level", "version": 1, "jlptLevel": "$level" },
                  "sources": [ { "id": "s-$prefix", "name": "Nguồn thử", "license": "CC BY 4.0" } ],
                  "lessons": [ { "id": "$prefix-l1", "number": 1, "title": "Bài 1", "vocabulary": [ $words ] } ] }""",
            )
            assertEquals(report.issues.toString(), com.n3sensei.app.domain.importing.ImportOutcome.IMPORTED, report.outcome)
        }
    }

    private suspend fun levelSession(server: Server, level: String?, prefix: String, key: String): SessionManifest {
        val refs = (1..3).map { ItemRef(ItemType.VOCABULARY, "$prefix-v$it") }
        refs.forEach { server.learning.webContent[Triple("vocabulary", "pack-vocabulary", it.id)] = sha(it.id) }
        val id = UUID.randomUUID().toString()
        assertTrue(sessions.startWithQueue(NewSession(id, key, at(), ReviewLadder.DEFAULT.encode(), zone.id,
            refs.map { NewSessionSlot(it, SlotReason.NEW, UUID.randomUUID().toString()) }, refs.map { UUID.randomUUID().toString() }, jlptLevel = level)))
        return sessions.manifest(id)!!
    }

    private fun snapshotItemIds(server: Server): List<String> = server.snapshots.applied.last().getJSONArray("items").let { a -> (0 until a.length()).map { a.getJSONObject(it).getString("item_id") } }
    private fun snapshotSessionIds(server: Server): List<String> = server.snapshots.applied.last().getJSONArray("sessions").let { a -> (0 until a.length()).map { a.getJSONObject(it).getString("session_id") } }

    @Test fun n2Learning_isNeverUploaded_whileN3KeepsSyncing() = runTest {
        installLevelPacks()
        val server = Server(); val client = client(server)
        val n3 = levelSession(server, "N3", "p3", "SCHEDULED:ALL")
        val n2 = levelSession(server, "N2", "p2", "SCHEDULED:ALL:N2")
        assertEquals(SessionSyncState.LOCAL_ONLY, n2.syncState)
        assertTrue(n2.syncError.orEmpty().contains("offline"))
        repeat(2) { answerLocally(n3, it); answerLocally(n2, it) }

        client.syncNow()
        client.syncNow() // a second round sends nothing of N2 either
        val n2Requests = n2.slots.map { it.requestId.lowercase() }.toSet()
        assertEquals(n3.slots.take(2).map { it.requestId.lowercase() }.toSet(), server.history.keys.toSet())
        assertTrue(server.history.keys.none { it in n2Requests })
        assertEquals(listOf("p3-v1", "p3-v2"), snapshotItemIds(server))
        assertEquals(listOf(n3.id), snapshotSessionIds(server))
        assertTrue(n3.id in server.learning.sessions && n2.id !in server.learning.sessions)
        assertEquals(SessionSyncState.SYNCED, sessions.manifest(n3.id)!!.syncState)

        // N2 learning data is all on this device, untouched by the sync.
        val local = sessions.manifest(n2.id)!!
        assertEquals(SessionSyncState.LOCAL_ONLY, local.syncState)
        assertEquals(listOf(SlotOutcome.ANSWERED, SlotOutcome.ANSWERED, SlotOutcome.PENDING), local.slots.map { it.outcome })
        assertEquals(2, count("SELECT COUNT(*) FROM learning_progress WHERE item_id LIKE 'p2-%'"))
        assertEquals(2, count("SELECT COUNT(*) FROM review_records WHERE item_id LIKE 'p2-%'"))
        assertEquals(0, count("SELECT COUNT(*) FROM session_sync_outbox WHERE session_id = ?", n2.id))
    }

    @Test fun anN2SessionQueuedForUploadBeforeThisChange_isNotUploaded() = runTest {
        installLevelPacks()
        val server = Server(); val client = client(server)
        val n2 = levelSession(server, "N2", "p2", "SCHEDULED:ALL:N2")
        db.openHelper.writableDatabase.execSQL("UPDATE review_sessions SET sync_state = 'PENDING_UPLOAD', sync_error = NULL WHERE id = ?", arrayOf(n2.id))
        answerLocally(n2, 0)
        client.syncNow()
        assertTrue(n2.id !in server.learning.sessions)
        assertEquals(0, count("SELECT COUNT(*) FROM session_sync_outbox WHERE session_id = ?", n2.id))
        assertTrue(server.history.isEmpty())
        assertEquals(listOf("ANSWERED", "PENDING", "PENDING"), db.sessionContinuityDao().slots(n2.id).map { it.outcome }) // still continued here
    }

    @Test fun serverUnreachable_doesNotStopN2Learning_andNothingOfN2IsSentLater() = runTest {
        installLevelPacks()
        val server = Server(); val client = client(server)
        val n2 = levelSession(server, "N2", "p2", "SCHEDULED:ALL:N2")
        server.offline = true
        repeat(3) { answerLocally(n2, it) }
        assertTrue(runCatching { client.syncNow() }.isFailure)
        assertEquals(3, count("SELECT COUNT(*) FROM review_records WHERE item_id LIKE 'p2-%'"))
        assertEquals(SessionStatus.COMPLETED, sessions.manifest(n2.id)!!.status)

        server.offline = false
        client.syncNow()
        assertTrue(server.history.isEmpty())
        assertTrue(snapshotItemIds(server).none { it.startsWith("p2-") })
        assertEquals(3, count("SELECT COUNT(*) FROM learning_progress WHERE item_id LIKE 'p2-%'"))
    }

    @Test fun aSessionFromBeforeLevels_alreadyQueuedForTheServer_keepsSyncingItsN2Answers() = runTest {
        installLevelPacks()
        val server = Server(); val client = client(server)
        val legacy = levelSession(server, null, "p2", "SCHEDULED:ALL") // e.g. Kanji N2 in an all-level session
        assertEquals(SessionSyncState.PENDING_UPLOAD, legacy.syncState)
        answerLocally(legacy, 0)
        client.syncNow()
        assertEquals(setOf(legacy.slots[0].requestId.lowercase()), server.history.keys.toSet())
        assertEquals(SessionSyncState.SYNCED, sessions.manifest(legacy.id)!!.syncState)
        assertEquals(1, server.learning.sessions.getValue(legacy.id).slots.count { it.status == "answered" })
    }
}
