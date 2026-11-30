package com.n3sensei.app.app.di

import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.preferencesDataStoreFile
import com.n3sensei.app.app.reminder.AndroidReminderNotifier
import com.n3sensei.app.app.reminder.WorkManagerReminderScheduler
import com.n3sensei.app.app.widget.GlanceWidgetUpdater
import com.n3sensei.app.data.backup.AndroidBackupRepository
import com.n3sensei.app.data.importing.AndroidContentImportRepository
import com.n3sensei.app.data.importing.ContentPackImporter
import com.n3sensei.app.data.importing.ContrastContentImporter
import com.n3sensei.app.data.importing.ContrastPreviewAssets
import com.n3sensei.app.data.repository.OfflineContrastAnalyticsRepository
import com.n3sensei.app.data.repository.OfflineContrastContentRepository
import com.n3sensei.app.data.repository.OfflineContrastPracticeRepository
import com.n3sensei.app.data.repository.OfflineContrastProgressRepository
import com.n3sensei.app.data.repository.RoomContrastSourceResolver
import com.n3sensei.app.domain.repository.ContrastAnalyticsRepository
import com.n3sensei.app.domain.repository.ContrastContentRepository
import com.n3sensei.app.domain.repository.ContrastPracticeRepository
import com.n3sensei.app.domain.repository.ContrastProgressRepository
import com.n3sensei.app.domain.repository.ContrastSourceResolver
import com.n3sensei.app.data.local.DatabaseCorruptionRecorder
import com.n3sensei.app.data.local.N3Database
import com.n3sensei.app.data.preferences.DataStoreReminderStateStore
import com.n3sensei.app.data.preferences.DataStoreUserPreferencesRepository
import com.n3sensei.app.data.proverb.AssetProverbRepository
import com.n3sensei.app.data.repository.OfflineAnalyticsRepository
import com.n3sensei.app.data.repository.OfflineContentRepository
import com.n3sensei.app.data.repository.OfflineErrorRepository
import com.n3sensei.app.data.repository.OfflineExamRepository
import com.n3sensei.app.data.repository.OfflineProgressRepository
import com.n3sensei.app.data.repository.ContentPinResolver
import com.n3sensei.app.data.repository.OfflineReviewSessionRepository
import com.n3sensei.app.data.sync.ContentPins
import com.n3sensei.app.data.repository.OfflineUserContentRepository
import com.n3sensei.app.data.repository.RoomReminderHistory
import com.n3sensei.app.data.sync.AndroidSyncClient
import com.n3sensei.app.domain.backup.BackupRepository
import com.n3sensei.app.domain.forecast.ReviewSessionRepository
import com.n3sensei.app.domain.integrity.DatabaseRecoveryRepository
import com.n3sensei.app.domain.proverb.ProverbRepository
import com.n3sensei.app.domain.reminder.ErrorReviewReminder
import com.n3sensei.app.domain.reminder.ReminderNotifier
import com.n3sensei.app.domain.reminder.ReminderRunner
import com.n3sensei.app.domain.reminder.ReminderScheduler
import com.n3sensei.app.domain.repository.AnalyticsRepository
import com.n3sensei.app.domain.repository.ContentImportRepository
import com.n3sensei.app.domain.repository.ContentRepository
import com.n3sensei.app.domain.repository.ErrorRepository
import com.n3sensei.app.domain.repository.ExamRepository
import com.n3sensei.app.domain.repository.ProgressRepository
import com.n3sensei.app.domain.repository.UserContentRepository
import com.n3sensei.app.domain.repository.UserPreferencesRepository
import com.n3sensei.app.domain.repository.SyncRepository
import com.n3sensei.app.domain.widget.WidgetContentPicker
import com.n3sensei.app.domain.widget.WidgetUpdater
import java.io.File
import java.time.Clock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import com.n3sensei.app.domain.translate.LanguageDetector
import com.n3sensei.app.domain.translate.ScriptLanguageDetector
import com.n3sensei.app.data.translate.ContentDictionaryProvider
import com.n3sensei.app.data.translate.MlKitMachineTranslator
import com.n3sensei.app.domain.translate.TranslationOrchestrator
import com.n3sensei.app.domain.translate.TranslationRepository
import com.n3sensei.app.domain.srs.KanjiReviewLessons

