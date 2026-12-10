package com.n3sensei.app.data.local.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

// Retained tables (2026-12-10): sync with JLPT AI Review was removed from the app. These entities
// stay declared in N3Database so the tables and their rows are kept (no table is dropped, no
// migration); no DAO reads or writes them any more.

/**
 * A review event `POST /sync/push` refused with HTTP 409 ("request_id đã được dùng cho sự kiện khác").
 * The local event (review_records row or JLPT outbox row) is never changed, re-identified or deleted;
 * this row only remembers that the server refused it, why, and how it was later settled.
 *
 * Backend rule (`router.py` push): request_id is unique server-wide, and an existing event matches
 * only if it came from the **same paired device** with identical fields.
 */
@Entity(tableName = "sync_event_conflicts", indices = [Index("resolution")])
data class SyncEventConflictEntity(
    @PrimaryKey @ColumnInfo(name = "request_id") val requestId: String,
    /** [SOURCE_REVIEW_RECORD] or [SOURCE_JLPT_EVENT]. */
    val source: String,
    /** review_records.id, or the JLPT outbox request id. */
    @ColumnInfo(name = "local_id") val localId: String,
    @ColumnInfo(name = "item_type") val itemType: String,
    @ColumnInfo(name = "reviewed_at") val reviewedAt: Long,
    /** SHA-256 of the fields the server compares; never the payload itself. */
    @ColumnInfo(name = "payload_fingerprint") val payloadFingerprint: String,
    @ColumnInfo(name = "server_message") val serverMessage: String?,
    /** Paired device the refusal was received on (server ID, not a secret). */
    @ColumnInfo(name = "device_id") val deviceId: String?,
    /** Short hash of the device credential at the last attempt: a new pairing allows one more try. */
    @ColumnInfo(name = "credential_tag") val credentialTag: String?,
    @ColumnInfo(name = "detected_at") val detectedAt: Long,
    @ColumnInfo(name = "last_attempt_at") val lastAttemptAt: Long,
    @ColumnInfo(name = "attempt_count") val attemptCount: Int,
    /** Null while open; [RESOLVED_SAME_ON_SERVER], [RESOLVED_ACCEPTED] or [CONFIRMED_DIFFERENT]. */
    val resolution: String? = null,
    @ColumnInfo(name = "resolved_at") val resolvedAt: Long? = null,
) {
    companion object {
        const val SOURCE_REVIEW_RECORD = "REVIEW_RECORD"
        const val SOURCE_JLPT_EVENT = "JLPT_EVENT"
        /** The server's change feed holds an event with this request_id and identical fields. */
        const val RESOLVED_SAME_ON_SERVER = "SAME_ON_SERVER"
        /** A later attempt was accepted (or acknowledged as duplicate). */
        const val RESOLVED_ACCEPTED = "ACCEPTED"
        /** The server holds a different event under this request_id: needs a human / backend decision. */
        const val CONFIRMED_DIFFERENT = "DIFFERENT_ON_SERVER"
    }
}

/** Fingerprint of each `android_review_event` the server publishes in `/sync/changes` (any device). */
@Entity(tableName = "server_review_events")
data class ServerReviewEventEntity(
    @PrimaryKey @ColumnInfo(name = "request_id") val requestId: String,
    @ColumnInfo(name = "payload_fingerprint") val payloadFingerprint: String,
    @ColumnInfo(name = "updated_cursor") val updatedCursor: Long,
)
