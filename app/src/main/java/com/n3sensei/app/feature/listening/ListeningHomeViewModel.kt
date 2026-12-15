package com.n3sensei.app.feature.listening

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.n3sensei.app.core.ui.state.UiState
import com.n3sensei.app.domain.listening.ContentReviewStatus
import com.n3sensei.app.domain.listening.LessonScope
import com.n3sensei.app.domain.listening.ListeningLessonFilter
import com.n3sensei.app.domain.listening.ListeningMode
import com.n3sensei.app.domain.listening.ListeningQuestionType
import com.n3sensei.app.domain.listening.ListeningResultSummary
import com.n3sensei.app.domain.listening.chunk.ChunkDrillPlan
import com.n3sensei.app.domain.listening.chunk.ChunkListeningStats
import com.n3sensei.app.domain.listening.dictation.DictationPlan
import com.n3sensei.app.domain.listening.dictation.DictationStats
import com.n3sensei.app.domain.listening.quick.QuickTally
import com.n3sensei.app.domain.listening.recommend.ListeningPlanService
import com.n3sensei.app.domain.listening.recommend.ListeningPlanSettings
import com.n3sensei.app.domain.listening.skill.ListeningSkillTracker
import com.n3sensei.app.domain.listening.skill.SkillProfile
import com.n3sensei.app.domain.repository.ListeningArchiveInstaller
import com.n3sensei.app.domain.repository.ListeningArchiveSource
import com.n3sensei.app.domain.repository.ListeningContentRepository
import com.n3sensei.app.domain.repository.ListeningImportProgress
import com.n3sensei.app.domain.repository.ListeningImportReport
import com.n3sensei.app.domain.repository.ListeningProgressRepository
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** What the Listening home shows. Every figure comes from Room; nothing is made up. */
data class ListeningHomeUiState(
    /** Installed lessons per question type (0 for a type without lessons). */
    val lessonsByType: Map<ListeningQuestionType, Int>,
    /** At least one installed lesson is not APPROVED (debug fixture or test content). */
    val hasUnreviewedContent: Boolean,
    /** Stored answers; 0 before any practice. */
    val attemptCount: Int,
    val results: ListeningResultSummary,
    /** The session left open (ACTIVE or PAUSED), to resume; null when none. */
    val openSession: OpenSessionInfo? = null,
    val chunk: ChunkHomeInfo = ChunkHomeInfo(0, ChunkListeningStats.EMPTY),
    val dictation: DictationHomeInfo = DictationHomeInfo(0, DictationStats.EMPTY),
    val quick: QuickResponseHomeInfo = QuickResponseHomeInfo(0, QuickTally.EMPTY),
    /** The skill profile (null when not tracked here, e.g. previews). */
    val skills: SkillProfile? = null,
    /** Today's recommended plan (null when not planned here, e.g. previews). */
    val plan: PlanUi? = null,
    /** Installed packs with their source and license text (voice credits such as "VOICEVOX Nemo" are part of it). */
    val packs: List<InstalledPackInfo> = emptyList(),
    /** Lessons installed, ready or not (null: same as [totalLessons]); the empty state is for "nothing installed". */
    val installedLessons: Int? = null,
) {
    /** Lessons that can be practised now (content complete, files on the device). */
    val totalLessons: Int get() = lessonsByType.values.sum()

    val hasInstalledLessons: Boolean get() = (installedLessons ?: totalLessons) > 0
}

/** An installed pack as listed on the home: the license text is shown as written in pack.json. */
data class InstalledPackInfo(
    val id: String,
    val title: String,
    val contentVersion: Int,
    val lessonCount: Int,
    val license: String,
    val licenseVerified: Boolean,
    /** Synthetic tones instead of speech (test pack). */
    val mockAudio: Boolean = false,
)

/** Chunk Listening on the home: installed drills and what was practised. */
data class ChunkHomeInfo(val drillCount: Int, val stats: ChunkListeningStats)

/** Dictation on the home: installed items and what was practised. */
data class DictationHomeInfo(val itemCount: Int, val stats: DictationStats)

