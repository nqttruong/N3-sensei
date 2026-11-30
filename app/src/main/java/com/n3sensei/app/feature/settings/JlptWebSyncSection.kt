package com.n3sensei.app.feature.settings

import android.content.Context
import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning
import com.n3sensei.app.core.designsystem.component.SectionHeader
import com.n3sensei.app.domain.repository.SyncRun
import com.n3sensei.app.domain.repository.SyncStepState
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

object JlptWebSyncTags {
    const val SECTION = "jlpt_sync_section"
    const val SCAN = "jlpt_sync_scan"
    const val PASTE_TOGGLE = "jlpt_sync_paste_toggle"
    const val PASTE_FIELD = "jlpt_sync_paste_field"
    const val PASTE_SUBMIT = "jlpt_sync_paste_submit"
    const val DEVICE_NAME = "jlpt_sync_device_name"
    const val CODE = "jlpt_sync_code"
    const val CANCEL_QR = "jlpt_sync_cancel_qr"
    const val SYNC_NOW = "jlpt_sync_now"
    const val STATUS = "jlpt_sync_status"
    const val PROGRESS = "jlpt_sync_progress"
    const val EVENTS = "jlpt_sync_events"
    const val CONFLICTS = "jlpt_sync_conflicts"
    const val RETRY_CONFLICTS = "jlpt_sync_retry_conflicts"
    const val SESSIONS = "jlpt_sync_sessions"
    const val SESSION_CONFLICTS = "jlpt_sync_session_conflicts"
    const val CONNECTION = "jlpt_sync_connection"
    const val CHECK_QR = "jlpt_sync_check_qr"
    const val REVOKED = "jlpt_sync_revoked"
    const val REPAIR = "jlpt_sync_repair"
    const val FAILURE = "jlpt_sync_failure"
    const val RETRY = "jlpt_sync_retry"
    const val STEPS = "jlpt_sync_steps"
    const val SUMMARY = "jlpt_sync_summary"
    const val UP_TO_DATE = "jlpt_sync_up_to_date"
    const val CHANGE_URL_TOGGLE = "jlpt_sync_change_url_toggle"
    const val CHANGE_URL_FIELD = "jlpt_sync_change_url_field"
    const val CHANGE_URL = "jlpt_sync_change_url"
    const val APP_INFO = "jlpt_sync_app_info"
}

/**
 * "Đồng bộ JLPT AI Review": one status card and the action of that state.
 * - Not connected: "Ghép nối bằng QR" (paste and legacy key as fallbacks).
 * - Waiting: confirmation code, automatic checks, "Kiểm tra lại".
 * - Connected: server, device, a large "Đồng bộ ngay" that is always shown (even with nothing
 *   pending: then "Dữ liệu đã cập nhật"), pending counts, conflicts.
 * - Syncing: each step; the button is disabled so taps cannot start parallel syncs.
 * - Failed: the step, HTTP status / code, a plain message and "Thử lại" when retrying is safe.
 * - Revoked: asks to pair again; learning data on the phone is never deleted.
 */
