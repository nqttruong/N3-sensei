package com.n3sensei.app.feature.listening

import androidx.lifecycle.SavedStateHandle
import com.n3sensei.app.core.ui.state.UiState
import com.n3sensei.app.domain.listening.ContentReviewStatus
import com.n3sensei.app.domain.listening.ListeningAnswer
import com.n3sensei.app.domain.listening.ListeningAssistance
import com.n3sensei.app.domain.listening.ListeningLessonSummary
import com.n3sensei.app.domain.listening.ListeningMode
import com.n3sensei.app.domain.listening.ListeningQuestionType
import com.n3sensei.app.domain.listening.ListeningSession
import com.n3sensei.app.domain.listening.ListeningSessionSlot
import com.n3sensei.app.domain.listening.ListeningSessionStatus
import com.n3sensei.app.domain.listening.ListeningSlotState
import com.n3sensei.app.domain.listening.ListeningTestData
import com.n3sensei.app.domain.listening.session.DifficultyBand
import com.n3sensei.app.testing.MainDispatcherRule
import java.time.Instant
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

class ListeningLibraryTest {

    @get:Rule
    val main = MainDispatcherRule()

    private fun summary(id: String, type: ListeningQuestionType, difficulty: Int, topic: String, title: String) =
        ListeningLessonSummary(id, "p", 1, type, difficulty, topic, title, 20_000, 1, ContentReviewStatus.APPROVED, "h")

    private val lessons = listOf(
        LibraryLesson(summary("t1", ListeningQuestionType.TASK_BASED, 2, "work", "課題理解 01 · Công việc"), LibraryStatus.NEW, "会議の資料を準備します かいぎのしりょうをじゅんびします"),
        LibraryLesson(summary("t2", ListeningQuestionType.TASK_BASED, 4, "travel", "課題理解 05 · Đi lại"), LibraryStatus.DONE, "駅で切符を買います"),
        LibraryLesson(summary("s1", ListeningQuestionType.SUMMARY_COMPREHENSION, 3, "work", "概要理解 03 · Công việc"), LibraryStatus.IN_PROGRESS, "テレワークについて話しています"),
        LibraryLesson(summary("q1", ListeningQuestionType.QUICK_RESPONSE, 2, "restaurant", "即時応答 04 · Nhà hàng"), LibraryStatus.NEW, "ご注文はお決まりですか"),
    )
    private fun text(l: LibraryLesson) = listOf(l.summary.title, l.summary.topic, l.script).joinToString("\n")
    private fun search(filters: LibraryFilters) = LibrarySearch.apply(lessons, filters, ::text).map { it.summary.id }

    @Test
    fun normalize_foldsCaseWidthVietnameseMarksAndKatakana_butKeepsVoicing() {
        assertEquals("cong viec", LibrarySearch.normalize("  Công   VIỆC "))
        assertEquals("di lai", LibrarySearch.normalize("Đi lại"))
        assertEquals("abc", LibrarySearch.normalize("ＡＢＣ"))
        assertEquals("てれわーく", LibrarySearch.normalize("テレワーク"))
        assertEquals("が", LibrarySearch.normalize("が"))
        assertFalse(LibrarySearch.matches("が", "か"))
    }

    @Test
    fun search_inJapanese_kanjiKanaAndReadings() {
        assertEquals(listOf("s1"), search(LibraryFilters(query = "概要")))
        assertEquals(listOf("t1"), search(LibraryFilters(query = "会議")))
        // Katakana in the script found with hiragana, and readings found in kana.
        assertEquals(listOf("s1"), search(LibraryFilters(query = "てれわーく")))
        assertEquals(listOf("t1"), search(LibraryFilters(query = "じゅんび")))
        assertEquals(listOf("t1", "t2"), search(LibraryFilters(query = "課題理解")))
    }

    @Test
    fun search_inVietnamese_withOrWithoutMarks_allWords() {
        assertEquals(listOf("t1", "s1"), search(LibraryFilters(query = "Công việc")))
        assertEquals(listOf("t1", "s1"), search(LibraryFilters(query = "cong viec")))
        assertEquals(listOf("t2"), search(LibraryFilters(query = "di lai")))
        assertEquals(listOf("s1"), search(LibraryFilters(query = "cong 概要")))
        assertEquals(emptyList<String>(), search(LibraryFilters(query = "không có bài này")))
        assertEquals(lessons.map { it.summary.id }, search(LibraryFilters(query = "   ")))
    }

