package com.n3sensei.app.data.local.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

// Retained tables (2026-12-10): sync with JLPT AI Review was removed from the app. These entities
// stay declared in N3Database so the tables and their rows are kept (no table is dropped, no
// migration); no DAO reads or writes them any more.

/**
 * One learning-progress snapshot waiting for `POST /api/v1/sync/learning-progress/snapshots`
 * (JLPT AI Review `docs/android-learning-progress-sync.md`).
 *
 * [payloadJson] is the exact request body: a retry sends the same bytes, the same [snapshotId] and
 * the same [clientSequence]. The row is deleted only after the server acknowledges this ID and
 * sequence with `applied`, `duplicate` or `stale`.
 */
@Entity(
    tableName = "sync_progress_outbox",
    indices = [Index(value = ["client_sequence"], unique = true)],
)
data class SyncProgressOutboxEntity(
    @PrimaryKey @ColumnInfo(name = "snapshot_id") val snapshotId: String,
    @ColumnInfo(name = "client_sequence") val clientSequence: Long,
    @ColumnInfo(name = "generated_at") val generatedAt: Long,
    @ColumnInfo(name = "payload_json") val payloadJson: String,
    /** SHA-256 of items + sessions only: tells whether Room changed since the last acknowledged snapshot. */
    val fingerprint: String,
    @ColumnInfo(name = "item_count") val itemCount: Int,
    @ColumnInfo(name = "session_count") val sessionCount: Int,
    /** Room rows left out because the server schema would reject them (never altered to fit). */
    @ColumnInfo(name = "excluded_count") val excludedCount: Int,
    @ColumnInfo(name = "attempt_count") val attemptCount: Int = 0,
    @ColumnInfo(name = "last_error") val lastError: String? = null,
)

/** Single row ([ID]): the device-local sequence allocator and the last acknowledgement. */
@Entity(tableName = "sync_progress_state")
data class SyncProgressStateEntity(
    @PrimaryKey val id: Int = ID,
    /** Highest sequence ever allocated; only grows, never reused even after the outbox row is gone. */
    @ColumnInfo(name = "last_sequence") val lastSequence: Long = 0,
    @ColumnInfo(name = "acked_snapshot_id") val ackedSnapshotId: String? = null,
    @ColumnInfo(name = "acked_sequence") val ackedSequence: Long? = null,
    /** `applied`, `duplicate` or `stale`. */
    @ColumnInfo(name = "acked_status") val ackedStatus: String? = null,
    @ColumnInfo(name = "acked_items") val ackedItems: Int? = null,
    @ColumnInfo(name = "acked_at") val ackedAt: Long? = null,
    /** Fingerprint of the last acknowledged snapshot on the current server; null forces a new one. */
    @ColumnInfo(name = "acked_fingerprint") val ackedFingerprint: String? = null,
) {
    companion object { const val ID = 1 }
}
