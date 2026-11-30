package com.n3sensei.app.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.n3sensei.app.domain.repository.ProgressSyncStatus
import com.n3sensei.app.domain.repository.QrPairingProgress
import com.n3sensei.app.domain.repository.QrPairingStatus
import com.n3sensei.app.domain.repository.ReviewEventSyncStatus
import com.n3sensei.app.domain.repository.SessionSyncStatus
import com.n3sensei.app.domain.repository.SyncHttpException
import com.n3sensei.app.domain.repository.SyncRepository
import com.n3sensei.app.domain.repository.SyncRun
import com.n3sensei.app.domain.repository.SyncStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.IOException

/** What went wrong in the last action, for the error card: step, HTTP status / code, plain message. */
data class SyncFailure(
    val step: String?,
    val httpCode: Int?,
    val errorCode: String?,
    val message: String,
    /** Retrying the same action is safe and may succeed (network, 429, 5xx, partial failure). */
    val retryable: Boolean,
)

data class AndroidSyncUiState(
    val paired: Boolean,
    val serverUrl: String,
    val deviceName: String = "",
    val running: Boolean = false,
    val status: String = "",
    val lastSuccessAt: Long? = null,
    val downloadedCount: Long = 0,
    val knowledgeCount: Int = 0,
    val pendingEvents: Int = 0,
    val lastError: String? = null,
    val pendingHistory: Int = 0,
    val skippedHistory: Int = 0,
    val progress: ProgressSyncStatus = ProgressSyncStatus(),
    val events: ReviewEventSyncStatus = ReviewEventSyncStatus(),
    val sessions: SessionSyncStatus = SessionSyncStatus(),
    /** QR pairing in progress (code shown to the human) or just ended. */
    val qr: QrPairingProgress? = null,
    /** The pairing status is being checked automatically every few seconds. */
    val qrPolling: Boolean = false,
    /** Steps of the running (or last) sync. */
    val syncRun: SyncRun? = null,
    /** The server refused this device's credential (401/403): pair again; learning data stays. */
    val revoked: Boolean = false,
    val failure: SyncFailure? = null,
    val statusLoaded: Boolean = false,
) {
    /** Review history + JLPT review events not yet acknowledged by the server. */
    val pendingReviewEvents: Int get() = pendingHistory + pendingEvents
    val pendingSnapshots: Int get() = progress.pendingSnapshots
    val pendingSessions: Int get() = sessions.pendingOperations + sessions.waitingUpload
    val conflicts: Int get() = events.conflictsOpen + events.conflictsDifferent + sessions.slotConflicts

    /** Paired, synced at least once, nothing waiting, no failure: shown as "Dữ liệu đã cập nhật". */
    val upToDate: Boolean
        get() = paired && statusLoaded && !running && failure == null && !revoked && lastSuccessAt != null &&
            pendingReviewEvents + pendingSnapshots + pendingSessions == 0
}

/**
 * Settings → "Đồng bộ JLPT AI Review". The paired state always comes from [SyncRepository.isPaired]
 * (the stored device credential): it is re-read after every pairing step, success or failure, and
 * whenever the screen resumes, so a credential stored by a QR check is shown at once with the
 * "Đồng bộ ngay" button, without reopening the app.
 */
class AndroidSyncViewModel(private val syncRepository: SyncRepository) : ViewModel() {
    private val _state = MutableStateFlow(
        AndroidSyncUiState(syncRepository.isPaired(), syncRepository.serverUrl(), syncRepository.deviceName()),
    )
    val state: StateFlow<AndroidSyncUiState> = _state.asStateFlow()

    private var pollJob: Job? = null

    init {
        refreshStatus()
        viewModelScope.launch {
            runCatching { syncRepository.observeSyncRun().collect { run -> _state.update { it.copy(syncRun = run) } } }
        }
        if (!_state.value.paired) {
            syncRepository.pendingQrPairing()?.let { pending ->
                _state.update { it.copy(qr = pending, status = qrMessage(pending)) }
                startPolling(immediate = true)
            }
        }
    }