/**
 * Manual dependency container, created once in [com.n3sensei.app.N3SenseiApplication] and
 * scoped to the application. Every class receives its dependencies through its constructor.
 */
interface AppContainer {
    val database: N3Database
    val contentRepository: ContentRepository
    val userContentRepository: UserContentRepository
    val progressRepository: ProgressRepository
    val analyticsRepository: AnalyticsRepository
    val reviewSessionRepository: ReviewSessionRepository
    val userPreferencesRepository: UserPreferencesRepository
    val contentImportRepository: ContentImportRepository
    val backupRepository: BackupRepository
    val databaseRecoveryRepository: DatabaseRecoveryRepository
    val reminderScheduler: ReminderScheduler
    val reminderNotifier: ReminderNotifier
    val reminderRunner: ReminderRunner
    val errorReviewReminder: ErrorReviewReminder
    val widgetContentPicker: WidgetContentPicker
    val proverbRepository: ProverbRepository
    val examRepository: ExamRepository
    val errorRepository: ErrorRepository
    val widgetUpdater: WidgetUpdater
    val languageDetector: LanguageDetector
    val translationRepository: TranslationRepository
    val syncRepository: SyncRepository
    val contrastContentRepository: ContrastContentRepository
    val contrastSourceResolver: ContrastSourceResolver
    val contrastPracticeRepository: ContrastPracticeRepository
    val contrastProgressRepository: ContrastProgressRepository
    val contrastAnalyticsRepository: ContrastAnalyticsRepository
    val clock: Clock
}

class DefaultAppContainer(context: Context) : AppContainer {

    override val clock: Clock = DeviceClock

    private val appContext = context.applicationContext

    /** Opened lazily: Room only touches the disk on the first query. Internal for tests. */
    internal val databaseRecovery by lazy { DatabaseCorruptionRecorder(File(appContext.noBackupFilesDir, "database-recovery")) }

    override val databaseRecoveryRepository: DatabaseRecoveryRepository get() = databaseRecovery

    override val database: N3Database by lazy { N3Database.create(appContext, onCorruption = databaseRecovery::record) }

    override val contentRepository: ContentRepository by lazy {
        OfflineContentRepository(database.contentDao(), database.contentPackDao())
    }

    override val userContentRepository: UserContentRepository by lazy {
        OfflineUserContentRepository(database.userContentDao(), clock)
    }

    override val analyticsRepository: AnalyticsRepository by lazy { OfflineAnalyticsRepository(database.analyticsDao()) }

    /** Content identity/hash of bundled pack items, as Web imports them (session manifests). */
    private val contentPins by lazy {
        ContentPins({ path -> appContext.assets.open(path).use { it.readBytes().toString(Charsets.UTF_8) } }, AndroidContentImportRepository.BUNDLED_PACK_ASSETS)
    }

    override val reviewSessionRepository: ReviewSessionRepository by lazy {
        OfflineReviewSessionRepository(
            database.reviewSessionDao(), database.sessionContinuityDao(), database,
            ContentPinResolver { type, id -> contentPins.pin(type, id).let { it.packId to it.contentHash } },
        )
    }

    override val progressRepository: ProgressRepository by lazy {
        OfflineProgressRepository(
            database.progressDao(),
            clock,
            // Lessons review takes new kanji from: the learner's choice applied to the lessons as they are now.
            newKanjiLessons = KanjiReviewLessons.observeAllowedLessons(contentRepository, userPreferencesRepository),
        )
    }

