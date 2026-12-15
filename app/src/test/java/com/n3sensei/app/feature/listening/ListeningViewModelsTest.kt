package com.n3sensei.app.feature.listening

import com.n3sensei.app.core.ui.state.UiState
import com.n3sensei.app.domain.listening.ContentReviewStatus
import com.n3sensei.app.domain.listening.ListeningAnswer
import com.n3sensei.app.domain.listening.ListeningAttempt
import com.n3sensei.app.domain.listening.ListeningContentPack
import com.n3sensei.app.domain.listening.ListeningLesson
import com.n3sensei.app.domain.listening.ListeningLessonFilter
import com.n3sensei.app.domain.listening.ListeningLessonState
import com.n3sensei.app.domain.listening.ListeningLessonSummary
import com.n3sensei.app.domain.listening.ListeningMode
import com.n3sensei.app.domain.listening.ListeningPackInfo
import com.n3sensei.app.domain.listening.PackStorage
import com.n3sensei.app.domain.listening.ListeningQuestionType
import com.n3sensei.app.domain.listening.ListeningResultSummary
import com.n3sensei.app.domain.listening.ListeningSession
import com.n3sensei.app.domain.listening.ListeningSessionStatus
import com.n3sensei.app.domain.listening.ListeningSkillEstimate
import com.n3sensei.app.domain.listening.ListeningSkillProfile
import com.n3sensei.app.domain.listening.ListeningTally
import com.n3sensei.app.domain.listening.RecordListeningAttemptResult
import com.n3sensei.app.domain.repository.ListeningContentRepository
import com.n3sensei.app.domain.repository.ListeningImportReport
import com.n3sensei.app.domain.repository.ListeningProgressRepository
import com.n3sensei.app.testing.MainDispatcherRule
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.time.Instant

class ListeningViewModelsTest {

    @get:Rule
    val main = MainDispatcherRule()

    private class FakeContent : ListeningContentRepository {
        val packs = MutableStateFlow<List<ListeningContentPack>>(emptyList())
        var lessons: List<ListeningLessonSummary> = emptyList()
        var failure: Exception? = null
        override fun observePacks(): Flow<List<ListeningContentPack>> = packs
        override suspend fun pack(packId: String): ListeningContentPack? = null
        override suspend fun lessons(filter: ListeningLessonFilter): List<ListeningLessonSummary> {
            failure?.let { throw it }
            return lessons.filter { filter.questionType == null || it.questionType == filter.questionType }
        }
        override suspend fun lesson(lessonId: String): ListeningLesson? = null
        override suspend fun contentHashes(lessonIds: Collection<String>): Map<String, String> = emptyMap()
        override suspend fun deletePack(packId: String) = Unit
    }

    private class FakeProgress : ListeningProgressRepository {
        val count = MutableStateFlow(0)
        var summary = ListeningResultSummary(ListeningTally.EMPTY, ListeningTally.EMPTY, ListeningTally.EMPTY, ListeningTally.EMPTY)
        override suspend fun recordAttempt(answer: ListeningAnswer): RecordListeningAttemptResult = error("read only")
        override suspend fun attempt(requestId: String): ListeningAttempt? = null
        override suspend fun attemptsOfLesson(lessonId: String): List<ListeningAttempt> = emptyList()
        override suspend fun attemptsOfSession(sessionId: String): List<ListeningAttempt> = emptyList()
        override suspend fun attemptsBetween(from: Instant?, to: Instant?): List<ListeningAttempt> = emptyList()
        override fun observeAttemptCount(): Flow<Int> = count
        override suspend fun resultSummary(lessonId: String?, questionType: ListeningQuestionType?) = summary
        override suspend fun createSession(session: ListeningSession) = error("read only")
        override suspend fun openSession(mode: ListeningMode): ListeningSession? = null
        override suspend fun session(sessionId: String): ListeningSession? = null
        override suspend fun setSessionStatus(sessionId: String, status: ListeningSessionStatus, now: Instant) = error("read only")
        override suspend fun markUnavailableSlots(sessionId: String, currentHashes: Map<String, String>): Int = error("read only")
        override suspend fun lessonState(lessonId: String, mode: ListeningMode): ListeningLessonState? = null
        override suspend fun saveLessonState(state: ListeningLessonState) = error("read only")
        override suspend fun dueLessonStates(now: Instant, limit: Int): List<ListeningLessonState> = emptyList()
        override suspend fun skillProfile() = ListeningSkillProfile(emptyMap())
        override suspend fun saveSkillEstimates(estimates: Collection<ListeningSkillEstimate>) = error("read only")
    }