    /** Screen shown again (back from Web/browser, from another tab or the background). */
    fun onResume() {
        refreshPairing()
        refreshStatus()
        val qr = _state.value.qr
        if (!_state.value.paired && qr != null && !qr.status.terminal && !_state.value.qrPolling) startPolling(immediate = true)
    }

    /** Text read from the QR (scanner or pasted). Validation happens in the repository before any request. */
    fun startQrPairing(qrText: String, deviceName: String) = run("Ghép nối QR thất bại", deviceAuth = false) {
        pollJob?.cancel()
        val progress = syncRepository.startQrPairing(qrText, deviceName)
        _state.update { it.copy(qr = progress) }
        refreshPairing()
        if (!progress.status.terminal && !_state.value.paired) startPolling(immediate = false)
        qrMessage(progress)
    }

    /** "Kiểm tra lại": one check now, then automatic checks again. */
    fun checkQrNow() {
        if (_state.value.qr == null) return
        startPolling(immediate = true)
    }

    fun onScanFailed(message: String?) {
        _state.update {
            it.copy(status = "Không mở được trình quét QR" + (message?.let { m -> ": $m" } ?: "") +
                ". Có thể dán nội dung mã QR vào ô bên dưới.")
        }
    }

    fun cancelQrPairing() {
        pollJob?.cancel()
        viewModelScope.launch {
            syncRepository.cancelQrPairing()
            _state.update { it.copy(qr = null, qrPolling = false, status = "Đã hủy phiên ghép nối trên điện thoại. Hãy hủy hoặc từ chối phiên trên Web nếu cần.") }
        }
    }

    /**
     * Checks every 3 s until Web confirms, the session ends or the QR expires. One failed check
     * (network, proxy 404/403, an unreadable answer) never ends pairing; only five consecutive
     * definite refusals pause the automatic checks, and "Kiểm tra lại" starts them again.
     */
    private fun startPolling(immediate: Boolean) {
        pollJob?.cancel()
        _state.update { it.copy(qrPolling = true) }
        pollJob = viewModelScope.launch {
            var refusals = 0
            var first = true
            try {
                while (true) {
                    if (!(first && immediate)) delay(POLL_MILLIS)
                    first = false
                    val current = _state.value.qr ?: return@launch
                    val result = try {
                        Result.success(syncRepository.checkQrPairing())
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Result.failure(e)
                    }
                    // The stored credential is the truth, whatever this check returned.
                    refreshPairing()
                    if (_state.value.paired) {
                        _state.update { it.copy(qr = result.getOrNull() ?: it.qr?.copy(status = QrPairingStatus.PAIRED), status = pairedMessage()) }
                        refreshStatus()
                        return@launch
                    }
                    val progress = result.getOrNull()
                    if (progress != null) {
                        refusals = 0
                        _state.update { it.copy(qr = progress, status = qrMessage(progress)) }
                        if (progress.status.terminal) { refreshStatus(); return@launch }
                        continue
                    }
                    val error = result.exceptionOrNull()
                    val http = error as? SyncHttpException
                    if (http != null && http.code in DEFINITE_REFUSALS) refusals++ else refusals = 0
                    val expired = System.currentTimeMillis() > current.expiresAtMillis + EXPIRY_GRACE_MILLIS
                    when {
                        expired -> {
                            syncRepository.cancelQrPairing()
                            _state.update { it.copy(qr = null, status = "Mã QR đã hết hạn trước khi Web xác nhận. Hãy tạo mã mới trên Web và quét lại.") }
                            return@launch
                        }
                        refusals >= MAX_REFUSALS -> {
                            _state.update {
                                it.copy(status = "Đã tạm dừng kiểm tra tự động: máy chủ trả ${describe(error)}. " +
                                    "Sau khi xác nhận mã trên Web, bấm \"Kiểm tra lại\".")
                            }
                            return@launch
                        }
                        else -> _state.update { it.copy(status = "Chưa kiểm tra được trạng thái (${describe(error)}); tự thử lại sau ${POLL_MILLIS / 1000} giây.") }
                    }
                }
            } finally {
                _state.update { it.copy(qrPolling = false) }
            }
        }
    }

