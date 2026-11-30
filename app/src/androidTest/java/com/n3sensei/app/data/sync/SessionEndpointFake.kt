package com.n3sensei.app.data.sync

import com.n3sensei.app.domain.model.ItemRef
import com.n3sensei.app.domain.model.ItemType
import com.n3sensei.app.domain.model.LearningProgress
import com.n3sensei.app.domain.model.ReviewRating
import com.n3sensei.app.domain.repository.SyncHttpException
import com.n3sensei.app.domain.srs.ReviewLadder
import com.n3sensei.app.domain.srs.SpacedRepetitionScheduler
import java.security.MessageDigest
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit
import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject

/**
 * In-memory `/api/v1/sync/learning-sessions` following Web `backend/app/sync/learning_sessions.py`
 * (Alembic 0016): manifest idempotency by canonical hash, `answered` slots linked to events already
 * received through `/sync/push` from the same device, `srs_ready` from an applied snapshot, optimistic
 * revision, one answer per request ID (payload hash without `expected_revision`), answers only at
 * `current_position`, resume/status idempotent by operation ID + payload hash (which includes
 * `expected_revision`), structured 409 codes, and a commit-ordered change feed. The shared projection
 * uses the Kotlin ladder-v1 scheduler (the Web port passes the same V01–V17 vectors). Test double only.
 */
