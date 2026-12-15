package com.n3sensei.app.testing

import com.n3sensei.app.domain.model.JlptLevel
import androidx.test.platform.app.InstrumentationRegistry
import com.n3sensei.app.N3SenseiApplication
import com.n3sensei.app.app.di.DefaultAppContainer
import com.n3sensei.app.domain.model.ThemeMode
import com.n3sensei.app.domain.reminder.ReminderSettings
import com.n3sensei.app.domain.srs.KanjiReviewLessons
import com.n3sensei.app.domain.srs.ReviewSettings
import kotlinx.coroutines.runBlocking
import com.n3sensei.app.domain.translate.QuickTranslateSettings

/**
 * Puts the real app container (same database file and DataStore the app uses) into a known
 * state before an end-to-end test launches MainActivity.
 */
object AppTestState {
    private val container: DefaultAppContainer
        get() {
            val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as N3SenseiApplication
            return app.container as DefaultAppContainer
        }

    /**
     * @param bundledContent whether MainActivity may install the illustration pack; off by
     *   default so tests see only the data they set up.
     * @param contrastPreview whether the debug-build Contrast preview pack (unreviewed drafts) may be
     *   installed with the bundled content; off by default so Contrast tests see only their own pack.
     * @param bundledListening whether MainActivity may install the listening packs of assets/listening-packs; off by
     *   default so Listening tests see only the packs they install.
     */
    fun reset(
        seedContent: Boolean,
        onboardingCompleted: Boolean = true,
        bundledContent: Boolean = false,
        seedCountsAsRealContent: Boolean = false,
        contrastPreview: Boolean = false,
        bundledListening: Boolean = false,
    ) = runBlocking {
        container.bundledListeningPacks.enabled = bundledListening
        container.androidContentImportRepository.bundledContentEnabled = bundledContent
        container.androidContentImportRepository.contrastPreviewEnabled = contrastPreview
        container.database.clearAllTables()
        // clearAllTables() ends with VACUUM, which rewrites the whole database into the WAL. Since
        // schema v16 an empty database is large enough for that WAL to pass Android's truncate size,
        // so the next connection opened by the screen under test would run wal_checkpoint(TRUNCATE)
        // and wait up to the 2.5 s busy timeout behind Room's trigger transaction. Truncate it here,
        // while nothing else uses the database.
        container.database.openHelper.writableDatabase.query("PRAGMA wal_checkpoint(TRUNCATE)").use { it.moveToFirst() }
        // A notice left by an earlier corrupt-database run would cover every screen.
        container.databaseRecovery.dismiss()
        if (seedContent) container.database.contentPackDao().replacePack(SeedData.bundle(isSeed = !seedCountsAsRealContent))
        with(container.userPreferencesRepository) {
            setOnboardingCompleted(onboardingCompleted)
            setThemeMode(ThemeMode.SYSTEM)
            setShowFurigana(true)
            setReviewSettings(ReviewSettings())
            // Both levels back to their defaults (N3: every lesson, N2: none).
            setKanjiReviewLessons(KanjiReviewLessons(emptyMap()))
            setStudyLevel(JlptLevel.DEFAULT)
            setReminderSettings(ReminderSettings())
            setQuickTranslateSettings(QuickTranslateSettings())
        }
        container.reminderScheduler.apply(ReminderSettings())
    }

    val preferences get() = container.userPreferencesRepository.preferences

    val appContainer: DefaultAppContainer get() = container
}
