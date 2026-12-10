package com.n3sensei.app.data.local.dao

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import com.n3sensei.app.data.local.entity.ReviewSessionEntity
import com.n3sensei.app.data.local.entity.ReviewSessionSlotEntity
import kotlinx.coroutines.flow.Flow

/** A session that can be continued, with its counts (Review screen, Sync section). */
data class InProgressSessionRow(
    val id: String,
    @ColumnInfo(name = "scope_key") val scopeKey: String?,
    val status: String,
    @ColumnInfo(name = "started_at") val startedAt: Long,
    @ColumnInfo(name = "last_activity_at") val lastActivityAt: Long,
    val total: Int,
    val answered: Int,
    @ColumnInfo(name = "web_answered") val webAnswered: Int,
    val conflicts: Int,
    @ColumnInfo(name = "sync_state") val syncState: String,
    @ColumnInfo(name = "remote_status") val remoteStatus: String?,
)

/** Frozen review-session queues (v19): create, resume, settle. The sync outbox/cursor tables stay in the schema, unused. */
// Lesson of a slot's item (null when the item no longer exists, so a missing item is never matched here).
private const val SLOT_LESSON_ID = """
    CASE review_session_slots.item_type
        WHEN 'VOCABULARY' THEN (SELECT v.lesson_id FROM vocabulary v WHERE v.id = review_session_slots.item_id)
        WHEN 'KANJI' THEN (SELECT k.lesson_id FROM kanji k WHERE k.id = review_session_slots.item_id)
        WHEN 'GRAMMAR' THEN (SELECT g.lesson_id FROM grammar g WHERE g.id = review_session_slots.item_id)
    END
"""
private const val SLOT_LESSON_PACK = "SELECT l.pack_id FROM lessons l WHERE l.id = $SLOT_LESSON_ID"
private const val SLOT_LESSON_LEVEL = "SELECT l.jlpt_level FROM lessons l WHERE l.id = $SLOT_LESSON_ID"
private const val SESSION_LEVEL = "(SELECT s.jlpt_level FROM review_sessions s WHERE s.id = review_session_slots.session_id)"

/** Pack of slots whose item is not in a bundled pack (`ContentPins.LOCAL_PACK`). */
private const val LOCAL_PACK = "android-local"

@Dao
abstract class SessionContinuityDao {

    @Insert(onConflict = OnConflictStrategy.ABORT)
    abstract suspend fun insertSession(session: ReviewSessionEntity)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    abstract suspend fun insertSlots(slots: List<ReviewSessionSlotEntity>)

    /** The session row and its whole queue, or nothing. */
    @Transaction
    open suspend fun createSession(session: ReviewSessionEntity, slots: List<ReviewSessionSlotEntity>) {
        insertSession(session)
        insertSlots(slots)
    }

    @Query("SELECT * FROM review_sessions WHERE id = :id")
    abstract suspend fun session(id: String): ReviewSessionEntity?

    @Query("SELECT * FROM review_session_slots WHERE session_id = :sessionId ORDER BY position")
    abstract suspend fun slots(sessionId: String): List<ReviewSessionSlotEntity>

    /** Latest ACTIVE session of [scopeKey] that still has a pending slot. */
    @Query(
        """
        SELECT * FROM review_sessions s WHERE s.scope_key = :scopeKey AND s.status = 'ACTIVE'
            AND EXISTS (SELECT 1 FROM review_session_slots x WHERE x.session_id = s.id AND x.outcome = 'PENDING')
        ORDER BY s.last_activity_at DESC LIMIT 1
        """,
    )
    abstract suspend fun resumable(scopeKey: String): ReviewSessionEntity?

    @Query(
        """
        SELECT s.id, s.scope_key, s.status, s.started_at, s.last_activity_at, s.sync_state, s.remote_status,
            (SELECT COUNT(*) FROM review_session_slots x WHERE x.session_id = s.id) AS total,
            (SELECT COUNT(*) FROM review_session_slots x WHERE x.session_id = s.id AND x.outcome = 'ANSWERED') AS answered,
            (SELECT COUNT(*) FROM review_session_slots x WHERE x.session_id = s.id AND x.answer_origin = 'WEB') AS web_answered,
            (SELECT COUNT(*) FROM review_session_slots x WHERE x.session_id = s.id AND x.conflict = 1) AS conflicts
        FROM review_sessions s
        WHERE s.status IN ('ACTIVE', 'PAUSED')
            AND EXISTS (SELECT 1 FROM review_session_slots x WHERE x.session_id = s.id AND x.outcome = 'PENDING')
        ORDER BY s.last_activity_at DESC LIMIT :limit
        """,
    )
    abstract fun observeInProgress(limit: Int): Flow<List<InProgressSessionRow>>

