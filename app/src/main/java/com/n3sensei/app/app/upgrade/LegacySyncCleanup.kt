package com.n3sensei.app.app.upgrade

import androidx.work.Operation
import androidx.work.WorkManager

/**
 * Sync with JLPT AI Review was removed (2026-12-10). A device paired on an older version still has
 * the periodic unique work [WORK_NAME] in WorkManager, pointing to a worker class that no longer
 * exists. It is cancelled at every app start: cancelling work that is not there does nothing, so no
 * "already done" flag is needed, and an upgrade is covered whether or not the learner opens a screen.
 *
 * Only this work is touched. The device credential (SharedPreferences `android_sync`, Keystore alias
 * `n3_sensei_sync_device_token`), the server, its data and every learning table are left as they are.
 */
object LegacySyncCleanup {
    /** Unique work name used by the removed `WorkManagerSyncScheduler`. */
    const val WORK_NAME = "jlpt-web-sync"

    fun cancelScheduledSync(workManager: WorkManager): Operation = workManager.cancelUniqueWork(WORK_NAME)
}
