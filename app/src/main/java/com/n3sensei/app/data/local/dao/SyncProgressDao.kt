package com.n3sensei.app.data.local.dao

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import com.n3sensei.app.data.local.entity.ReviewSessionEntity
import com.n3sensei.app.data.local.entity.SyncProgressOutboxEntity
import com.n3sensei.app.data.local.entity.SyncProgressStateEntity
import com.n3sensei.app.domain.model.ItemType
import com.n3sensei.app.domain.model.ProgressState

/** A `learning_progress` row plus the stable lesson ID of its content item (null if none, e.g. a user word). */
data class ProgressSnapshotRow(
    @ColumnInfo(name = "item_type") val itemType: ItemType,
    @ColumnInfo(name = "item_id") val itemId: String,
    @ColumnInfo(name = "lesson_id") val lessonId: String?,
    val state: ProgressState,
    @ColumnInfo(name = "step_index") val stepIndex: Int,
    @ColumnInfo(name = "interval_minutes") val intervalMinutes: Long,
    @ColumnInfo(name = "due_at") val dueAt: Long?,
    @ColumnInfo(name = "last_reviewed_at") val lastReviewedAt: Long?,
    @ColumnInfo(name = "review_count") val reviewCount: Int,
    @ColumnInfo(name = "lapse_count") val lapseCount: Int,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
)

/**
 * Snapshot outbox and the review-history request-id backfill. Learner tables are only read, except request_id.
 * Progress of items at an offline-only level (N2) is not part of the snapshot.
 */
@Dao
abstract class SyncProgressDao {
    @Query(
        """
        SELECT p.item_type, p.item_id, COALESCE(v.lesson_id, k.lesson_id, g.lesson_id) AS lesson_id,
               p.state, p.step_index, p.interval_minutes, p.due_at, p.last_reviewed_at,
               p.review_count, p.lapse_count, p.created_at, p.updated_at
        FROM learning_progress p
        LEFT JOIN vocabulary v ON p.item_type = 'VOCABULARY' AND v.id = p.item_id
        LEFT JOIN kanji k ON p.item_type = 'KANJI' AND k.id = p.item_id
        LEFT JOIN grammar g ON p.item_type = 'GRAMMAR' AND g.id = p.item_id
        LEFT JOIN lessons l ON l.id = COALESCE(v.lesson_id, k.lesson_id, g.lesson_id)
        WHERE l.jlpt_level IS NULL OR l.jlpt_level NOT IN $OFFLINE_ONLY_LEVELS
        ORDER BY p.item_type, p.item_id
        """,
    )
    abstract suspend fun progressRows(): List<ProgressSnapshotRow>

    /** Sessions of the snapshot: those built for an offline-only level (N2) stay on this device. */
    @Query("SELECT * FROM review_sessions s WHERE $SESSION_MAY_SYNC ORDER BY started_at DESC, id")
    abstract suspend fun sessions(): List<ReviewSessionEntity>

    @Query("SELECT * FROM sync_progress_state WHERE id = 1")
    abstract suspend fun state(): SyncProgressStateEntity?

    @Upsert
    abstract suspend fun putState(state: SyncProgressStateEntity)

    @Query("SELECT * FROM sync_progress_outbox ORDER BY client_sequence LIMIT 1")
    abstract suspend fun oldestPending(): SyncProgressOutboxEntity?

    @Query("SELECT COUNT(*) FROM sync_progress_outbox")
    abstract suspend fun pendingCount(): Int

    @Insert(onConflict = OnConflictStrategy.ABORT)
    abstract suspend fun insertOutbox(row: SyncProgressOutboxEntity)

    @Query("UPDATE sync_progress_outbox SET attempt_count = attempt_count + 1, last_error = :error WHERE snapshot_id = :snapshotId")
    abstract suspend fun recordFailure(snapshotId: String, error: String?)

    @Query("DELETE FROM sync_progress_outbox WHERE snapshot_id = :snapshotId")
    abstract suspend fun deleteOutbox(snapshotId: String)

    /** Allocates the next sequence and stores the snapshot in one transaction: a sequence is never handed out twice. */
    @Transaction
    open suspend fun enqueue(build: (sequence: Long) -> SyncProgressOutboxEntity): SyncProgressOutboxEntity {
        val state = state() ?: SyncProgressStateEntity()
        val next = state.lastSequence + 1
        val row = build(next)
        check(row.clientSequence == next)
        putState(state.copy(lastSequence = next))
        insertOutbox(row)
        return row
    }

    /** Records the acknowledgement and removes the outbox row together. */
    @Transaction
    open suspend fun acknowledge(row: SyncProgressOutboxEntity, status: String, acceptedItems: Int, at: Long) {
        val state = state() ?: SyncProgressStateEntity(lastSequence = row.clientSequence)
        putState(state.copy(ackedSnapshotId = row.snapshotId, ackedSequence = row.clientSequence, ackedStatus = status,
            ackedItems = acceptedItems, ackedAt = at, ackedFingerprint = row.fingerprint))
        deleteOutbox(row.snapshotId)
    }

    /** A new server has none of this device's progress: forget what the old one acknowledged (sequence keeps growing). */
    @Query("UPDATE sync_progress_state SET acked_fingerprint = NULL, acked_snapshot_id = NULL, acked_sequence = NULL, acked_status = NULL, acked_items = NULL, acked_at = NULL WHERE id = 1")
    abstract suspend fun forgetAcknowledgement()

    @Query("SELECT COUNT(*) FROM review_records WHERE request_id IS NULL")
    abstract suspend fun countWithoutRequestId(): Int

    @Query("SELECT id FROM review_records WHERE request_id IS NULL ORDER BY id")
    abstract suspend fun recordsWithoutRequestId(): List<Long>

    @Query("UPDATE review_records SET request_id = :requestId WHERE id = :id AND request_id IS NULL")
    abstract suspend fun assignRequestId(id: Long, requestId: String): Int

    /**
     * Gives every legacy review row (written before database v3) a random UUID request id, stored
     * once: later runs and retries reuse it. Only `request_id` changes; item, time and rating stay.
     * Returns the IDs that received one.
     */
    @Transaction
    open suspend fun backfillRequestIds(newId: () -> String): List<Long> {
        val ids = recordsWithoutRequestId()
        return ids.filter { assignRequestId(it, newId()) == 1 }
    }
}