    // One DataStore instance per file per process, so it lives here and nowhere else.
    private val preferencesDataStore by lazy {
        PreferenceDataStoreFactory.create { appContext.preferencesDataStoreFile("user_preferences") }
    }

    override val userPreferencesRepository: UserPreferencesRepository by lazy {
        DataStoreUserPreferencesRepository(preferencesDataStore)
    }

    override val reminderScheduler: ReminderScheduler by lazy { WorkManagerReminderScheduler(appContext) }

    override val reminderNotifier: ReminderNotifier by lazy { AndroidReminderNotifier(appContext) }

    internal val reminderStateStore by lazy { DataStoreReminderStateStore(preferencesDataStore) }

    override val proverbRepository: ProverbRepository by lazy { AssetProverbRepository(appContext) }

    override val examRepository: ExamRepository by lazy { OfflineExamRepository(database, clock) }

    override val errorRepository: ErrorRepository by lazy { OfflineErrorRepository(database, clock) }

    override val syncRepository: SyncRepository by lazy { AndroidSyncClient(appContext, database) }

    // Contrast Lab (Room v16). Content is installed by contentImportRepository (bundled packs only).
    override val contrastContentRepository: ContrastContentRepository by lazy { OfflineContrastContentRepository(database.contrastDao()) }

    override val contrastSourceResolver: ContrastSourceResolver by lazy { RoomContrastSourceResolver(database.contrastDao()) }

    override val contrastPracticeRepository: ContrastPracticeRepository by lazy { OfflineContrastPracticeRepository(database.contrastDao()) }

    override val contrastProgressRepository: ContrastProgressRepository by lazy { OfflineContrastProgressRepository(database.contrastDao()) }
    override val contrastAnalyticsRepository: ContrastAnalyticsRepository by lazy { OfflineContrastAnalyticsRepository(database.contrastDao()) }

    override val widgetContentPicker: WidgetContentPicker by lazy { WidgetContentPicker(contentRepository, progressRepository, clock) }

    override val languageDetector: LanguageDetector by lazy { ScriptLanguageDetector() }

    /** Dictionary first (N3 Sensei's content), ML Kit on-device translation for the rest. */
    override val translationRepository: TranslationRepository by lazy {
        TranslationOrchestrator(ContentDictionaryProvider(database.contentDao()), MlKitMachineTranslator(appContext))
    }

    /** Widget refreshes outlive the screen that asked for them. */
    private val widgetScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override val widgetUpdater: WidgetUpdater by lazy { GlanceWidgetUpdater(appContext) { block -> widgetScope.launch { block() } } }

    override val errorReviewReminder: ErrorReviewReminder by lazy {
        ErrorReviewReminder(userPreferencesRepository, errorRepository, AndroidReminderNotifier(appContext), reminderStateStore, clock)
    }

    override val reminderRunner: ReminderRunner by lazy {
        ReminderRunner(
            userPreferencesRepository,
            reminderStateStore,
            contentRepository,
            progressRepository,
            reminderNotifier,
            clock,
            RoomReminderHistory(database.reminderHistoryDao()),
        )
    }

    /** Concrete type is internal so tests can switch off the bundled pack. */
    internal val androidContentImportRepository: AndroidContentImportRepository by lazy {
        AndroidContentImportRepository(appContext, ContentPackImporter(database.contentPackDao(), clock), contrastImporter = ContrastContentImporter(database.contrastDao(), clock), contrastPreviewPaths = ContrastPreviewAssets.PATHS)
    }

    override val contentImportRepository: ContentImportRepository get() = androidContentImportRepository

    override val backupRepository: BackupRepository by lazy {
        val versionName = runCatching { appContext.packageManager.getPackageInfo(appContext.packageName, 0).versionName }.getOrNull()
        AndroidBackupRepository(appContext, database.backupDao(), userPreferencesRepository, reminderScheduler, clock, versionName)
    }
}