    private fun qrMessage(progress: QrPairingProgress): String = when (progress.status) {
        QrPairingStatus.CLAIMED, QrPairingStatus.AWAITING_CONFIRMATION ->
            "Đang chờ xác nhận trên Web. So sánh tên thiết bị và nhập mã ${progress.confirmationCode} trên Web."
        QrPairingStatus.PAIRED -> pairedMessage()
        QrPairingStatus.EXPIRED -> "Mã QR đã hết hạn. Hãy tạo mã mới trên Web và quét lại."
        QrPairingStatus.REJECTED -> "Web đã từ chối thiết bị này."
        QrPairingStatus.CANCELLED -> "Phiên QR đã bị hủy trên Web (có thể do đã tạo mã mới)."
        QrPairingStatus.FAILED -> "Nhập sai mã xác nhận quá nhiều lần. Hãy tạo mã QR mới."
    }

    private fun pairedMessage() = "Đã kết nối với ${syncRepository.serverUrl()}. Bấm \"Đồng bộ ngay\" để gửi lịch sử học và tải nội dung."

    fun pair(serverUrl: String, pairingKey: String, deviceName: String) = run("Ghép nối thất bại", deviceAuth = false) {
        syncRepository.pair(serverUrl, pairingKey, deviceName)
    }

    /** "Đồng bộ ngay": the repository's one sync flow (pull → history → snapshot → sessions). */
    fun pushReviews() = run("Đồng bộ thất bại", isSync = true) { syncRepository.pushReviews() }

    /** One explicit retry of review events the server refused (409) that are not proven different. */
    fun retryConflicts() = run("Thử lại sự kiện xung đột thất bại") { syncRepository.retryConflicts() }

    /** Learner saw the session conflicts: local and server answers both stay (no overwrite). */
    fun acknowledgeSessionConflicts() = run("Không ghi nhận được") {
        "Đã ghi nhận ${syncRepository.acknowledgeSessionConflicts()} xung đột phiên học; câu trả lời trên máy vẫn được giữ."
    }

    /** Same server, new address (new tunnel URL): keeps the credential, history cursor and outbox. */
    fun changeServerUrl(newUrl: String) = run("Không đổi được URL máy chủ") { syncRepository.changeServerUrl(newUrl) }

    /** The credential was revoked: forget it on this phone (learning data stays) and show QR pairing. */
    fun pairAgain() = run("Ghép nối lại", deviceAuth = false) {
        runCatching { syncRepository.disconnect() } // the server already refuses this credential
        _state.update { it.copy(qr = null, revoked = false, failure = null) }
        "Đã xóa khóa thiết bị cũ trên điện thoại. Lịch sử và tiến độ học vẫn được giữ nguyên. Hãy tạo mã QR mới trên Web và quét."
    }

    fun disconnect() = run("Đã xóa credential cục bộ, nhưng máy chủ chưa xác nhận thu hồi", deviceAuth = false) {
        syncRepository.disconnect()
        _state.update { it.copy(qr = null) }
        "Đã ngắt kết nối và thu hồi thiết bị trên máy chủ."
    }

