package com.n3sensei.app.domain.repository

import com.n3sensei.app.domain.model.JlptKnowledge
import com.n3sensei.app.domain.model.JlptQuestion
import com.n3sensei.app.domain.model.JlptReviewItem
import com.n3sensei.app.domain.model.JlptMistakeDetail
import java.io.IOException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf

interface SyncRepository {
    fun isPaired(): Boolean
    fun serverUrl(): String
    /** Legacy manual pairing (`POST /sync/pair` + one-time key); kept for old Web versions. */
    suspend fun pair(serverUrl: String, pairingKey: String, deviceName: String): String
    /** QR v1: validates the scanned text, claims the session and marks it ready. */
    suspend fun startQrPairing(qrText: String, deviceName: String): QrPairingProgress
    /** Asks the server whether Web confirmed the code; stores the device credential once PAIRED. */
    suspend fun checkQrPairing(): QrPairingProgress
    /** Forgets the local pending QR session (the Web operator cancels or rejects it there). */
    suspend fun cancelQrPairing()
    /** A pending QR pairing that survived a process restart, if any. */
    fun pendingQrPairing(): QrPairingProgress?
    suspend fun pushReviews(): String
    suspend fun syncNow(): String
    /** Re-sends review events the server refused with 409 that are not proven different. */
    suspend fun retryConflicts(): String

    /** Pulls Web answers of synced review sessions (best effort, before a session is continued). */
    suspend fun refreshSessions() {}

    /** Learner saw the session slot conflicts: both answers stay as they are. Returns how many. */
    suspend fun acknowledgeSessionConflicts(): Int = 0

    /** Name this device was paired under (shown in Settings); empty when unknown. */
    fun deviceName(): String = ""

    /** Steps of the sync running now (or the last one), for the Settings progress list. */
    fun observeSyncRun(): Flow<SyncRun?> = flowOf(null)

    /**
     * Same server, new address (e.g. a new Cloudflare tunnel URL): the stored device credential is
     * checked against [newUrl] with a read-only device request and kept; nothing is re-paired or reset.
     */
    suspend fun changeServerUrl(newUrl: String): String = throw UnsupportedOperationException("Không hỗ trợ đổi URL máy chủ.")
    suspend fun disconnect()
    suspend fun status(): SyncStatus
    fun observeKnowledge(): Flow<List<JlptKnowledge>>
    fun observeMistakes(): Flow<List<JlptQuestion>>
    fun observeReviewItems(): Flow<List<JlptReviewItem>>
    fun observePendingEventCount(): Flow<Int>
    suspend fun mistakeDetail(question: JlptQuestion): JlptMistakeDetail
    suspend fun recordOfflineReview(item: JlptReviewItem, rating: String)
}

data class SyncStatus(
    val lastSuccessAtMillis: Long?,
    val downloadedCount: Long,
    val knowledgeCount: Int,
    val pendingEvents: Int,
    val lastError: String?,
    /** Android review history (vocabulary/kanji/grammar) waiting to be uploaded. */
    val pendingHistory: Int = 0,
    /** History rows the server cannot accept (e.g. restored without a UUID request id); never sent. */
    val skippedHistory: Int = 0,
    val progress: ProgressSyncStatus = ProgressSyncStatus(),
    val events: ReviewEventSyncStatus = ReviewEventSyncStatus(),
    val sessions: SessionSyncStatus = SessionSyncStatus(),
    /** The server refused this device's credential (HTTP 401/403) at the last attempt: pair again. */
    val credentialRejected: Boolean = false,
)

/** One run of "Đồng bộ ngay" (or the background sync), step by step. */
data class SyncRun(val steps: List<SyncStep>, val running: Boolean) {
    val failed: List<SyncStep> get() = steps.filter { it.state == SyncStepState.FAILED }
}

