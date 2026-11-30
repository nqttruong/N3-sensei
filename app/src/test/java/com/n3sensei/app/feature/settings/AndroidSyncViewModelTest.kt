package com.n3sensei.app.feature.settings

import com.n3sensei.app.domain.model.JlptKnowledge
import com.n3sensei.app.domain.model.JlptMistakeDetail
import com.n3sensei.app.domain.model.JlptQuestion
import com.n3sensei.app.domain.model.JlptReviewItem
import com.n3sensei.app.domain.repository.QrPairingProgress
import com.n3sensei.app.domain.repository.QrPairingStatus
import com.n3sensei.app.domain.repository.ReviewEventSyncStatus
import com.n3sensei.app.domain.repository.SessionSyncStatus
import com.n3sensei.app.domain.repository.SyncHttpException
import com.n3sensei.app.domain.repository.SyncRepository
import com.n3sensei.app.domain.repository.SyncRun
import com.n3sensei.app.domain.repository.SyncStatus
import com.n3sensei.app.domain.repository.SyncStep
import com.n3sensei.app.domain.repository.SyncStepState
import com.n3sensei.app.testing.MainDispatcherRule
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.IOException

@OptIn(ExperimentalCoroutinesApi::class)
class AndroidSyncViewModelTest {
    @get:Rule val main = MainDispatcherRule()

    private class Repo : SyncRepository {
        var token: String? = null
        var server = ""
        var status = SyncStatus(null, 0, 0, 0, null)
        var syncCalls = 0
        var syncResult: suspend () -> String = { "Đồng bộ hoàn tất." }
        var checkResult: () -> QrPairingProgress = { error("not set") }
        var pending: QrPairingProgress? = null
        val run = MutableStateFlow<SyncRun?>(null)
        override fun isPaired() = token != null
        override fun serverUrl() = server
        override fun deviceName() = if (token != null) "Điện thoại" else ""
        override suspend fun pair(serverUrl: String, pairingKey: String, deviceName: String) = error("not used")
        override suspend fun startQrPairing(qrText: String, deviceName: String) = progress(QrPairingStatus.AWAITING_CONFIRMATION).also { pending = it }
        override suspend fun checkQrPairing() = checkResult()
        override suspend fun cancelQrPairing() { pending = null }
        override fun pendingQrPairing() = pending
        override suspend fun pushReviews(): String { syncCalls++; return syncResult() }
        override suspend fun syncNow() = pushReviews()
        override suspend fun retryConflicts() = ""
        override suspend fun disconnect() { token = null; server = "" }
        override suspend fun status() = status
        override fun observeSyncRun(): Flow<SyncRun?> = run
        override fun observeKnowledge(): Flow<List<JlptKnowledge>> = flowOf(emptyList())
        override fun observeMistakes(): Flow<List<JlptQuestion>> = flowOf(emptyList())
        override fun observeReviewItems(): Flow<List<JlptReviewItem>> = flowOf(emptyList())
        override fun observePendingEventCount(): Flow<Int> = flowOf(0)
        override suspend fun mistakeDetail(question: JlptQuestion): JlptMistakeDetail = error("not used")
        override suspend fun recordOfflineReview(item: JlptReviewItem, rating: String) = Unit

        fun progress(status: QrPairingStatus) = QrPairingProgress("s", "https://x.test", "Điện thoại", "042731", status, System.currentTimeMillis() + 300_000)
        fun storeCredential() { token = "t"; server = "https://x.test" }
    }

    private fun advance(millis: Long) {
        main.testDispatcher.scheduler.advanceTimeBy(millis)
        main.testDispatcher.scheduler.runCurrent()
    }

    @Test fun unpaired_atStart_andConnectedAtStart_afterRestart() {
        assertFalse(AndroidSyncViewModel(Repo()).state.value.paired)
        val restarted = AndroidSyncViewModel(Repo().apply { storeCredential() })
        assertTrue(restarted.state.value.paired)
        assertEquals("Điện thoại", restarted.state.value.deviceName)
    }

    @Test fun credentialStoredByAFailingCheck_isShownAsConnectedAtOnce() {
        val repo = Repo()
        val vm = AndroidSyncViewModel(repo)
        vm.startQrPairing("{}", "Điện thoại")
        // The check stores the credential, then fails on something after it (old behaviour: stayed "not paired").
        repo.checkResult = { repo.storeCredential(); throw IllegalStateException("after store") }
        advance(3_001)
        assertTrue(vm.state.value.paired)
        assertFalse(vm.state.value.qrPolling)
    }

