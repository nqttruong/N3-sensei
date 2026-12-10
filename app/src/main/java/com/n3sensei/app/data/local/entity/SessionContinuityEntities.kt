package com.n3sensei.app.data.local.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.n3sensei.app.domain.model.ItemType

/**
 * One frozen position of a review session (v19). Position, item, slot ID, request ID and content
 * pin never change after insert; [outcome] is set once. ANSWERED is written only when the review
 * record with [requestId] exists (same transaction as the record, or a reconciliation that checks
 * it), so an answered slot always has its event.
 */
@Entity(
    tableName = "review_session_slots",
    primaryKeys = ["session_id", "position"],
    indices = [
        Index(value = ["slot_id"], unique = true),
        Index(value = ["request_id"], unique = true),
        Index(value = ["item_type", "item_id"]),
    ],
)
data class ReviewSessionSlotEntity(
    @ColumnInfo(name = "session_id") val sessionId: String,
    val position: Int,
    @ColumnInfo(name = "slot_id") val slotId: String,
    @ColumnInfo(name = "request_id") val requestId: String,
    @ColumnInfo(name = "item_type") val itemType: ItemType,
    @ColumnInfo(name = "item_id") val itemId: String,
    /** Content-pack ID of the item (contract `source_pack_id`). */
    @ColumnInfo(name = "source_pack_id") val sourcePackId: String,
    /** SHA-256 of the item's source record when the session started (contract `content_hash`). */
    @ColumnInfo(name = "content_hash") val contentHash: String,
    /** DUE, NEW or FORGOTTEN. */
    val reason: String,
    /** PENDING, ANSWERED, SKIPPED_LIMIT or UNAVAILABLE. */
    @ColumnInfo(defaultValue = "PENDING") val outcome: String = "PENDING",
    /** ANDROID or WEB once answered. */
    @ColumnInfo(name = "answer_origin") val answerOrigin: String? = null,
    @ColumnInfo(name = "answered_at") val answeredAt: Long? = null,
    /** Slot status written into the uploaded manifest (null until the manifest is built). */
    @ColumnInfo(name = "manifest_status") val manifestStatus: String? = null,
    /** Last server slot status seen (`pending`, `answered`, `skipped_limit`, `unavailable`). */
    @ColumnInfo(name = "server_status") val serverStatus: String? = null,
    @ColumnInfo(name = "server_reason") val serverReason: String? = null,
    /** Upload of this slot's Android answer: PENDING, ACKED, CONFLICT, NOT_SENDABLE or RESOLVED. */
    @ColumnInfo(name = "answer_sync") val answerSync: String? = null,
    /** Another device's answer won this slot; the local answer and its SRS effect are kept. */
    @ColumnInfo(defaultValue = "0") val conflict: Boolean = false,
    /** The winning answer on the server, when it differs from the local one. */
    @ColumnInfo(name = "server_rating") val serverRating: String? = null,
    @ColumnInfo(name = "server_answered_at") val serverAnsweredAt: Long? = null,
    /** Schedule the server computed for this answer (its shared projection), for comparison. */
    @ColumnInfo(name = "server_due_at") val serverDueAt: Long? = null,
    @ColumnInfo(name = "server_interval_minutes") val serverIntervalMinutes: Long? = null,
    /** The server's schedule differs from the local one; local SRS is never overwritten. */
    @ColumnInfo(name = "srs_divergent", defaultValue = "0") val srsDivergent: Boolean = false,
)

/**
 * Pending session operation for `/sync/learning-sessions` (v19). A row is written before the
 * request and kept after the answer (ACKED, CONFLICT or REJECTED), never deleted. [payloadJson] is
 * fixed: retries send the same operation ID and payload; only `expected_revision`, a concurrency
 * token outside the server's payload hash, is filled in at send time.
 *
 * Retained table (2026-12-10): sync was removed; nothing writes this table any more, its rows stay.
 */
@Entity(
    tableName = "session_sync_outbox",
    indices = [Index("session_id"), Index("state")],
)
data class SessionSyncOutboxEntity(
    @PrimaryKey @ColumnInfo(name = "operation_id") val operationId: String,
    @ColumnInfo(name = "session_id") val sessionId: String,
    /** MANIFEST, ANSWER, PAUSE or RESUME. */
    val kind: String,
    val position: Int? = null,
    @ColumnInfo(name = "payload_json") val payloadJson: String,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    /** PENDING, ACKED, CONFLICT or REJECTED. */
    @ColumnInfo(defaultValue = "PENDING") val state: String = "PENDING",
    @ColumnInfo(name = "attempt_count", defaultValue = "0") val attemptCount: Int = 0,
    @ColumnInfo(name = "last_attempt_at") val lastAttemptAt: Long? = null,
    /** Server error code (`revision_conflict`, `slot_conflict`…) or a client code. */
    @ColumnInfo(name = "error_code") val errorCode: String? = null,
    @ColumnInfo(name = "last_error") val lastError: String? = null,
    @ColumnInfo(name = "acked_at") val ackedAt: Long? = null,
) {
    companion object {
        const val MANIFEST = "MANIFEST"
        const val ANSWER = "ANSWER"
        const val PAUSE = "PAUSE"
        const val RESUME = "RESUME"
        const val PENDING = "PENDING"
        const val ACKED = "ACKED"
        const val CONFLICT = "CONFLICT"
        const val REJECTED = "REJECTED"
    }
}

/** Cursor of `GET /sync/learning-sessions/changes`, per server. Retained table (2026-12-10), unused since sync was removed. */
@Entity(tableName = "session_sync_cursor")
data class SessionSyncCursorEntity(
    @PrimaryKey val server: String,
    val cursor: Long,
    @ColumnInfo(name = "pulled_at") val pulledAt: Long,
)
