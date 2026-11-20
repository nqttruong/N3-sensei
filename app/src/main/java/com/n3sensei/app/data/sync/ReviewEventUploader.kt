package com.n3sensei.app.data.sync

import android.util.Log
import com.n3sensei.app.data.local.N3Database
import com.n3sensei.app.data.local.entity.ReviewRecordEntity
import com.n3sensei.app.data.local.entity.ServerReviewEventEntity
import com.n3sensei.app.data.local.entity.SyncEventConflictEntity
import com.n3sensei.app.data.local.entity.SyncedReviewEventEntity
import com.n3sensei.app.domain.repository.SyncHttpException
import java.security.MessageDigest
import java.time.Instant
import java.time.OffsetDateTime
import org.json.JSONArray
import org.json.JSONObject

/**
 * `POST /sync/push` for review events, with HTTP 409 isolation.
 *
 * Backend rule (`router.py` push): `request_id` is unique **server-wide**; a repeat is a duplicate
 * only when it comes from the **same paired device** with identical fields, otherwise the whole
 * request fails with 409 "request_id đã được dùng cho sự kiện khác" (and is rolled back). A device
 * that re-pairs gets a new device ID, so history it uploaded under the old pairing is refused.
 *
 * What this class does, without ever changing a local event or its request_id:
 * 1. Compares each event with the server's own copy from `/sync/changes` (`android_review_event`).
 *    Identical → already on the server, not sent. Different → a proven conflict, not sent.
 * 2. Sends the rest; on 409 it splits the batch until the refused event(s) are isolated, so the
 *    independent events are still acknowledged and only the refused ones are parked.
 * 3. Parks each refused event in `sync_event_conflicts` with a payload fingerprint. A parked event is
 *    re-sent only after a new pairing (different credential) or an explicit retry, never in a loop.
 */
class ReviewEventUploader(private val database: N3Database, private val clock: () -> Instant) {
    private val dao = database.syncEventConflictDao()

    /** One event as sent. [requestId] is lower case, as the server returns it. */
    class PushEvent(
        val requestId: String, val source: String, val localId: String, val itemType: String,
        val reviewedAt: Long, val json: JSONObject, val fingerprint: String,
    )

    /** Who is sending: diagnostics only (device ID is not secret; the tag is a short hash, not the credential). */
    data class Sender(val deviceId: String?, val credentialTag: String)

    data class Result(val acknowledged: Set<String>, val alreadyOnServer: Set<String>, val conflicts: Set<String>) {
        val settled: Set<String> get() = acknowledged + alreadyOnServer + conflicts
    }

    /**
     * Every event in [events] ends acknowledged, already on the server, or parked as a conflict;
     * any other failure (network, 5xx, 401, 422, bad acknowledgement) throws and nothing is settled
     * by the caller, so its cursor/outbox stays where it was.
     */
    suspend fun push(events: List<PushEvent>, sender: Sender, post: (String) -> String): Result {
        if (events.isEmpty()) return Result(emptySet(), emptySet(), emptySet())
        val now = clock().toEpochMilli()
        val onServer = dao.serverEvents(events.map { it.requestId }).associateBy { it.requestId }
        val same = mutableSetOf<String>(); val conflicts = mutableSetOf<String>(); val toSend = mutableListOf<PushEvent>()
        for (event in events) {
            val server = onServer[event.requestId]
            when {
                server == null -> toSend += event
                server.payloadFingerprint == event.fingerprint -> { same += event.requestId; settleIfParked(event.requestId, SyncEventConflictEntity.RESOLVED_SAME_ON_SERVER, now) }
                else -> { conflicts += event.requestId; park(event, "Máy chủ đã có sự kiện khác với request_id này (đối chiếu qua /sync/changes).", sender, now, SyncEventConflictEntity.CONFIRMED_DIFFERENT) }
            }
        }
        val acknowledged = mutableSetOf<String>()
        sendIsolating(toSend, post, acknowledged) { event, message ->
            conflicts += event.requestId
            park(event, message, sender, now, null)
        }
        acknowledged.forEach { settleIfParked(it, SyncEventConflictEntity.RESOLVED_ACCEPTED, now) }
        return Result(acknowledged, same, conflicts)
    }

    private suspend fun sendIsolating(
        batch: List<PushEvent>, post: (String) -> String, acknowledged: MutableSet<String>,
        onConflict: suspend (PushEvent, String?) -> Unit,
    ) {
        if (batch.isEmpty()) return
        val body = JSONObject().put("events", JSONArray().apply { batch.forEach { put(it.json) } }).toString()
        val response = try {
            post(body)
        } catch (error: SyncHttpException) {
            if (error.code != 409) throw error
            if (batch.size == 1) { onConflict(batch.single(), error.detail); return }
            val half = batch.size / 2
            sendIsolating(batch.subList(0, half), post, acknowledged, onConflict)
            sendIsolating(batch.subList(half, batch.size), post, acknowledged, onConflict)
            return
        }
        val ack = JSONObject(response).getJSONObject("data")
        val ids = (ack.getJSONArray("accepted").strings() + ack.getJSONArray("duplicates").strings()).map { it.lowercase() }.toSet()
        check(ids == batch.map { it.requestId }.toSet()) { "Máy chủ chưa xác nhận toàn bộ review event; hàng đợi vẫn được giữ." }
        acknowledged += ids
    }

