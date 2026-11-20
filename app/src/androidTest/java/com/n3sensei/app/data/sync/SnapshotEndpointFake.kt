package com.n3sensei.app.data.sync

import com.n3sensei.app.domain.repository.SyncHttpException
import java.util.UUID
import org.json.JSONObject

/**
 * In-memory `POST /sync/learning-progress/snapshots` following backend `router.py`
 * (`push_learning_progress_snapshot`): duplicate by ID + identical payload, 409 for a reused ID with
 * other content or a reused sequence, `stale` below the latest applied sequence. Test double only.
 */
class SnapshotEndpointFake {
    private class Receipt(val sequence: Long, val payload: String, val status: String, val items: Int)
    private val receipts = linkedMapOf<String, Receipt>()
    val applied = mutableListOf<JSONObject>()
    var requests = 0
    /** Fail the next N calls before answering (simulates timeouts / 5xx). */
    var failNext = 0
    var failWith: () -> Exception = { java.io.IOException("timeout") }
    /** Answer with a mismatching sequence once (bad acknowledgement). */
    var corruptNextAck = false
    /** Commit the snapshot but lose the response once (timeout after the server applied it). */
    var loseNextResponse = false

    fun handle(body: String): String {
        requests++
        if (failNext > 0) { failNext--; throw failWith() }
        val json = JSONObject(body)
        val id = UUID.fromString(json.getString("snapshot_id")).toString()
        val sequence = json.getLong("client_sequence")
        require(sequence >= 1)
        val items = json.getJSONArray("items")
        val keys = (0 until items.length()).map { items.getJSONObject(it).let { i -> i.getString("item_type") to i.getString("item_id") } }
        if (keys.size != keys.toSet().size) throw SyncHttpException(422, "repeated item")
        receipts[id]?.let { existing ->
            if (existing.payload != canonical(json)) throw SyncHttpException(409, "snapshot_id đã được dùng cho payload khác.")
            return ack(id, existing.sequence, if (existing.status == "applied") "duplicate" else "stale", existing.items)
        }
        if (receipts.values.any { it.sequence == sequence }) throw SyncHttpException(409, "client_sequence đã được dùng cho snapshot khác.")
        val latest = receipts.values.filter { it.status == "applied" }.maxOfOrNull { it.sequence } ?: 0
        val status = if (sequence <= latest) "stale" else "applied"
        receipts[id] = Receipt(sequence, canonical(json), status, items.length())
        if (status == "applied") applied += json
        if (loseNextResponse) { loseNextResponse = false; throw java.io.IOException("read timed out") }
        val ackSequence = if (corruptNextAck) { corruptNextAck = false; sequence + 1000 } else sequence
        return ack(id, ackSequence, status, if (status == "applied") items.length() else 0)
    }

    private fun canonical(json: JSONObject) = JSONObject(json.toString()).toString()

    private fun ack(id: String, sequence: Long, status: String, items: Int) = JSONObject().put("data", JSONObject()
        .put("snapshot_id", id).put("client_sequence", sequence).put("status", status)
        .put("accepted_items", items).put("received_at", "2026-11-20T04:30:02Z")).toString()
}