@Composable
fun JlptWebSyncSection(viewModel: AndroidSyncViewModel) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var deviceName by rememberSaveable { mutableStateOf("N3 Sensei · ${Build.MODEL}".take(120)) }
    var showPaste by rememberSaveable { mutableStateOf(false) }
    var pasted by remember { mutableStateOf("") }
    var showLegacy by rememberSaveable { mutableStateOf(false) }
    val qr = state.qr?.takeIf { !it.status.terminal }
    // Back from Web / the browser / another tab: re-read the stored credential and pending QR.
    LifecycleResumeEffect(viewModel) {
        viewModel.onResume()
        onPauseOrDispose { }
    }

    SectionHeader("Đồng bộ JLPT AI Review", Modifier.padding(horizontal = 16.dp))
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).testTag(JlptWebSyncTags.SECTION),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        ConnectionCard(state, waiting = qr != null)
        when {
            state.paired -> PairedContent(state, viewModel)
            qr != null -> {
                OutlinedCard(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Xác nhận trên Web", style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
                        Text("Mở Web → Cài đặt → Đồng bộ Android, kiểm tra tên thiết bị và nhập mã này:", style = MaterialTheme.typography.bodyMedium)
                        val code = qr.confirmationCode.orEmpty()
                        Text(
                            code.chunked(3).joinToString(" "),
                            style = MaterialTheme.typography.displaySmall.copy(fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, letterSpacing = 4.sp),
                            modifier = Modifier.testTag(JlptWebSyncTags.CODE).semantics { contentDescription = "Mã xác nhận ${code.toList().joinToString(" ")}" },
                        )
                        Text("Tên thiết bị: ${qr.deviceName}", style = MaterialTheme.typography.bodyMedium)
                        Text("Máy chủ: ${qr.serverUrl}", style = MaterialTheme.typography.bodySmall)
                        Text("Hết hạn lúc ${formatTime(qr.expiresAtMillis)}", style = MaterialTheme.typography.bodySmall)
                        if (state.qrPolling) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                                Text("Đang chờ Web xác nhận… (tự kiểm tra mỗi 3 giây)", style = MaterialTheme.typography.bodySmall)
                            }
                        } else {
                            Text("Đã tạm dừng kiểm tra tự động.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = viewModel::checkQrNow, modifier = Modifier.testTag(JlptWebSyncTags.CHECK_QR)) { Text("Kiểm tra lại") }
                            TextButton(onClick = viewModel::cancelQrPairing, modifier = Modifier.testTag(JlptWebSyncTags.CANCEL_QR)) { Text("Hủy ghép nối") }
                        }
                    }
                }
            }
            else -> {
                Text(
                    "Trên Web: Cài đặt → Đồng bộ Android → Tạo mã QR, rồi bấm \"Ghép nối bằng QR\" ở đây và nhập mã xác nhận hiện ra vào Web. " +
                        "Mã QR chỉ chứa địa chỉ HTTPS và mã ghép nối dùng một lần (5 phút), không chứa mật khẩu hay dữ liệu học.",
                    style = MaterialTheme.typography.bodySmall,
                )
                OutlinedTextField(
                    deviceName, { deviceName = it.take(120) }, label = { Text("Tên thiết bị hiển thị trên Web") }, singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag(JlptWebSyncTags.DEVICE_NAME),
                )
                Button(
                    enabled = !state.running && deviceName.isNotBlank(),
                    onClick = { scanQr(context, onText = { viewModel.startQrPairing(it, deviceName) }, onError = viewModel::onScanFailed) },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).testTag(JlptWebSyncTags.SCAN),
                ) { Text("Ghép nối bằng QR") }
                TextButton(onClick = { showPaste = !showPaste }, modifier = Modifier.testTag(JlptWebSyncTags.PASTE_TOGGLE)) {
                    Text(if (showPaste) "Ẩn ô nhập nội dung QR" else "Không quét được? Dán nội dung mã QR")
                }
                if (showPaste) {
                    OutlinedTextField(
                        pasted, { pasted = it }, label = { Text("Nội dung mã QR (JSON)") }, minLines = 3,
                        modifier = Modifier.fillMaxWidth().testTag(JlptWebSyncTags.PASTE_FIELD),
                    )
                    OutlinedButton(
                        enabled = !state.running && pasted.isNotBlank() && deviceName.isNotBlank(),
                        onClick = { viewModel.startQrPairing(pasted, deviceName); pasted = "" },
                        modifier = Modifier.testTag(JlptWebSyncTags.PASTE_SUBMIT),
                    ) { Text("Ghép nối bằng nội dung này") }
                }
                TextButton(onClick = { showLegacy = !showLegacy }) {
                    Text(if (showLegacy) "Ẩn ghép nối bằng khóa (cũ)" else "Ghép nối bằng khóa (Web phiên bản cũ)")
                }
                if (showLegacy) LegacyPairing(state.serverUrl, state.running, viewModel)
            }
        }
        if (state.running && !state.paired) CircularProgressIndicator(Modifier.size(24.dp))
        if (state.status.isNotBlank()) {
            Text(
                state.status, style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.testTag(JlptWebSyncTags.STATUS).semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
        AppVersionLine()
    }
}