    /**
     * ANSWERED only when the review record with the slot's request ID exists; returns 0 otherwise.
     * A slot skipped for the new-item limit can still be answered later (e.g. on Web).
     */
    @Query(
        """
        UPDATE review_session_slots SET outcome = 'ANSWERED', answer_origin = :origin, answered_at = :at
        WHERE session_id = :sessionId AND position = :position AND outcome IN ('PENDING', 'SKIPPED_LIMIT')
            AND EXISTS (SELECT 1 FROM review_records r WHERE r.request_id = review_session_slots.request_id)
        """,
    )
    abstract suspend fun markAnswered(sessionId: String, position: Int, origin: String, at: Long): Int

    /** SKIPPED_LIMIT or UNAVAILABLE, from PENDING only. */
    @Query("UPDATE review_session_slots SET outcome = :outcome WHERE session_id = :sessionId AND position = :position AND outcome = 'PENDING'")
    abstract suspend fun markOutcome(sessionId: String, position: Int, outcome: String): Int

    /**
     * Repairs a stop between the answer's transaction and the slot update: a pending slot whose
     * request ID already has a record is answered (by this device).
     */
    @Query(
        """
        UPDATE review_session_slots SET outcome = 'ANSWERED', answer_origin = COALESCE(answer_origin, 'ANDROID'),
            answered_at = (SELECT r.reviewed_at FROM review_records r WHERE r.request_id = review_session_slots.request_id)
        WHERE session_id = :sessionId AND outcome IN ('PENDING', 'SKIPPED_LIMIT')
            AND EXISTS (SELECT 1 FROM review_records r WHERE r.request_id = review_session_slots.request_id)
        """,
    )
    abstract suspend fun reconcileAnswered(sessionId: String): Int

    /**
     * Pending slots whose item still exists but is no longer the content the slot pinned: its lesson
     * belongs to another pack than the slot's `source_pack_id` (the ID was reused), or to another
     * JLPT level than the session's. They become UNAVAILABLE in place, like removed content. Slots
     * pinned to the local placeholder pack and sessions without a level skip the respective check.
     */
    @Query(
        """
        UPDATE review_session_slots SET outcome = 'UNAVAILABLE'
        WHERE session_id = :sessionId AND outcome = 'PENDING' AND (
            (source_pack_id != '$LOCAL_PACK' AND ($SLOT_LESSON_PACK) != source_pack_id)
            OR ($SESSION_LEVEL IS NOT NULL AND ($SLOT_LESSON_LEVEL) != $SESSION_LEVEL)
        )
        """,
    )
    abstract suspend fun markReassignedUnavailable(sessionId: String): Int

    /** Answered count and last activity; an ACTIVE session with no pending slot becomes COMPLETED. */
    @Query(
        """
        UPDATE review_sessions SET
            answered = (SELECT COUNT(*) FROM review_session_slots x WHERE x.session_id = :id AND x.outcome = 'ANSWERED'),
            last_activity_at = MAX(last_activity_at, :at),
            finished = CASE WHEN NOT EXISTS (SELECT 1 FROM review_session_slots x WHERE x.session_id = :id AND x.outcome = 'PENDING') THEN 1 ELSE finished END,
            status = CASE WHEN status IN ('ACTIVE', 'PAUSED') AND NOT EXISTS (SELECT 1 FROM review_session_slots x WHERE x.session_id = :id AND x.outcome = 'PENDING') THEN 'COMPLETED' ELSE status END
        WHERE id = :id AND status != 'LEGACY'
        """,
    )
    abstract suspend fun refreshCounters(id: String, at: Long)

    @Query("UPDATE review_sessions SET status = :status, last_activity_at = MAX(last_activity_at, :at) WHERE id = :id AND status IN ('ACTIVE', 'PAUSED')")
    abstract suspend fun setStatus(id: String, status: String, at: Long): Int
}
