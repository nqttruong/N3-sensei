package com.n3sensei.app.feature.level

import androidx.lifecycle.SavedStateHandle
import com.n3sensei.app.core.ui.state.UiState
import com.n3sensei.app.domain.exam.AnswerInput
import com.n3sensei.app.domain.exam.ExamQuestion
import com.n3sensei.app.domain.level.StudyLevels
import com.n3sensei.app.domain.mistakes.ErrorReviewEntry
import com.n3sensei.app.domain.mistakes.NotebookError
import com.n3sensei.app.domain.mistakes.ReviewQuestionKind
import com.n3sensei.app.domain.model.JlptKnowledge
import com.n3sensei.app.domain.model.JlptLevel
import com.n3sensei.app.domain.model.JlptMistakeDetail
import com.n3sensei.app.domain.model.JlptQuestion
import com.n3sensei.app.domain.model.JlptReviewItem
import com.n3sensei.app.domain.repository.ErrorRepository
import com.n3sensei.app.domain.repository.ReviewResult
import com.n3sensei.app.domain.repository.SyncRepository
import com.n3sensei.app.feature.exam.ErrorNotebookViewModel
import com.n3sensei.app.feature.practice.PracticeViewModel
import com.n3sensei.app.feature.settings.JlptAiReviewViewModel
import com.n3sensei.app.testing.FakeContentRepository
import com.n3sensei.app.testing.FakeUserPreferencesRepository
import com.n3sensei.app.testing.MainDispatcherRule
import com.n3sensei.app.testing.MutableClock
import com.n3sensei.app.testing.TestContent
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test

