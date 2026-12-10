package com.n3sensei.app.domain.session

import com.n3sensei.app.domain.model.ItemRef
import com.n3sensei.app.domain.model.ItemType
import com.n3sensei.app.domain.model.JlptLevel
import com.n3sensei.app.domain.srs.ReviewMode
import com.n3sensei.app.domain.srs.ReviewScope
import java.time.Instant

/**
 * A review session whose queue is frozen when it starts (Room v19, `review_session_slots`), so it
 * can be resumed on this device after the app is closed. (Sessions of older versions could also
 * be continued on JLPT AI Review Web; that sync was removed on 2026-12-10, their data is kept.)
 *
 * Positions, items and request IDs never change after the start. Only each slot's outcome moves
 * from [SlotOutcome.PENDING] to a final value; an answered slot always has its review record.
 */
data class SessionManifest(
    val id: String,
    val scopeKey: String,
    val startedAt: Instant,
    /** Ladder and zone frozen at the start; every answer in the session is scheduled with them. */
    val ladder: String,
    val timeZone: String,
    val slots: List<SessionSlot>,
    val status: SessionStatus = SessionStatus.ACTIVE,
    val syncState: SessionSyncState = SessionSyncState.PENDING_UPLOAD,
    /** Last server revision seen; 0 before the manifest is accepted. */
    val revision: Int = 0,
    /** Server status (`active`, `paused`, `completed`) as last seen; null before upload. */
    val remoteStatus: String? = null,
    val lastActivityAt: Instant = startedAt,
    val syncError: String? = null,
    /**
     * JLPT level the queue was built for, frozen at the start (Room v20 `review_sessions.jlpt_level`);
     * null: a session from before levels (every level). Switching the study level never changes it.
     */
    val jlptLevel: String? = null,
) {
    val total: Int get() = slots.size
    val answered: Int get() = slots.count { it.outcome == SlotOutcome.ANSWERED }
    val pending: List<SessionSlot> get() = slots.filter { it.outcome == SlotOutcome.PENDING }
    val answeredOnWeb: Int get() = slots.count { it.answerOrigin == AnswerOrigin.WEB }
    val conflicts: Int get() = slots.count { it.conflict }
    val completedOnWeb: Boolean get() = status == SessionStatus.COMPLETED && remoteStatus == "completed" && answeredOnWeb > 0
    val resumable: Boolean get() = status != SessionStatus.COMPLETED && pending.isNotEmpty()
}

data class SessionSlot(
    val position: Int,
    val slotId: String,
    /** Request ID of the one answer this slot may have, chosen at the start. */
    val requestId: String,
    val item: ItemRef,
    val reason: SlotReason,
    val outcome: SlotOutcome = SlotOutcome.PENDING,
    val answerOrigin: AnswerOrigin? = null,
    /** Another device answered this slot differently; the local answer is kept and shown. */
    val conflict: Boolean = false,
)

enum class SlotReason { DUE, NEW, FORGOTTEN }

/** Matches the contract's slot resolution (`pending`, `answered`, `skipped_limit`, `unavailable`). */
enum class SlotOutcome { PENDING, ANSWERED, SKIPPED_LIMIT, UNAVAILABLE }

enum class AnswerOrigin { ANDROID, WEB }

/** Local lifecycle. LEGACY rows (before v19) have no queue and are never resumable. */
enum class SessionStatus { ACTIVE, PAUSED, COMPLETED }

enum class SessionSyncState {
    /** Not syncable (no pairing at start, over 500 slots, non-UUID IDs…); still resumable on this device. */
    LOCAL_ONLY,
    /** Waiting for its manifest to be accepted by the server. */
    PENDING_UPLOAD,
    SYNCED,
    /** The server holds another queue under this ID; local copy kept, continued on this device only. */
    CONFLICT,
    /** The server refused it for good (422/404/403); local copy kept. */
    REJECTED,
}

/**
 * Stable key of a review scope ("SCHEDULED:ALL", "DUE_ONLY:KANJI", "SCHEDULED:ALL:N2"): a session
 * resumes only in its own scope. Without a level the key is the one used before levels existed.
 */
val ReviewScope.key: String get() = "${mode.name}:${type?.name ?: "ALL"}" + (level?.let { ":${it.code}" } ?: "")

fun reviewScopeOf(key: String): ReviewScope? {
    val parts = key.split(':').takeIf { it.size == 2 || it.size == 3 } ?: return null
    val (mode, type) = parts
    return ReviewScope(
        type = if (type == "ALL") null else ItemType.entries.firstOrNull { it.name == type } ?: return null,
        mode = ReviewMode.entries.firstOrNull { it.name == mode } ?: return null,
        level = if (parts.size == 3) JlptLevel.fromCode(parts[2]) ?: return null else null,
    )
}

/** A new session's queue, before it is stored. Positions are 0-based and contiguous. */
data class NewSessionSlot(val item: ItemRef, val reason: SlotReason, val requestId: String)

class NewSession(
    val id: String,
    val scopeKey: String,
    val startedAt: Instant,
    val ladder: String,
    val timeZone: String,
    val slots: List<NewSessionSlot>,
    /** Slot IDs (one per slot, same order). */
    val slotIds: List<String>,
    /** JLPT level code the queue was limited to; null: every level. */
    val jlptLevel: String? = null,
) {
    init {
        require(slots.size == slotIds.size) { "One slot ID per slot" }
        require(slots.map { it.item }.toSet().size == slots.size) { "A session cannot repeat an item" }
    }
}

/** A session that can still be continued (Review screen card). */
data class InProgressSession(
    val id: String,
    val scopeKey: String?,
    val status: SessionStatus,
    val startedAt: Instant,
    val lastActivityAt: Instant,
    val total: Int,
    val answered: Int,
    val answeredOnWeb: Int,
    val conflicts: Int,
    val syncState: SessionSyncState,
    val remoteStatus: String?,
)