    @Test
    fun filters_combine_withEachOtherAndTheSearch() {
        assertEquals(listOf("t1", "t2"), search(LibraryFilters(type = ListeningQuestionType.TASK_BASED)))
        assertEquals(listOf("t1"), search(LibraryFilters(type = ListeningQuestionType.TASK_BASED, difficulty = DifficultyBand.EASY)))
        assertEquals(listOf("t1", "s1"), search(LibraryFilters(topic = "work")))
        assertEquals(listOf("s1"), search(LibraryFilters(topic = "work", status = LibraryStatus.IN_PROGRESS)))
        assertEquals(listOf("t2"), search(LibraryFilters(status = LibraryStatus.DONE)))
        assertEquals(emptyList<String>(), search(LibraryFilters(query = "cong viec", type = ListeningQuestionType.QUICK_RESPONSE)))
        assertFalse(LibraryFilters().active)
        assertTrue(LibraryFilters(query = "a").active)
    }

    @Test
    fun splitTitle_keepsTheTitleAsWritten() {
        assertEquals("課題理解 01" to "Công việc", LibrarySearch.splitTitle("課題理解 01 · Công việc"))
        assertEquals(null to "Chuẩn bị tài liệu họp", LibrarySearch.splitTitle("Chuẩn bị tài liệu họp"))
        assertEquals("会議の準備" to null, LibrarySearch.splitTitle("会議の準備"))
    }

    // ViewModel: readiness, status from stored answers, saved filters.

    private fun <T> TestScope.collect(flow: StateFlow<T>) = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { flow.collect {} }

    private fun answer(lessonId: String, questionId: String, mode: ListeningMode = ListeningMode.EXAM) = ListeningAnswer(
        "r-$lessonId-$mode", null, null, lessonId, questionId, null, 1, "h", ListeningQuestionType.TASK_BASED, mode,
        "1", null, true, 1.0, ListeningAssistance.NONE, 1_000, Instant.EPOCH, Instant.EPOCH,
    )

    @Test
    fun theLibrary_listsOnlyReadyJlptLessons_withTheirStatus() = runTest {
        val store = FakeListeningStore(
            listOf("a", "b", "c", "d", "missing").map { ListeningTestData.lesson(it, ListeningQuestionType.TASK_BASED) } +
                ListeningTestData.lesson("chunk", ListeningQuestionType.TASK_BASED).copy(practice = com.n3sensei.app.domain.listening.ListeningPracticeKind.CHUNK_LISTENING),
        )
        store.missingMediaOf += "missing"
        store.recordAttempt(answer("b", "b-q1"))
        // An answer in another mode (dictation of the same lesson) does not count for the JLPT status.
        store.recordAttempt(answer("d", "d-q1", ListeningMode.DICTATION))
        store.sessions["s"] = ListeningSession(
            "s", ListeningMode.EXAM, null, ListeningSessionStatus.ACTIVE, Instant.EPOCH, Instant.EPOCH, null, emptyMap(),
            listOf(ListeningSessionSlot(0, "c", "c-q1", null, "rq", "h", ListeningSlotState.PENDING)),
        )
        val vm = ListeningLibraryViewModel(store, store)
        collect(vm.state)
        val data = (vm.state.value as UiState.Success).data
        assertEquals(listOf("a", "b", "c", "d"), data.lessons.map { it.summary.id })
        assertEquals(1, data.notReady)
        assertEquals(
            listOf(LibraryStatus.NEW, LibraryStatus.DONE, LibraryStatus.IN_PROGRESS, LibraryStatus.NEW),
            data.lessons.map { it.status },
        )
        assertTrue(data.lessons.first().script.contains("明日"))
    }

    @Test
    fun theLibrary_isEmpty_whenNoLessonIsReady() = runTest {
        val store = FakeListeningStore(listOf(ListeningTestData.lesson("x", ListeningQuestionType.TASK_BASED)))
        store.missingMediaOf += "x"
        val vm = ListeningLibraryViewModel(store, store)
        collect(vm.state)
        assertEquals(UiState.Empty, vm.state.value)
    }

    @Test
    fun theFilters_areKept_whenTheAppIsRestored_andReset() {
        val store = FakeListeningStore()
        val saved = SavedStateHandle()
        val vm = ListeningLibraryViewModel(store, store, saved)
        val filters = LibraryFilters("会議", ListeningQuestionType.POINT_COMPREHENSION, DifficultyBand.HARD, "work", LibraryStatus.DONE)
        vm.updateFilters(filters)
        assertEquals(filters, ListeningLibraryViewModel(store, store, saved).filters.value)
        vm.resetFilters()
        assertEquals(LibraryFilters(), ListeningLibraryViewModel(store, store, saved).filters.value)
        assertEquals(LibraryFilters(), ListeningLibraryViewModel(store, store).filters.value)
    }

    @Test
    fun status_fromAnswersAndTheOpenSession() {
        assertEquals(LibraryStatus.NEW, libraryStatus(setOf("q1"), emptyList(), inOpenSession = false))
        assertEquals(LibraryStatus.IN_PROGRESS, libraryStatus(setOf("q1"), emptyList(), inOpenSession = true))
    }
}