    @Test fun oneFailedPoll_keepsPolling_untilWebConfirms() {
        val repo = Repo()
        val vm = AndroidSyncViewModel(repo)
        vm.startQrPairing("{}", "Điện thoại")
        repo.checkResult = { throw SyncHttpException(404, "Not Found") }
        advance(3_001)
        assertTrue(vm.state.value.qrPolling)
        assertFalse(vm.state.value.paired)
        repo.checkResult = { repo.storeCredential(); repo.progress(QrPairingStatus.PAIRED) }
        advance(3_001)
        assertTrue(vm.state.value.paired)
    }

    @Test fun repeatedRefusals_pausePolling_andCheckAgainResumes() {
        val repo = Repo()
        val vm = AndroidSyncViewModel(repo)
        vm.startQrPairing("{}", "Điện thoại")
        repo.checkResult = { throw SyncHttpException(401, "Claim ticket không hợp lệ") }
        repeat(5) { advance(3_001) }
        assertFalse(vm.state.value.qrPolling)
        assertNotNull(vm.state.value.qr) // the code card stays, with "Kiểm tra lại"
        repo.checkResult = { repo.storeCredential(); repo.progress(QrPairingStatus.PAIRED) }
        vm.checkQrNow()
        assertTrue(vm.state.value.paired)
    }

    @Test fun pairingFinishedWhileAway_isPickedUpOnResume() {
        val repo = Repo()
        val vm = AndroidSyncViewModel(repo)
        repo.storeCredential()
        vm.onResume()
        assertTrue(vm.state.value.paired)
        assertEquals("https://x.test", vm.state.value.serverUrl)
    }

    @Test fun syncNow_callsTheRepositoryOnce_evenWhenTappedTwice() {
        val repo = Repo().apply { storeCredential() }
        val gate = CompletableDeferred<Unit>()
        repo.syncResult = { gate.await(); "Đồng bộ hoàn tất." }
        val vm = AndroidSyncViewModel(repo)
        vm.pushReviews()
        vm.pushReviews()
        assertTrue(vm.state.value.running)
        gate.complete(Unit)
        advance(1)
        assertEquals(1, repo.syncCalls)
        assertFalse(vm.state.value.running)
    }

    @Test fun nothingPending_afterSync_isUpToDate() {
        val repo = Repo().apply { storeCredential(); status = SyncStatus(1_000L, 0, 0, 0, null) }
        val vm = AndroidSyncViewModel(repo)
        vm.pushReviews()
        advance(1)
        assertTrue(vm.state.value.upToDate)
        assertTrue(vm.state.value.status.startsWith("Dữ liệu đã cập nhật"))
    }

    @Test fun http401_marksRevoked_andAsksToPairAgain_withoutDeletingAnything() {
        val repo = Repo().apply { storeCredential(); status = SyncStatus(null, 0, 0, 0, null, pendingHistory = 4) }
        repo.syncResult = {
            repo.run.value = SyncRun(listOf(SyncStep("Tải nội dung", SyncStepState.FAILED, "revoked", httpCode = 401, retryable = false)), running = false)
            throw SyncHttpException(401, "Thiết bị không còn được cấp quyền đồng bộ.")
        }
        val vm = AndroidSyncViewModel(repo)
        vm.pushReviews()
        advance(1)
        val s = vm.state.value
        assertTrue(s.revoked)
        assertEquals(401, s.failure!!.httpCode)
        assertFalse(s.failure!!.retryable)
        assertEquals(4, s.pendingReviewEvents) // queue untouched
        vm.pairAgain()
        advance(1)
        assertFalse(vm.state.value.paired)
        assertFalse(vm.state.value.revoked)
    }

    @Test fun http409Conflicts_areCountedForTheConflictLine() {
        val repo = Repo().apply {
            storeCredential()
            status = SyncStatus(1L, 0, 0, 0, null, events = ReviewEventSyncStatus(conflictsOpen = 2, conflictsDifferent = 1), sessions = SessionSyncStatus(slotConflicts = 1))
        }
        val vm = AndroidSyncViewModel(repo)
        advance(1)
        assertEquals(4, vm.state.value.conflicts)
    }

    @Test fun offline_showsTheFailedStep_retryable_andQueueStays() {
        val repo = Repo().apply { storeCredential(); status = SyncStatus(null, 0, 0, 0, null, pendingHistory = 2) }
        repo.syncResult = {
            repo.run.value = SyncRun(listOf(SyncStep("Tải nội dung", SyncStepState.FAILED, "Unable to resolve host")), running = false)
            throw IOException("Unable to resolve host")
        }
        val vm = AndroidSyncViewModel(repo)
        vm.pushReviews()
        advance(1)
        val failure = vm.state.value.failure!!
        assertEquals("Tải nội dung", failure.step)
        assertNull(failure.httpCode)
        assertTrue(failure.retryable)
        assertEquals(2, vm.state.value.pendingReviewEvents)
        assertTrue(vm.state.value.paired)
    }
}