class SessionEndpointFake(
    /** `/sync/push` events received: request ID → (device ID, item type upper case, item ID). */
    private val pushedEvents: () -> Map<String, Triple<String, String, String>>,
    /** Whether the device has an applied progress snapshot. */
    private val snapshotApplied: () -> Boolean,
) {
    class Slot(
        val slotId: String, val position: Int, val requestId: String, val type: String, val pack: String, val item: String,
        val hash: String, var status: String, var unavailableReason: String? = null, var answerRequestId: String? = null,
    )

    class Session(
        val id: String, val origin: String, val queueHash: String, val algorithm: JSONObject, val slots: List<Slot>,
        var status: String, var revision: Int, var currentPosition: Int, val srsReady: Boolean,
        var claimedBy: String? = null,
    )

    class Answer(val requestId: String, val operationId: String, val sessionId: String, val slotId: String, val payloadHash: String,
        val rating: String, val occurredAt: String, val actor: String, val legacy: Boolean)

    class Change(val id: Long, val sessionId: String, val entityType: String, val entityId: String, val operation: String, val version: Int, val payload: JSONObject)

    val sessions = linkedMapOf<String, Session>()
    val answers = linkedMapOf<String, Answer>()
    private val operations = mutableMapOf<String, Pair<String, String>>()
    val changes = mutableListOf<Change>()
    val conflicts = mutableListOf<String>()
    /** Web content: (type, pack, item) → content hash. Missing → `content_not_found`. */
    val webContent = mutableMapOf<Triple<String, String, String>, String>()
    /** Shared projection per (type, pack, item); counts transitions (one per accepted non-legacy answer). */
    val shared = mutableMapOf<Triple<String, String, String>, LearningProgress?>()
    var transitions = 0
    var requests = 0
    /** Commit the next write but lose its response (timeout after commit). */
    var loseNextResponse = false
    var failNextWith: Exception? = null
    var revoked = false
    private var nextChange = 1L

    fun handle(method: String, path: String, body: String?, device: String): String {
        requests++
        if (revoked) throw SyncHttpException(401, "Thiết bị không còn được cấp quyền đồng bộ.")
        failNextWith?.let { failNextWith = null; throw it }
        val query = path.substringAfter('?', "")
        val parts = path.substringBefore('?').trim('/').split('/').filter { it.isNotEmpty() }
        val response = when {
            method == "GET" && parts == listOf("changes") -> changesPage(query)
            method == "PUT" && parts.size == 1 -> data(manifest(parts[0], JSONObject(body!!), device))
            method == "GET" && parts.size == 1 -> data(read(session(parts[0])))
            method == "POST" && parts.size == 2 && parts[1] == "resume" -> data(resume(parts[0], JSONObject(body!!), "device:$device"))
            method == "POST" && parts.size == 2 && parts[1] == "answers" -> data(answer(parts[0], JSONObject(body!!), "android"))
            method == "PATCH" && parts.size == 1 -> data(status(parts[0], JSONObject(body!!)))
            else -> throw SyncHttpException(404, "Not Found", errorCode = "not_found")
        }
        if (loseNextResponse && method != "GET") { loseNextResponse = false; throw java.io.IOException("read timed out") }
        return response
    }

    // ---- Web side (what the browser would do through /learning/sync-sessions) ----

    /** Web resumes and answers the current slot. Returns the answered position. */
    fun webAnswerCurrent(sessionId: String, rating: String, occurredAt: Instant): Int {
        val s = session(sessionId)
        resume(sessionId, JSONObject().put("operation_id", UUID.randomUUID().toString()).put("expected_revision", s.revision).put("lease_seconds", 300), "web")
        s.claimedBy = null // the browser lease ends (test: allow the next actor at once)
        val slot = s.slots.first { it.position == s.currentPosition }
        answer(sessionId, JSONObject().put("schema_version", "1.0").put("operation_id", UUID.randomUUID().toString())
            .put("expected_revision", s.revision).put("slot_id", slot.slotId).put("position", slot.position)
            .put("request_id", slot.requestId).put("rating", rating).put("occurred_at", iso(occurredAt)), "web")
        return slot.position
    }

    fun nextPosition(sessionId: String): Int? = session(sessionId).let { s ->
        s.slots.filter { it.status == "pending" && it.unavailableReason == null }.minOfOrNull { it.position }
    }

    // ---- Routes ----

    private fun manifest(sessionId: String, payload: JSONObject, device: String): JSONObject {
        val slots = payload.getJSONArray("slots").let { a -> (0 until a.length()).map { a.getJSONObject(it) } }.sortedBy { it.getInt("position") }
        require(payload.getString("schema_version") == "1.0")
        UUID.fromString(payload.getString("operation_id"))
        if (slots.isEmpty() || slots.size > 500) throw invalid("slots")
        if (slots.map { it.getInt("position") } != slots.indices.toList()) throw invalid("slot positions must be contiguous and start at zero")
        if (slots.map { it.getString("slot_id") }.toSet().size != slots.size) throw invalid("slot_id values must be unique")
        if (slots.map { it.getString("request_id") }.toSet().size != slots.size) throw invalid("request_id values must be unique")
        if (slots.map { Triple(it.getString("content_type"), it.getString("source_pack_id"), it.getString("source_item_id")) }.toSet().size != slots.size) throw invalid("one session cannot repeat the same source item")
        slots.forEach {
            UUID.fromString(it.getString("slot_id")); UUID.fromString(it.getString("request_id"))
            if (!Regex("^[0-9a-fA-F]{64}$").matches(it.getString("content_hash"))) throw invalid("content_hash")
            if (it.getString("status") !in setOf("pending", "answered", "skipped_limit")) throw invalid("status")
        }
        val algorithm = payload.getJSONObject("algorithm")
        if (algorithm.getString("version") != "ladder-v1" || ReviewLadder.decodeOrNull(algorithm.getString("ladder")) == null) throw invalid("Cấu hình SRS không hợp lệ")
        ZoneId.of(algorithm.getString("time_zone"))
        val canonical = sha(JSONObject().put("scope", payload.getJSONObject("scope")).put("algorithm", algorithm).put("slots", JSONArray(slots)).toString())
        sessions[sessionId]?.let { existing ->
            if (existing.origin != device) throw SyncHttpException(403, "Phiên học không thuộc thiết bị này.")
            if (existing.queueHash != canonical) conflict(existing, "session_manifest_conflict")
            return read(existing).put("duplicate", true)
        }
        val rows = slots.map { json ->
            val key = Triple(json.getString("content_type"), json.getString("source_pack_id"), json.getString("source_item_id"))
            val web = webContent[key]
            Slot(json.getString("slot_id"), json.getInt("position"), json.getString("request_id"), key.first, key.second, key.third,
                json.getString("content_hash").lowercase(), json.getString("status"),
                unavailableReason = when { web == null -> "content_not_found"; web != json.getString("content_hash").lowercase() -> "content_version_mismatch"; else -> null },
            ).also { if (it.unavailableReason != null) it.status = "unavailable" }
        }
        val legacy = rows.filter { slot -> slots[slot.position].getString("status") == "answered" }
        legacy.forEach { slot ->
            val event = pushedEvents()[slot.requestId]
            if (event == null || event.first != device || event.second != slot.type.uppercase() || event.third != slot.item) {
                throw SyncHttpException(409, "Các review event đã hoàn tất phải được nhận trước manifest.", errorCode = "answered_event_not_received")
            }
        }
        val firstPending = rows.firstOrNull { it.status == "pending" }?.position ?: rows.size
        val session = Session(sessionId, device, canonical, algorithm, rows, if (firstPending == rows.size) "completed" else "active", 1, firstPending, snapshotApplied())
        sessions[sessionId] = session
        change(session, "session", sessionId, "insert", 1, JSONObject().put("session_id", sessionId).put("revision", 1).put("status", session.status))
        legacy.forEach { slot ->
            val event = pushedEvents().getValue(slot.requestId)
            slot.answerRequestId = slot.requestId
            answers[slot.requestId] = Answer(slot.requestId, "legacy-${slot.slotId}", sessionId, slot.slotId, "legacy", "?", "", "android", legacy = true)
            change(session, "slot", slot.slotId, "insert", 1, JSONObject().put("session_id", sessionId).put("slot_id", slot.slotId).put("status", "answered"))
            check(event.first == device)
        }
        return read(session).put("duplicate", false)
    }

    private fun resume(sessionId: String, payload: JSONObject, actor: String): JSONObject {
        val expected = payload.getInt("expected_revision")
        val operationId = payload.getString("operation_id")
        val hash = sha(JSONObject().put("kind", "resume").put("session_id", sessionId).put("expected_revision", expected).put("actor", actor).put("lease_seconds", payload.optInt("lease_seconds", 300)).toString())
        val s = session(sessionId)
        operations[operationId]?.let { (sid, h) -> if (sid != sessionId || h != hash) conflict(s, "operation_id_conflict"); return read(s).put("duplicate", true) }
        if (s.status == "completed") throw SyncHttpException(409, "session completed", errorCode = "session_completed")
        if (s.revision != expected) conflict(s, "revision_conflict")
        if (s.claimedBy != null && s.claimedBy != actor) conflict(s, "session_claimed")
        s.claimedBy = actor; s.status = "active"; s.revision++
        operations[operationId] = sessionId to hash
        change(s, "session", sessionId, "update", s.revision, JSONObject().put("session_id", sessionId).put("revision", s.revision).put("status", s.status))
        return read(s).put("duplicate", false)
    }

    private fun answer(sessionId: String, payload: JSONObject, actor: String): JSONObject {
        val s = session(sessionId)
        val slot = s.slots.firstOrNull { it.slotId == payload.getString("slot_id") } ?: throw SyncHttpException(404, "Không tìm thấy vị trí trong phiên.", errorCode = "not_found")
        val requestId = UUID.fromString(payload.getString("request_id")).toString()
        val occurred = OffsetDateTime.parse(payload.getString("occurred_at")).toInstant().truncatedTo(ChronoUnit.MILLIS)
        val hash = sha(JSONObject().put("session_id", sessionId).put("slot_id", slot.slotId).put("position", payload.getInt("position"))
            .put("request_id", requestId).put("rating", payload.getString("rating")).put("occurred_at", iso(occurred)).toString())
        answers[requestId]?.let { old ->
            if (old.payloadHash == hash) return JSONObject().put("status", "duplicate").put("revision", s.revision).put("request_id", requestId).put("slot_id", old.slotId).put("next_position", s.currentPosition)
            conflict(s, "request_id_conflict")
        }
        answers.values.firstOrNull { it.operationId == payload.getString("operation_id") }?.let { old ->
            if (old.payloadHash == hash) return JSONObject().put("status", "duplicate").put("revision", s.revision).put("request_id", old.requestId).put("slot_id", old.slotId).put("next_position", s.currentPosition)
            conflict(s, "operation_id_conflict")
        }
        if (s.status == "completed") throw SyncHttpException(409, "session completed", errorCode = "session_completed")
        if (s.revision != payload.getInt("expected_revision")) conflict(s, "revision_conflict")
        if (s.status != "active") throw SyncHttpException(409, "session not active", errorCode = "session_not_active")
        if (!s.srsReady) throw SyncHttpException(409, "Cần đồng bộ snapshot tiến độ trước.", errorCode = "srs_snapshot_required")
        if (requestId != slot.requestId || payload.getInt("position") != slot.position) conflict(s, "slot_identity_conflict")
        if (slot.status != "pending" || payload.getInt("position") != s.currentPosition) conflict(s, "slot_conflict")
        if (slot.unavailableReason != null) throw SyncHttpException(409, "content unavailable", errorCode = "content_unavailable")
        val key = Triple(slot.type, slot.pack, slot.item)
        val ladder = ReviewLadder.decodeOrDefault(s.algorithm.getString("ladder"))
        val ref = ItemRef(ItemType.valueOf(slot.type.uppercase()), slot.item)
        val result = SpacedRepetitionScheduler(ladder).schedule(ref, shared[key], ReviewRating.valueOf(payload.getString("rating")), occurred, ZoneId.of(s.algorithm.getString("time_zone")), requestId)
        shared[key] = result.progress; transitions++
        slot.status = "answered"; slot.answerRequestId = requestId
        s.revision++
        val next = s.slots.firstOrNull { it.position > slot.position && it.status == "pending" }
        if (next == null) { s.currentPosition = s.slots.size; s.status = "completed" } else s.currentPosition = next.position
        answers[requestId] = Answer(requestId, payload.getString("operation_id"), sessionId, slot.slotId, hash, payload.getString("rating"), iso(occurred), actor, legacy = false)
        val after = JSONObject().put("state", result.progress.state.name.lowercase()).put("step_index", result.progress.stepIndex)
            .put("interval_minutes", result.progress.intervalMinutes).put("due_at", result.progress.dueAt!!.atOffset(ZoneOffset.UTC).toString())
            .put("last_reviewed_at", occurred.atOffset(ZoneOffset.UTC).toString()).put("review_count", result.progress.reviewCount).put("lapse_count", result.progress.lapseCount)
        change(s, "answer", requestId, "insert", s.revision, JSONObject().put("session_id", sessionId).put("slot_id", slot.slotId).put("request_id", requestId)
            .put("rating", payload.getString("rating")).put("occurred_at", occurred.atOffset(ZoneOffset.UTC).toString().let { if (it.contains('.')) it else it.replace("Z", ".000Z") }).put("schedule_after", after))
        change(s, "slot", slot.slotId, "update", s.revision, JSONObject().put("session_id", sessionId).put("slot_id", slot.slotId).put("status", "answered"))
        change(s, "session", sessionId, "update", s.revision, JSONObject().put("session_id", sessionId).put("revision", s.revision).put("status", s.status).put("current_position", s.currentPosition))
        return JSONObject().put("status", "applied").put("duplicate", false).put("session_id", sessionId).put("revision", s.revision).put("slot_id", slot.slotId)
            .put("request_id", requestId).put("schedule", after).put("next_position", s.currentPosition).put("session_status", s.status)
    }

    private fun status(sessionId: String, payload: JSONObject): JSONObject {
        val s = session(sessionId)
        val operationId = payload.getString("operation_id")
        val hash = sha(JSONObject().put("kind", "status").put("session_id", sessionId).put("operation_id", operationId).put("expected_revision", payload.getInt("expected_revision")).put("status", payload.getString("status")).toString())
        operations[operationId]?.let { (sid, h) -> if (sid != sessionId || h != hash) conflict(s, "operation_id_conflict"); return read(s).put("duplicate", true) }
        if (s.revision != payload.getInt("expected_revision")) conflict(s, "revision_conflict")
        if (s.status == "completed" && payload.getString("status") != "completed") throw SyncHttpException(409, "session completed", errorCode = "session_completed")
        if (payload.getString("status") == "completed" && s.slots.any { it.status == "pending" }) throw SyncHttpException(409, "pending", errorCode = "session_has_pending_slots")
        s.status = payload.getString("status"); s.revision++
        operations[operationId] = sessionId to hash
        change(s, "session", sessionId, "update", s.revision, JSONObject().put("session_id", sessionId).put("revision", s.revision).put("status", s.status))
        return read(s)
    }

    private fun changesPage(query: String): String {
        val params = query.split('&').associate { it.substringBefore('=') to it.substringAfter('=') }
        val cursor = params["cursor"]?.toLong() ?: 0; val limit = params["limit"]?.toInt() ?: 200
        val rows = changes.filter { it.id > cursor }
        val page = rows.take(limit)
        val data = JSONArray()
        page.forEach { c ->
            data.put(JSONObject().put("cursor", c.id).put("session_id", c.sessionId).put("entity_type", c.entityType).put("entity_id", c.entityId)
                .put("operation", c.operation).put("version", c.version).put("changed_at", "2026-11-21T00:00:00Z").put("schema_version", "1.0").put("data", c.payload))
        }
        return JSONObject().put("data", JSONObject().put("data", data).put("next_cursor", page.lastOrNull()?.id ?: cursor).put("has_more", rows.size > limit)).toString()
    }

    private fun read(s: Session): JSONObject {
        val next = s.slots.filter { it.status == "pending" && it.unavailableReason == null }.minOfOrNull { it.position }
        return JSONObject().put("schema_version", "1.0").put("id", s.id).put("status", s.status).put("revision", s.revision)
            .put("total", s.slots.size).put("answered", s.slots.count { it.status == "answered" || it.answerRequestId != null })
            .put("current_position", s.currentPosition).put("next_position", next ?: JSONObject.NULL).put("srs_ready", s.srsReady)
            .put("algorithm", s.algorithm)
            .put("slots", JSONArray().apply {
                s.slots.forEach { put(JSONObject().put("slot_id", it.slotId).put("position", it.position).put("request_id", it.requestId)
                    .put("content_type", it.type).put("source_pack_id", it.pack).put("source_item_id", it.item).put("content_hash", it.hash)
                    .put("status", if (it.unavailableReason != null) "unavailable" else it.status).put("unavailable_reason", it.unavailableReason ?: JSONObject.NULL)) }
            })
    }

    private fun session(id: String) = sessions[id] ?: throw SyncHttpException(404, "Không tìm thấy phiên học đồng bộ.", errorCode = "not_found")

    private fun change(s: Session, type: String, entityId: String, op: String, version: Int, payload: JSONObject) {
        changes += Change(nextChange++, s.id, type, entityId, op, version, payload)
    }

    private fun conflict(s: Session, reason: String): Nothing {
        conflicts += reason
        throw SyncHttpException(409, "Phiên học đã thay đổi trên thiết bị khác. Hãy tải lại phiên trước khi tiếp tục.", errorCode = reason, currentRevision = s.revision)
    }

    private fun invalid(message: String) = SyncHttpException(422, message, errorCode = "validation_error")
    private fun data(json: JSONObject) = JSONObject().put("data", json).toString()
    private fun sha(text: String) = MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }

    companion object {
        fun iso(instant: Instant): String = SessionSyncer.iso(instant.toEpochMilli())
    }
}
