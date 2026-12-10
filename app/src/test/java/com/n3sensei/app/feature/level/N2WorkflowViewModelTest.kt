package com.n3sensei.app.feature.level

import com.n3sensei.app.core.ui.state.UiState
import com.n3sensei.app.feature.practice.PracticeViewModel
import com.n3sensei.app.testing.FakeContentRepository
import com.n3sensei.app.testing.MainDispatcherRule
import com.n3sensei.app.testing.MutableClock
import com.n3sensei.app.testing.TestContent
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

/** N2 in the existing workflows: marked-item flashcards. */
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
}
