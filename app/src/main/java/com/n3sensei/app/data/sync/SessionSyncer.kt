package com.n3sensei.app.data.sync

import com.n3sensei.app.data.local.dao.OFFLINE_ONLY_LEVEL_CODES
import androidx.room.withTransaction
import com.n3sensei.app.data.local.N3Database
import com.n3sensei.app.data.local.entity.ReviewRecordEntity
import com.n3sensei.app.data.local.entity.ReviewSessionEntity
import com.n3sensei.app.data.local.entity.ReviewSessionSlotEntity
import com.n3sensei.app.data.local.entity.SessionSyncCursorEntity
import com.n3sensei.app.data.local.entity.SessionSyncOutboxEntity
import com.n3sensei.app.data.local.entity.SessionSyncOutboxEntity.Companion.ACKED
import com.n3sensei.app.data.local.entity.SessionSyncOutboxEntity.Companion.CONFLICT
import com.n3sensei.app.data.local.entity.SessionSyncOutboxEntity.Companion.PENDING
import com.n3sensei.app.data.local.entity.SessionSyncOutboxEntity.Companion.REJECTED
import com.n3sensei.app.data.repository.toDomain
import com.n3sensei.app.data.repository.toEntity
import com.n3sensei.app.domain.model.ItemRef
import com.n3sensei.app.domain.model.ReviewRating
import com.n3sensei.app.domain.repository.SyncHttpException
import com.n3sensei.app.domain.session.SessionStatus
import com.n3sensei.app.domain.session.SessionSyncState
import com.n3sensei.app.domain.session.reviewScopeOf
import com.n3sensei.app.domain.srs.ReviewLadder
import com.n3sensei.app.domain.srs.SpacedRepetitionScheduler
import java.io.IOException
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject

/**
 * Session continuity client for JLPT AI Review, contract `learning-session-sync/1` as implemented
 * by Web Alembic 0016 (`backend/app/sync/learning_sessions.py`, `session_schemas.py`), device routes
 * under `/api/v1/sync/learning-sessions`.
 *
 * Order of one run:
 * 1. pull the session change feed (Web answers are applied before anything is sent);
 * 2. build each new session's manifest once (frozen body, kept in `session_sync_outbox`);
 * 3. send manifests, then Android answers in queue order, then pause/resume operations.
 *
 * Rules kept here:
 * - Every operation is stored before it is sent and kept after the answer; a retry sends the same
 *   operation ID and payload. Answers fill in `expected_revision` at send time (the server's payload
 *   hash excludes it); pause/resume store it before the first send, because the server hashes it.
 * - A manifest is built only after this device's answered slots were uploaded through `/sync/push`
 *   and a progress snapshot was acknowledged for this pairing: the server links those answers to
 *   the existing events (no second SRS transition) and seeds pending slots from that snapshot.
 * - No last-write-wins. A slot the server holds with another answer is a conflict: the local
 *   answer, its record and its local SRS effect stay; the server's answer is shown, not applied.
 * - A Web answer to a slot with no local answer is applied locally with the session's frozen ladder
 *   and zone; if the local schedule is newer than the answer, only the history record is written.
 *   A server schedule that differs from the local one is recorded (`srs_divergent`), never copied.
 */