    private suspend fun park(event: PushEvent, message: String?, sender: Sender, now: Long, resolution: String?) {
        val existing = dao.conflict(event.requestId)
        dao.putConflict(SyncEventConflictEntity(
            requestId = event.requestId, source = event.source, localId = event.localId, itemType = event.itemType,
            reviewedAt = event.reviewedAt, payloadFingerprint = event.fingerprint, serverMessage = message?.take(300),
            deviceId = sender.deviceId, credentialTag = sender.credentialTag, detectedAt = existing?.detectedAt ?: now,
            lastAttemptAt = now, attemptCount = (existing?.attemptCount ?: 0) + 1, resolution = resolution, resolvedAt = null,
        ))
        // Diagnostics without secrets: local id, masked request id, type, time, short fingerprint, device id.
        Log.w(TAG, "push 409 source=${event.source} local=${event.localId.take(12)} request=${mask(event.requestId)} " +
            "type=${event.itemType} reviewedAt=${Instant.ofEpochMilli(event.reviewedAt)} fp=${event.fingerprint.take(12)} " +
            "device=${sender.deviceId?.take(8)} resolution=${resolution ?: "open"} server=\"${message?.take(120)}\"")
    }

    private suspend fun settleIfParked(requestId: String, resolution: String, now: Long) {
        val existing = dao.conflict(requestId) ?: return
        if (existing.resolution == null || existing.resolution == SyncEventConflictEntity.CONFIRMED_DIFFERENT && resolution == SyncEventConflictEntity.RESOLVED_ACCEPTED) {
            dao.putConflict(existing.copy(resolution = resolution, resolvedAt = now))
        }
    }

    /** Settles open conflicts against the server copies pulled since (no request is sent). */
    suspend fun reconcileWithServerCopies() {
        val open = dao.openConflicts().filter { it.resolution == null }
        if (open.isEmpty()) return
        val now = clock().toEpochMilli()
        val server = dao.serverEvents(open.map { it.requestId }).associateBy { it.requestId }
        open.forEach { conflict ->
            val copy = server[conflict.requestId] ?: return@forEach
            dao.putConflict(if (copy.payloadFingerprint == conflict.payloadFingerprint) {
                conflict.copy(resolution = SyncEventConflictEntity.RESOLVED_SAME_ON_SERVER, resolvedAt = now)
            } else {
                conflict.copy(resolution = SyncEventConflictEntity.CONFIRMED_DIFFERENT)
            })
        }
    }

    /**
     * Open (unproven) conflicts to try again: those last tried with another credential (a new
     * pairing), or all of them when the learner asks. Proven-different ones are never re-sent.
     */
    suspend fun retryCandidates(currentTag: String, force: Boolean): List<SyncEventConflictEntity> =
        dao.openConflicts().filter { it.resolution == null && (force || it.credentialTag != currentTag) }

    /** Stores the server's fingerprint of an `android_review_event` change (from any device). */
    suspend fun rememberServerEvent(data: JSONObject, cursor: Long) {
        val requestId = data.optString("request_id").lowercase().takeIf { it.isNotBlank() } ?: return
        val fingerprint = runCatching {
            fingerprint(data.getString("item_type"), data.getString("item_id"), data.getString("rating"),
                millis(data.getString("reviewed_at")), data.getLong("interval_before_minutes"),
                data.getLong("interval_after_minutes"), millis(data.getString("due_at_after")))
        }.getOrNull() ?: return
        dao.putServerEvent(ServerReviewEventEntity(requestId, fingerprint, cursor))
    }

    companion object {
        private const val TAG = "N3Sync"

        /** The fields the server compares, in its order; timestamps as epoch millis (Room precision). */
        fun fingerprint(itemType: String, itemId: String, rating: String, reviewedAt: Long, before: Long, after: Long, dueAt: Long): String =
            MessageDigest.getInstance("SHA-256")
                .digest("$itemType|$itemId|$rating|$reviewedAt|$before|$after|$dueAt".toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it) }

        fun mask(requestId: String) = requestId.take(8) + "…" + requestId.takeLast(4)

        private fun millis(iso: String) = OffsetDateTime.parse(iso).toInstant().toEpochMilli()
        private fun JSONArray.strings() = (0 until length()).map { getString(it) }

        fun of(record: ReviewRecordEntity): PushEvent {
            val requestId = record.requestId!!.lowercase()
            val json = JSONObject().put("request_id", requestId).put("item_type", record.itemType.name).put("item_id", record.itemId)
                .put("rating", record.rating.name).put("reviewed_at", Instant.ofEpochMilli(record.reviewedAt).toString())
                .put("interval_before_minutes", record.intervalBeforeMinutes).put("interval_after_minutes", record.intervalAfterMinutes)
                .put("due_at_after", Instant.ofEpochMilli(record.dueAtAfter).toString())
            return PushEvent(requestId, SyncEventConflictEntity.SOURCE_REVIEW_RECORD, record.id.toString(), record.itemType.name,
                record.reviewedAt, json, fingerprint(record.itemType.name, record.itemId, record.rating.name, record.reviewedAt,
                    record.intervalBeforeMinutes, record.intervalAfterMinutes, record.dueAtAfter))
        }

        fun of(event: SyncedReviewEventEntity): PushEvent {
            val requestId = event.requestId.lowercase()
            val json = JSONObject().put("request_id", requestId).put("item_type", event.itemType).put("item_id", event.itemId)
                .put("rating", event.rating).put("reviewed_at", Instant.ofEpochMilli(event.reviewedAtEpochMillis).toString())
                .put("interval_before_minutes", event.intervalBeforeMinutes).put("interval_after_minutes", event.intervalAfterMinutes)
                .put("due_at_after", Instant.ofEpochMilli(event.dueAtAfterEpochMillis).toString())
            return PushEvent(requestId, SyncEventConflictEntity.SOURCE_JLPT_EVENT, event.requestId, event.itemType,
                event.reviewedAtEpochMillis, json, fingerprint(event.itemType, event.itemId, event.rating, event.reviewedAtEpochMillis,
                    event.intervalBeforeMinutes, event.intervalAfterMinutes, event.dueAtAfterEpochMillis))
        }
    }
}
