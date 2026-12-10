package com.n3sensei.app.data.repository

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.n3sensei.app.data.local.N3Database
import com.n3sensei.app.domain.model.ItemRef
import com.n3sensei.app.domain.model.ItemType
import com.n3sensei.app.domain.model.ReviewRating
import com.n3sensei.app.domain.model.SubmitOutcome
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
import java.security.MessageDigest
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.util.UUID
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Review sessions resume on this device without sync (JLPT AI Review sync removed 2026-12-10), on a
 * real Room database: restart keeps the frozen queue and request IDs, an answer whose slot was not
 * settled is repaired, new sessions are local only, and pause/resume queue nothing for a server.
 * The resume cases were kept from the deleted `SessionContinuitySyncTest`.
 */
@RunWith(AndroidJUnit4::class)
class ReviewSessionResumeInstrumentedTest {
    private val dbName = "session-resume-test"
    private val zone = ZoneId.of("Asia/Ho_Chi_Minh")
    private val start = Instant.now().minusSeconds(4 * 3600)
    private var minute = 0L
    private lateinit var context: Context
    private lateinit var db: N3Database
    private lateinit var sessions: OfflineReviewSessionRepository
    private val settings = ReviewSettings(limits = DailyLimits(newVocabulary = 100, newKanji = 100, newGrammar = 100, reviewsPerDay = 500))

    private fun sha(text: String) = MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }
    private val pins = ContentPinResolver { type, id -> "pack-${type.name.lowercase()}" to sha(id) }
    private fun at(): Instant = start.plusSeconds(60 * ++minute)

    @Before fun setUp() {
        context = InstrumentationRegistry.getInstrumentation().targetContext
        context.deleteDatabase(dbName)
        open()
    }

    private fun open() {
        db = N3Database.create(context, dbName)
        sessions = OfflineReviewSessionRepository(db.reviewSessionDao(), db.sessionContinuityDao(), pins)
    }

    @After fun tearDown() {
        db.close()
        context.deleteDatabase(dbName)
    }

    private suspend fun newSession(size: Int): SessionManifest {
        val refs = (1..size).map { ItemRef(ItemType.VOCABULARY, "v%02d".format(it)) }
        val id = UUID.randomUUID().toString()
        sessions.startWithQueue(NewSession(id, "SCHEDULED:ALL", at(), ReviewLadder.DEFAULT.encode(), zone.id,
            refs.map { NewSessionSlot(it, SlotReason.NEW, UUID.randomUUID().toString()) }, refs.map { UUID.randomUUID().toString() }))
        return sessions.manifest(id)!!
    }

    /** What the review screen does for one card: answer through the SRS use case, then settle the slot. */
    private suspend fun answerLocally(session: SessionManifest, position: Int) {
        val slot = session.slots[position]
        val time = at()
        val outcome = SubmitReviewUseCase(OfflineProgressRepository(db.progressDao(), Clock.systemUTC()))(slot.item, slot.requestId, ReviewRating.GOOD, settings, time, zone)
        sessions.settleSlot(session.id, position, if (outcome == SubmitOutcome.NEW_LIMIT_REACHED) SlotOutcome.SKIPPED_LIMIT else SlotOutcome.ANSWERED, time)
    }

    private fun count(sql: String): Int = db.openHelper.readableDatabase.query(sql).use { it.moveToFirst(); it.getInt(0) }

    @Test fun appRestart_keepsQueuePositionsAndRequestIds() = runTest {
        val session = newSession(size = 6)
        answerLocally(session, 0); answerLocally(session, 1)
        db.close()
        open()
        val resumed = sessions.findResumable("SCHEDULED:ALL")!!
        assertEquals(session.id, resumed.id)
        assertEquals(session.slots.map { it.requestId }, resumed.slots.map { it.requestId })
        assertEquals(session.slots.map { it.item }, resumed.slots.map { it.item })
        assertEquals(2, resumed.pending.first().position)
        assertEquals(2, count("SELECT COUNT(*) FROM review_records"))
    }

    // A stop between the answer's transaction and the slot update is repaired from the record.
    @Test fun answerRecordedButSlotNotSettled_isRepairedOnResume() = runTest {
        val session = newSession(size = 3)
        val slot = session.slots[0]
        SubmitReviewUseCase(OfflineProgressRepository(db.progressDao(), Clock.systemUTC()))(slot.item, slot.requestId, ReviewRating.GOOD, settings, at(), zone)
        assertEquals(SlotOutcome.PENDING, sessions.manifest(session.id)!!.slots[0].outcome)
        assertEquals(1, sessions.findResumable("SCHEDULED:ALL")!!.pending.first().position)
        // The slot cannot be marked answered without its record.
        assertEquals(0, db.sessionContinuityDao().markAnswered(session.id, 2, "ANDROID", 1L))
    }

    @Test fun legacySessionWithoutQueue_isNeverResumed() = runTest {
        db.openHelper.writableDatabase.execSQL("INSERT INTO review_sessions (id, started_at, last_activity_at, planned, answered, finished) VALUES ('old', 1, 2, 30, 12, 0)")
        assertNull(sessions.findResumable("SCHEDULED:ALL"))
        assertNull(sessions.manifest("old"))
    }

    @Test fun newSession_isLocalOnly_andPauseResumeQueueNothingForAServer() = runTest {
        val session = newSession(size = 4)
        assertEquals(SessionSyncState.LOCAL_ONLY, session.syncState)
        assertNull(session.syncError)
        answerLocally(session, 0)
        sessions.pause(session.id, at())
        assertEquals(SessionStatus.PAUSED, sessions.manifest(session.id)!!.status)
        sessions.resume(session.id, at())
        assertEquals(SessionStatus.ACTIVE, sessions.manifest(session.id)!!.status)
        assertEquals(0, count("SELECT COUNT(*) FROM session_sync_outbox"))
        assertEquals(1, sessions.findResumable("SCHEDULED:ALL")!!.pending.first().position)
    }

    // A session that an older version queued for the server: it still resumes here, and its old
    // outbox rows are kept as they are (no table or row is deleted by the removal of sync).
    @Test fun sessionQueuedForUploadByAnOlderVersion_stillResumes_andItsOutboxRowsAreKept() = runTest {
        val session = newSession(size = 3)
        db.openHelper.writableDatabase.execSQL("UPDATE review_sessions SET sync_state = 'PENDING_UPLOAD' WHERE id = '${session.id}'")
        db.openHelper.writableDatabase.execSQL(
            "INSERT INTO session_sync_outbox (operation_id, session_id, kind, payload_json, created_at, state, attempt_count) " +
                "VALUES ('op-1', '${session.id}', 'MANIFEST', '{}', 1, 'PENDING', 0)",
        )
        answerLocally(session, 0)
        sessions.pause(session.id, at()); sessions.resume(session.id, at())
        db.close()
        open()
        assertEquals(1, sessions.findResumable("SCHEDULED:ALL")!!.pending.first().position)
        assertEquals(1, count("SELECT COUNT(*) FROM session_sync_outbox"))
    }
}
