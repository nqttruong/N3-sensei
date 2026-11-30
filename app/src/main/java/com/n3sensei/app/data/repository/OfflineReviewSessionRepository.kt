package com.n3sensei.app.data.repository

import com.n3sensei.app.data.local.dao.OFFLINE_ONLY_LEVEL_CODES
import androidx.room.withTransaction
import com.n3sensei.app.data.local.N3Database
import com.n3sensei.app.data.local.dao.InProgressSessionRow
import com.n3sensei.app.data.local.dao.ReviewSessionDao
import com.n3sensei.app.data.local.dao.SessionContinuityDao
import com.n3sensei.app.data.local.entity.ReviewSessionEntity
import com.n3sensei.app.data.local.entity.ReviewSessionSlotEntity
import com.n3sensei.app.data.local.entity.SessionSyncOutboxEntity
import com.n3sensei.app.domain.forecast.ReviewSessionRepository
import com.n3sensei.app.domain.forecast.ReviewSessionSummary
import com.n3sensei.app.domain.model.ItemRef
import com.n3sensei.app.domain.model.ItemType
import com.n3sensei.app.domain.session.AnswerOrigin
import com.n3sensei.app.domain.session.InProgressSession
import com.n3sensei.app.domain.session.NewSession
import com.n3sensei.app.domain.session.SessionManifest
import com.n3sensei.app.domain.session.SessionSlot
import com.n3sensei.app.domain.session.SessionStatus
import com.n3sensei.app.domain.session.SessionSyncState
import com.n3sensei.app.domain.session.SlotOutcome
import com.n3sensei.app.domain.session.SlotReason
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import org.json.JSONObject
import java.time.Instant
import java.util.UUID

/** Content pin of an item: pack ID and content hash (see `data/sync/ContentPins`). */
fun interface ContentPinResolver {
    fun pin(type: ItemType, id: String): Pair<String, String>
}