/** N2 in the existing workflows: marked-item flashcards, the error notebook and Web's AI review. */
class N2WorkflowViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val clock = MutableClock()
    private val content = FakeContentRepository().apply {
        lessons.value = listOf(TestContent.lesson("n3-l1", 1), TestContent.lesson("n2-l1", 1).copy(jlptLevel = "N2"))
        vocabulary.value = listOf(TestContent.vocabulary("v3", "n3-l1", "経験"), TestContent.vocabulary("v2", "n2-l1", "丼"))
        kanji.value = listOf(TestContent.kanji("k3", "n3-l1", "経"), TestContent.kanji("k2", "n2-l1", "井"))
        grammar.value = listOf(TestContent.grammar("g3", "n3-l1", "〜ばかり"), TestContent.grammar("g2", "n2-l1", "〜に際して"))
        marked.value = setOf("v3", "v2", "k3", "k2", "g2")
    }

    private fun PracticeViewModel.ids() = (state.value as UiState.Success).data.session.items.map { it.ref.id }.toSet()

    @Test
    fun markedFlashcards_ofN2_areN2Items_only() {
        assertEquals(setOf("v2", "k2", "g2"), PracticeViewModel(null, markedOnly = true, content, clock, level = "N2").ids())
        assertEquals(setOf("v3", "k3"), PracticeViewModel(null, markedOnly = true, content, clock, level = "N3").ids())
        // From a mistake (items just marked, any level): every marked item.
        assertEquals(setOf("v3", "v2", "k3", "k2", "g2"), PracticeViewModel(null, markedOnly = true, content, clock).ids())
    }

    @Test
    fun aLessonPractice_keepsItsLesson_whateverTheLevel() {
        assertEquals(setOf("v2", "k2", "g2"), PracticeViewModel("n2-l1", markedOnly = false, content, clock, level = "N3").ids())
    }

    private object NoErrors : ErrorRepository {
        override fun observeDueCount(nowMillis: Long): Flow<Int> = flowOf(0)
        override fun observeErrors(): Flow<List<NotebookError>> = flowOf(emptyList())
        override fun observeError(id: Long): Flow<NotebookError?> = flowOf(null)
        override fun observeReviewLog(id: Long): Flow<List<ErrorReviewEntry>> = flowOf(emptyList())
        override suspend fun findByQuestion(questionId: String): Long? = null
        override suspend fun setImportant(id: Long, important: Boolean) = false
        override suspend fun setNote(id: Long, note: String?) = false
        override suspend fun setUnderstood(id: Long, understood: Boolean) = false
        override suspend fun review(id: Long, question: ExamQuestion, kind: ReviewQuestionKind, answer: AnswerInput): ReviewResult? = null
    }

    @Test
    fun errorNotebook_startsOnTheStudyLevel_untilAnotherLevelIsPicked_whichSurvivesTheProcess() = runTest {
        val preferences = FakeUserPreferencesRepository()
        preferences.setStudyLevel(JlptLevel.N2)
        val saved = SavedStateHandle()
        val vm = ErrorNotebookViewModel(NoErrors, saved, clock, StudyLevels.selected(preferences))
        testScheduler.advanceUntilIdle()
        assertEquals("N2", vm.activeLevel.value)
        preferences.setStudyLevel(JlptLevel.N3)
        testScheduler.advanceUntilIdle()
        assertEquals("N3", vm.activeLevel.value)

        vm.selectLevel(null) // "Mọi cấp độ" picked here
        preferences.setStudyLevel(JlptLevel.N2)
        testScheduler.advanceUntilIdle()
        assertNull(vm.activeLevel.value)

        val restored = ErrorNotebookViewModel(NoErrors, saved, clock, StudyLevels.selected(preferences))
        testScheduler.advanceUntilIdle()
        assertNull(restored.activeLevel.value)
    }

    private class WebMirror : SyncRepository by notUsed() {
        override fun observeKnowledge(): Flow<List<JlptKnowledge>> = flowOf(listOf(
            JlptKnowledge("k-n2", "grammar", "N2", "", emptyList(), "N2"),
            JlptKnowledge("k-n3", "grammar", "N3", "", emptyList(), "N3"),
            JlptKnowledge("k-unknown", "grammar", "?", "", emptyList(), null),
        ))
        override fun observeMistakes(): Flow<List<JlptQuestion>> = flowOf(listOf(
            JlptQuestion("q-n2", 1, "", listOf("a", "b"), 1, "N2"),
            JlptQuestion("q-n3", 2, "", listOf("a", "b"), 0, "N3"),
        ))
        override fun observeReviewItems(): Flow<List<JlptReviewItem>> = flowOf(listOf(
            JlptReviewItem("r-n2", "r2", "question", "q-n2", null, 10, 0, "N2"),
            JlptReviewItem("r-n3", "r3", "question", "q-n3", null, 10, 0, "N3"),
        ))
        override fun observePendingEventCount(): Flow<Int> = flowOf(0)
    }

    @Test
    fun webAiReview_showsTheStudyLevel_andEntriesOfUnknownLevel() = runTest {
        val preferences = FakeUserPreferencesRepository()
        preferences.setStudyLevel(JlptLevel.N2)
        val vm = JlptAiReviewViewModel(WebMirror(), StudyLevels.selected(preferences))
        listOf(vm.knowledge, vm.mistakes, vm.reviewItems).forEach { it.launchIn(this) }
        testScheduler.advanceUntilIdle()
        assertEquals(listOf("k-n2", "k-unknown"), vm.knowledge.value.map { it.id })
        assertEquals(listOf("q-n2"), vm.mistakes.value.map { it.id })
        assertEquals(listOf("r-n2"), vm.reviewItems.value.map { it.id })
        // The answer index stays as Web sent it (0-based into the options): nothing shifts it.
        assertEquals(1, vm.mistakes.value.single().verifiedAnswerIndex)
        coroutineContext.cancelChildren()
    }

    private companion object {
        /** Every other call fails: the view model must not use it. */
        fun notUsed(): SyncRepository = java.lang.reflect.Proxy.newProxyInstance(
            SyncRepository::class.java.classLoader, arrayOf(SyncRepository::class.java),
        ) { _, method, _ -> error("not used: ${method.name}") } as SyncRepository

    }
}
