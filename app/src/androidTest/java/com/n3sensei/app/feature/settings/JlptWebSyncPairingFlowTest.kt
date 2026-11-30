package com.n3sensei.app.feature.settings

import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.n3sensei.app.core.designsystem.theme.N3SenseiTheme
import com.n3sensei.app.data.local.N3Database
import com.n3sensei.app.data.sync.AndroidSyncClient
import com.n3sensei.app.data.sync.BackgroundSyncScheduler
import com.n3sensei.app.data.sync.SyncTransport
import com.n3sensei.app.domain.repository.SyncHttpException
import java.io.IOException
import java.time.Instant
import java.util.UUID
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Real [AndroidSyncClient] + [AndroidSyncViewModel] + [JlptWebSyncSection] against an in-memory
 * QR/sync server (Web `backend/app/sync/qr.py` semantics: claim → ready → AWAITING_CONFIRMATION,
 * Web confirms → PAIRED with device_id). Fixture data lives only in a throwaway database.
 */
@RunWith(AndroidJUnit4::class)
class JlptWebSyncPairingFlowTest {
    @get:Rule val composeRule = createComposeRule()

    private val base = "https://jlpt.example.test"
    private val dbName = "pairing-flow-test"
    private lateinit var context: Context
    private lateinit var db: N3Database

    private class Scheduler(var failSchedule: Boolean = false) : BackgroundSyncScheduler {
        override fun schedule() { if (failSchedule) error("WorkManager unavailable") }
        override fun cancel() = Unit
    }

    /** QR + sync endpoints. Paths and bodies follow the backend; no real network. */
    private inner class Server : SyncTransport {
        val sessionId = UUID.randomUUID().toString()
        var credential: String? = null
        var webConfirmed = false
        var revoked = false
        var offline = false
        /** Status polls answered with this error before the real answer (proxy hiccups, Cloudflare 404/403…). */
        val statusErrors = ArrayDeque<Exception>()
        val calls = mutableListOf<String>()
        @Volatile var syncRequestsInFlight = 0
        @Volatile var maxParallelSync = 0

        val qrText = """{"version":1,"base_url":"$base","session_id":"$sessionId","challenge":"${"c".repeat(43)}","expires_at":"${Instant.now().plusSeconds(300)}"}"""

        override fun request(url: String, method: String, pairingKey: String?, bearer: String?, body: String?, claimTicket: String?): String {
            if (offline) throw IOException("Unable to resolve host")
            val path = url.removePrefix("$base/api/v1/sync")
            synchronized(calls) { calls += "$method ${path.substringBefore('?')}" }
            return when {
                path == "/qr-sessions/$sessionId/claim" -> {
                    credential = JSONObject(body!!).getString("device_credential")
                    """{"data":{"claim_ticket":"${"a".repeat(64)}","confirmation_code":"042731"}}"""
                }
                path == "/qr-sessions/$sessionId/ready" -> """{"data":{"status":"AWAITING_CONFIRMATION","device_id":null}}"""
                path == "/qr-sessions/$sessionId" -> {
                    check(claimTicket == "a".repeat(64))
                    statusErrors.removeFirstOrNull()?.let { throw it }
                    if (webConfirmed) """{"data":{"status":"PAIRED","device_id":"${UUID.randomUUID()}"}}"""
                    else """{"data":{"status":"AWAITING_CONFIRMATION","device_id":null}}"""
                }
                else -> {
                    // Device-authenticated sync: only the paired device credential is accepted.
                    if (revoked || bearer != credential) throw SyncHttpException(401, "Thiết bị không còn được cấp quyền đồng bộ.")
                    syncRequestsInFlight++; maxParallelSync = maxOf(maxParallelSync, syncRequestsInFlight)
                    try {
                        Thread.sleep(30)
                        when {
                            path.startsWith("/changes?") -> """{"data":{"data":[],"next_cursor":0,"has_more":false}}"""
                            path == "/push" -> """{"data":{"accepted":[],"duplicates":[]}}"""
                            path == "/learning-progress/snapshots" -> {
                                val json = JSONObject(body!!)
                                """{"data":{"snapshot_id":"${json.getString("snapshot_id")}","client_sequence":${json.getLong("client_sequence")},"status":"applied","accepted_items":0}}"""
                            }
                            else -> error("unexpected $method $path")
                        }
                    } finally { syncRequestsInFlight-- }
                }
            }
        }
    }