class OfflineReviewSessionRepository(
    private val dao: ReviewSessionDao,
    private val continuity: SessionContinuityDao? = null,
    private val database: N3Database? = null,
    private val pins: ContentPinResolver? = null,
    private val newId: () -> String = { UUID.randomUUID().toString() },
) : ReviewSessionRepository {

    override suspend fun start(id: String, planned: Int, at: Instant) =
        dao.insert(ReviewSessionEntity(id, at.toEpochMilli(), at.toEpochMilli(), planned, 0, finished = false))

    override suspend fun updateAnswered(id: String, answered: Int, at: Instant) =
        dao.updateAnswered(id, answered, at.toEpochMilli())

    override suspend fun finish(id: String, at: Instant) = dao.finish(id, at.toEpochMilli())

    override fun observeRecent(limit: Int): Flow<List<ReviewSessionSummary>> =
        dao.observeRecent(limit).map { rows ->
            rows.map {
                ReviewSessionSummary(it.id, Instant.ofEpochMilli(it.startedAt), Instant.ofEpochMilli(it.lastActivityAt), it.planned, it.answered, it.finished, it.jlptLevel)
            }
        }

    override suspend fun startWithQueue(session: NewSession): Boolean {
        val store = continuity ?: return super.startWithQueue(session)
        val at = session.startedAt.toEpochMilli()
        val slots = session.slots.mapIndexed { position, slot ->
            val (packId, hash) = pins?.pin(slot.item.type, slot.item.id) ?: ("android-local" to "0".repeat(64))
            ReviewSessionSlotEntity(
                sessionId = session.id, position = position, slotId = session.slotIds[position], requestId = slot.requestId,
                itemType = slot.item.type, itemId = slot.item.id, sourcePackId = packId, contentHash = hash, reason = slot.reason.name,
            )
        }
        val syncable = syncable(session)
        store.createSession(
            ReviewSessionEntity(
                session.id, at, at, planned = slots.size, answered = 0, finished = false,
                scopeKey = session.scopeKey, status = SessionStatus.ACTIVE.name, ladder = session.ladder, timeZone = session.timeZone,
                syncState = if (syncable == null) SessionSyncState.PENDING_UPLOAD.name else SessionSyncState.LOCAL_ONLY.name,
                syncError = syncable, jlptLevel = session.jlptLevel,
            ),
            slots,
        )
        return true
    }

    override suspend fun findResumable(scopeKey: String): SessionManifest? {
        val store = continuity ?: return null
        val row = store.resumable(scopeKey) ?: return null
        repair(row.id)
        return manifest(row.id)?.takeIf { it.resumable }
    }

    override suspend fun prepareResume(id: String): SessionManifest? {
        repair(id)
        return manifest(id)
    }

    override suspend fun manifest(id: String): SessionManifest? {
        val store = continuity ?: return null
        val row = store.session(id)?.takeIf { it.status != ReviewSessionEntity.STATUS_LEGACY } ?: return null
        return row.toManifest(store.slots(id))
    }

    override suspend fun settleSlot(sessionId: String, position: Int, outcome: SlotOutcome, at: Instant): SessionManifest? {
        val store = continuity ?: return null
        when (outcome) {
            SlotOutcome.ANSWERED -> store.markAnswered(sessionId, position, AnswerOrigin.ANDROID.name, at.toEpochMilli())
            SlotOutcome.SKIPPED_LIMIT, SlotOutcome.UNAVAILABLE -> store.markOutcome(sessionId, position, outcome.name)
            SlotOutcome.PENDING -> Unit
        }
        store.refreshCounters(sessionId, at.toEpochMilli())
        return manifest(sessionId)
    }

    override suspend fun pause(id: String, at: Instant) = changeStatus(id, SessionStatus.PAUSED, at)

    override suspend fun resume(id: String, at: Instant) = changeStatus(id, SessionStatus.ACTIVE, at)

    /** Status change and its server operation in one transaction (the operation waits for the manifest). */
    private suspend fun changeStatus(id: String, status: SessionStatus, at: Instant) {
        val store = continuity ?: return
        val write: suspend () -> Unit = {
            val row = store.session(id)
            if (row != null && row.status != status.name && store.setStatus(id, status.name, at.toEpochMilli()) > 0 &&
                row.syncState in setOf(SessionSyncState.PENDING_UPLOAD.name, SessionSyncState.SYNCED.name)
            ) {
                val kind = if (status == SessionStatus.PAUSED) SessionSyncOutboxEntity.PAUSE else SessionSyncOutboxEntity.RESUME
                store.insertOperation(
                    SessionSyncOutboxEntity(newId(), id, kind, payloadJson = JSONObject().put("status", status.name.lowercase()).toString(), createdAt = at.toEpochMilli()),
                )
            }
        }
        database?.withTransaction { write() } ?: write()
    }

    override fun observeInProgress(limit: Int): Flow<List<InProgressSession>> {
        val store = continuity ?: return super.observeInProgress(limit)
        return store.observeInProgress(limit).map { rows -> rows.map { it.toDomain() } }
    }

    /**
     * A stop between an answer and its slot update leaves a pending slot whose record exists: settle
     * it. A pending item whose ID now belongs to another pack, or whose lesson moved to another level
     * than the session's, is not the content the slot was planned for: it becomes unavailable.
     */
    private suspend fun repair(id: String) {
        val store = continuity ?: return
        val settled = store.reconcileAnswered(id) + store.markReassignedUnavailable(id)
        if (settled > 0) store.refreshCounters(id, System.currentTimeMillis())
    }

    companion object {
        const val MAX_SYNC_SLOTS = 500
        private val UUID_TEXT = Regex("^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$")
        private val REGION_ZONE = Regex("^(UTC|[A-Za-z_]+(/[A-Za-z0-9_+\\-]+)+)$")

        /** Null when the session fits contract `learning-session-sync/1`; otherwise why it stays on this device. */
        internal fun syncable(session: NewSession): String? = when {
            session.jlptLevel in OFFLINE_ONLY_LEVEL_CODES -> "Phiên ${session.jlptLevel} chỉ học offline trên thiết bị này, không đồng bộ."
            session.slots.isEmpty() -> "Phiên không có thẻ."
            session.slots.size > MAX_SYNC_SLOTS -> "Phiên có ${session.slots.size} thẻ, vượt giới hạn $MAX_SYNC_SLOTS của máy chủ."
            !UUID_TEXT.matches(session.id) || session.slotIds.any { !UUID_TEXT.matches(it) } || session.slots.any { !UUID_TEXT.matches(it.requestId) } ->
                "Mã phiên/thẻ không phải UUID."
            !REGION_ZONE.matches(session.timeZone) -> "Múi giờ ${session.timeZone} không phải tên IANA."
            else -> null
        }

        internal fun ReviewSessionEntity.toManifest(slots: List<ReviewSessionSlotEntity>) = SessionManifest(
            id = id,
            scopeKey = scopeKey.orEmpty(),
            startedAt = Instant.ofEpochMilli(startedAt),
            ladder = ladder.orEmpty(),
            timeZone = timeZone.orEmpty(),
            slots = slots.map { it.toDomain() },
            status = SessionStatus.entries.firstOrNull { it.name == status } ?: SessionStatus.COMPLETED,
            syncState = SessionSyncState.entries.firstOrNull { it.name == syncState } ?: SessionSyncState.LOCAL_ONLY,
            revision = revision,
            remoteStatus = remoteStatus,
            lastActivityAt = Instant.ofEpochMilli(lastActivityAt),
            syncError = syncError,
            jlptLevel = jlptLevel,
        )

        private fun ReviewSessionSlotEntity.toDomain() = SessionSlot(
            position = position, slotId = slotId, requestId = requestId, item = ItemRef(itemType, itemId),
            reason = SlotReason.entries.firstOrNull { it.name == reason } ?: SlotReason.DUE,
            outcome = SlotOutcome.entries.firstOrNull { it.name == outcome } ?: SlotOutcome.PENDING,
            answerOrigin = AnswerOrigin.entries.firstOrNull { it.name == answerOrigin },
            conflict = conflict,
        )

        private fun InProgressSessionRow.toDomain() = InProgressSession(
            id = id, scopeKey = scopeKey,
            status = SessionStatus.entries.firstOrNull { it.name == status } ?: SessionStatus.ACTIVE,
            startedAt = Instant.ofEpochMilli(startedAt), lastActivityAt = Instant.ofEpochMilli(lastActivityAt),
            total = total, answered = answered, answeredOnWeb = webAnswered, conflicts = conflicts,
            syncState = SessionSyncState.entries.firstOrNull { it.name == syncState } ?: SessionSyncState.LOCAL_ONLY,
            remoteStatus = remoteStatus,
        )
    }
}