/** Quick Response Training on the home: installed 即時応答 lines and every quick answer stored. */
data class QuickResponseHomeInfo(val lineCount: Int, val tally: QuickTally)

/** A session that can be resumed: [answered] of [total] slots done. */
data class OpenSessionInfo(val answered: Int, val total: Int, val examConditions: Boolean)

/** Installing a content pack archive (picked file or one shipped with the app). */
sealed interface PackImportState {
    data object Idle : PackImportState

    data class Running(val progress: ListeningImportProgress) : PackImportState

    /** The outcome stays on screen until dismissed. */
    data class Finished(val report: ListeningImportReport) : PackImportState
}

/** The debug-only "load sample lessons" action. */
enum class FixtureLoadState { IDLE, LOADING, FAILED }

/**
 * Listening home. Opening it reads only: it never creates a session, an attempt or a schedule.
 * [loadFixture] is null in release builds (no fixture exists there).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ListeningHomeViewModel(
    private val content: ListeningContentRepository,
    private val progress: ListeningProgressRepository,
    private val loadFixture: (suspend () -> ListeningImportReport)? = null,
    private val archives: ListeningArchiveInstaller? = null,
    private val skills: ListeningSkillTracker? = null,
    private val planner: ListeningPlanService? = null,
) : ViewModel() {

    /** The next load makes a fresh plan (keeping what was done today). */
    private var renewPlanNext = false

    fun setPlanMinutes(minutes: Int) = updatePlan { it.copy(minutes = minutes) }

    fun togglePlanTopic(topic: String) = updatePlan { s -> s.copy(favoriteTopics = if (topic in s.favoriteTopics) s.favoriteTopics - topic else s.favoriteTopics + topic) }

    fun renewPlan() {
        renewPlanNext = true
        retry()
    }

    private fun updatePlan(change: (ListeningPlanSettings) -> ListeningPlanSettings) {
        val p = planner ?: return
        viewModelScope.launch {
            p.setSettings(change)
            retry()
        }
    }

    private val reload = MutableStateFlow(0)

    // catch sits inside flatMapLatest: an error ends only that load, so retry() starts a new one.
    val state: StateFlow<UiState<ListeningHomeUiState>> = reload
        .flatMapLatest {
            combine(content.observePacks(), progress.observeAttemptCount()) { _, attempts -> attempts }
                .mapLatest<Int, UiState<ListeningHomeUiState>> { attempts -> UiState.Success(build(attempts)) }
                .onStart { emit(UiState.Loading) }
                .catch { emit(UiState.Error(it)) }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), UiState.Loading)

    private val _fixture = MutableStateFlow(FixtureLoadState.IDLE)
    val fixture: StateFlow<FixtureLoadState> = _fixture.asStateFlow()

    val canLoadFixture: Boolean get() = loadFixture != null

    private val _import = MutableStateFlow<PackImportState>(PackImportState.Idle)
    val import: StateFlow<PackImportState> = _import.asStateFlow()

    private val _bundled = MutableStateFlow<List<String>>(emptyList())

    /** Archives shipped with the app (none in release for now; the debug build has a test sample). */
    val bundled: StateFlow<List<String>> = _bundled.asStateFlow()

    val canImport: Boolean get() = archives != null

    init {
        archives?.let { a -> viewModelScope.launch { _bundled.value = runCatching { a.bundledArchives() }.getOrDefault(emptyList()) } }
    }

    fun retry() {
        reload.value++
    }

    /** A file picked with the system file picker (content:// URI). */
    fun importFile(uri: String) = install(ListeningArchiveSource.LocalFile(uri))

    fun installBundled(name: String) = install(ListeningArchiveSource.Bundled(name))

    fun dismissImportResult() {
        if (_import.value is PackImportState.Finished) _import.value = PackImportState.Idle
    }

    private fun install(source: ListeningArchiveSource) {
        val installer = archives ?: return
        if (_import.value is PackImportState.Running) return
        _import.value = PackImportState.Running(ListeningImportProgress(ListeningImportProgress.Stage.READING))
        viewModelScope.launch {
            val report = try {
                installer.install(source) { p -> _import.value = PackImportState.Running(p) }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                ListeningImportReport(ListeningImportReport.Outcome.FAILED, null, null, null, emptyList(), databaseError = e.javaClass.simpleName)
            }
            _import.value = PackImportState.Finished(report)
        }
    }

    /** Debug builds only: installs the development fixture; the pack flow then refreshes the screen. */
    fun loadFixture() {
        val load = loadFixture ?: return
        if (_fixture.value == FixtureLoadState.LOADING) return
        _fixture.value = FixtureLoadState.LOADING
        viewModelScope.launch {
            val ok = runCatching { load().outcome == ListeningImportReport.Outcome.IMPORTED }.getOrDefault(false)
            _fixture.value = if (ok) FixtureLoadState.IDLE else FixtureLoadState.FAILED
        }
    }

    private suspend fun build(attempts: Int): ListeningHomeUiState {
        val lessons = content.lessons()
        val all = content.lessons(ListeningLessonFilter(scope = LessonScope.ALL))
        // Counts are of what can be practised now: a lesson whose content or files are incomplete is not offered.
        val notReady = content.unavailableLessons()
        val byType = lessons.filter { it.id !in notReady }.groupingBy { it.questionType }.eachCount()
        val known = (content.chunkDrillLessons() + content.dictationLessons()).associateBy { it.id }
        val mediaOk = known.values.filter { content.missingMedia(it).isEmpty() }.mapTo(HashSet()) { it.id }
        val chunkAttempts = progress.attemptsOfMode(ListeningMode.CHUNK)
        val dictationAttempts = progress.attemptsOfMode(ListeningMode.DICTATION)
        val quickAttempts = progress.attemptsOfMode(ListeningMode.QUICK_RESPONSE)
        return ListeningHomeUiState(
            lessonsByType = ListeningQuestionType.entries.associateWith { byType[it] ?: 0 },
            hasUnreviewedContent = all.any { it.reviewStatus != ContentReviewStatus.APPROVED },
            installedLessons = all.size,
            // Answered questions only: Chunk Listening, dictation and quick response are counted in their own rows.
            attemptCount = attempts - chunkAttempts.size - dictationAttempts.size - quickAttempts.size,
            results = progress.resultSummary(),
            openSession = progress.openSession()?.let { s ->
                val usable = s.slots.filter { it.state != com.n3sensei.app.domain.listening.ListeningSlotState.UNAVAILABLE }
                OpenSessionInfo(
                    answered = s.answeredCount,
                    total = usable.size,
                    examConditions = com.n3sensei.app.domain.listening.session.SessionConditions.fromOptions(s.options) == com.n3sensei.app.domain.listening.session.SessionConditions.EXAM,
                )
            }?.takeIf { it.answered < it.total },
            chunk = ChunkHomeInfo(
                known.values.filter { it.id in mediaOk }.sumOf { l -> l.chunkDrills.count { ChunkDrillPlan.of(l, it, known).usable } },
                ChunkListeningStats.of(chunkAttempts),
            ),
            dictation = DictationHomeInfo(
                known.values.filter { it.id in mediaOk }.sumOf { l -> l.dictations.count { DictationPlan.of(l, it, known).usable } },
                DictationStats.of(dictationAttempts, if (dictationAttempts.isEmpty()) emptyList() else progress.dictationRecords()),
            ),
            skills = skills?.let { runCatching { it.profile() }.getOrNull() },
            plan = planner?.let { p ->
                val renew = renewPlanNext.also { renewPlanNext = false }
                runCatching { PlanUi(p.today(renew), all.associate { it.id to it.title }, all.map { it.topic }.distinct().sorted(), p.settings()) }.getOrNull()
            },
            packs = content.observePacks().first().sortedBy { it.info.title }.map {
                InstalledPackInfo(it.id, it.info.title, it.contentVersion, it.lessonCount, it.info.license, it.info.licenseVerified, it.info.mockAudio)
            },
            quick = QuickResponseHomeInfo(
                byType[ListeningQuestionType.QUICK_RESPONSE] ?: 0,
                QuickTally(quickAttempts.size, quickAttempts.count { it.correct == true }, quickAttempts.count { it.answer.selectedOptionId == null }, emptyList(), 0),
            ),
        )
    }
}