    /**
     * One action at a time: while [AndroidSyncUiState.running] another tap is ignored (and the
     * repository serializes with the background worker), so no parallel sync requests.
     * [deviceAuth]: a 401/403 means the stored device credential was refused.
     */
    private fun run(errorPrefix: String, deviceAuth: Boolean = true, isSync: Boolean = false, task: suspend () -> String) {
        if (_state.value.running) return
        _state.update { it.copy(running = true, status = "", failure = if (isSync) null else it.failure) }
        viewModelScope.launch {
            var failure: SyncFailure? = null
            var revoked = false
            val message = try {
                task()
            } catch (e: CancellationException) {
                throw e
            } catch (error: Exception) {
                val http = error as? SyncHttpException
                revoked = deviceAuth && http != null && (http.code == 401 || http.code == 403)
                // Read the run directly (the collected copy may lag one frame behind).
                val step = if (isSync) runCatching { syncRepository.observeSyncRun().first() }.getOrNull()?.failed?.firstOrNull() else null
                failure = SyncFailure(
                    step = step?.name,
                    httpCode = step?.httpCode ?: http?.code,
                    errorCode = step?.errorCode ?: http?.errorCode,
                    message = when {
                        revoked -> "Máy chủ không còn chấp nhận khóa của thiết bị này. Dữ liệu học trên điện thoại vẫn được giữ nguyên; hãy ghép nối lại bằng mã QR mới."
                        http != null -> "$errorPrefix: ${http.detail ?: "máy chủ trả HTTP ${http.code}"}"
                        error is IOException -> "Không kết nối được máy chủ (${error.message}). Hàng chờ vẫn được giữ; " +
                            "nếu địa chỉ Cloudflare đã đổi, dùng \"Đổi URL máy chủ\"."
                        else -> "$errorPrefix: ${error.message}"
                    },
                    retryable = !revoked && (http == null || http.temporary || isSync),
                )
                failure!!.message
            }
            refreshPairing()
            val detail = runCatching { syncRepository.status() }.getOrNull()
            _state.update {
                it.applyStatus(detail).copy(
                    running = false,
                    status = if (failure == null && isSync && detail != null && it.applyStatus(detail).upToDateAfter()) "Dữ liệu đã cập nhật. $message" else message,
                    failure = failure,
                    revoked = revoked || (it.paired && detail?.credentialRejected == true),
                )
            }
        }
    }

    private fun AndroidSyncUiState.upToDateAfter() = pendingReviewEvents + pendingSnapshots + pendingSessions == 0

    private fun refreshPairing() {
        _state.update { it.copy(paired = syncRepository.isPaired(), serverUrl = syncRepository.serverUrl(), deviceName = syncRepository.deviceName()) }
    }

    private fun refreshStatus() {
        viewModelScope.launch {
            val detail = runCatching { syncRepository.status() }.getOrNull() ?: return@launch
            _state.update { it.applyStatus(detail).copy(revoked = it.revoked || (it.paired && detail.credentialRejected)) }
        }
    }

    private fun AndroidSyncUiState.applyStatus(detail: SyncStatus?): AndroidSyncUiState = if (detail == null) this else copy(
        lastSuccessAt = detail.lastSuccessAtMillis, downloadedCount = detail.downloadedCount, knowledgeCount = detail.knowledgeCount,
        pendingEvents = detail.pendingEvents, lastError = detail.lastError,
        pendingHistory = detail.pendingHistory, skippedHistory = detail.skippedHistory,
        progress = detail.progress, events = detail.events, sessions = detail.sessions, statusLoaded = true,
    )

    private fun describe(error: Throwable?): String = when (error) {
        is SyncHttpException -> "HTTP ${error.code}" + (error.errorCode?.let { " $it" } ?: "")
        is IOException -> "lỗi mạng"
        null -> "lỗi không rõ"
        else -> "phản hồi không đọc được"
    }

    private companion object {
        const val POLL_MILLIS = 3_000L
        const val EXPIRY_GRACE_MILLIS = 60_000L
        /** Answers that mean "this claim ticket / session is not valid here" (or a proxy says so). */
        val DEFINITE_REFUSALS = setOf(401, 403, 404, 410)
        const val MAX_REFUSALS = 5
    }
}
