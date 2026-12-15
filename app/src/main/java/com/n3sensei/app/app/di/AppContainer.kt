package com.n3sensei.app.app.di

import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.preferencesDataStoreFile
import com.n3sensei.app.app.audio.Media3ListeningAudioPlayer
import com.n3sensei.app.app.reminder.AndroidReminderNotifier
import com.n3sensei.app.app.reminder.WorkManagerReminderScheduler
import com.n3sensei.app.app.widget.GlanceWidgetUpdater
import com.n3sensei.app.data.backup.AndroidBackupRepository
import com.n3sensei.app.data.importing.AndroidContentImportRepository
import com.n3sensei.app.data.importing.AndroidListeningArchiveInstaller
import com.n3sensei.app.data.importing.AndroidListeningMediaFiles
import com.n3sensei.app.data.importing.BundledListeningPacks
import com.n3sensei.app.data.importing.ContentPackImporter
import com.n3sensei.app.data.importing.ContrastContentImporter
import com.n3sensei.app.data.importing.ContrastPreviewAssets
import com.n3sensei.app.data.importing.ListeningArchiveImporter
import com.n3sensei.app.data.importing.ListeningFixtureAssets
import com.n3sensei.app.data.importing.ListeningPackImporter
import com.n3sensei.app.data.local.DatabaseCorruptionRecorder
import com.n3sensei.app.data.local.N3Database
import com.n3sensei.app.data.preferences.DataStoreReminderStateStore
import com.n3sensei.app.data.preferences.DataStoreUserPreferencesRepository
import com.n3sensei.app.data.proverb.AssetProverbRepository
import com.n3sensei.app.data.repository.ContentPinResolver
import com.n3sensei.app.data.repository.OfflineAnalyticsRepository
import com.n3sensei.app.data.repository.OfflineContentRepository
import com.n3sensei.app.data.repository.OfflineContrastAnalyticsRepository
import com.n3sensei.app.data.repository.OfflineContrastContentRepository
import com.n3sensei.app.data.repository.OfflineContrastPracticeRepository
import com.n3sensei.app.data.repository.OfflineContrastProgressRepository
import com.n3sensei.app.data.repository.OfflineListeningContentRepository
import com.n3sensei.app.data.repository.OfflineListeningProgressRepository
import com.n3sensei.app.data.repository.OfflineProgressRepository
import com.n3sensei.app.data.repository.OfflineReviewSessionRepository
import com.n3sensei.app.data.repository.OfflineUserContentRepository
import com.n3sensei.app.data.repository.RoomContrastSourceResolver
import com.n3sensei.app.data.repository.RoomReminderHistory
import com.n3sensei.app.data.sync.ContentPins
import com.n3sensei.app.data.translate.ContentDictionaryProvider
import com.n3sensei.app.data.translate.MlKitMachineTranslator
import com.n3sensei.app.domain.backup.BackupRepository
import com.n3sensei.app.domain.forecast.ReviewSessionRepository
import com.n3sensei.app.domain.integrity.DatabaseRecoveryRepository
import com.n3sensei.app.domain.listening.PackStorage
import com.n3sensei.app.domain.listening.player.ListeningAudioPlayer
import com.n3sensei.app.domain.proverb.ProverbRepository
import com.n3sensei.app.domain.reminder.ReminderNotifier
import com.n3sensei.app.domain.reminder.ReminderRunner
import com.n3sensei.app.domain.reminder.ReminderScheduler
import com.n3sensei.app.domain.repository.AnalyticsRepository
import com.n3sensei.app.domain.repository.ContentImportRepository
import com.n3sensei.app.domain.repository.ContentRepository
import com.n3sensei.app.domain.repository.ContrastAnalyticsRepository
import com.n3sensei.app.domain.repository.ContrastContentRepository
import com.n3sensei.app.domain.repository.ContrastPracticeRepository
import com.n3sensei.app.domain.repository.ContrastProgressRepository
import com.n3sensei.app.domain.repository.ContrastSourceResolver
import com.n3sensei.app.domain.repository.ListeningArchiveInstaller
import com.n3sensei.app.domain.repository.ListeningContentRepository
import com.n3sensei.app.domain.repository.ListeningImportOptions
import com.n3sensei.app.domain.repository.ListeningImportReport
import com.n3sensei.app.domain.repository.ListeningPackInstaller
import com.n3sensei.app.domain.repository.ListeningPackSource
import com.n3sensei.app.domain.repository.ListeningProgressRepository
import com.n3sensei.app.domain.repository.ListeningSelfReportRepository
import com.n3sensei.app.domain.repository.ProgressRepository
import com.n3sensei.app.domain.repository.UserContentRepository
import com.n3sensei.app.domain.repository.UserPreferencesRepository
import com.n3sensei.app.domain.srs.KanjiReviewLessons
import com.n3sensei.app.domain.translate.LanguageDetector
import com.n3sensei.app.domain.translate.ScriptLanguageDetector
import com.n3sensei.app.domain.translate.TranslationOrchestrator
import com.n3sensei.app.domain.translate.TranslationRepository
import com.n3sensei.app.domain.widget.WidgetContentPicker
import com.n3sensei.app.domain.widget.WidgetUpdater
import java.io.File
import java.time.Clock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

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
    val widgetContentPicker: WidgetContentPicker
    val proverbRepository: ProverbRepository
    val widgetUpdater: WidgetUpdater
    val languageDetector: LanguageDetector
    val translationRepository: TranslationRepository
    val contrastContentRepository: ContrastContentRepository
    val contrastSourceResolver: ContrastSourceResolver
    val contrastPracticeRepository: ContrastPracticeRepository
    val contrastProgressRepository: ContrastProgressRepository
    val contrastAnalyticsRepository: ContrastAnalyticsRepository
    val listeningContentRepository: ListeningContentRepository
    val listeningProgressRepository: ListeningProgressRepository

    /** Self-reported difficulty reasons per listening answer (same store as the progress). */
    val listeningSelfReportRepository: ListeningSelfReportRepository
    val listeningPackInstaller: ListeningPackInstaller

    /** A new audio player for one listening screen (the screen's ViewModel releases it). Main thread only. */
    val listeningAudioPlayerFactory: () -> ListeningAudioPlayer

    /** Content pack archives (.n3lpack): a picked local file or one shipped in assets/listening-packs. */
    val listeningArchiveInstaller: ListeningArchiveInstaller

    /** Debug builds: installs the development fixture pack (data.importing.ListeningFixtureAssets). Null in release. */
    val listeningFixtureLoader: (suspend () -> ListeningImportReport)?

    /** The listening packs shipped in the APK, installed at start without the learner importing them. */
    val bundledListeningPacks: BundledListeningPacks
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

    /** Content identity/hash of bundled pack items, pinned in each session slot and checked on resume. */
    private val contentPins by lazy {
        ContentPins({ path -> appContext.assets.open(path).use { it.readBytes().toString(Charsets.UTF_8) } }, AndroidContentImportRepository.BUNDLED_PACK_ASSETS)
    }

    override val reviewSessionRepository: ReviewSessionRepository by lazy {
        OfflineReviewSessionRepository(
            database.reviewSessionDao(), database.sessionContinuityDao(),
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

    // Contrast Lab (Room v16). Content is installed by contentImportRepository (bundled packs only).
    override val contrastContentRepository: ContrastContentRepository by lazy { OfflineContrastContentRepository(database.contrastDao()) }

    override val contrastSourceResolver: ContrastSourceResolver by lazy { RoomContrastSourceResolver(database.contrastDao()) }

    override val contrastPracticeRepository: ContrastPracticeRepository by lazy { OfflineContrastPracticeRepository(database.contrastDao()) }

    override val contrastProgressRepository: ContrastProgressRepository by lazy { OfflineContrastProgressRepository(database.contrastDao()) }
    override val contrastAnalyticsRepository: ContrastAnalyticsRepository by lazy { OfflineContrastAnalyticsRepository(database.contrastDao()) }

    // Listening (Room v22, docs/LISTENING_ARCHITECTURE.md).
    override val listeningContentRepository: ListeningContentRepository by lazy { OfflineListeningContentRepository(database.listeningDao(), AndroidListeningMediaFiles(appContext)) }
    private val offlineListeningProgress by lazy { OfflineListeningProgressRepository(database.listeningDao(), clock) }
    override val listeningProgressRepository: ListeningProgressRepository get() = offlineListeningProgress
    override val listeningSelfReportRepository: ListeningSelfReportRepository get() = offlineListeningProgress
    override val listeningPackInstaller: ListeningPackInstaller by lazy { ListeningPackImporter(database.listeningDao(), clock) }
    override val listeningAudioPlayerFactory: () -> ListeningAudioPlayer = { Media3ListeningAudioPlayer(appContext) }
    override val bundledListeningPacks: BundledListeningPacks by lazy {
        BundledListeningPacks(appContext, listeningArchiveInstaller, listeningContentRepository)
    }
    override val listeningArchiveInstaller: ListeningArchiveInstaller by lazy {
        AndroidListeningArchiveInstaller(
            appContext,
            ListeningArchiveImporter(
                baseDir = File(appContext.filesDir, "listening"),
                packInstaller = listeningPackInstaller,
                content = listeningContentRepository,
                allowTestPacks = ListeningFixtureAssets.ALLOW_TEST_PACKS,
            ),
        )
    }

    override val listeningFixtureLoader: (suspend () -> ListeningImportReport)? = ListeningFixtureAssets.PACK_JSON?.let { path ->
        suspend {
            val text = withContext(Dispatchers.IO) { appContext.assets.open(path).use { it.readBytes().toString(Charsets.UTF_8) } }
            // Drafts on purpose: the fixture is never reviewed content (and never shipped).
            listeningPackInstaller.import(
                text,
                ListeningPackSource(PackStorage.ASSET, path.substringBeforeLast('/')),
                ListeningImportOptions(requireApproved = false, allowSameOrOlderVersion = true),
            )
        }
    }

    override val widgetContentPicker: WidgetContentPicker by lazy { WidgetContentPicker(contentRepository, progressRepository, clock) }

    override val languageDetector: LanguageDetector by lazy { ScriptLanguageDetector() }

    /** Dictionary first (N3 Sensei's content), ML Kit on-device translation for the rest. */
    override val translationRepository: TranslationRepository by lazy {
        TranslationOrchestrator(ContentDictionaryProvider(database.contentDao()), MlKitMachineTranslator(appContext))
    }

    /** Widget refreshes outlive the screen that asked for them. */
    private val widgetScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override val widgetUpdater: WidgetUpdater by lazy { GlanceWidgetUpdater(appContext) { block -> widgetScope.launch { block() } } }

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