    private fun summary(id: String, type: ListeningQuestionType, status: ContentReviewStatus = ContentReviewStatus.APPROVED) =
        ListeningLessonSummary(id, "p", 1, type, 3, "topic", "Bài $id", 30_000, 1, status, "h-$id")

    private fun <T> TestScope.collect(flow: StateFlow<T>) = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { flow.collect {} }

    private val content = FakeContent()
    private val progress = FakeProgress()

    @Test
    fun noLesson_isASuccessWithZeroCounts_andNoProgress() = runTest {
        val vm = ListeningHomeViewModel(content, progress)
        collect(vm.state)
        val data = (vm.state.value as UiState.Success).data
        assertEquals(0, data.totalLessons)
        assertEquals(ListeningQuestionType.entries.toSet(), data.lessonsByType.keys)
        assertEquals(0, data.attemptCount)
        assertFalse(data.hasUnreviewedContent)
        assertFalse(vm.canLoadFixture)
    }

    @Test
    fun lessons_areCountedPerType_andUnreviewedContentIsFlagged() = runTest {
        content.lessons = listOf(
            summary("a", ListeningQuestionType.TASK_BASED),
            summary("b", ListeningQuestionType.TASK_BASED),
            summary("c", ListeningQuestionType.QUICK_RESPONSE, ContentReviewStatus.DRAFT),
        )
        progress.count.value = 3
        progress.summary = progress.summary.copy(firstTry = ListeningTally(2, 1))
        val vm = ListeningHomeViewModel(content, progress)
        collect(vm.state)
        val data = (vm.state.value as UiState.Success).data
        assertEquals(2, data.lessonsByType[ListeningQuestionType.TASK_BASED])
        assertEquals(1, data.lessonsByType[ListeningQuestionType.QUICK_RESPONSE])
        assertEquals(0, data.lessonsByType[ListeningQuestionType.EXPRESSION])
        assertEquals(3, data.totalLessons)
        assertTrue(data.hasUnreviewedContent)
        assertEquals(3, data.attemptCount)
        assertEquals(ListeningTally(2, 1), data.results.firstTry)
    }

    @Test
    fun unavailableData_isAnError_andRetryRecovers() = runTest {
        content.failure = IllegalStateException("db closed")
        val vm = ListeningHomeViewModel(content, progress)
        collect(vm.state)
        assertTrue(vm.state.value is UiState.Error)
        content.failure = null
        vm.retry()
        assertTrue(vm.state.value is UiState.Success)
    }

    @Test
    fun newPacksRefreshTheHome() = runTest {
        val vm = ListeningHomeViewModel(content, progress)
        collect(vm.state)
        assertEquals(0, (vm.state.value as UiState.Success).data.totalLessons)
        content.lessons = listOf(summary("a", ListeningQuestionType.EXPRESSION))
        content.packs.value = listOf(
            ListeningContentPack(ListeningPackInfo("p", "Pack", "N3", 1, 1, "l", false, true, "{}"), PackStorage.ASSET, "listening/p", "sha", 0, 1),
        )
        assertEquals(1, (vm.state.value as UiState.Success).data.totalLessons)
    }

    @Test
    fun packImport_showsProgress_thenTheReport_andCanBeDismissed() = runTest {
        val seen = mutableListOf<PackImportState>()
        val installer = object : com.n3sensei.app.domain.repository.ListeningArchiveInstaller {
            var sources = mutableListOf<com.n3sensei.app.domain.repository.ListeningArchiveSource>()
            override suspend fun bundledArchives() = listOf("sample.n3lpack")
            override suspend fun install(
                source: com.n3sensei.app.domain.repository.ListeningArchiveSource,
                allowSameOrOlderVersion: Boolean,
                onProgress: (com.n3sensei.app.domain.repository.ListeningImportProgress) -> Unit,
            ): ListeningImportReport {
                sources += source
                onProgress(com.n3sensei.app.domain.repository.ListeningImportProgress(com.n3sensei.app.domain.repository.ListeningImportProgress.Stage.VERIFYING))
                if (source is com.n3sensei.app.domain.repository.ListeningArchiveSource.LocalFile && source.uri.endsWith("boom")) throw java.io.IOException("gone")
                return ListeningImportReport(ListeningImportReport.Outcome.IMPORTED, "p", 1, null, emptyList(), 5)
            }
        }
        val vm = ListeningHomeViewModel(content, progress, archives = installer)
        assertTrue(vm.canImport)
        assertEquals(listOf("sample.n3lpack"), vm.bundled.value)
        vm.installBundled("sample.n3lpack")
        val done = vm.import.value as PackImportState.Finished
        assertEquals(ListeningImportReport.Outcome.IMPORTED, done.report.outcome)
        assertEquals(com.n3sensei.app.domain.repository.ListeningArchiveSource.Bundled("sample.n3lpack"), installer.sources.single())
        vm.dismissImportResult()
        assertEquals(PackImportState.Idle, vm.import.value)

        vm.importFile("content://x/boom")
        assertEquals(ListeningImportReport.Outcome.FAILED, (vm.import.value as PackImportState.Finished).report.outcome)
        assertTrue(!ListeningHomeViewModel(content, progress).canImport)
        seen.clear()
    }