    @Before fun setUp() {
        context = InstrumentationRegistry.getInstrumentation().targetContext
        context.getSharedPreferences("android_sync", Context.MODE_PRIVATE).edit().clear().commit()
        context.deleteDatabase(dbName)
        db = N3Database.create(context, dbName)
    }

    @After fun tearDown() {
        db.close()
        context.deleteDatabase(dbName)
        context.getSharedPreferences("android_sync", Context.MODE_PRIVATE).edit().clear().commit()
    }

    private fun show(viewModel: AndroidSyncViewModel) = composeRule.setContent {
        N3SenseiTheme { Column(Modifier.verticalScroll(rememberScrollState())) { JlptWebSyncSection(viewModel) } }
    }

    private fun exists(tag: String) = composeRule.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty()
    private fun waitFor(tag: String, millis: Long = 15_000) = composeRule.waitUntil(millis) { exists(tag) }
    private fun waitForText(text: String, millis: Long = 10_000) =
        composeRule.waitUntil(millis) { composeRule.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty() }

    private fun pasteQr(server: Server) {
        composeRule.onNodeWithTag(JlptWebSyncTags.PASTE_TOGGLE).performScrollTo().performClick()
        composeRule.onNodeWithTag(JlptWebSyncTags.PASTE_FIELD).performScrollTo().performTextInput(server.qrText)
        composeRule.onNodeWithTag(JlptWebSyncTags.PASTE_SUBMIT).performScrollTo().performClick()
        waitFor(JlptWebSyncTags.CODE)
    }

    // 1 + 2
    @Test fun unpaired_showsPairButton_thenQrPairing_showsSyncNowWithoutRestart() {
        val server = Server()
        val viewModel = AndroidSyncViewModel(AndroidSyncClient(context, db, server, Scheduler()))
        show(viewModel)
        composeRule.onNodeWithTag(JlptWebSyncTags.CONNECTION).assertIsDisplayed()
        waitForText("Chưa kết nối")
        composeRule.onNodeWithTag(JlptWebSyncTags.SCAN).assertIsDisplayed()
        assertTrue(!exists(JlptWebSyncTags.SYNC_NOW))

        pasteQr(server)
        server.webConfirmed = true
        waitFor(JlptWebSyncTags.SYNC_NOW)
        composeRule.onNodeWithTag(JlptWebSyncTags.SYNC_NOW).performScrollTo().assertIsDisplayed().assertIsEnabled()
        waitForText("Đã kết nối")
        waitForText(base)
    }

    // Root cause 1: a status poll that fails once (proxy 404 / 403 / bad body) must not end the pairing.
    @Test fun aFailedStatusPoll_doesNotStopPairing_andSyncNowAppearsAfterWebConfirms() {
        val server = Server().apply {
            statusErrors += SyncHttpException(404, "Not Found")
            statusErrors += IllegalStateException("Cloudflare trả trang HTML")
        }
        val viewModel = AndroidSyncViewModel(AndroidSyncClient(context, db, server, Scheduler()))
        show(viewModel)
        pasteQr(server)
        server.webConfirmed = true
        waitFor(JlptWebSyncTags.SYNC_NOW, 30_000)
        composeRule.onNodeWithTag(JlptWebSyncTags.SYNC_NOW).performScrollTo().assertIsDisplayed()
    }

    // Root cause 2: the credential is stored; a failure after that (background scheduling) must not hide it.
    @Test fun storedCredential_isShownAsConnected_evenIfBackgroundSchedulingFails() {
        val server = Server()
        val viewModel = AndroidSyncViewModel(AndroidSyncClient(context, db, server, Scheduler(failSchedule = true)))
        show(viewModel)
        pasteQr(server)
        server.webConfirmed = true
        waitFor(JlptWebSyncTags.SYNC_NOW)
        composeRule.onNodeWithTag(JlptWebSyncTags.SYNC_NOW).performScrollTo().assertIsDisplayed()
    }