/** "Trạng thái: …" first, so the state is readable at a glance (and by TalkBack). */
@Composable
private fun ConnectionCard(state: AndroidSyncUiState, waiting: Boolean) {
    val (title, color) = when {
        state.paired && state.revoked -> "Trạng thái: Cần ghép nối lại" to MaterialTheme.colorScheme.error
        state.paired -> "Trạng thái: Đã kết nối" to MaterialTheme.colorScheme.primary
        waiting -> "Trạng thái: Đang chờ xác nhận trên Web" to MaterialTheme.colorScheme.tertiary
        else -> "Trạng thái: Chưa kết nối" to MaterialTheme.colorScheme.onSurfaceVariant
    }
    OutlinedCard(Modifier.fillMaxWidth().testTag(JlptWebSyncTags.CONNECTION)) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = color, modifier = Modifier.semantics { heading() })
            if (state.paired) {
                Text("Máy chủ: ${state.serverUrl}", style = MaterialTheme.typography.bodySmall)
                if (state.deviceName.isNotBlank()) Text("Thiết bị: ${state.deviceName}", style = MaterialTheme.typography.bodySmall)
            } else if (!waiting) {
                Text("Lịch sử học trên điện thoại vẫn được giữ nguyên khi chưa kết nối.", style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
private fun PairedContent(state: AndroidSyncUiState, viewModel: AndroidSyncViewModel) {
    if (state.revoked) {
        OutlinedCard(Modifier.fillMaxWidth().testTag(JlptWebSyncTags.REVOKED)) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    "Máy chủ không còn chấp nhận khóa của thiết bị này (HTTP ${state.failure?.httpCode ?: 401}). " +
                        "Lịch sử và tiến độ học trên điện thoại vẫn được giữ nguyên, hàng chờ đồng bộ không bị xóa.",
                    color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium,
                )
                Button(onClick = viewModel::pairAgain, enabled = !state.running, modifier = Modifier.fillMaxWidth().testTag(JlptWebSyncTags.REPAIR)) {
                    Text("Ghép nối lại bằng QR")
                }
            }
        }
    }
    // The main action: always present while connected, disabled only during a sync.
    Button(
        enabled = !state.running, onClick = viewModel::pushReviews,
        modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp).testTag(JlptWebSyncTags.SYNC_NOW),
    ) {
        if (state.running) {
            CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
            Text("  Đang đồng bộ…", style = MaterialTheme.typography.titleMedium)
        } else {
            Text("Đồng bộ ngay", style = MaterialTheme.typography.titleMedium)
        }
    }
    state.syncRun?.takeIf { state.running || it.steps.any { s -> s.state != SyncStepState.PENDING } }?.let { SyncSteps(it) }
    state.failure?.takeIf { !state.revoked }?.let { failure ->
        OutlinedCard(Modifier.fillMaxWidth().testTag(JlptWebSyncTags.FAILURE)) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    "Đồng bộ chưa xong" + (failure.step?.let { " — bước \"$it\"" } ?: ""),
                    style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.error,
                )
                val code = listOfNotNull(failure.httpCode?.let { "HTTP $it" }, failure.errorCode).joinToString(" · ")
                if (code.isNotEmpty()) Text(code, style = MaterialTheme.typography.bodySmall)
                Text(failure.message, style = MaterialTheme.typography.bodySmall)
                if (failure.retryable) {
                    OutlinedButton(onClick = viewModel::pushReviews, enabled = !state.running, modifier = Modifier.testTag(JlptWebSyncTags.RETRY)) { Text("Thử lại") }
                }
            }
        }
    }
    Column(Modifier.fillMaxWidth().testTag(JlptWebSyncTags.SUMMARY), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            state.lastSuccessAt?.let { "Đồng bộ thành công gần nhất: ${formatTime(it)}" } ?: "Chưa đồng bộ lần nào.",
            style = MaterialTheme.typography.bodyMedium,
        )
        if (state.upToDate) {
            Text("Dữ liệu đã cập nhật", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.testTag(JlptWebSyncTags.UP_TO_DATE))
        }
        Text("Lượt ôn chờ gửi: ${state.pendingReviewEvents}", style = MaterialTheme.typography.bodySmall)
        Text("Snapshot tiến độ chờ gửi: ${state.pendingSnapshots}", style = MaterialTheme.typography.bodySmall)
        Text("Phiên học chờ đồng bộ: ${state.pendingSessions}", style = MaterialTheme.typography.bodySmall)
        Text(
            "Xung đột cần xử lý: ${state.conflicts}", style = MaterialTheme.typography.bodySmall,
            color = if (state.conflicts > 0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
        )
    }
    if (state.skippedHistory > 0) {
        Text("${state.skippedHistory} lượt ôn cũ không gửi được (thiếu mã định danh hợp lệ, ví dụ từ bản sao lưu cũ); chúng vẫn nằm trên điện thoại.", style = MaterialTheme.typography.bodySmall)
    }
    ReviewEventLines(state, viewModel)
    ProgressSnapshotLines(state)
    SessionLines(state, viewModel)
    Text("Đã tải ${state.downloadedCount} thay đổi · ${state.knowledgeCount} mục kiến thức", style = MaterialTheme.typography.bodySmall)
    Text("Khi có mạng, ứng dụng tự đồng bộ khoảng 6 giờ một lần.", style = MaterialTheme.typography.bodySmall)
    state.lastError?.takeIf { state.failure == null }?.let { Text("Lỗi lần đồng bộ trước: $it", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
    ChangeServerUrl(state, viewModel)
    TextButton(onClick = viewModel::disconnect, enabled = !state.running) { Text("Ngắt kết nối") }
}

/** One line per step: ✓ done, ✗ failed, … running, ○ waiting, – skipped. */
@Composable
private fun SyncSteps(run: SyncRun) {
    Column(Modifier.fillMaxWidth().testTag(JlptWebSyncTags.STEPS), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        run.steps.forEach { step ->
            val mark = when (step.state) {
                SyncStepState.DONE -> "✓"
                SyncStepState.FAILED -> "✗"
                SyncStepState.RUNNING -> "…"
                SyncStepState.PENDING -> "○"
                SyncStepState.SKIPPED -> "–"
            }
            val code = step.httpCode?.let { " (HTTP $it${step.errorCode?.let { c -> " $c" } ?: ""})" } ?: ""
            Text(
                "$mark ${step.name}" + (step.detail?.let { ": ${it.take(160)}" } ?: "") + code,
                style = MaterialTheme.typography.bodySmall,
                color = if (step.state == SyncStepState.FAILED) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
            )
        }
    }
}

/** Same server, new address (Cloudflare tunnel URL changed): keeps the credential; no new QR needed. */
@Composable
private fun ChangeServerUrl(state: AndroidSyncUiState, viewModel: AndroidSyncViewModel) {
    var open by rememberSaveable { mutableStateOf(false) }
    var url by rememberSaveable(state.serverUrl) { mutableStateOf(state.serverUrl) }
    TextButton(onClick = { open = !open }, modifier = Modifier.testTag(JlptWebSyncTags.CHANGE_URL_TOGGLE)) {
        Text(if (open) "Ẩn đổi URL máy chủ" else "Đổi URL máy chủ (khi địa chỉ Cloudflare thay đổi)")
    }
    if (open) {
        Text("Dùng khi vẫn là cùng máy chủ JLPT AI Review nhưng có địa chỉ HTTPS mới. Khóa thiết bị được kiểm tra với địa chỉ mới và giữ nguyên.",
            style = MaterialTheme.typography.bodySmall)
        OutlinedTextField(url, { url = it.trim() }, label = { Text("URL máy chủ HTTPS mới") }, singleLine = true,
            modifier = Modifier.fillMaxWidth().testTag(JlptWebSyncTags.CHANGE_URL_FIELD))
        OutlinedButton(
            enabled = !state.running && url.startsWith("https://") && url.trimEnd('/') != state.serverUrl,
            onClick = { viewModel.changeServerUrl(url) },
            modifier = Modifier.testTag(JlptWebSyncTags.CHANGE_URL),
        ) { Text("Kiểm tra và đổi URL") }
    }
}

/** Version of the installed APK, to tell which build is on the phone. */
@Composable
private fun AppVersionLine() {
    val context = LocalContext.current
    val text = remember {
        runCatching {
            val info = context.packageManager.getPackageInfo(context.packageName, 0)
            val code = if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else @Suppress("DEPRECATION") info.versionCode.toLong()
            "Ứng dụng ${context.packageName} · phiên bản ${info.versionName} ($code)"
        }.getOrDefault("")
    }
    if (text.isNotEmpty()) Text(text, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.testTag(JlptWebSyncTags.APP_INFO))
}

/** Review-event upload: synced, waiting, refused by the server (409). Refused events stay on the phone. */
@Composable
private fun ReviewEventLines(state: AndroidSyncUiState, viewModel: AndroidSyncViewModel) {
    val events = state.events
    Text("Lượt ôn đã đồng bộ: ${events.synced}" + (if (events.sameOnServer > 0) " (trong đó ${events.sameOnServer} lượt máy chủ đã có từ lần ghép nối trước)" else ""),
        style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag(JlptWebSyncTags.EVENTS))
    val refused = events.conflictsOpen + events.conflictsDifferent
    if (refused == 0) return
    Text(
        "Lượt ôn bị máy chủ từ chối (xung đột): $refused — vẫn giữ nguyên trên điện thoại, không bị đổi mã hay xóa." +
            (if (events.conflictsDifferent > 0) " ${events.conflictsDifferent} lượt: máy chủ đang giữ một sự kiện KHÁC cùng mã, cần kiểm tra phía Web." else ""),
        color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag(JlptWebSyncTags.CONFLICTS),
    )
    events.latestConflicts.forEach { c ->
        Text("• ${c.itemType} · ${formatTime(c.reviewedAtMillis)} · mã ${c.maskedRequestId}" + (if (c.proven) " · khác trên máy chủ" else "") +
            (c.serverMessage?.let { " · $it" } ?: ""), style = MaterialTheme.typography.bodySmall)
    }
    if (events.conflictsOpen > 0) {
        OutlinedButton(onClick = viewModel::retryConflicts, enabled = !state.running, modifier = Modifier.testTag(JlptWebSyncTags.RETRY_CONFLICTS)) {
            Text("Thử lại ${events.conflictsOpen} lượt xung đột")
        }
    }
}

/** Review-session continuity: what waits, what synced, Web answers received, conflicts (never overwritten). */
@Composable
private fun SessionLines(state: AndroidSyncUiState, viewModel: AndroidSyncViewModel) {
    val s = state.sessions
    if (s.pendingOperations + s.waitingUpload + s.synced + s.localOnly + s.slotConflicts + s.webAnswers == 0) return
    Text(
        "Phiên ôn (tiếp tục trên Web): ${s.synced} đã đồng bộ · ${s.waitingUpload} chờ gửi · ${s.pendingOperations} thao tác chờ xác nhận" +
            (if (s.localOnly > 0) " · ${s.localOnly} chỉ trên máy này" else "") +
            (if (s.webAnswers > 0) " · nhận ${s.webAnswers} câu trả lời từ Web" else ""),
        style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag(JlptWebSyncTags.SESSIONS),
    )
    s.lastPullAtMillis?.let { Text("Tải thay đổi phiên gần nhất: ${formatTime(it)}", style = MaterialTheme.typography.bodySmall) }
    if (s.srsDivergent > 0) {
        Text("${s.srsDivergent} thẻ có lịch ôn trên máy chủ khác lịch trên máy; lịch trên máy được giữ nguyên.", style = MaterialTheme.typography.bodySmall)
    }
    s.problems.forEach { Text("• $it", style = MaterialTheme.typography.bodySmall) }
    if (s.slotConflicts > 0) {
        Text(
            "${s.slotConflicts} thẻ trong phiên đã được trả lời KHÁC trên Web/thiết bị khác. Máy chủ giữ câu trả lời đến trước; " +
                "câu trả lời và lịch ôn trên máy này vẫn được giữ, không bị ghi đè.",
            color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag(JlptWebSyncTags.SESSION_CONFLICTS),
        )
        OutlinedButton(onClick = viewModel::acknowledgeSessionConflicts, enabled = !state.running) { Text("Đã hiểu, giữ cả hai") }
    }
}

/** Progress snapshot status, separate from review history: one does not imply the other. */
@Composable
private fun ProgressSnapshotLines(state: AndroidSyncUiState) {
    val progress = state.progress
    val acked = progress.lastAckAtMillis?.let { at ->
        val status = when (progress.lastAckStatus) {
            "applied" -> "đã áp dụng"
            "duplicate" -> "đã có trên máy chủ"
            "stale" -> "cũ hơn bản đã áp dụng"
            else -> progress.lastAckStatus.orEmpty()
        }
        "Tiến độ học: snapshot #${progress.lastAckSequence} $status (${progress.lastAckItems ?: 0} mục) lúc ${formatTime(at)}"
    } ?: "Tiến độ học: chưa gửi snapshot nào."
    Text(acked, style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag(JlptWebSyncTags.PROGRESS))
    if (progress.pendingSnapshots > 0) {
        Text(
            "Snapshot tiến độ đang chờ gửi: ${progress.pendingSnapshots}" +
                (if (progress.pendingAttempts > 0) " · đã thử ${progress.pendingAttempts} lần" else "") +
                (progress.pendingError?.let { " · lỗi gần nhất: $it" } ?: ""),
            style = MaterialTheme.typography.bodySmall,
        )
    }
    progress.pendingExcluded?.takeIf { it > 0 }?.let {
        Text("$it bản ghi tiến độ/phiên ôn không hợp lệ theo máy chủ nên không gửi (vẫn giữ trên điện thoại).", style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun LegacyPairing(currentServer: String, running: Boolean, viewModel: AndroidSyncViewModel) {
    var serverUrl by remember(currentServer) { mutableStateOf(currentServer) }
    var pairingKey by remember { mutableStateOf("") }
    OutlinedTextField(serverUrl, { serverUrl = it }, label = { Text("URL máy chủ HTTPS") }, singleLine = true, modifier = Modifier.fillMaxWidth())
    OutlinedTextField(pairingKey, { pairingKey = it }, label = { Text("Khóa ghép nối") }, singleLine = true, modifier = Modifier.fillMaxWidth())
    OutlinedButton(
        enabled = !running && serverUrl.isNotBlank() && pairingKey.length >= 32,
        onClick = { viewModel.pair(serverUrl, pairingKey, Build.MODEL); pairingKey = "" },
    ) { Text("Ghép nối bằng khóa") }
}

/** Google code scanner (Play services): QR only, the decoded text comes back, no camera permission here. */
private fun scanQr(context: Context, onText: (String) -> Unit, onError: (String?) -> Unit) {
    val options = GmsBarcodeScannerOptions.Builder().setBarcodeFormats(Barcode.FORMAT_QR_CODE).enableAutoZoom().build()
    GmsBarcodeScanning.getClient(context, options).startScan()
        .addOnSuccessListener { barcode -> barcode.rawValue?.let(onText) ?: onError("mã QR không có nội dung văn bản") }
        .addOnFailureListener { error -> onError(error.message) }
}

private val TIME = DateTimeFormatter.ofPattern("HH:mm:ss dd/MM/yyyy")
private fun formatTime(millis: Long): String = TIME.format(Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault()))
