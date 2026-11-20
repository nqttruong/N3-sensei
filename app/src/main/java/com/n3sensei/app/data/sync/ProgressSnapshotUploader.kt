package com.n3sensei.app.data.sync

import androidx.room.withTransaction
import com.n3sensei.app.data.local.N3Database
import com.n3sensei.app.data.local.dao.ProgressSnapshotRow
import com.n3sensei.app.data.local.entity.ReviewSessionEntity
import com.n3sensei.app.data.local.entity.SyncProgressOutboxEntity
import com.n3sensei.app.domain.repository.SyncHttpException
import java.security.MessageDigest
import java.time.Instant
import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject

/**
 * Learning-progress snapshot upload, contract `docs/android-learning-progress-sync.md` of JLPT AI
 * Review (`POST /api/v1/sync/learning-progress/snapshots`, schema `AndroidProgressSnapshotIn`).
 *
 * The snapshot is the full current `learning_progress` (+ stable lesson ID) and `review_sessions`
 * metadata, read in one Room transaction. Nothing is derived: no lesson completion, no study
 * minutes. A row the server schema would reject is left out and counted, never changed to fit.
 */
class ProgressSnapshotUploader(
    private val database: N3Database,
    private val clock: () -> Instant,
    private val newId: () -> String = { UUID.randomUUID().toString() },
) {
    private val dao = database.syncProgressDao()

    sealed interface Outcome {
        /** Room has not changed since the last snapshot this server acknowledged. */
        data object Unchanged : Outcome
        data class Acknowledged(val status: String, val sequence: Long, val acceptedItems: Int) : Outcome
    }

    /**
     * Sends the oldest pending snapshot (exact stored bytes) until acknowledged, then one fresh
     * snapshot if Room changed meanwhile. [post] throws on any non-2xx or network failure; the
     * outbox row then stays, with the same ID, sequence and payload, for the next run.
     */
    suspend fun upload(post: (body: String) -> String): Outcome {
        var last: Outcome = Outcome.Unchanged
        repeat(2) {
            val row = dao.oldestPending() ?: enqueueIfChanged() ?: return last
            last = send(row, post)
        }
        return last
    }

    private suspend fun send(row: SyncProgressOutboxEntity, post: (String) -> String): Outcome {
        val ack = try {
            JSONObject(post(row.payloadJson)).getJSONObject("data")
        } catch (error: Exception) {
            dao.recordFailure(row.snapshotId, error.message?.take(300))
            throw error
        }
        val status = ack.optString("status")
        val matches = ack.optString("snapshot_id").equals(row.snapshotId, ignoreCase = true) &&
            ack.optLong("client_sequence", -1) == row.clientSequence && status in ACK_STATUSES
        if (!matches) {
            val message = "Máy chủ xác nhận snapshot không khớp (ID/sequence/status); snapshot vẫn được giữ để gửi lại."
            dao.recordFailure(row.snapshotId, message)
            throw IllegalStateException(message)
        }
        val accepted = ack.optInt("accepted_items", 0)
        dao.acknowledge(row, status, accepted, clock().toEpochMilli())
        return Outcome.Acknowledged(status, row.clientSequence, accepted)
    }

    /** Builds the current snapshot; stores it with the next sequence unless identical to the acknowledged one. */
    private suspend fun enqueueIfChanged(): SyncProgressOutboxEntity? {
        val now = clock()
        val (items, sessions) = database.withTransaction { dao.progressRows() to dao.sessions() }
        val content = SnapshotContent.build(items, sessions, now)
        if (content.fingerprint == dao.state()?.ackedFingerprint) return null
        val snapshotId = newId()
        return dao.enqueue { sequence ->
            val body = JSONObject()
                .put("snapshot_id", snapshotId)
                .put("client_sequence", sequence)
                .put("generated_at", Instant.ofEpochMilli(now.toEpochMilli()).toString())
                .put("items", content.items)
                .put("sessions", content.sessions)
            SyncProgressOutboxEntity(snapshotId, sequence, now.toEpochMilli(), body.toString(), content.fingerprint,
                content.items.length(), content.sessions.length(), content.excluded)
        }
    }

    /** The items/sessions part of a snapshot, validated against `AndroidProgressSnapshotIn`. */
    internal class SnapshotContent(val items: JSONArray, val sessions: JSONArray, val excluded: Int, val fingerprint: String) {
        companion object {
            private const val MAX_ITEMS = 20_000
            private const val MAX_SESSIONS = 5_000
            private const val CLOCK_TOLERANCE_MILLIS = 5 * 60_000L

            fun build(rows: List<ProgressSnapshotRow>, sessionRows: List<ReviewSessionEntity>, now: Instant): SnapshotContent {
                val latest = now.toEpochMilli() + CLOCK_TOLERANCE_MILLIS
                val (validItems, badItems) = rows.partition { it.acceptable(latest) }
                check(validItems.size <= MAX_ITEMS) { "Có ${validItems.size} mục tiến độ, vượt giới hạn $MAX_ITEMS của máy chủ." }
                val items = JSONArray()
                validItems.sortedWith(compareBy({ it.itemType.name }, { it.itemId })).forEach { items.put(it.toJson()) }
                // sessionRows come newest first; the server keeps at most 5 000 per snapshot.
                val (validSessions, badSessions) = sessionRows.partition { it.acceptable(latest) }
                val kept = validSessions.take(MAX_SESSIONS).sortedBy { it.id }
                val sessions = JSONArray()
                kept.forEach { sessions.put(it.toJson()) }
                val excluded = badItems.size + badSessions.size + (validSessions.size - kept.size)
                val fingerprint = sha256(items.toString() + "\n" + sessions.toString())
                return SnapshotContent(items, sessions, excluded, fingerprint)
            }

            private fun ProgressSnapshotRow.acceptable(latest: Long) =
                itemId.length in 1..200 && (lessonId == null || lessonId.length in 1..200) &&
                    stepIndex in 0..100_000 && intervalMinutes in 0..100_000_000 &&
                    reviewCount in 0..10_000_000 && lapseCount in 0..10_000_000 &&
                    createdAt <= updatedAt && updatedAt <= latest && (lastReviewedAt == null || lastReviewedAt <= latest)

            private fun ReviewSessionEntity.acceptable(latest: Long) =
                id.length in 1..200 && planned in 0..100_000 && answered in 0..planned &&
                    lastActivityAt >= startedAt && lastActivityAt <= latest

            private fun ProgressSnapshotRow.toJson() = JSONObject()
                .put("item_type", itemType.name).put("item_id", itemId).put("lesson_id", lessonId ?: JSONObject.NULL)
                .put("state", state.name).put("step_index", stepIndex).put("interval_minutes", intervalMinutes)
                .put("due_at", dueAt?.let(::iso) ?: JSONObject.NULL)
                .put("last_reviewed_at", lastReviewedAt?.let(::iso) ?: JSONObject.NULL)
                .put("review_count", reviewCount).put("lapse_count", lapseCount)
                .put("created_at", iso(createdAt)).put("updated_at", iso(updatedAt))

            private fun ReviewSessionEntity.toJson() = JSONObject()
                .put("session_id", id).put("session_type", "REVIEW")
                .put("started_at", iso(startedAt)).put("last_activity_at", iso(lastActivityAt))
                .put("planned", planned).put("answered", answered).put("finished", finished)

            private fun iso(millis: Long) = Instant.ofEpochMilli(millis).toString()
            private fun sha256(text: String) = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it) }
        }
    }

    companion object {
        val ACK_STATUSES = setOf("applied", "duplicate", "stale")

        /** 401/403: the credential is revoked; retrying cannot help. */
        fun isRevoked(error: Throwable) = error is SyncHttpException && (error.code == 401 || error.code == 403)
    }
}