    // Polling stopped (e.g. QR expired on this screen or repeated failures): a manual check still finds PAIRED.
    @Test fun manualCheck_findsPairedAfterPollingStopped() {
        val server = Server().apply { repeat(50) { statusErrors += SyncHttpException(401, "Claim ticket không hợp lệ") } }
        val viewModel = AndroidSyncViewModel(AndroidSyncClient(context, db, server, Scheduler()))
        show(viewModel)
        pasteQr(server)
        waitFor(JlptWebSyncTags.CHECK_QR, 20_000)
        server.statusErrors.clear()
        server.webConfirmed = true
        composeRule.onNodeWithTag(JlptWebSyncTags.CHECK_QR).performScrollTo().performClick()
        waitFor(JlptWebSyncTags.SYNC_NOW)
    }

    // 3 + 4 + 5 + 9
    @Test fun connected_noPendingData_keepsSyncNow_oneSyncAtATime_andSurvivesRestart() {
        val server = Server()
        val client = AndroidSyncClient(context, db, server, Scheduler())
        val viewModel = AndroidSyncViewModel(client)
        show(viewModel)
        pasteQr(server)
        server.webConfirmed = true
        waitFor(JlptWebSyncTags.SYNC_NOW)

        val button = composeRule.onNodeWithTag(JlptWebSyncTags.SYNC_NOW).performScrollTo()
        button.performClick()
        button.performClick() // second tap while running: ignored
        waitForText("Dữ liệu đã cập nhật")
        assertEquals(1, server.maxParallelSync)
        assertEquals(1, server.calls.count { it == "POST /learning-progress/snapshots" })
        assertTrue(server.calls.indexOf("GET /changes") < server.calls.indexOf("POST /learning-progress/snapshots"))
        composeRule.onNodeWithTag(JlptWebSyncTags.SYNC_NOW).assertIsDisplayed().assertIsEnabled() // nothing pending: still there

        // App restart: a new client and ViewModel read the stored credential.
        val restarted = AndroidSyncViewModel(AndroidSyncClient(context, db, server, Scheduler()))
        assertTrue(restarted.state.value.paired)
        assertEquals(base, restarted.state.value.serverUrl)
    }

    // 6
    @Test fun revokedCredential_asksToPairAgain_andKeepsData() {
        val server = Server()
        val viewModel = AndroidSyncViewModel(AndroidSyncClient(context, db, server, Scheduler()))
        show(viewModel)
        pasteQr(server)
        server.webConfirmed = true
        waitFor(JlptWebSyncTags.SYNC_NOW)
        db.openHelper.writableDatabase.execSQL("INSERT INTO review_records (item_type, item_id, rating, reviewed_at, interval_before_minutes, interval_after_minutes, due_at_after, request_id, was_new) VALUES ('KANJI', 'k1', 'GOOD', 1, 0, 1440, 2, '${UUID.randomUUID()}', 0)")
        server.revoked = true
        composeRule.onNodeWithTag(JlptWebSyncTags.SYNC_NOW).performScrollTo().performClick()
        waitFor(JlptWebSyncTags.REVOKED)
        waitForText("HTTP 401")
        composeRule.onNodeWithTag(JlptWebSyncTags.REPAIR).assertIsDisplayed()
        assertEquals(1, db.openHelper.readableDatabase.query("SELECT COUNT(*) FROM review_records").use { it.moveToFirst(); it.getInt(0) })
    }

    // 8
    @Test fun offline_showsTheFailedStepAndRetry_historyStaysQueued() {
        val server = Server()
        val viewModel = AndroidSyncViewModel(AndroidSyncClient(context, db, server, Scheduler()))
        show(viewModel)
        pasteQr(server)
        server.webConfirmed = true
        waitFor(JlptWebSyncTags.SYNC_NOW)
        db.openHelper.writableDatabase.execSQL("INSERT INTO review_records (item_type, item_id, rating, reviewed_at, interval_before_minutes, interval_after_minutes, due_at_after, request_id, was_new) VALUES ('KANJI', 'k1', 'GOOD', 1, 0, 1440, 2, '${UUID.randomUUID()}', 0)")
        server.offline = true
        composeRule.onNodeWithTag(JlptWebSyncTags.SYNC_NOW).performScrollTo().performClick()
        waitFor(JlptWebSyncTags.FAILURE)
        waitForText("Tải nội dung")
        composeRule.onNodeWithTag(JlptWebSyncTags.RETRY).performScrollTo().assertIsDisplayed()
        waitForText("Lượt ôn chờ gửi: 1")
    }
}
