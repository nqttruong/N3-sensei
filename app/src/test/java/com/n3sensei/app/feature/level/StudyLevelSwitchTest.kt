package com.n3sensei.app.feature.level

import com.n3sensei.app.core.ui.state.StudyLevelViewModel
import com.n3sensei.app.core.ui.state.UiState
import com.n3sensei.app.domain.level.StudyLevels
import com.n3sensei.app.domain.model.JlptLevel
import com.n3sensei.app.domain.model.LessonSummary
import com.n3sensei.app.domain.model.UserPreferences
import com.n3sensei.app.feature.grammar.GrammarListViewModel
import com.n3sensei.app.feature.kanji.KanjiListViewModel
import com.n3sensei.app.feature.lessons.LessonListViewModel
import com.n3sensei.app.feature.vocabulary.VocabularyGroupsViewModel
import com.n3sensei.app.feature.vocabulary.VocabularyListViewModel
import com.n3sensei.app.testing.FakeContentRepository
import com.n3sensei.app.testing.FakeUserPreferencesRepository
import com.n3sensei.app.testing.MainDispatcherRule
import com.n3sensei.app.testing.TestContent
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * The level chosen on Trang chủ drives every list: switching shows Loading, then the new level's
 * items only, never the items of the level before; the choice is the stored preference.
 */
class StudyLevelSwitchTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private fun lesson(id: String, number: Int, level: String, vocabulary: Int = 0, kanji: Int = 0, grammar: Int = 0) =
        LessonSummary(id, "pack-$level", number, "Bài $level $number", level, null, vocabulary, kanji, grammar)

    private val content = FakeContentRepository().apply {
        lessons.value = listOf(
            lesson("n3-l1", 1, "N3", vocabulary = 2, kanji = 2, grammar = 1),
            lesson("n2-l1", 1, "N2", vocabulary = 1, kanji = 1, grammar = 1),
        )
        kanji.value = listOf(TestContent.kanji("k3a", "n3-l1", "意"), TestContent.kanji("k3b", "n3-l1", "味"), TestContent.kanji("k2a", "n2-l1", "井"))
        vocabulary.value = listOf(
            TestContent.vocabulary("v3a", "n3-l1", "意味"), TestContent.vocabulary("v3b", "n3-l1", "味方"),
            TestContent.vocabulary("v2a", "n2-l1", "丼"),
        )
        grammar.value = listOf(TestContent.grammar("g3a", "n3-l1", "〜ように"), TestContent.grammar("g2a", "n2-l1", "〜に際して"))
    }
    private val preferences = FakeUserPreferencesRepository()
    private val studyLevel = StudyLevels.selected(preferences)

    private fun <T> UiState<List<T>>.ids(id: (T) -> String) = (this as UiState.Success).data.map(id)

    @Test
    fun selector_defaultsToN3_offersLevelsWithContent_andStoresTheChoice() = runTest {
        val vm = StudyLevelViewModel(preferences, content)
        vm.state.launchIn(this)
        testScheduler.advanceUntilIdle()
        assertEquals(JlptLevel.N3, vm.state.value!!.selected)
        assertEquals(listOf(JlptLevel.N3, JlptLevel.N2), vm.state.value!!.levels.map { it.jlptLevel })
        assertEquals(2, vm.state.value!!.selectedSummary!!.vocabulary)

        vm.select(JlptLevel.N2)
        testScheduler.advanceUntilIdle()
        assertEquals(JlptLevel.N2, preferences.preferences.value.studyLevel)
        assertEquals(JlptLevel.N2, vm.state.value!!.selected)
        assertEquals(1, vm.state.value!!.selectedSummary!!.vocabulary)
        coroutineContext.cancelChildren()
    }

    @Test
    fun selector_withoutAnyContent_stillOffersN3() = runTest {
        val vm = StudyLevelViewModel(preferences, FakeContentRepository())
        vm.state.launchIn(this)
        testScheduler.advanceUntilIdle()
        assertEquals(listOf(JlptLevel.N3), vm.state.value!!.levels.map { it.jlptLevel })
        assertEquals(0, vm.state.value!!.selectedSummary!!.vocabulary)
        coroutineContext.cancelChildren()
    }

    @Test
    fun aRestoredChoice_isShownFromTheStart() = runTest {
        val restored = FakeUserPreferencesRepository(UserPreferences(studyLevel = JlptLevel.N2))
        val vm = KanjiListViewModel(content, studyLevel = StudyLevels.selected(restored))
        listOf(vm.items, vm.levels).forEach { it.launchIn(this) }
        testScheduler.advanceUntilIdle()
        assertEquals(listOf("k2a"), vm.items.value.ids { it.item.id })
        coroutineContext.cancelChildren()
    }

    @Test
    fun kanjiList_switchesLevel_showsLoadingInBetween_neverThePreviousLevel() = runTest {
        val vm = KanjiListViewModel(content, studyLevel = studyLevel)
        val seen = mutableListOf<UiState<List<String>>>()
        // Unconfined: every value is seen, also a Loading replaced at once by the (synchronous) fake.
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            vm.items.collect { s -> seen += if (s is UiState.Success) UiState.Success(s.data.map { it.item.id }) else s.map() }
        }
        listOf(vm.levels, vm.lessons).forEach { it.launchIn(this) }
        testScheduler.advanceUntilIdle()
        assertEquals(listOf("k3a", "k3b"), vm.items.value.ids { it.item.id })
        assertEquals(emptyList<String>(), vm.levels.value) // no level tabs of its own
        assertEquals(listOf("n3-l1"), vm.lessons.value.map { it.id })

        seen.clear()
        preferences.setStudyLevel(JlptLevel.N2)
        testScheduler.advanceUntilIdle()
        assertEquals(listOf("k2a"), vm.items.value.ids { it.item.id })
        assertEquals(listOf("n2-l1"), vm.lessons.value.map { it.id })
        assertTrue("Loading first: $seen", seen.first() is UiState.Loading)
        assertTrue("no N3 item after the switch: $seen", seen.filterIsInstance<UiState.Success<List<String>>>().none { "k3a" in it.data })
        coroutineContext.cancelChildren()
    }

    @Test
    fun switchingTwiceWhileLoading_endsOnTheLastChoice() = runTest {
        val vm = GrammarListViewModel(content, studyLevel = studyLevel)
        vm.items.launchIn(this)
        testScheduler.advanceUntilIdle()
        preferences.setStudyLevel(JlptLevel.N2)
        preferences.setStudyLevel(JlptLevel.N3)
        preferences.setStudyLevel(JlptLevel.N2)
        testScheduler.advanceUntilIdle()
        assertEquals(listOf("g2a"), vm.items.value.ids { it.item.id })
        coroutineContext.cancelChildren()
    }

    @Test
    fun aLessonFilterOfTheOtherLevel_isDropped() = runTest {
        val vm = VocabularyListViewModel(content, initialLessonId = "n3-l1", studyLevel = studyLevel)
        listOf(vm.items, vm.lessons).forEach { it.launchIn(this) }
        testScheduler.advanceUntilIdle()
        assertEquals(listOf("v3a", "v3b"), vm.items.value.ids { it.item.id })
        preferences.setStudyLevel(JlptLevel.N2)
        testScheduler.advanceUntilIdle()
        assertEquals(listOf("v2a"), vm.items.value.ids { it.item.id })
        assertEquals("N2", content.browseQueries.last().jlptLevel)
        assertNull(content.browseQueries.last().lessonId)
        coroutineContext.cancelChildren()
    }

    @Test
    fun myWords_ignoreTheLevel() = runTest {
        val vm = VocabularyListViewModel(content, myWords = true, studyLevel = studyLevel)
        vm.items.launchIn(this)
        preferences.setStudyLevel(JlptLevel.N2)
        testScheduler.advanceUntilIdle()
        assertNull(content.browseQueries.last().jlptLevel)
        coroutineContext.cancelChildren()
    }

    @Test
    fun lessons_andVocabularyGroups_followTheLevel_numberedFromOne() = runTest {
        val lessons = LessonListViewModel(content, studyLevel)
        val groups = VocabularyGroupsViewModel(content, studyLevel)
        listOf(lessons.lessons, lessons.level, groups.state).forEach { it.launchIn(this) }
        testScheduler.advanceUntilIdle()
        assertEquals(JlptLevel.N3, lessons.level.value)
        val n3 = (lessons.lessons.value as UiState.Success).data
        assertEquals(listOf("k3a", "k3b"), n3.single().kanji.map { it.item.id })
        assertEquals(listOf("n3-l1#1"), (groups.state.value as UiState.Success).data.map { it.key })

        preferences.setStudyLevel(JlptLevel.N2)
        testScheduler.advanceUntilIdle()
        assertEquals(JlptLevel.N2, lessons.level.value)
        val n2 = (lessons.lessons.value as UiState.Success).data
        assertEquals(1, n2.single().number)
        assertEquals(listOf("k2a"), n2.single().kanji.map { it.item.id })
        assertEquals(listOf("g2a"), n2.single().grammar.map { it.item.id })
        val n2Groups = (groups.state.value as UiState.Success).data
        assertEquals(listOf("n2-l1#1"), n2Groups.map { it.key })
        assertEquals("1", n2Groups.single().label)
        coroutineContext.cancelChildren()
    }

    @Test
    fun aLevelWithoutContent_isEmpty_notTheOtherLevel() = runTest {
        content.lessons.value = content.lessons.value.filter { it.jlptLevel == "N3" }
        content.kanji.value = content.kanji.value.filter { it.lessonId == "n3-l1" }
        val list = KanjiListViewModel(content, studyLevel = studyLevel)
        val lessons = LessonListViewModel(content, studyLevel)
        listOf(list.items, lessons.lessons).forEach { it.launchIn(this) }
        preferences.setStudyLevel(JlptLevel.N2)
        testScheduler.advanceUntilIdle()
        assertEquals(UiState.Empty, list.items.value)
        assertEquals(UiState.Empty, lessons.lessons.value)
        coroutineContext.cancelChildren()
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T> UiState<T>.map(): UiState<List<String>> = this as UiState<List<String>>
}