    @Test
    fun fixture_loadsOnce_andReportsFailure() = runTest {
        var calls = 0
        var outcome = ListeningImportReport.Outcome.IMPORTED
        val vm = ListeningHomeViewModel(content, progress, loadFixture = { calls++; ListeningImportReport(outcome, "f", 1, null, emptyList()) })
        assertTrue(vm.canLoadFixture)
        vm.loadFixture()
        assertEquals(1, calls)
        assertEquals(FixtureLoadState.IDLE, vm.fixture.value)
        outcome = ListeningImportReport.Outcome.FAILED
        vm.loadFixture()
        assertEquals(FixtureLoadState.FAILED, vm.fixture.value)

        val throwing = ListeningHomeViewModel(content, progress, loadFixture = { throw IllegalStateException("no asset") })
        throwing.loadFixture()
        assertEquals(FixtureLoadState.FAILED, throwing.fixture.value)
    }

    @Test
    fun lessonList_keepsTheSessionSetup_whenTheAppIsRestored() {
        val saved = androidx.lifecycle.SavedStateHandle()
        val first = ListeningLessonListViewModel(content, ListeningQuestionType.TASK_BASED, saved)
        assertEquals(com.n3sensei.app.domain.listening.session.SessionSetup(), first.setup.value)
        val setup = com.n3sensei.app.domain.listening.session.SessionSetup(
            difficulty = com.n3sensei.app.domain.listening.session.DifficultyBand.entries.last(),
            topic = "work", count = 3,
            conditions = com.n3sensei.app.domain.listening.session.SessionConditions.EXAM,
        )
        first.updateSetup(setup)
        // A new ViewModel on the same saved state (process death) starts from the learner's setup.
        assertEquals(setup, ListeningLessonListViewModel(content, ListeningQuestionType.TASK_BASED, saved).setup.value)
        // Without saved state (tests, previews): the default setup.
        assertEquals(com.n3sensei.app.domain.listening.session.SessionSetup(), ListeningLessonListViewModel(content, ListeningQuestionType.TASK_BASED).setup.value)
    }

    @Test
    fun lessonList_filtersByType_andHandlesEmptyUnknownAndError() = runTest {
        content.lessons = listOf(summary("a", ListeningQuestionType.TASK_BASED), summary("b", ListeningQuestionType.POINT_COMPREHENSION))
        val task = ListeningLessonListViewModel(content, ListeningQuestionType.TASK_BASED)
        collect(task.state)
        assertEquals(listOf("a"), (task.state.value as UiState.Success).data.map { it.id })

        val none = ListeningLessonListViewModel(content, ListeningQuestionType.EXPRESSION)
        collect(none.state)
        assertEquals(UiState.Empty, none.state.value)

        val unknown = ListeningLessonListViewModel(content, null)
        collect(unknown.state)
        assertEquals(UiState.NotFound, unknown.state.value)

        content.failure = IllegalStateException()
        val broken = ListeningLessonListViewModel(content, ListeningQuestionType.TASK_BASED)
        collect(broken.state)
        assertTrue(broken.state.value is UiState.Error)
        content.failure = null
        broken.retry()
        assertEquals(listOf("a"), (broken.state.value as UiState.Success).data.map { it.id })
    }

    @Test
    fun durationFormat() {
        assertEquals("0:32", formatDuration(32_000))
        assertEquals("1:05", formatDuration(64_600))
        assertEquals("0:00", formatDuration(0))
    }
}
