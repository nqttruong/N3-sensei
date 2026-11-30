package com.n3sensei.app.domain.forecast

import com.n3sensei.app.domain.session.InProgressSession
import com.n3sensei.app.domain.session.NewSession
import com.n3sensei.app.domain.session.SessionManifest
import com.n3sensei.app.domain.session.SlotOutcome
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import java.time.Instant

/** A scheduled review session as it was planned and how far it got (REAL). */
data class ReviewSessionSummary(
    val id: String,
    val startedAt: Instant,
    val lastActivityAt: Instant,
    val planned: Int,
    val answered: Int,
    val finished: Boolean,
    /** Level code of the session ("N2"); null: started before levels existed (an N3 session). */
    val jlptLevel: String? = null,
) {
    val completion: Float get() = if (planned == 0) 0f else answered.toFloat() / planned
}

/** Records review sessions for the dashboard history. */
interface ReviewSessionRepository {
    suspend fun start(id: String, planned: Int, at: Instant)

    /** Sets (not increments) the number of answered cards, so repeated calls are harmless. */
    suspend fun updateAnswered(id: String, answered: Int, at: Instant)

    suspend fun finish(id: String, at: Instant)

    fun observeRecent(limit: Int): Flow<List<ReviewSessionSummary>>

    // ---- Session continuity (Room v19). Defaults keep history-only implementations working. ----

    /**
     * Stores the session and its whole frozen queue in one transaction, before the first card is
     * shown. Returns false when only the history row could be kept (no resumable queue).
     */
    suspend fun startWithQueue(session: NewSession): Boolean {
        start(session.id, session.slots.size, session.startedAt)
        return false
    }

    /** Latest ACTIVE session of the scope with a pending slot (after repairing interrupted answers). */
    suspend fun findResumable(scopeKey: String): SessionManifest? = null

    suspend fun manifest(id: String): SessionManifest? = null

    /**
     * [manifest] of a session about to be continued, after settling what its frozen queue can no
     * longer ask: answers already recorded, and items now owned by another content pack or at
     * another JLPT level than the session's (marked unavailable in place).
     */
    suspend fun prepareResume(id: String): SessionManifest? = manifest(id)

    /**
     * Settles one slot after its answer: ANSWERED only if the review record with the slot's request
     * ID exists, SKIPPED_LIMIT or UNAVAILABLE otherwise. Returns the updated session.
     */
    suspend fun settleSlot(sessionId: String, position: Int, outcome: SlotOutcome, at: Instant): SessionManifest? = null

    /** Pauses (keeps the queue; queued for the server when the session syncs). */
    suspend fun pause(id: String, at: Instant) {}

    suspend fun resume(id: String, at: Instant) {}

    fun observeInProgress(limit: Int): Flow<List<InProgressSession>> = flowOf(emptyList())
}