data class SyncStep(
    val name: String,
    val state: SyncStepState = SyncStepState.PENDING,
    /** Result text ("gửi 3 lượt ôn") or the error message. */
    val detail: String? = null,
    /** HTTP status of the failure, when the server answered. */
    val httpCode: Int? = null,
    /** Machine-readable server error code (e.g. `revision_conflict`), when present. */
    val errorCode: String? = null,
    /** Retrying later may succeed (network, 429, 5xx). */
    val retryable: Boolean = true,
)

enum class SyncStepState { PENDING, RUNNING, DONE, FAILED, SKIPPED }

/** Review-session continuity with Web (`/sync/learning-sessions`). */
data class SessionSyncStatus(
    /** Manifests, answers and pause/resume operations stored and not yet acknowledged. */
    val pendingOperations: Int = 0,
    /** Sessions waiting for their manifest (history/snapshot first, or offline). */
    val waitingUpload: Int = 0,
    val synced: Int = 0,
    /** Kept on this device only (too large, refused, or another queue under the same ID). */
    val localOnly: Int = 0,
    /** Slots another device answered differently, not yet acknowledged by the learner. */
    val slotConflicts: Int = 0,
    /** Answers given on Web and applied here. */
    val webAnswers: Int = 0,
    /** Slots whose server schedule differs from the local one (local kept). */
    val srsDivergent: Int = 0,
    val lastPullAtMillis: Long? = null,
    /** Latest problems, newest first: "code: message". */
    val problems: List<String> = emptyList(),
)

/** Review-event upload: what reached the server, what waits, what the server refused (HTTP 409). */
data class ReviewEventSyncStatus(
    /** History rows sent and acknowledged, or found identical on the server. */
    val synced: Int = 0,
    /** Refused, not yet explained: re-sent after a new pairing or "Thử lại". */
    val conflictsOpen: Int = 0,
    /** The server holds a different event under the same request_id: needs a decision, never re-sent. */
    val conflictsDifferent: Int = 0,
    /** Refused only because another pairing of this device sent the identical event earlier. */
    val sameOnServer: Int = 0,
    val latestConflicts: List<ConflictSummary> = emptyList(),
)

data class ConflictSummary(val maskedRequestId: String, val itemType: String, val reviewedAtMillis: Long, val proven: Boolean, val serverMessage: String?)

/** Learning-progress snapshot upload, reported apart from review history and content pull. */
data class ProgressSyncStatus(
    /** Snapshots stored on the device and not yet acknowledged. */
    val pendingSnapshots: Int = 0,
    val lastAckAtMillis: Long? = null,
    /** `applied`, `duplicate` or `stale`. */
    val lastAckStatus: String? = null,
    val lastAckSequence: Long? = null,
    val lastAckItems: Int? = null,
    val pendingError: String? = null,
    val pendingAttempts: Int = 0,
    /** Rows of the pending snapshot left out because the server schema rejects them. */
    val pendingExcluded: Int? = null,
)

/** Server session states of QR v1 (`sync_qr_status_valid`). */
enum class QrPairingStatus { CLAIMED, AWAITING_CONFIRMATION, PAIRED, EXPIRED, REJECTED, CANCELLED, FAILED;
    val terminal: Boolean get() = this != CLAIMED && this != AWAITING_CONFIRMATION
}

data class QrPairingProgress(
    val sessionId: String,
    val serverUrl: String,
    val deviceName: String,
    /** Six digits the human compares and types on Web; null once the session ended. */
    val confirmationCode: String?,
    val status: QrPairingStatus,
    val expiresAtMillis: Long,
)

/** A non-2xx answer. [detail] is FastAPI's `detail` text when it is a plain string (never a secret). */
class SyncHttpException(
    val code: Int,
    val detail: String?,
    val retryAfterSeconds: Long? = null,
    /** Machine-readable `error.code` of the response (e.g. `revision_conflict`), when present. */
    val errorCode: String? = null,
    /** `error.details.current_revision` of a 409, when present. */
    val currentRevision: Int? = null,
) :
    IOException("Sync API trả HTTP $code" + (detail?.let { ": $it" } ?: "") + ".") {
    /** Rate limit and server errors may succeed later; anything else will not. */
    val temporary: Boolean get() = code == 429 || code >= 500
}
