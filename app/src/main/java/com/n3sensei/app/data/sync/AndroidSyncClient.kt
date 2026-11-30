package com.n3sensei.app.data.sync

import kotlinx.coroutines.flow.combine
import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.core.content.edit
import androidx.room.withTransaction
import com.n3sensei.app.data.local.N3Database
import com.n3sensei.app.data.local.dao.ProgressDao
import com.n3sensei.app.data.local.entity.*
import com.n3sensei.app.domain.repository.SyncRepository
import com.n3sensei.app.domain.repository.SyncStatus
import com.n3sensei.app.domain.repository.SyncHttpException
import com.n3sensei.app.domain.repository.QrPairingProgress
import com.n3sensei.app.domain.repository.QrPairingStatus
import java.security.SecureRandom
import com.n3sensei.app.domain.model.JlptKnowledge
import com.n3sensei.app.domain.model.JlptQuestion
import com.n3sensei.app.domain.model.JlptReviewItem
import com.n3sensei.app.domain.model.JlptMistakeDetail
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.KeyStore
import java.time.Instant
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import com.n3sensei.app.domain.repository.ProgressSyncStatus
import com.n3sensei.app.domain.repository.ReviewEventSyncStatus
import com.n3sensei.app.domain.repository.ConflictSummary
import com.n3sensei.app.domain.repository.SessionSyncStatus
import com.n3sensei.app.data.local.entity.SyncEventConflictEntity
import java.security.MessageDigest
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import com.n3sensei.app.domain.repository.SyncRun
import com.n3sensei.app.domain.repository.SyncStep
import com.n3sensei.app.domain.repository.SyncStepState
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/** Explicit HTTPS sync. Remote state is confined to `synced_*`; legacy SRS tables are read-only. */
fun interface SyncTransport {
    /** [claimTicket] is sent as `X-Claim-Ticket` (QR pairing). Non-2xx answers throw [SyncHttpException]. */
    fun request(url: String, method: String, pairingKey: String?, bearer: String?, body: String?, claimTicket: String?): String
}

class HttpsSyncTransport : SyncTransport {
    override fun request(url: String, method: String, pairingKey: String?, bearer: String?, body: String?, claimTicket: String?): String {
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = method; connectTimeout = 10_000; readTimeout = 20_000; doOutput = body != null
            instanceFollowRedirects = false
            setRequestProperty("Accept", "application/json")
            if (body != null) setRequestProperty("Content-Type", "application/json")
            pairingKey?.let { setRequestProperty("X-Pairing-Key", it) }
            bearer?.let { setRequestProperty("Authorization", "Bearer $it") }
            claimTicket?.let { setRequestProperty("X-Claim-Ticket", it) }
        }
        return try {
            if (body != null) connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val text = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (code !in 200..299) {
                val json = runCatching { JSONObject(text) }.getOrNull()
                val error = json?.optJSONObject("error")
                val detail = ((json?.opt("detail") as? String) ?: error?.optString("message")?.takeIf { it.isNotBlank() })?.take(200)
                val details = error?.optJSONObject("details")
                throw SyncHttpException(
                    code, detail, connection.getHeaderField("Retry-After")?.toLongOrNull(),
                    errorCode = error?.optString("code")?.takeIf { it.isNotBlank() }?.take(80),
                    currentRevision = details?.takeIf { it.has("current_revision") && !it.isNull("current_revision") }?.optInt("current_revision"),
                )
            }
            text
        } finally { connection.disconnect() }
    }
}