class SessionSyncer(
    private val database: N3Database,
    private val clock: () -> Instant,
    private val newId: () -> String = { UUID.randomUUID().toString() },
) {
    private val dao = database.sessionContinuityDao()
    private val progressDao = database.progressDao()

    /** One request under `/api/v1/sync/learning-sessions`; throws [SyncHttpException] or [IOException]. */
    fun interface Http {
        fun call(method: String, path: String, body: String?): String
    }

    /**
     * @param snapshotReady a progress snapshot of this pairing is acknowledged and current.
     * @param historyCursor last review record ID acknowledged by `/sync/push`.
     */
    data class Gates(val snapshotReady: Boolean, val historyCursor: Long)

    class Report {
        var skipped = false
        var unsupported = false
        var pulled = 0
        var manifests = 0
        var answers = 0
        var statuses = 0
        var webAnswers = 0
        var conflicts = 0
        var waiting = 0
        var blocked = 0

        fun describe(): String = when {
            skipped -> "không có phiên cần đồng bộ"
            unsupported -> "máy chủ chưa hỗ trợ đồng bộ phiên học (cần Web Alembic 0016)"
            else -> buildList {
                add("$manifests phiên mới, $answers câu trả lời")
                if (webAnswers > 0) add("nhận $webAnswers câu trả lời từ Web")
                if (statuses > 0) add("$statuses thay đổi trạng thái")
                if (waiting > 0) add("$waiting phiên chờ lịch sử/snapshot")
                if (blocked > 0) add("$blocked phiên đang chờ (xem mục Đồng bộ)")
                if (conflicts > 0) add("$conflicts xung đột (giữ câu trả lời trên máy)")
            }.joinToString(", ")
        }
    }

    suspend fun sync(server: String, http: Http, gates: Gates): Report {
        val report = Report()
        if (!dao.hasSessionWork(server)) return report.also { it.skipped = true }
        try {
            pull(server, http, report)
        } catch (error: SyncHttpException) {
            if (error.code == 404 || error.code == 405) return report.also { it.unsupported = true }
            throw error
        }
        buildManifests(server, gates, report)
        sendManifests(server, http, report)
        queueAnswers(server)
        sendOperations(server, http, report)
        return report
    }

    /** Feed pull only (before a synced session is shown). */
    suspend fun pullOnly(server: String, http: Http) {
        if (!dao.hasSessionWork(server)) return
        pull(server, http, Report())
    }

    // ---------------------------------------------------------------- pull

    private suspend fun pull(server: String, http: Http, report: Report) {
        var cursor = dao.cursor(server)?.cursor ?: 0L
        do {
            val page = JSONObject(http.call("GET", "/changes?cursor=$cursor&limit=$PAGE", null)).getJSONObject("data")
            val changes = page.getJSONArray("data")
            val next = page.getLong("next_cursor")
            val hasMore = page.getBoolean("has_more")
            require(next >= cursor && (changes.length() == 0 || next > cursor)) { "Session feed returned a non-advancing cursor." }
            val records = (0 until changes.length()).map { changes.getJSONObject(it) }
            var previous = cursor
            for (change in records) {
                val at = change.getLong("cursor")
                require(at > previous && at <= next) { "Session feed is duplicate or out of cursor order." }
                require(change.optString("schema_version") == SCHEMA) { "Schema phiên không được hỗ trợ: ${change.optString("schema_version").take(20)}" }
                previous = at
            }
            require(records.isEmpty() || records.last().getLong("cursor") == next) { "Session page cursor does not match its final change." }
            // A page is applied with its cursor, or not at all.
            database.withTransaction {
                records.forEach { apply(it, server, report) }
                dao.putCursor(SessionSyncCursorEntity(server, next, clock().toEpochMilli()))
            }
            report.pulled += records.size
            cursor = next
            if (hasMore) require(records.isNotEmpty()) { "Session feed says more pages exist but returned an empty page." }
        } while (hasMore)
    }

    private suspend fun apply(change: JSONObject, server: String, report: Report) {
        val session = dao.session(change.getString("session_id"))
            ?.takeIf { it.status != ReviewSessionEntity.STATUS_LEGACY && it.syncServer == server } ?: return // not a session of this device
        if (session.jlptLevel in OFFLINE_ONLY_LEVEL_CODES) return // N2 sessions are offline only: nothing remote is applied
        val data = change.optJSONObject("data") ?: return
        when (change.getString("entity_type")) {
            "answer" -> applyAnswer(session, data, report)
            "slot" -> dao.slotById(data.optString("slot_id"))?.takeIf { it.sessionId == session.id }?.let { slot ->
                data.optString("status").takeIf { it.isNotBlank() }?.let { dao.updateSlot(slot.copy(serverStatus = it)) }
            }
            "session" -> applySessionState(session, data.optInt("revision", session.revision), data.optString("status"))
            else -> Unit // future entity types of this feed are ignored, never guessed
        }
    }

    private suspend fun applyAnswer(session: ReviewSessionEntity, data: JSONObject, report: Report) {
        val slot = dao.slotById(data.getString("slot_id"))?.takeIf { it.sessionId == session.id } ?: return
        val requestId = data.getString("request_id").lowercase()
        if (requestId != slot.requestId.lowercase()) return
        val rating = ReviewRating.valueOf(data.getString("rating"))
        val occurred = parseInstant(data.getString("occurred_at")).toEpochMilli()
        val after = data.optJSONObject("schedule_after")
        val serverDue = after?.optString("due_at")?.takeIf { it.isNotBlank() && it != "null" }?.let { parseInstant(it).toEpochMilli() }
        val serverInterval = after?.takeIf { it.has("interval_minutes") }?.optLong("interval_minutes")
        val serverStep = after?.takeIf { it.has("step_index") && !it.isNull("step_index") }?.optInt("step_index")
        val local = dao.record(slot.requestId)
        if (local != null) {
            if (local.rating == rating && local.reviewedAt == occurred) {
                // This device's own answer, accepted.
                dao.updateSlot(slot.copy(serverStatus = "answered", answerSync = if (slot.answerSync == null || slot.answerSync == PENDING) ACKED else slot.answerSync,
                    serverDueAt = serverDue, serverIntervalMinutes = serverInterval,
                    srsDivergent = after != null && (serverDue != local.dueAtAfter || serverInterval != local.intervalAfterMinutes)))
                dao.pendingAnswer(session.id, slot.position)?.let { dao.updateOperation(it.copy(state = ACKED, ackedAt = now(), errorCode = "acknowledged_by_feed", lastError = null)) }
            } else {
                // Another answer won this slot first. Local answer and its schedule stay; nothing is overwritten.
                dao.updateSlot(slot.copy(conflict = true, answerSync = CONFLICT, serverStatus = "answered", serverRating = rating.name,
                    serverAnsweredAt = occurred, serverDueAt = serverDue, serverIntervalMinutes = serverInterval))
                dao.pendingAnswer(session.id, slot.position)?.let {
                    dao.updateOperation(it.copy(state = CONFLICT, errorCode = "slot_answered_elsewhere", lastError = "Thẻ đã được trả lời khác trên Web/thiết bị khác."))
                }
                report.conflicts++
            }
            return
        }
        applyRemoteAnswer(session, slot, rating, occurred, serverDue, serverInterval, serverStep)
        report.webAnswers++
    }

    /** A Web answer to a slot this device has not answered: recorded once, scheduled locally (see class doc). */
    private suspend fun applyRemoteAnswer(
        session: ReviewSessionEntity, slot: ReviewSessionSlotEntity, rating: ReviewRating, occurred: Long,
        serverDue: Long?, serverInterval: Long?, serverStep: Int?,
    ) {
        val item = ItemRef(slot.itemType, slot.itemId)
        val current = progressDao.get(slot.itemType, slot.itemId)?.toDomain()
        val at = Instant.ofEpochMilli(occurred)
        val divergent: Boolean
        if (current?.lastReviewedAt?.isAfter(at) == true) {
            // The local schedule already moved past this answer: keep it, write the history only.
            progressDao.insertRecord(
                ReviewRecordEntity(itemType = slot.itemType, itemId = slot.itemId, rating = rating, reviewedAt = occurred,
                    intervalBeforeMinutes = current.intervalMinutes, intervalAfterMinutes = serverInterval ?: current.intervalMinutes,
                    dueAtAfter = serverDue ?: (current.dueAt?.toEpochMilli() ?: occurred), requestId = slot.requestId, wasNew = false),
            )
            divergent = true
        } else {
            val ladder = ReviewLadder.decodeOrDefault(session.ladder)
            val zone = runCatching { ZoneId.of(session.timeZone) }.getOrDefault(ZoneId.systemDefault())
            val scheduled = SpacedRepetitionScheduler(ladder).schedule(item, current, rating, at, zone, slot.requestId)
            progressDao.insertRecord(scheduled.record.toEntity())
            progressDao.upsert(scheduled.progress.toEntity())
            divergent = serverDue != null && (serverDue != scheduled.record.dueAtAfter.toEpochMilli() ||
                serverInterval != scheduled.record.intervalAfterMinutes || (serverStep != null && serverStep != scheduled.progress.stepIndex))
        }
        dao.updateSlot(slot.copy(outcome = "ANSWERED", answerOrigin = "WEB", answeredAt = occurred, serverStatus = "answered",
            serverRating = rating.name, serverAnsweredAt = occurred, serverDueAt = serverDue, serverIntervalMinutes = serverInterval, srsDivergent = divergent))
        dao.refreshCounters(session.id, now())
    }

    /** Server revision/status; a local change still waiting to be sent is not overridden. */
    private suspend fun applySessionState(session: ReviewSessionEntity, revision: Int, status: String) {
        val fresh = dao.session(session.id) ?: return
        val pendingStatusOp = dao.pendingOperations().any { it.sessionId == fresh.id && (it.kind == SessionSyncOutboxEntity.PAUSE || it.kind == SessionSyncOutboxEntity.RESUME) }
        val local = when {
            status == "completed" && fresh.status in OPEN -> SessionStatus.COMPLETED.name
            status == "paused" && fresh.status == SessionStatus.ACTIVE.name && !pendingStatusOp -> SessionStatus.PAUSED.name
            status == "active" && fresh.status == SessionStatus.PAUSED.name && !pendingStatusOp -> SessionStatus.ACTIVE.name
            else -> fresh.status
        }
        dao.updateSession(fresh.copy(revision = maxOf(fresh.revision, revision), remoteStatus = status.ifBlank { fresh.remoteStatus },
            status = local, finished = fresh.finished || local == SessionStatus.COMPLETED.name))
    }

    // ---------------------------------------------------------------- manifests

    private suspend fun buildManifests(server: String, gates: Gates, report: Report) {
        for (session in dao.sessionsWithoutManifest()) {
            // Answered slots must already be events on the server, and the snapshot must include them.
            if (!gates.snapshotReady || dao.answersNotYetUploaded(session.id, gates.historyCursor) > 0) { report.waiting++; continue }
            val slots = dao.slots(session.id)
            val statuses = slots.map { it.manifestStatus() }
            val operationId = newId()
            val body = manifestBody(session, slots, statuses, operationId)
            val now = now()
            database.withTransaction {
                dao.insertOperation(SessionSyncOutboxEntity(operationId, session.id, SessionSyncOutboxEntity.MANIFEST, payloadJson = body, createdAt = now))
                slots.forEachIndexed { i, slot -> dao.updateSlot(slot.copy(manifestStatus = statuses[i])) }
                dao.updateSession(session.copy(syncServer = server, manifestHash = ContentPins.sha256(body)))
            }
        }
    }

    private fun ReviewSessionSlotEntity.manifestStatus(): String = when {
        outcome == "ANSWERED" && answerOrigin == "ANDROID" -> "answered"
        outcome == "SKIPPED_LIMIT" -> "skipped_limit"
        else -> "pending" // includes slots whose content is missing on this device: Web decides availability
    }

    private fun manifestBody(session: ReviewSessionEntity, slots: List<ReviewSessionSlotEntity>, statuses: List<String>, operationId: String): String {
        val scope = session.scopeKey?.let(::reviewScopeOf)
        val types = scope?.type?.let { listOf(it.name.lowercase()) } ?: listOf("vocabulary", "kanji", "grammar")
        val ladder = session.ladder.orEmpty()
        val zone = session.timeZone.orEmpty()
        return JSONObject()
            .put("schema_version", SCHEMA)
            .put("operation_id", operationId)
            .put("scope", JSONObject().put("kind", "review").put("content_types", JSONArray(types)))
            .put("algorithm", JSONObject().put("version", ALGORITHM).put("ladder", ladder).put("time_zone", zone)
                .put("settings_revision", ContentPins.sha256("$ladder|$zone").take(16)))
            .put("client_created_at", iso(session.startedAt))
            .put("slots", JSONArray().apply {
                slots.forEachIndexed { i, slot ->
                    put(JSONObject().put("slot_id", slot.slotId).put("position", slot.position).put("request_id", slot.requestId)
                        .put("content_type", slot.itemType.name.lowercase()).put("source_pack_id", slot.sourcePackId)
                        .put("source_item_id", slot.itemId).put("content_hash", slot.contentHash).put("status", statuses[i]))
                }
            })
            .toString()
    }

    private suspend fun sendManifests(server: String, http: Http, report: Report) {
        for (op in dao.pendingOperations().filter { it.kind == SessionSyncOutboxEntity.MANIFEST }) {
            val session = dao.session(op.sessionId)?.takeIf { it.syncServer == server } ?: continue
            val attempt = op.copy(attemptCount = op.attemptCount + 1, lastAttemptAt = now())
            dao.updateOperation(attempt)
            try {
                val data = JSONObject(http.call("PUT", "/${session.id}", op.payloadJson)).getJSONObject("data")
                database.withTransaction {
                    dao.updateOperation(attempt.copy(state = ACKED, ackedAt = now(), errorCode = if (data.optBoolean("duplicate")) "duplicate" else null, lastError = null))
                    dao.updateSession(dao.session(session.id)!!.copy(syncState = SessionSyncState.SYNCED.name,
                        syncError = if (data.optBoolean("srs_ready", true)) null else "Máy chủ chưa nhận snapshot tiến độ trước phiên; Web không thể chấm thẻ của phiên này."))
                    applyCanonical(session.id, data)
                }
                report.manifests++
            } catch (error: SyncHttpException) {
                val code = error.errorCode
                when {
                    error.code == 409 && code == "session_manifest_conflict" -> settle(attempt, session, CONFLICT, error,
                        SessionSyncState.CONFLICT, "Máy chủ đã có phiên khác cùng mã; phiên này chỉ tiếp tục trên máy.")
                    error.code == 409 && code == "answered_event_not_received" -> { keep(attempt, error); report.waiting++ }
                    error.code == 403 -> settle(attempt, session, REJECTED, error, SessionSyncState.REJECTED, "Phiên thuộc lần ghép nối trước; chỉ tiếp tục trên máy.")
                    error.code == 422 -> settle(attempt, session, REJECTED, error, SessionSyncState.REJECTED, "Máy chủ từ chối manifest: ${error.detail.orEmpty()}")
                    error.code == 404 || error.code == 405 -> { keep(attempt, error); report.unsupported = true; return }
                    else -> { keep(attempt, error); throw error } // 401, 429, 5xx: stop, keep the outbox
                }
            } catch (error: IOException) {
                keep(attempt, error); throw error
            }
        }
    }

    // ---------------------------------------------------------------- answers and status

    /** Android answers given after the manifest become ANSWER operations (once per slot). */
    private suspend fun queueAnswers(server: String) {
        for (session in dao.syncedSessions(server)) {
            for (slot in dao.slotsToQueue(session.id)) {
                database.withTransaction {
                    val record = if (slot.outcome == "ANSWERED") dao.record(slot.requestId) else null
                    when {
                        // The contract has no "skipped after the manifest" operation: kept local, shown in Sync.
                        slot.outcome == "SKIPPED_LIMIT" -> dao.updateSlot(slot.copy(answerSync = "NOT_SENDABLE"))
                        slot.serverStatus == "unavailable" -> dao.updateSlot(slot.copy(answerSync = "NOT_SENDABLE"))
                        record == null -> Unit
                        else -> {
                            val payload = JSONObject().put("schema_version", SCHEMA).put("slot_id", slot.slotId).put("position", slot.position)
                                .put("request_id", slot.requestId).put("rating", record.rating.name).put("occurred_at", iso(record.reviewedAt))
                            dao.insertOperation(SessionSyncOutboxEntity(newId(), session.id, SessionSyncOutboxEntity.ANSWER, slot.position, payload.toString(), now()))
                            dao.updateSlot(slot.copy(answerSync = PENDING))
                        }
                    }
                }
            }
        }
    }

    private enum class Step { DONE, BLOCKED }

    private suspend fun sendOperations(server: String, http: Http, report: Report) {
        val bySession = dao.pendingOperations().filter { it.kind != SessionSyncOutboxEntity.MANIFEST }.groupBy { it.sessionId }
        for ((sessionId, ops) in bySession) {
            if (dao.session(sessionId)?.let { it.syncState == SessionSyncState.SYNCED.name && it.syncServer == server && it.jlptLevel !in OFFLINE_ONLY_LEVEL_CODES } != true) continue
            for (op in ops.sortedWith(compareBy({ it.createdAt }, { it.position ?: -1 }))) {
                val current = dao.pendingOperations().firstOrNull { it.operationId == op.operationId } ?: continue // settled by a pull meanwhile
                val step = when (current.kind) {
                    SessionSyncOutboxEntity.ANSWER -> sendAnswer(server, current, http, report)
                    else -> sendStatus(server, current, http, report)
                }
                if (step == Step.BLOCKED) { report.blocked++; break }
            }
        }
    }

    private suspend fun sendAnswer(server: String, op: SessionSyncOutboxEntity, http: Http, report: Report): Step {
        var refreshed = false
        var resumed = false
        while (true) {
            val session = dao.session(op.sessionId) ?: return Step.BLOCKED
            val attempt = op.copy(attemptCount = op.attemptCount + 1, lastAttemptAt = now())
            dao.updateOperation(attempt)
            val body = JSONObject(op.payloadJson).put("operation_id", op.operationId).put("expected_revision", maxOf(1, session.revision)).toString()
            try {
                val data = JSONObject(http.call("POST", "/${session.id}/answers", body)).getJSONObject("data")
                database.withTransaction {
                    dao.updateOperation(attempt.copy(state = ACKED, ackedAt = now(), errorCode = data.optString("status").takeIf { it == "duplicate" }, lastError = null))
                    val fresh = dao.session(session.id)!!
                    val remote = data.optString("session_status").takeIf { it.isNotBlank() }
                    if (remote != null) applySessionState(fresh, data.optInt("revision", fresh.revision), remote)
                    else dao.updateSession(fresh.copy(revision = maxOf(fresh.revision, data.optInt("revision", fresh.revision))))
                    val slot = dao.slots(session.id).firstOrNull { it.position == op.position }
                    if (slot != null) {
                        val schedule = data.optJSONObject("schedule")
                        val record = dao.record(slot.requestId)
                        val due = schedule?.optString("due_at")?.takeIf { it.isNotBlank() && it != "null" }?.let { parseInstant(it).toEpochMilli() }
                        val interval = schedule?.takeIf { it.has("interval_minutes") }?.optLong("interval_minutes")
                        dao.updateSlot(slot.copy(serverStatus = "answered", answerSync = ACKED,
                            serverDueAt = due ?: slot.serverDueAt, serverIntervalMinutes = interval ?: slot.serverIntervalMinutes,
                            srsDivergent = slot.srsDivergent || (schedule != null && record != null && (due != record.dueAtAfter || interval != record.intervalAfterMinutes))))
                    }
                }
                report.answers++
                return Step.DONE
            } catch (error: SyncHttpException) {
                when {
                    error.code == 409 && error.errorCode == "revision_conflict" && !refreshed -> { refreshed = true; refresh(server, session.id, http, report); if (settledByPull(op)) return Step.DONE }
                    error.code == 409 && error.errorCode == "session_not_active" && !resumed -> {
                        resumed = true
                        if (!resumeRemote(server, session.id, http, report)) { keep(attempt, error); return Step.BLOCKED }
                    }
                    error.code == 409 && error.errorCode in SLOT_TAKEN -> {
                        refresh(server, session.id, http, report)
                        if (settledByPull(op)) return Step.DONE
                        val slot = dao.slots(session.id).firstOrNull { it.position == op.position }
                        val fresh = dao.session(session.id)
                        return when {
                            slot?.serverStatus == "unavailable" -> { reject(attempt, error, slot); Step.DONE }
                            // Still pending on the server behind an earlier pending slot (e.g. skipped here): wait.
                            slot?.serverStatus == "pending" && fresh?.remoteStatus != "completed" -> { keep(attempt, error, "blocked_by_earlier_slot"); Step.BLOCKED }
                            else -> {
                                dao.updateOperation(attempt.copy(state = CONFLICT, errorCode = error.errorCode, lastError = error.detail))
                                slot?.let { dao.updateSlot(it.copy(conflict = true, answerSync = CONFLICT)) }
                                report.conflicts++
                                Step.DONE
                            }
                        }
                    }
                    error.code == 409 && error.errorCode == "srs_snapshot_required" -> {
                        keep(attempt, error)
                        dao.updateSession(session.copy(syncError = "Máy chủ chưa có snapshot tiến độ khi nhận phiên; Web không thể chấm thẻ của phiên này."))
                        return Step.BLOCKED
                    }
                    error.code == 409 && error.errorCode == "content_unavailable" -> {
                        reject(attempt, error, dao.slots(session.id).firstOrNull { it.position == op.position }); return Step.DONE
                    }
                    error.code == 409 && error.errorCode == "session_claimed" -> { keep(attempt, error); return Step.BLOCKED }
                    error.code == 409 && (error.errorCode == "revision_conflict" || error.errorCode == "session_not_active") -> { keep(attempt, error); return Step.BLOCKED }
                    error.code == 404 -> {
                        dao.updateOperation(attempt.copy(state = REJECTED, errorCode = error.errorCode ?: "not_found", lastError = error.detail))
                        dao.updateSession(session.copy(syncState = SessionSyncState.REJECTED.name, syncError = "Máy chủ không còn phiên này."))
                        return Step.BLOCKED
                    }
                    error.code == 403 || error.code == 422 || (error.code == 409 && error.errorCode == "operation_id_conflict") -> {
                        dao.updateOperation(attempt.copy(state = REJECTED, errorCode = error.errorCode ?: "http_${error.code}", lastError = error.detail)); return Step.DONE
                    }
                    else -> { keep(attempt, error); throw error }
                }
            } catch (error: IOException) {
                keep(attempt, error); throw error
            }
        }
    }

    /** PAUSE / RESUME. The server hashes expected_revision, so it is stored before the first send. */
    private suspend fun sendStatus(server: String, op: SessionSyncOutboxEntity, http: Http, report: Report): Step {
        val session = dao.session(op.sessionId) ?: return Step.BLOCKED
        val stored = JSONObject(op.payloadJson)
        if (!stored.has("expected_revision")) {
            stored.put("expected_revision", maxOf(1, session.revision))
            dao.updateOperation(op.copy(payloadJson = stored.toString()))
        }
        val resume = op.kind == SessionSyncOutboxEntity.RESUME
        val body = JSONObject().put("operation_id", op.operationId).put("expected_revision", stored.getInt("expected_revision"))
        if (resume) body.put("lease_seconds", LEASE_SECONDS) else body.put("status", "paused")
        val attempt = dao.pendingOperations().first { it.operationId == op.operationId }.let { it.copy(attemptCount = it.attemptCount + 1, lastAttemptAt = now()) }
        dao.updateOperation(attempt)
        return try {
            val data = JSONObject(http.call(if (resume) "POST" else "PATCH", if (resume) "/${session.id}/resume" else "/${session.id}", body.toString())).getJSONObject("data")
            database.withTransaction {
                dao.updateOperation(attempt.copy(state = ACKED, ackedAt = now(), lastError = null))
                applyCanonical(session.id, data)
            }
            report.statuses++
            Step.DONE
        } catch (error: SyncHttpException) {
            when {
                error.code == 409 && error.errorCode == "revision_conflict" -> {
                    // Not committed. Same operation ID cannot carry another revision: settle it and, if
                    // the change still matters, queue it again under a new ID with the fresh revision.
                    dao.updateOperation(attempt.copy(state = REJECTED, errorCode = "revision_conflict", lastError = error.detail))
                    refresh(server, session.id, http, report)
                    val fresh = dao.session(session.id)
                    val wanted = if (resume) "active" else "paused"
                    val localWants = if (resume) SessionStatus.ACTIVE.name else SessionStatus.PAUSED.name
                    if (fresh != null && fresh.status == localWants && fresh.remoteStatus != wanted && fresh.remoteStatus != "completed") {
                        dao.insertOperation(SessionSyncOutboxEntity(newId(), session.id, op.kind, payloadJson = JSONObject().put("status", wanted).toString(), createdAt = now()))
                    }
                    Step.BLOCKED
                }
                error.code == 409 && error.errorCode == "session_completed" -> {
                    dao.updateOperation(attempt.copy(state = REJECTED, errorCode = "session_completed", lastError = error.detail)); Step.DONE
                }
                error.code == 409 && error.errorCode == "session_claimed" -> { keep(attempt, error); Step.BLOCKED }
                error.code == 403 || error.code == 404 || error.code == 422 || (error.code == 409 && error.errorCode == "operation_id_conflict") -> {
                    dao.updateOperation(attempt.copy(state = REJECTED, errorCode = error.errorCode ?: "http_${error.code}", lastError = error.detail)); Step.DONE
                }
                else -> { keep(attempt, error); throw error }
            }
        } catch (error: IOException) {
            keep(attempt, error); throw error
        }
    }

    /** Server resume of a paused session (Android answered it locally meanwhile). */
    private suspend fun resumeRemote(server: String, sessionId: String, http: Http, report: Report): Boolean {
        val op = SessionSyncOutboxEntity(newId(), sessionId, SessionSyncOutboxEntity.RESUME, payloadJson = JSONObject().put("status", "active").toString(), createdAt = now())
        dao.insertOperation(op)
        return sendStatus(server, op, http, report) == Step.DONE
    }

    /** Canonical detail, then the feed (brings the answers that changed the revision). */
    private suspend fun refresh(server: String, sessionId: String, http: Http, report: Report) {
        val data = JSONObject(http.call("GET", "/$sessionId", null)).getJSONObject("data")
        database.withTransaction { applyCanonical(sessionId, data) }
        pull(server, http, report)
    }

    private suspend fun settledByPull(op: SessionSyncOutboxEntity): Boolean = dao.pendingOperations().none { it.operationId == op.operationId }

    /** Session read of the server (manifest/resume/status/detail response): revision, status, slot statuses. */
    private suspend fun applyCanonical(sessionId: String, data: JSONObject) {
        val session = dao.session(sessionId) ?: return
        applySessionState(session, data.optInt("revision", session.revision), data.optString("status"))
        val slots = data.optJSONArray("slots") ?: return
        val byId = dao.slots(sessionId).associateBy { it.slotId.lowercase() }
        for (i in 0 until slots.length()) {
            val remote = slots.getJSONObject(i)
            val slot = byId[remote.optString("slot_id").lowercase()] ?: continue
            dao.updateSlot(slot.copy(serverStatus = remote.optString("status").ifBlank { slot.serverStatus },
                serverReason = if (remote.isNull("unavailable_reason")) null else remote.optString("unavailable_reason")))
        }
    }

    private suspend fun settle(op: SessionSyncOutboxEntity, session: ReviewSessionEntity, state: String, error: SyncHttpException, sessionState: SessionSyncState, message: String) {
        database.withTransaction {
            dao.updateOperation(op.copy(state = state, errorCode = error.errorCode ?: "http_${error.code}", lastError = error.detail ?: message))
            dao.session(session.id)?.let { dao.updateSession(it.copy(syncState = sessionState.name, syncError = message)) }
        }
    }

    private suspend fun keep(op: SessionSyncOutboxEntity, error: Exception, code: String? = null) {
        val http = error as? SyncHttpException
        dao.updateOperation(op.copy(errorCode = code ?: http?.errorCode ?: http?.let { "http_${it.code}" } ?: "network",
            lastError = (error.message ?: error.javaClass.simpleName).take(300)))
    }

    private suspend fun reject(op: SessionSyncOutboxEntity, error: SyncHttpException, slot: ReviewSessionSlotEntity?) {
        database.withTransaction {
            dao.updateOperation(op.copy(state = REJECTED, errorCode = error.errorCode ?: "content_unavailable", lastError = error.detail))
            slot?.let { dao.updateSlot(it.copy(answerSync = "NOT_SENDABLE")) }
        }
    }

    private fun now() = clock().toEpochMilli()

    companion object {
        const val SCHEMA = "1.0"
        const val ALGORITHM = "ladder-v1"
        const val PAGE = 200
        /** Shortest lease the server accepts: a resume from Android never locks Web out for long. */
        const val LEASE_SECONDS = 30
        private val OPEN = setOf(SessionStatus.ACTIVE.name, SessionStatus.PAUSED.name)
        private val SLOT_TAKEN = setOf("slot_conflict", "request_id_conflict", "slot_identity_conflict", "session_completed")

        /** RFC 3339 UTC with `Z`, milliseconds (contract §2). */
        fun iso(millis: Long): String = Instant.ofEpochMilli(millis).truncatedTo(ChronoUnit.MILLIS).let { instant ->
            val text = instant.toString()
            if (text.contains('.')) text else text.removeSuffix("Z") + ".000Z"
        }

        fun parseInstant(text: String): Instant = OffsetDateTime.parse(text).toInstant().truncatedTo(ChronoUnit.MILLIS)
    }
}
