package com.n3sensei.app.data.local.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import com.n3sensei.app.data.local.entity.SyncEventConflictEntity
import com.n3sensei.app.data.local.entity.ServerReviewEventEntity

@Dao
abstract class SyncEventConflictDao {
    @Upsert
    abstract suspend fun putServerEvent(row: ServerReviewEventEntity)

    @Query("DELETE FROM server_review_events WHERE request_id = :requestId")
    abstract suspend fun deleteServerEvent(requestId: String)

    @Query("SELECT * FROM server_review_events WHERE request_id IN (:requestIds)")
    abstract suspend fun serverEvents(requestIds: List<String>): List<ServerReviewEventEntity>

    @Query("SELECT * FROM sync_event_conflicts WHERE request_id = :requestId")
    abstract suspend fun conflict(requestId: String): SyncEventConflictEntity?

    @Upsert
    abstract suspend fun putConflict(row: SyncEventConflictEntity)

    /** Open = not settled (includes events proven different on the server). */
    @Query("SELECT * FROM sync_event_conflicts WHERE resolution IS NULL OR resolution = 'DIFFERENT_ON_SERVER' ORDER BY detected_at, request_id")
    abstract suspend fun openConflicts(): List<SyncEventConflictEntity>

    @Query("SELECT COUNT(*) FROM sync_event_conflicts WHERE resolution IS NULL")
    abstract suspend fun unresolvedCount(): Int

    @Query("SELECT COUNT(*) FROM sync_event_conflicts WHERE resolution = 'DIFFERENT_ON_SERVER'")
    abstract suspend fun differentCount(): Int

    @Query("SELECT COUNT(*) FROM sync_event_conflicts WHERE resolution = 'SAME_ON_SERVER'")
    abstract suspend fun sameOnServerCount(): Int

    @Query("SELECT request_id FROM sync_event_conflicts WHERE resolution IS NULL OR resolution = 'DIFFERENT_ON_SERVER'")
    abstract suspend fun openRequestIds(): List<String>

    /** JLPT outbox rows still waiting, minus those parked as conflicts (they would block the queue forever). */
    @Query(
        """
        SELECT * FROM synced_review_events
        WHERE uploaded_at IS NULL AND request_id NOT IN (
            SELECT request_id FROM sync_event_conflicts WHERE resolution IS NULL OR resolution = 'DIFFERENT_ON_SERVER')
        ORDER BY created_at LIMIT :limit
        """,
    )
    abstract suspend fun pendingJlptEvents(limit: Int): List<com.n3sensei.app.data.local.entity.SyncedReviewEventEntity>

    @Query("SELECT * FROM review_records WHERE id IN (:ids)")
    abstract suspend fun reviewRecords(ids: List<Long>): List<com.n3sensei.app.data.local.entity.ReviewRecordEntity>

    @Query("SELECT * FROM synced_review_events WHERE request_id IN (:ids)")
    abstract suspend fun jlptEvents(ids: List<String>): List<com.n3sensei.app.data.local.entity.SyncedReviewEventEntity>

    /** History rows up to the cursor that carry a UUID-shaped request id (sent or settled). */
    @Query("SELECT COUNT(*) FROM review_records WHERE id <= :cursor AND length(request_id) = 36 AND request_id NOT IN (SELECT w.request_id FROM review_session_slots w WHERE w.answer_origin = 'WEB')")
    abstract suspend fun historyUpTo(cursor: Long): Int

    @Query("SELECT COUNT(*) FROM sync_event_conflicts WHERE source = 'REVIEW_RECORD' AND (resolution IS NULL OR resolution = 'DIFFERENT_ON_SERVER')")
    abstract suspend fun openReviewRecordConflicts(): Int

    @Query("SELECT * FROM sync_event_conflicts WHERE resolution IS NULL OR resolution = 'DIFFERENT_ON_SERVER' ORDER BY detected_at DESC LIMIT :limit")
    abstract suspend fun latestOpen(limit: Int): List<SyncEventConflictEntity>

    /** JLPT outbox rows waiting to be sent; parked conflicts are reported separately, not as pending. */
    @Query(
        """
        SELECT COUNT(*) FROM synced_review_events
        WHERE uploaded_at IS NULL AND request_id NOT IN (
            SELECT request_id FROM sync_event_conflicts WHERE resolution IS NULL OR resolution = 'DIFFERENT_ON_SERVER')
        """,
    )
    abstract suspend fun pendingJlptCount(): Int
}