class AndroidSyncClient(
    context: Context,
    private val database: N3Database,
    private val transport: SyncTransport = HttpsSyncTransport(),
    private val backgroundSync: BackgroundSyncScheduler = WorkManagerSyncScheduler(context.applicationContext),
    private val clock: () -> Instant = Instant::now,
    private val random: SecureRandom = SecureRandom(),
) : SyncRepository {
    private val progressDao: ProgressDao = database.progressDao()
    private val syncDao = database.syncDao()
    private val progressSyncDao = database.syncProgressDao()
    private val snapshots = ProgressSnapshotUploader(database, clock)
    private val conflictDao = database.syncEventConflictDao()
    private val events = ReviewEventUploader(database, clock)
    private val sessions = SessionSyncer(database, clock)
    private val _syncRun = MutableStateFlow<SyncRun?>(null)
    private val sessionDao = database.sessionContinuityDao()
    /** One sync at a time (Settings button and WorkManager share this instance): one snapshot writer per device. */
    private val syncMutex = Mutex()
    private val preferences = context.applicationContext.getSharedPreferences("android_sync", Context.MODE_PRIVATE)

    override fun isPaired(): Boolean = readToken() != null
    override fun serverUrl(): String = preferences.getString(KEY_SERVER, "").orEmpty()

    override suspend fun pair(serverUrl: String, pairingKey: String, deviceName: String): String = withContext(Dispatchers.IO) {
        val base = normalizeBaseUrl(serverUrl)
        val response = request("$base/api/v1/sync/pair", "POST", pairingKey = pairingKey,
            body = JSONObject().put("device_name", deviceName).toString())
        val data = JSONObject(response).getJSONObject("data")
        storeDeviceCredential(base, data.getString("access_token"), data.optString("device_id").takeIf { it.isNotBlank() },
            data.optString("device_name").ifBlank { deviceName })
        "Đã ghép nối thiết bị ${data.getString("device_name")}. Hãy đồng bộ để tải nội dung."
    }

    override suspend fun startQrPairing(qrText: String, deviceName: String): QrPairingProgress = withContext(Dispatchers.IO) {
        check(!isPaired()) { "Thiết bị đã ghép nối. Hãy ngắt kết nối trước khi ghép nối lại." }
        val payload = QrPairingPayload.parse(qrText, clock()).getOrThrow()
        val name = deviceName.trim().take(120)
        require(name.isNotEmpty()) { "Tên thiết bị không được để trống." }
        // The credential is generated and stored before the claim; a retry of the same session reuses it.
        val pending = readPendingQr()?.takeIf { it.sessionId == payload.sessionId && it.serverUrl == payload.baseUrl }
            ?: PendingQr(payload.sessionId, payload.baseUrl, name, newDeviceCredential(), null, null, payload.expiresAt.toEpochMilli())
        writePendingQr(pending)
        val claimed = try {
            val data = JSONObject(request("${pending.serverUrl}/api/v1/sync/qr-sessions/${pending.sessionId}/claim", "POST",
                body = JSONObject().put("challenge", payload.challenge).put("device_name", pending.deviceName)
                    .put("device_credential", pending.credential).toString())).getJSONObject("data")
            val ticket = data.getString("claim_ticket")
            val code = data.getString("confirmation_code")
            require(TICKET.matches(ticket) && CODE.matches(code)) { "Máy chủ trả dữ liệu ghép nối không hợp lệ." }
            pending.copy(claimTicket = ticket, confirmationCode = code).also(::writePendingQr)
        } catch (error: Exception) {
            // A rejected claim (bad/used QR, other device) cannot succeed with this credential; a network error can.
            if (error !is IOException || (error is SyncHttpException && !error.temporary)) clearPendingQr()
            throw error
        }
        val ready = JSONObject(request("${claimed.serverUrl}/api/v1/sync/qr-sessions/${claimed.sessionId}/ready", "POST",
            claimTicket = claimed.claimTicket)).getJSONObject("data")
        handleSessionStatus(claimed, ready.getString("status"), ready)
    }

    override suspend fun checkQrPairing(): QrPairingProgress = withContext(Dispatchers.IO) {
        val pending = readPendingQr() ?: error("Không có phiên ghép nối QR đang chờ.")
        val ticket = pending.claimTicket ?: run { clearPendingQr(); error("Phiên QR chưa được nhận. Hãy quét lại mã.") }
        val data = try {
            JSONObject(request("${pending.serverUrl}/api/v1/sync/qr-sessions/${pending.sessionId}", "GET", claimTicket = ticket)).getJSONObject("data")
        } catch (error: SyncHttpException) {
            // A 401/404 may come from a proxy or tunnel hiccup. The pending session (with the
            // credential Web will bind on confirmation) is kept until it expires, never dropped on one answer.
            if (clock().toEpochMilli() > pending.expiresAtMillis + QR_EXPIRY_GRACE_MILLIS) clearPendingQr()
            throw error
        }
        handleSessionStatus(pending, data.getString("status"), data)
    }

    override suspend fun cancelQrPairing() = withContext(Dispatchers.IO) { clearPendingQr() }

    override fun pendingQrPairing(): QrPairingProgress? = readPendingQr()?.takeIf { it.claimTicket != null }?.toProgress(QrPairingStatus.AWAITING_CONFIRMATION)

    private suspend fun handleSessionStatus(pending: PendingQr, rawStatus: String, data: JSONObject): QrPairingProgress {
        val status = runCatching { QrPairingStatus.valueOf(rawStatus) }.getOrNull()
            ?: error("Trạng thái phiên QR không mong đợi: ${rawStatus.take(40)}")
        when {
            status == QrPairingStatus.PAIRED -> {
                require(!data.isNull("device_id")) { "Máy chủ báo PAIRED nhưng không có thiết bị." }
                storeDeviceCredential(pending.serverUrl, pending.credential, data.optString("device_id").takeIf { it.isNotBlank() }, pending.deviceName)
                clearPendingQr()
            }
            status.terminal -> clearPendingQr()
        }
        return pending.toProgress(status)
    }

    /** Stores the bearer credential; a different server than the one Room mirrors starts a clean pull and re-upload. */
    private suspend fun storeDeviceCredential(base: String, credential: String, deviceId: String?, deviceName: String) {
        val dataServer = preferences.getString(KEY_DATA_SERVER, null) ?: preferences.getString(KEY_SERVER, null)
        if (dataServer != base) {
            database.withTransaction {
                syncDao.putCheckpoint(SyncCheckpointEntity())
                progressSyncDao.forgetAcknowledgement()
            }
            preferences.edit { putLong(KEY_LAST_REVIEW_ID, 0L).putInt(KEY_SKIPPED_HISTORY, 0).putInt(KEY_SAME_ON_SERVER, 0) }
        }
        // commit = true: the credential is on disk before the UI reports "Đã kết nối".
        preferences.edit(commit = true) { putString(KEY_SERVER, base).putString(KEY_DATA_SERVER, base)
            .putString(KEY_TOKEN, encrypt(credential)).putString(KEY_DEVICE_ID, deviceId)
            .putString(KEY_DEVICE_NAME, deviceName.take(120)).remove(KEY_CREDENTIAL_REJECTED) }
        // Pairing is complete once the credential is stored; background scheduling is best effort
        // (a failure here used to abort the QR status check and leave Settings "not paired").
        runCatching { backgroundSync.schedule() }
    }

    /**
     * 1. device credential, 2. content pull (also the server's copies of review events),
     * 3. review events + history (409s isolated and parked), 4. progress snapshot,
     * 5. review sessions (pull Web answers, manifests, answers, pause/resume; [SessionSyncer]).
     * Each step is reported on its own; a revoked credential (401/403) stops everything.
     * Local data is never deleted after a successful push.
     */
    override suspend fun syncNow(): String = withContext(Dispatchers.IO) {
        syncMutex.withLock {
            val server = preferences.getString(KEY_SERVER, null) ?: error("Hãy ghép nối máy chủ trước.")
            val token = readToken() ?: error("Khóa thiết bị không còn dùng được. Hãy ghép nối lại.")
            val failures = mutableListOf<Pair<String, Exception>>()
            val parts = mutableListOf<String>()
            _syncRun.value = SyncRun(STEP_NAMES.map { SyncStep(it) }, running = true)
            fun mark(name: String, change: (SyncStep) -> SyncStep) {
                _syncRun.value = _syncRun.value?.let { run -> run.copy(steps = run.steps.map { if (it.name == name) change(it) else it }) }
            }
            suspend fun step(name: String, block: suspend () -> String) {
                mark(name) { it.copy(state = SyncStepState.RUNNING) }
                try {
                    val result = block()
                    parts += result
                    mark(name) { it.copy(state = SyncStepState.DONE, detail = result) }
                } catch (error: Exception) {
                    val http = error as? SyncHttpException
                    mark(name) {
                        it.copy(state = SyncStepState.FAILED, detail = error.message?.take(300), httpCode = http?.code, errorCode = http?.errorCode,
                            retryable = error is IOException && (http == null || http.temporary))
                    }
                    if (ProgressSnapshotUploader.isRevoked(error)) {
                        preferences.edit { putBoolean(KEY_CREDENTIAL_REJECTED, true) }
                        _syncRun.value = _syncRun.value?.let { run ->
                            run.copy(running = false, steps = run.steps.map { s -> if (s.state == SyncStepState.PENDING) s.copy(state = SyncStepState.SKIPPED) else s })
                        }
                        recordSyncError(error.message); throw error
                    }
                    failures += name to error
                }
            }
            // Pull first: it brings the server's copies of review events, used to explain any 409.
            step(STEP_PULL) { indexServerReviewEvents(server, token); "tải ${pullChanges(server, token)} thay đổi" }
            step(STEP_HISTORY) { uploadReviewEvents(server, token, retryAll = false) }
            var snapshotReady = false
            step(STEP_PROGRESS) {
                val post: (String) -> String = { body -> requestWithRetry("$server/api/v1/sync/learning-progress/snapshots", "POST", token, body) }
                var outcome = snapshots.upload(post)
                // A new pairing is a new server device with no snapshot yet: send the current one again.
                if (outcome == ProgressSnapshotUploader.Outcome.Unchanged && preferences.getString(KEY_SNAPSHOT_PAIRING, null) != credentialTag(token)) {
                    progressSyncDao.forgetAcknowledgement()
                    outcome = snapshots.upload(post)
                }
                if (outcome is ProgressSnapshotUploader.Outcome.Acknowledged) preferences.edit { putString(KEY_SNAPSHOT_PAIRING, credentialTag(token)) }
                snapshotReady = preferences.getString(KEY_SNAPSHOT_PAIRING, null) == credentialTag(token) && progressSyncDao.pendingCount() == 0
                when (outcome) {
                    ProgressSnapshotUploader.Outcome.Unchanged -> "tiến độ không đổi"
                    is ProgressSnapshotUploader.Outcome.Acknowledged -> "snapshot tiến độ #${outcome.sequence}: ${outcome.status}"
                }
            }
            step(STEP_SESSIONS) {
                val gates = SessionSyncer.Gates(snapshotReady, preferences.getLong(KEY_LAST_REVIEW_ID, 0L))
                "phiên học: " + sessions.sync(server, sessionHttp(server, token), gates).describe()
            }
            _syncRun.value = _syncRun.value?.copy(running = false)
            if (failures.isEmpty()) {
                preferences.edit { remove(KEY_CREDENTIAL_REJECTED) }
                val checkpoint = syncDao.checkpoint(SyncCheckpointEntity.CHECKPOINT_ID)?.copy(
                    lastSuccessAtEpochMillis = System.currentTimeMillis(), lastError = null,
                ) ?: SyncCheckpointEntity(lastSuccessAtEpochMillis = System.currentTimeMillis())
                val open = conflictDao.unresolvedCount() + conflictDao.differentCount()
                syncDao.putCheckpoint(if (open == 0) checkpoint else checkpoint.copy(
                    lastError = "Còn $open lượt ôn bị máy chủ từ chối (xung đột); chưa đồng bộ đầy đủ."))
                if (open == 0) "Đồng bộ hoàn tất: ${parts.joinToString(", ")}."
                else "Đồng bộ xong nhưng còn $open sự kiện ôn bị máy chủ từ chối (xung đột): ${parts.joinToString(", ")}."
            } else {
                val summary = failures.joinToString("; ") { (name, error) -> "$name: ${error.message}" }
                recordSyncError(summary)
                throw failures.first().second
            }
        }
    }

    override suspend fun retryConflicts(): String = withContext(Dispatchers.IO) {
        syncMutex.withLock {
            val server = preferences.getString(KEY_SERVER, null) ?: error("Hãy ghép nối máy chủ trước.")
            val token = readToken() ?: error("Khóa thiết bị không còn dùng được. Hãy ghép nối lại.")
            indexServerReviewEvents(server, token)
            uploadReviewEvents(server, token, retryAll = true)
        }
    }

    override suspend fun refreshSessions() = withContext(Dispatchers.IO) {
        val server = preferences.getString(KEY_SERVER, null) ?: return@withContext
        val token = readToken() ?: return@withContext
        if (!syncMutex.tryLock()) return@withContext // a full sync is running; it pulls too
        try {
            runCatching { sessions.pullOnly(server, sessionHttp(server, token)) }
        } finally { syncMutex.unlock() }
        Unit
    }

    override fun deviceName(): String = preferences.getString(KEY_DEVICE_NAME, "").orEmpty()

    override fun observeSyncRun(): Flow<SyncRun?> = _syncRun.asStateFlow()

    override suspend fun changeServerUrl(newUrl: String): String = withContext(Dispatchers.IO) {
        syncMutex.withLock {
            val old = preferences.getString(KEY_SERVER, null) ?: error("Hãy ghép nối máy chủ trước.")
            val token = readToken() ?: error("Khóa thiết bị không còn dùng được. Hãy ghép nối lại.")
            val base = normalizeBaseUrl(newUrl)
            if (base == old) return@withLock "Địa chỉ máy chủ không đổi."
            // Read-only, device-authenticated: 2xx proves the same server knows this credential.
            val cursor = syncDao.checkpoint(SyncCheckpointEntity.CHECKPOINT_ID)?.cursor ?: 0L
            request("$base/api/v1/sync/changes?cursor=$cursor&limit=1", "GET", bearer = token)
            database.withTransaction { sessionDao.moveServer(old, base) }
            preferences.edit(commit = true) {
                putString(KEY_SERVER, base)
                if (preferences.getString(KEY_DATA_SERVER, null) == old) putString(KEY_DATA_SERVER, base)
                if (preferences.getString(KEY_EVENT_INDEX_SERVER, null) == old) putString(KEY_EVENT_INDEX_SERVER, base)
                remove(KEY_CREDENTIAL_REJECTED)
            }
            "Đã chuyển sang $base. Khóa thiết bị, lịch sử và hàng chờ đồng bộ được giữ nguyên."
        }
    }

    override suspend fun acknowledgeSessionConflicts(): Int = withContext(Dispatchers.IO) { sessionDao.acknowledgeSlotConflicts() }

    private fun sessionHttp(server: String, token: String) = SessionSyncer.Http { method, path, body ->
        requestWithRetry("$server/api/v1/sync/learning-sessions$path", method, token, body)
    }

    private suspend fun recordSyncError(message: String?) {
        runCatching {
            val current = syncDao.checkpoint(SyncCheckpointEntity.CHECKPOINT_ID) ?: SyncCheckpointEntity()
            syncDao.putCheckpoint(current.copy(lastError = message?.take(300)))
        }
    }

    /** Backward compatible Settings action now performs full pull + upload, not upload-only. */
    override suspend fun pushReviews(): String = syncNow()

    override suspend fun disconnect() = withContext(Dispatchers.IO) {
        val server = preferences.getString(KEY_SERVER, null)
        val token = readToken()
        try {
            if (server != null && token != null) request("$server/api/v1/sync/disconnect", "POST", bearer = token)
        } finally {
            preferences.edit(commit = true) { remove(KEY_TOKEN).remove(KEY_SERVER).remove(KEY_CREDENTIAL_REJECTED).remove(KEY_DEVICE_NAME) }
            runCatching { backgroundSync.cancel() }
        }
    }

    override suspend fun status(): SyncStatus {
        val checkpoint = syncDao.checkpoint(SyncCheckpointEntity.CHECKPOINT_ID)
        return SyncStatus(checkpoint?.lastSuccessAtEpochMillis, checkpoint?.downloadedCount ?: 0L,
            syncDao.knowledgeCount(), conflictDao.pendingJlptCount(), checkpoint?.lastError,
            pendingHistory = progressDao.countSyncEventsAfter(preferences.getLong(KEY_LAST_REVIEW_ID, 0L)) +
                progressSyncDao.countWithoutRequestId(),
            skippedHistory = preferences.getInt(KEY_SKIPPED_HISTORY, 0),
            progress = progressSyncDao.state().let { state ->
                val pending = progressSyncDao.oldestPending()
                ProgressSyncStatus(progressSyncDao.pendingCount(), state?.ackedAt, state?.ackedStatus, state?.ackedSequence,
                    state?.ackedItems, pending?.lastError, pending?.attemptCount ?: 0, pending?.excludedCount)
            },
            events = ReviewEventSyncStatus(
                synced = (conflictDao.historyUpTo(preferences.getLong(KEY_LAST_REVIEW_ID, 0L)) - conflictDao.openReviewRecordConflicts()).coerceAtLeast(0),
                conflictsOpen = conflictDao.unresolvedCount(),
                conflictsDifferent = conflictDao.differentCount(),
                sameOnServer = conflictDao.sameOnServerCount() + preferences.getInt(KEY_SAME_ON_SERVER, 0),
                latestConflicts = conflictDao.latestOpen(5).map {
                    ConflictSummary(ReviewEventUploader.mask(it.requestId), it.itemType, it.reviewedAt,
                        it.resolution == SyncEventConflictEntity.CONFIRMED_DIFFERENT, it.serverMessage)
                },
            ),
            sessions = SessionSyncStatus(
                pendingOperations = sessionDao.pendingOperationCount(),
                waitingUpload = sessionDao.sessionCount("PENDING_UPLOAD"),
                synced = sessionDao.sessionCount("SYNCED"),
                localOnly = sessionDao.sessionCount("LOCAL_ONLY") + sessionDao.sessionCount("CONFLICT") + sessionDao.sessionCount("REJECTED") +
                    sessionDao.offlineOnlySessionCount(),
                slotConflicts = sessionDao.openSlotConflicts(),
                webAnswers = sessionDao.webAnswers(),
                srsDivergent = sessionDao.divergentSlots(),
                lastPullAtMillis = serverUrl().takeIf { it.isNotBlank() }?.let { sessionDao.cursor(it)?.pulledAt },
                problems = sessionDao.latestProblems(5).map { "${it.kind.lowercase()} · ${it.errorCode ?: it.state}: ${it.lastError.orEmpty().take(120)}" },
            ),
            credentialRejected = preferences.getBoolean(KEY_CREDENTIAL_REJECTED, false))
    }

    override fun observeKnowledge(): Flow<List<JlptKnowledge>> = syncDao.observeKnowledgeItems().map { rows ->
        rows.map { row ->
            val links = JSONArray(row.linkedQuestionIdsJson).strings().map(::namespaceServerId)
            JlptKnowledge(row.id, row.knowledgeType, row.title, row.content, links, levelCode(row.jlptLevel))
        }
    }

    /** Question id → level code of its exam ("N2"); questions of an exam with an unknown level are absent. */
    private val questionLevels: Flow<Map<String, String>> = syncDao.observeQuestionLevels().map { rows ->
        rows.mapNotNull { row -> levelCode(row.level)?.let { row.id to it } }.toMap()
    }

    override fun observeMistakes(): Flow<List<JlptQuestion>> = combine(syncDao.observeMistakes(), questionLevels) { rows, levels ->
        rows.map { JlptQuestion(it.id, it.questionNumber, it.content, it.options, it.answerIndex, levels[it.id]) }
    }
    override fun observeReviewItems(): Flow<List<JlptReviewItem>> = combine(syncDao.observeReviewItems(), questionLevels, syncDao.observeKnowledgeItems()) { rows, levels, knowledge ->
        val knowledgeLevels = knowledge.associate { it.id to levelCode(it.jlptLevel) }
        rows.map {
            val level = it.sourceQuestionId?.let(levels::get) ?: it.knowledgeId?.let(knowledgeLevels::get)
            JlptReviewItem(it.id, it.serverId, it.reviewType, it.sourceQuestionId, it.knowledgeId, it.localIntervalMinutes, it.localStepIndex, level)
        }
    }
    override fun observePendingEventCount(): Flow<Int> = syncDao.observePendingCount()
    override suspend fun mistakeDetail(question: JlptQuestion): JlptMistakeDetail {
        val explanation = syncDao.explanation(question.id)
        return JlptMistakeDetail(question, syncDao.latestAnswer(question.id)?.selectedIndex,
            explanation?.takeIf { it.available }?.explanationJson)
    }
    override suspend fun recordOfflineReview(item: JlptReviewItem, rating: String) = withContext(Dispatchers.IO) {
        require(rating in setOf("AGAIN", "HARD", "GOOD", "EASY"))
        val now = System.currentTimeMillis()
        val before = item.intervalMinutes
        val minutes = when (rating) {
            "AGAIN" -> 10L
            "HARD" -> maxOf(60L, before * 2)
            "GOOD" -> maxOf(1_440L, if (before == 0L) 4_320L else before * 3)
            else -> maxOf(4_320L, if (before == 0L) 10_080L else before * 5)
        }
        val due = now + minutes * 60_000L
        val event = SyncedReviewEventEntity(UUID.randomUUID().toString(), "JLPT_REVIEW_ITEM", item.serverId,
            rating, now, before, minutes, due, now, null, 0, null)
        syncDao.recordOfflineReview(item.id, if (rating == "AGAIN") 0 else (item.stepIndex ?: 0) + 1,
            minutes, due, now, event)
    }

    private suspend fun pullChanges(server: String, token: String): Int {
        var checkpoint = syncDao.checkpoint(SyncCheckpointEntity.CHECKPOINT_ID) ?: SyncCheckpointEntity()
        var cursor = checkpoint.cursor
        var applied = 0
        do {
            val text = requestWithRetry("$server/api/v1/sync/changes?cursor=$cursor&limit=200", "GET", token)
            val page = JSONObject(text).getJSONObject("data")
            val changes = page.getJSONArray("data")
            val next = page.getLong("next_cursor")
            val hasMore = page.getBoolean("has_more")
            require(next >= cursor && (changes.length() == 0 || next > cursor)) { "Sync API returned a non-advancing cursor." }
            val records = (0 until changes.length()).map { changes.getJSONObject(it) }
            var previous = cursor
            for (change in records) {
                val changeCursor = change.getLong("cursor")
                require(changeCursor > previous && changeCursor <= next) { "Sync response is duplicate or out of cursor order." }
                require(change.getString("schema_version") == SUPPORTED_SCHEMA) { "Schema sync không được hỗ trợ: ${change.optString("schema_version")}" }
                previous = changeCursor
            }
            require(records.isEmpty() || records.last().getLong("cursor") == next) { "Page cursor does not match its final change." }
            database.withTransaction {
                records.forEach { applyChange(it) }
                checkpoint = checkpoint.copy(cursor = next, schemaVersion = SUPPORTED_SCHEMA,
                    downloadedCount = checkpoint.downloadedCount + records.size)
                syncDao.putCheckpoint(checkpoint)
            }
            cursor = next
            applied += records.size
            if (hasMore) require(records.isNotEmpty()) { "Sync API says more pages exist but returned an empty page." }
        } while (hasMore)
        return applied
    }

    /** Invalid or unsupported records throw before the enclosing Room page transaction commits. */
    private suspend fun applyChange(change: JSONObject) {
        val cursor = change.getLong("cursor")
        val serverId = change.getString("entity_id")
        val operation = change.getString("operation")
        if (operation == "delete") {
            when (change.getString("entity_type")) {
                "exam" -> syncDao.deleteExam(serverId, cursor)
                "passage" -> syncDao.deletePassage(serverId, cursor)
                "question" -> { syncDao.deleteQuestion(serverId, cursor); syncDao.deleteAttemptAnswersForQuestion(serverId, cursor) }
                "ai_explanation" -> syncDao.deleteExplanation(serverId, cursor)
                "exam_attempt" -> syncDao.deleteAttempt(serverId, cursor)
                "attempt_answer" -> syncDao.deleteAttemptAnswer(serverId, cursor)
                "knowledge_item" -> syncDao.deleteKnowledge(serverId, cursor)
                "review_item" -> syncDao.deleteReviewItem(serverId, cursor)
                "android_review_event", "review_event", "question_knowledge" -> Unit
                else -> error("Unknown sync entity ${change.getString("entity_type")}")
            }
            return
        }
        val data = change.optJSONObject("data") ?: error("Missing payload for ${change.getString("entity_type")} $serverId")
        val id = namespaceServerId(serverId)
        when (change.getString("entity_type")) {
            "exam" -> syncDao.putExam(SyncedExamEntity(id, serverId, data.requiredString("title"), data.optString("category", ""), data.requiredString("level"), data.optNullableString("description"), data.optNullableString("source_url"), data.optString("status", ""), false, cursor))
            "passage" -> syncDao.putPassage(SyncedPassageEntity(id, serverId, namespaceServerId(data.requiredString("exam_id")), data.requiredString("text"), false, cursor))
            "question" -> {
                val verified = data.optBoolean("answer_verified", false)
                val answer = if (verified && !data.isNull("answer_index")) data.getInt("answer_index") else null
                val options = data.optJSONArray("options") ?: JSONArray()
                require(!verified || answer == null || answer in 0 until options.length()) { "Verified answer index is outside options." }
                syncDao.putQuestion(SyncedQuestionEntity(id, serverId, namespaceServerId(data.requiredString("exam_id")), data.optNullableString("passage_id")?.let(::namespaceServerId), data.getInt("question_number"), data.getString("question_type"), data.requiredString("question_text"), options.strings(), answer, verified && answer != null, false, cursor))
            }
            "ai_explanation" -> {
                require(data.optString("verification_status") == "approved") { "Unapproved explanation was included in feed." }
                val explanation = data.optJSONObject("explanation") ?: error("Approved explanation payload missing.")
                syncDao.putExplanation(SyncedExplanationEntity(id, serverId, namespaceServerId(data.requiredString("question_id")), data.requiredString("schema_version"), explanation.toString(), true, cursor))
            }
            "exam_attempt" -> syncDao.putAttempt(SyncedAttemptEntity(id, serverId, namespaceServerId(data.requiredString("exam_id")), data.optNullableString("started_at"), data.optNullableString("completed_at"), data.optInt("total_questions"), data.optNullableString("source"), cursor, false))
            "attempt_answer" -> syncDao.putAnswer(SyncedAttemptAnswerEntity(serverId, namespaceServerId(data.requiredString("attempt_id")), namespaceServerId(data.requiredString("question_id")), data.getInt("question_number"), data.optNullableInt("selected_index"), data.optNullableInt("correct_index"), if (data.isNull("is_correct")) null else data.getBoolean("is_correct"), cursor, false))
            "knowledge_item" -> syncDao.putKnowledge(SyncedKnowledgeEntity(id, serverId, data.requiredString("knowledge_type"), data.requiredString("jlpt_level"), data.requiredString("title"), data.requiredString("content"), data.optJSONObject("details")?.toString() ?: "{}", data.optJSONArray("linked_question_ids")?.toString() ?: "[]", data.requiredString("status"), data.optNullableString("merged_into_id")?.let(::namespaceServerId), data.optInt("version", 1), cursor, false))
            "review_item" -> syncDao.putRemoteReview(SyncedReviewItemEntity(id, serverId, data.requiredString("review_type"), data.requiredString("status"), data.optNullableString("source_question_id")?.let(::namespaceServerId), data.optJSONArray("source_question_ids")?.namespaced() ?: "[]", data.optNullableString("knowledge_id")?.let(::namespaceServerId), data.optNullableString("related_knowledge_id")?.let(::namespaceServerId), data.optNullableString("source_explanation_id")?.let(::namespaceServerId), data.optInt("version", 1), cursor, null, 0L, null, null, 0, false))
            "android_review_event" -> events.rememberServerEvent(data, cursor)
            "review_event", "question_knowledge" -> Unit
            else -> error("Unknown sync entity ${change.getString("entity_type")}")
        }
    }

    /**
     * The server's copies of review events arrive through `/sync/changes`. A client that pulled
     * before this version ignored them, so once per server the whole feed is scanned for
     * `android_review_event` only; nothing else is applied and the content checkpoint is untouched.
     */
    private suspend fun indexServerReviewEvents(server: String, token: String) {
        if (preferences.getString(KEY_EVENT_INDEX_SERVER, null) == server) return
        var cursor = 0L
        do {
            val page = JSONObject(requestWithRetry("$server/api/v1/sync/changes?cursor=$cursor&limit=500", "GET", token)).getJSONObject("data")
            val changes = page.getJSONArray("data")
            for (i in 0 until changes.length()) {
                val change = changes.getJSONObject(i)
                if (change.optString("entity_type") == "android_review_event" && change.optString("operation") != "delete") {
                    change.optJSONObject("data")?.let { events.rememberServerEvent(it, change.getLong("cursor")) }
                }
            }
            val next = page.getLong("next_cursor")
            val hasMore = page.getBoolean("has_more")
            require(!hasMore || next > cursor) { "Sync API returned a non-advancing cursor." }
            cursor = next
        } while (hasMore)
        preferences.edit { putString(KEY_EVENT_INDEX_SERVER, server) }
    }

    private suspend fun uploadReviewEvents(server: String, token: String, retryAll: Boolean): String {
        val sender = ReviewEventUploader.Sender(preferences.getString(KEY_DEVICE_ID, null), credentialTag(token))
        val post: (String) -> String = { body -> requestWithRetry("$server/api/v1/sync/push", "POST", token, body) }
        var sent = 0; var same = 0; var refused = 0
        fun count(result: ReviewEventUploader.Result, retried: Boolean = false) {
            sent += result.acknowledged.size; same += result.alreadyOnServer.size; refused += result.conflicts.size
            // Matches of parked conflicts are counted through their resolution instead.
            if (!retried && result.alreadyOnServer.isNotEmpty()) {
                preferences.edit { putInt(KEY_SAME_ON_SERVER, preferences.getInt(KEY_SAME_ON_SERVER, 0) + result.alreadyOnServer.size) }
            }
        }

        events.reconcileWithServerCopies()
        // 1. Earlier refusals: one more try after a new pairing, or when the learner asks.
        val candidates = events.retryCandidates(sender.credentialTag, force = retryAll)
        if (candidates.isNotEmpty()) {
            val records = conflictDao.reviewRecords(candidates.filter { it.source == SyncEventConflictEntity.SOURCE_REVIEW_RECORD }.mapNotNull { it.localId.toLongOrNull() })
            val jlpt = conflictDao.jlptEvents(candidates.filter { it.source == SyncEventConflictEntity.SOURCE_JLPT_EVENT }.map { it.localId })
            val result = events.push(records.map(ReviewEventUploader::of) + jlpt.map(ReviewEventUploader::of), sender, post)
            val jlptSettled = jlpt.map { it.requestId }.filter { it.lowercase() in result.acknowledged || it.lowercase() in result.alreadyOnServer }
            if (jlptSettled.isNotEmpty()) syncDao.acknowledge(jlptSettled, System.currentTimeMillis())
            count(result, retried = true)
        }
        // 2. JLPT outbox (parked conflicts are excluded so they cannot block the queue).
        while (true) {
            val batch = conflictDao.pendingJlptEvents(100)
            if (batch.isEmpty()) break
            val ids = batch.map { it.requestId }
            val result = try {
                events.push(batch.map(ReviewEventUploader::of), sender, post)
            } catch (error: Exception) {
                syncDao.failUpload(ids, error.message?.take(300) ?: "Upload failed")
                throw error
            }
            val settled = ids.filter { it.lowercase() in result.acknowledged || it.lowercase() in result.alreadyOnServer }
            if (settled.isNotEmpty()) syncDao.acknowledge(settled, System.currentTimeMillis())
            count(result)
        }
        // 3. Legacy rows (before database v3) get a stored UUID request id first. Rows behind the
        // cursor are re-read from there; rows the server already has come back as duplicates.
        val backfilled = progressSyncDao.backfillRequestIds { UUID.randomUUID().toString() }
        if (backfilled.isNotEmpty() && backfilled.min() <= preferences.getLong(KEY_LAST_REVIEW_ID, 0L)) {
            preferences.edit { putLong(KEY_LAST_REVIEW_ID, backfilled.min() - 1) }
        }
        // 4. Vocabulary/kanji/grammar history: review_records after the cursor form the queue. The
        // cursor passes a page only when every event in it is acknowledged, identical on the
        // server, or parked as a conflict; any other failure keeps the cursor where it was.
        var last = preferences.getLong(KEY_LAST_REVIEW_ID, 0L)
        while (true) {
            val records = progressDao.syncEventsAfter(last, HISTORY_PAGE)
            if (records.isEmpty()) break
            val (sendable, skipped) = records.partition { it.isAcceptedByServer() }
            val result = events.push(sendable.map(ReviewEventUploader::of), sender, post)
            check(result.settled == sendable.map { it.requestId!!.lowercase() }.toSet()) { "Lịch sử ôn chưa được xử lý hết; con trỏ không tiến." }
            last = records.last().id
            preferences.edit { putLong(KEY_LAST_REVIEW_ID, last)
                .putInt(KEY_SKIPPED_HISTORY, preferences.getInt(KEY_SKIPPED_HISTORY, 0) + skipped.size) }
            count(result)
        }
        return "gửi $sent lượt ôn" + (if (same > 0) ", $same lượt đã có sẵn trên máy chủ" else "") +
            (if (refused > 0) ", $refused lượt bị máy chủ từ chối (xung đột, vẫn giữ trên máy)" else "")
    }

    /** First 12 hex of SHA-256 of the credential: tells pairings apart without storing or logging the secret. */
    private fun credentialTag(token: String) = MessageDigest.getInstance("SHA-256").digest(token.toByteArray(Charsets.UTF_8))
        .take(6).joinToString("") { "%02x".format(it) }

    /** Mirrors `AndroidReviewEventIn`: UUID request id, item id 1–200 chars, intervals 0–100 000 000 minutes. */
    private fun com.n3sensei.app.data.local.entity.ReviewRecordEntity.isAcceptedByServer(): Boolean =
        requestId?.let { id -> runCatching { UUID.fromString(id) }.isSuccess && id.length == 36 } == true &&
            itemId.length in 1..200 && intervalBeforeMinutes in 0..MAX_INTERVAL && intervalAfterMinutes in 0..MAX_INTERVAL

    private fun requestWithRetry(url: String, method: String, token: String, body: String? = null): String {
        var last: IOException? = null
        repeat(3) { attempt ->
            try { return request(url, method, bearer = token, body = body) }
            catch (error: IOException) {
                if (error is SyncHttpException && !error.temporary) throw error
                last = error; if (attempt < 2) Thread.sleep(300L shl attempt)
            }
        }
        throw last ?: IOException("Network request failed")
    }

    private fun request(url: String, method: String, pairingKey: String? = null, bearer: String? = null, body: String? = null, claimTicket: String? = null): String =
        transport.request(url, method, pairingKey, bearer, body, claimTicket)

    /** 48 random bytes, URL-safe Base64 without padding: 64 characters of `[A-Za-z0-9_-]`. */
    private fun newDeviceCredential(): String {
        val bytes = ByteArray(48).also(random::nextBytes)
        return Base64.encodeToString(bytes, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
    }

    /** Pending QR state, encrypted with the Keystore key: the credential, ticket and code never sit in plain text. */
    private data class PendingQr(
        val sessionId: String, val serverUrl: String, val deviceName: String, val credential: String,
        val claimTicket: String?, val confirmationCode: String?, val expiresAtMillis: Long,
    ) {
        fun toProgress(status: QrPairingStatus) = QrPairingProgress(sessionId, serverUrl, deviceName,
            confirmationCode.takeUnless { status.terminal }, status, expiresAtMillis)
        override fun toString() = "PendingQr(sessionId=$sessionId, serverUrl=$serverUrl)"
    }
    private fun writePendingQr(value: PendingQr) {
        val json = JSONObject().put("session_id", value.sessionId).put("server", value.serverUrl).put("device_name", value.deviceName)
            .put("credential", value.credential).put("ticket", value.claimTicket ?: JSONObject.NULL)
            .put("code", value.confirmationCode ?: JSONObject.NULL).put("expires_at", value.expiresAtMillis)
        preferences.edit(commit = true) { putString(KEY_QR_PENDING, encrypt(json.toString())) }
    }
    private fun readPendingQr(): PendingQr? = preferences.getString(KEY_QR_PENDING, null)?.let { stored ->
        runCatching {
            val json = JSONObject(decrypt(stored))
            PendingQr(json.getString("session_id"), json.getString("server"), json.getString("device_name"), json.getString("credential"),
                json.optNullableString("ticket"), json.optNullableString("code"), json.getLong("expires_at"))
        }.getOrNull()
    }
    private fun clearPendingQr() { preferences.edit(commit = true) { remove(KEY_QR_PENDING) } }

    private fun normalizeBaseUrl(value: String): String {
        val normalized = value.trim().trimEnd('/')
        require(normalized.startsWith("https://")) { "Đồng bộ yêu cầu URL HTTPS để bảo vệ token thiết bị." }
        return normalized
    }
    private fun JSONObject.requiredString(key: String): String = getString(key).also { require(it.isNotBlank()) }
    private fun JSONObject.optNullableString(key: String): String? = if (isNull(key) || !has(key)) null else getString(key)
    private fun JSONObject.optNullableInt(key: String): Int? = if (isNull(key) || !has(key)) null else getInt(key)
    private fun JSONArray.strings(): List<String> = (0 until length()).map { getString(it) }
    private fun JSONArray.namespaced(): String = JSONArray().apply { strings().forEach { put(namespaceServerId(it)) } }.toString()
    private fun readToken(): String? = preferences.getString(KEY_TOKEN, null)?.let { runCatching { decrypt(it) }.getOrNull() }
    private fun encrypt(value: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION); cipher.init(Cipher.ENCRYPT_MODE, secretKey())
        return Base64.encodeToString(cipher.iv + cipher.doFinal(value.toByteArray(Charsets.UTF_8)), Base64.NO_WRAP)
    }
    private fun decrypt(value: String): String {
        val bytes = Base64.decode(value, Base64.NO_WRAP); val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, secretKey(), GCMParameterSpec(GCM_TAG_BITS, bytes.copyOfRange(0, GCM_IV_LENGTH)))
        return String(cipher.doFinal(bytes.copyOfRange(GCM_IV_LENGTH, bytes.size)), Charsets.UTF_8)
    }
    private fun secretKey(): SecretKey {
        val store = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        (store.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        generator.init(KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setRandomizedEncryptionRequired(true).build())
        return generator.generateKey()
    }
    private companion object {
        const val SUPPORTED_SCHEMA = "1.0"
        const val ANDROID_KEYSTORE = "AndroidKeyStore"; const val KEY_ALIAS = "n3_sensei_sync_device_token"
        const val TRANSFORMATION = "AES/GCM/NoPadding"; const val GCM_IV_LENGTH = 12; const val GCM_TAG_BITS = 128
        const val KEY_SERVER = "server_url"; const val KEY_TOKEN = "device_token"; const val KEY_LAST_REVIEW_ID = "last_review_record_id"
        /** The server whose data the checkpoint and history cursor refer to; kept after disconnect. */
        const val KEY_DATA_SERVER = "data_server_url"
        const val KEY_SKIPPED_HISTORY = "skipped_history_count"
        /** Server device ID of the current pairing (not a secret; diagnostics). */
        const val KEY_DEVICE_ID = "device_id"
        /** History events found identical on the server and not re-sent (current data server). */
        const val KEY_SAME_ON_SERVER = "same_on_server_count"
        /** Server whose whole change feed was scanned for review-event copies. */
        const val KEY_EVENT_INDEX_SERVER = "event_index_server"
        const val KEY_QR_PENDING = "qr_pending"
        /** Credential tag of the pairing whose progress snapshot the server acknowledged (session manifests wait for it). */
        const val KEY_SNAPSHOT_PAIRING = "snapshot_pairing_tag"
        /** Name shown on Web for this pairing (not a secret). */
        const val KEY_DEVICE_NAME = "device_name"
        /** Last sync got 401/403 for this credential; cleared by a successful sync or a new pairing. */
        const val KEY_CREDENTIAL_REJECTED = "credential_rejected"
        const val STEP_PULL = "Tải nội dung"
        const val STEP_HISTORY = "Lịch sử ôn"
        const val STEP_PROGRESS = "Tiến độ học"
        const val STEP_SESSIONS = "Phiên học"
        val STEP_NAMES = listOf(STEP_PULL, STEP_HISTORY, STEP_PROGRESS, STEP_SESSIONS)
        const val HISTORY_PAGE = 100
        const val QR_EXPIRY_GRACE_MILLIS = 60_000L
        const val MAX_INTERVAL = 100_000_000L
        val TICKET = Regex("^[a-f0-9]{64}$")
        val CODE = Regex("^[0-9]{6}$")
    }
}

/** Web's level text as Android's code ("n2", "JLPT N2" → "N2"); null when it is no JLPT level. */
private fun levelCode(text: String?): String? = com.n3sensei.app.domain.model.JlptLevel.fromCode(text)?.code
