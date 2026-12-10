package com.n3sensei.app.app.upgrade

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.Configuration
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.WorkManagerTestInitHelper
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Upgrade from a version with JLPT AI Review sync: a paired device had the periodic unique work
 * `jlpt-web-sync` (6 h, network required). The app start cancels it, and only it.
 */
@RunWith(AndroidJUnit4::class)
class LegacySyncCleanupTest {
    private val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var workManager: WorkManager

    /** Stands in for the removed `SyncWorker` (WorkManager only needs some worker to store the request). */
    class PlaceholderWorker(context: Context, params: WorkerParameters) : Worker(context, params) {
        override fun doWork(): Result = Result.success()
    }

    @Before fun setUp() {
        WorkManagerTestInitHelper.initializeTestWorkManager(
            context, Configuration.Builder().setExecutor(SynchronousExecutor()).setTaskExecutor(SynchronousExecutor()).build(),
        )
        workManager = WorkManager.getInstance(context)
    }

    private fun enqueue(name: String) {
        // As the old WorkManagerSyncScheduler did: periodic, 6 hours, only with a network.
        val request = PeriodicWorkRequestBuilder<PlaceholderWorker>(6, TimeUnit.HOURS)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        workManager.enqueueUniquePeriodicWork(name, ExistingPeriodicWorkPolicy.KEEP, request).result.get()
    }

    private fun states(name: String) = workManager.getWorkInfosForUniqueWork(name).get().map { it.state }

    @Test fun scheduledSyncOfAnOlderVersion_isCancelled_andOtherWorkIsKept() {
        enqueue(LegacySyncCleanup.WORK_NAME)
        enqueue("other-unique-work")
        assertEquals(listOf(WorkInfo.State.ENQUEUED), states(LegacySyncCleanup.WORK_NAME))

        LegacySyncCleanup.cancelScheduledSync(workManager).result.get()

        assertEquals(listOf(WorkInfo.State.CANCELLED), states(LegacySyncCleanup.WORK_NAME))
        assertEquals(listOf(WorkInfo.State.ENQUEUED), states("other-unique-work"))
    }

    @Test fun nothingScheduled_cleanupDoesNothing_andCanRunAtEveryStart() {
        LegacySyncCleanup.cancelScheduledSync(workManager).result.get()
        LegacySyncCleanup.cancelScheduledSync(workManager).result.get()
        assertTrue(states(LegacySyncCleanup.WORK_NAME).isEmpty())
    }

    @Test fun theOldWorkerClass_isNoLongerInTheApp() {
        // The class an old WorkManager row names: nothing in the app can run it any more.
        assertTrue(runCatching { Class.forName("com.n3sensei.app.data.sync.SyncWorker") }.isFailure)
    }
}
