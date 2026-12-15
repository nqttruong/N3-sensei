package com.n3sensei.app.feature.listening

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.n3sensei.app.core.designsystem.theme.N3SenseiTheme
import com.n3sensei.app.core.ui.state.UiState
import com.n3sensei.app.domain.listening.ContentReviewStatus
import com.n3sensei.app.domain.listening.ListeningLessonSummary
import com.n3sensei.app.domain.listening.ListeningQuestionType
import com.n3sensei.app.domain.listening.ListeningResultSummary
import com.n3sensei.app.domain.listening.ListeningTally
import com.n3sensei.app.testing.scrolledToTag
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The three tabs of the Listening home: switching, the scroll of each tab, reloads and state restoration. */
@RunWith(AndroidJUnit4::class)
class ListeningHomeTabsTest {

    @get:Rule
    val compose = createComposeRule()

    private val results = ListeningResultSummary(ListeningTally.EMPTY, ListeningTally.EMPTY, ListeningTally.EMPTY, ListeningTally.EMPTY)
    private val data = ListeningHomeUiState(ListeningQuestionType.entries.associateWith { 2 }, false, 0, results)
    private val library = LibraryUi(
        UiState.Success(
            LibraryData(
                (1..8).map { n ->
                    LibraryLesson(
                        ListeningLessonSummary("l$n", "p", 1, ListeningQuestionType.TASK_BASED, 3, "work", "課題理解 0$n · Công việc", 20_000, 1, ContentReviewStatus.APPROVED, "h"),
                        LibraryStatus.NEW,
                    )
                },
            ),
        ),
        LibraryFilters(), {}, {}, { _, _ -> },
    )
    private val lastLesson = ListeningTags.libraryLesson("l8")
    private fun tab(t: ListeningHomeTab) = compose.onNodeWithTag(ListeningTags.homeTab(t))
    private val lastType = ListeningTags.type(ListeningQuestionType.QUICK_RESPONSE)

    @Test
    fun switchingTabs_showsEachTab_andKeepsEachTabsScroll() {
        val opened = mutableListOf<ListeningQuestionType>()
        compose.setContent { N3SenseiTheme { ListeningHomeContent(UiState.Success(data), { opened += it }, {}, library = library) } }
        tab(ListeningHomeTab.OVERVIEW).assertIsSelected()
        compose.onNodeWithTag(ListeningTags.HOME_HEADER).assertIsDisplayed()

        // Overview, scrolled to its last row.
        compose.scrolledToTag(lastType).assertIsDisplayed()
        tab(ListeningHomeTab.PROGRESS).performClick()
        tab(ListeningHomeTab.PROGRESS).assertIsSelected()
        tab(ListeningHomeTab.OVERVIEW).assertIsNotSelected()
        compose.onNodeWithTag(ListeningTags.PROGRESS).assertIsDisplayed()
        tab(ListeningHomeTab.LIBRARY).performClick()
        compose.onNodeWithTag(ListeningTags.LIBRARY_SEARCH).assertIsDisplayed()

        // Back to the overview: where it was, not at the top.
        tab(ListeningHomeTab.OVERVIEW).performClick()
        compose.onNodeWithTag(lastType).assertIsDisplayed().performClick()
        compose.waitForIdle()
        assertEquals(listOf(ListeningQuestionType.QUICK_RESPONSE), opened)
    }

    @Test
    fun aReloadOfTheData_keepsTheTabAndTheScroll() {
        val state = mutableStateOf<UiState<ListeningHomeUiState>>(UiState.Success(data))
        compose.setContent { N3SenseiTheme { ListeningHomeContent(state.value, {}, {}, library = library) } }
        tab(ListeningHomeTab.LIBRARY).performClick()
        compose.scrolledToTag(lastLesson)

        // Coming back from a practice reloads the home (Loading, then the data again).
        compose.runOnIdle { state.value = UiState.Loading }
        compose.waitForIdle()
        compose.runOnIdle { state.value = UiState.Success(data) }
        tab(ListeningHomeTab.LIBRARY).assertIsSelected()
        compose.onNodeWithTag(lastLesson).assertIsDisplayed()
    }

    @Test
    fun theTabAndTheScroll_surviveStateRestoration() {
        val restoration = StateRestorationTester(compose)
        restoration.setContent { N3SenseiTheme { ListeningHomeContent(UiState.Success(data), {}, {}, library = library) } }
        tab(ListeningHomeTab.PROGRESS).performClick()
        tab(ListeningHomeTab.OVERVIEW).performClick()
        compose.scrolledToTag(lastType)
        tab(ListeningHomeTab.LIBRARY).performClick()

        restoration.emulateSavedInstanceStateRestore()

        tab(ListeningHomeTab.LIBRARY).assertIsSelected()
        tab(ListeningHomeTab.OVERVIEW).performClick()
        compose.onNodeWithTag(lastType).assertIsDisplayed()
    }

    @Test
    fun initialTab_opensThatTab() {
        compose.setContent { N3SenseiTheme { ListeningHomeContent(UiState.Success(data), {}, {}, initialTab = ListeningHomeTab.PROGRESS) } }
        tab(ListeningHomeTab.PROGRESS).assertIsSelected()
        compose.onNodeWithTag(ListeningTags.PROGRESS).assertIsDisplayed()
    }
}
