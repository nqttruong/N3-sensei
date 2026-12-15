package com.n3sensei.app.feature.listening

import android.graphics.Bitmap
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performImeAction
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.n3sensei.app.R
import com.n3sensei.app.core.designsystem.theme.N3SenseiTheme
import com.n3sensei.app.core.ui.state.UiState
import com.n3sensei.app.domain.listening.ContentReviewStatus
import com.n3sensei.app.domain.listening.ListeningLessonSummary
import com.n3sensei.app.domain.listening.ListeningQuestionType
import com.n3sensei.app.domain.listening.ListeningResultSummary
import com.n3sensei.app.domain.listening.ListeningTally
import com.n3sensei.app.domain.listening.session.DifficultyBand
import com.n3sensei.app.domain.listening.session.SessionConditions
import com.n3sensei.app.testing.scrolledToTag
import com.n3sensei.app.testing.scrolledToText
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The Library tab: search in Japanese and Vietnamese, filters, reset, empty states, start buttons, Light/Dark. */
@RunWith(AndroidJUnit4::class)
class ListeningLibraryScreenTest {

    @get:Rule
    val compose = createComposeRule()

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private fun s(id: Int, vararg args: Any) = context.getString(id, *args)

    private fun summary(id: String, type: ListeningQuestionType, difficulty: Int, topic: String, title: String, durationMs: Long = 23_636) =
        ListeningLessonSummary(id, "p", 1, type, difficulty, topic, title, durationMs, 1, ContentReviewStatus.DRAFT, "h")

    private val lessons = listOf(
        LibraryLesson(summary("t1", ListeningQuestionType.TASK_BASED, 2, "work", "課題理解 01 · Công việc"), LibraryStatus.NEW, "会議の資料を準備します かいぎのしりょうをじゅんびします"),
        LibraryLesson(summary("t2", ListeningQuestionType.TASK_BASED, 4, "travel", "課題理解 05 · Đi lại"), LibraryStatus.DONE, "駅で切符を買います"),
        LibraryLesson(summary("s1", ListeningQuestionType.SUMMARY_COMPREHENSION, 3, "work", "概要理解 03 · Công việc", durationMs = 0), LibraryStatus.IN_PROGRESS, "テレワークについて"),
        LibraryLesson(summary("q1", ListeningQuestionType.QUICK_RESPONSE, 2, "restaurant", "即時応答 04 · Nhà hàng"), LibraryStatus.NEW, "ご注文はお決まりですか"),
    )
    private val home = ListeningHomeUiState(
        ListeningQuestionType.entries.associateWith { 1 }, false, 0,
        ListeningResultSummary(ListeningTally.EMPTY, ListeningTally.EMPTY, ListeningTally.EMPTY, ListeningTally.EMPTY),
    )
    private val started = mutableListOf<Pair<String, SessionConditions>>()
    private val openedTypes = mutableListOf<ListeningQuestionType>()

    /** The tab with the filters held here, as the ViewModel holds them. */
    @Composable
    private fun Library(state: UiState<LibraryData>, dark: Boolean = false) {
        var filters by remember { mutableStateOf(LibraryFilters()) }
        N3SenseiTheme(darkTheme = dark) {
            // On the app's background, as inside the app's Scaffold.
            androidx.compose.material3.Surface(color = androidx.compose.material3.MaterialTheme.colorScheme.background) {
            ListeningHomeContent(
                UiState.Success(home), { openedTypes += it }, {},
                initialTab = ListeningHomeTab.LIBRARY,
                library = LibraryUi(state, filters, { filters = it }, {}, { l, c -> started += l.id to c }),
            )
            }
        }
    }

    private fun show(state: UiState<LibraryData> = UiState.Success(LibraryData(lessons, notReady = 2)), dark: Boolean = false) =
        compose.setContent { Library(state, dark) }

    private fun shownLessons() = listOf("t1", "t2", "s1", "q1").filter { compose.onAllNodesWithTag(ListeningTags.libraryLesson(it)).fetchSemanticsNodes().isNotEmpty() }
    private fun count() = compose.onNodeWithTag(ListeningTags.LIBRARY_COUNT)
    private fun search(text: String) {
        compose.scrolledToTag(ListeningTags.LIBRARY_SEARCH).performTextClearance()
        if (text.isNotEmpty()) compose.onNodeWithTag(ListeningTags.LIBRARY_SEARCH).performTextInput(text)
        // "Search" on the keyboard: closes it, as a learner does before using the filters.
        compose.onNodeWithTag(ListeningTags.LIBRARY_SEARCH).performImeAction()
        compose.waitForIdle()
    }

    @Test
    fun everyLesson_showsItsNames_type_difficulty_duration_status_andStartButtons() {
        show()
        count().assertTextEquals(s(R.string.listening_library_count, 4))
        compose.onNodeWithTag(ListeningTags.LIBRARY_RESET).assertIsNotEnabled()
        compose.onNodeWithTag(ListeningTags.LIBRARY_NOT_READY).assertTextEquals(s(R.string.listening_library_not_ready, 2))
        fun inLesson(id: String, text: String) =
            compose.onNode(hasText(text) and hasAnyAncestor(hasTestTag(ListeningTags.libraryLesson(id))), useUnmergedTree = true)
        compose.scrolledToTag(ListeningTags.libraryLesson("t1"))
        inLesson("t1", "課題理解 01").assertExists()
        inLesson("t1", "Công việc").assertExists() // the title's Vietnamese part; the same topic is not repeated as a label
        compose.scrolledToTag(ListeningTags.libraryLesson("q1"))
        inLesson("q1", "Nhà hàng").assertExists()
        compose.scrolledToTag(ListeningTags.libraryLesson("t1"))
        inLesson("t1", s(R.string.listening_type_task_based)).assertExists()
        inLesson("t1", "0:24 · " + s(R.string.listening_library_questions, 1)).assertExists()
        inLesson("t1", s(R.string.listening_library_status_new)).assertExists()
        inLesson("t1", s(R.string.listening_lesson_unreviewed)).assertExists()
        compose.onNode(hasTestTag(ListeningTags.libraryLessonStatus("t1")), useUnmergedTree = true).assertExists()
        // Unknown duration: not shown, never guessed.
        compose.scrolledToTag(ListeningTags.libraryLesson("s1"))
        inLesson("s1", s(R.string.listening_library_questions, 1)).assertExists()
        inLesson("s1", s(R.string.listening_library_status_in_progress)).assertExists()
        compose.scrolledToTag(ListeningTags.libraryLesson("t2"))
        inLesson("t2", s(R.string.listening_library_status_done)).assertExists()

        compose.scrolledToTag(ListeningTags.libraryStart("t1")).performClick()
        compose.scrolledToTag(ListeningTags.libraryExam("q1")).performClick()
        assertEquals(listOf("t1" to SessionConditions.PRACTICE, "q1" to SessionConditions.EXAM), started)
    }

    @Test
    fun search_inJapanese_andVietnamese_withAndWithoutMarks() {
        show()
        search("概要")
        assertEquals(listOf("s1"), shownLessons())
        count().assertTextEquals(s(R.string.listening_library_count_filtered, 1, 4))
        search("会議")
        assertEquals(listOf("t1"), shownLessons())
        search("てれわーく")
        assertEquals(listOf("s1"), shownLessons())
        search("Công việc")
        assertEquals(listOf("t1", "s1"), shownLessons())
        search("cong viec")
        assertEquals(listOf("t1", "s1"), shownLessons())
        search("nha hang")
        assertEquals(listOf("q1"), shownLessons())
        compose.onNodeWithTag(ListeningTags.LIBRARY_CLEAR).performClick()
        count().assertTextEquals(s(R.string.listening_library_count, 4))
    }

    @Test
    fun filters_combine_withTheSearch_andResetClearsEverything() {
        show()
        compose.scrolledToTag(ListeningTags.libraryType(ListeningQuestionType.TASK_BASED)).performClick()
        assertEquals(listOf("t1", "t2"), shownLessons())
        compose.onNodeWithTag(ListeningTags.libraryType(ListeningQuestionType.TASK_BASED)).assertIsSelected()
        compose.scrolledToTag(ListeningTags.libraryDifficulty(DifficultyBand.HARD)).performClick()
        assertEquals(listOf("t2"), shownLessons())
        compose.scrolledToTag(ListeningTags.libraryDifficulty(DifficultyBand.ALL)).performClick()
        compose.scrolledToTag(ListeningTags.libraryTopic("work")).performClick()
        assertEquals(listOf("t1"), shownLessons())
        compose.scrolledToTag(ListeningTags.libraryStatus(LibraryStatus.DONE)).performClick()
        assertEquals(emptyList<String>(), shownLessons())
        compose.scrolledToTag(ListeningTags.LIBRARY_NO_MATCH).assertIsDisplayed()

        // A type filter offers the type's session of several lessons (the existing setup screen).
        compose.scrolledToTag(ListeningTags.LIBRARY_TYPE_SESSION).performClick()
        assertEquals(listOf(ListeningQuestionType.TASK_BASED), openedTypes)

        compose.scrolledToTag(ListeningTags.LIBRARY_RESET).assertIsEnabled().performClick()
        count().assertTextEquals(s(R.string.listening_library_count, 4))
        compose.onNodeWithTag(ListeningTags.libraryType(null)).assertIsSelected()

        // Search and filter together; the reset of the empty state clears the search too.
        search("cong viec")
        compose.scrolledToTag(ListeningTags.libraryType(ListeningQuestionType.QUICK_RESPONSE)).performClick()
        compose.onNodeWithTag(ListeningTags.homeTab(ListeningHomeTab.LIBRARY)).assertIsSelected()
        assertEquals(emptyList<String>(), shownLessons())
        count().assertTextEquals(s(R.string.listening_library_count_filtered, 0, 4))
        compose.scrolledToTag(ListeningTags.LIBRARY_NO_MATCH)
        compose.onNode(hasText(s(R.string.listening_library_reset)) and hasAnyAncestor(hasTestTag(ListeningTags.LIBRARY_NO_MATCH))).performClick()
        compose.onAllNodesWithTag(ListeningTags.LIBRARY_CLEAR).assertCountEquals(0)
        count().assertTextEquals(s(R.string.listening_library_count, 4))
    }

    @Test
    fun noReadyLesson_showsTheEmptyState_loadingAndError() {
        var state by mutableStateOf<UiState<LibraryData>>(UiState.Empty)
        compose.setContent { Library(state) }
        compose.scrolledToTag(ListeningTags.LIBRARY_EMPTY).assertIsDisplayed()
        compose.runOnIdle { state = UiState.Loading }
        compose.scrolledToTag(ListeningUiTagsSkeleton).assertExists()
        compose.runOnIdle { state = UiState.Error(IllegalStateException()) }
        compose.scrolledToText(s(R.string.listening_library_error)).assertIsDisplayed()
    }

    @Test
    fun lightAndDark_screenshots() {
        var dark by mutableStateOf(false)
        compose.setContent { Library(UiState.Success(LibraryData(lessons, notReady = 2)), dark) }
        save("library-light")
        compose.scrolledToTag(ListeningTags.libraryLesson("t2"))
        save("library-light-list")
        compose.runOnIdle { dark = true }
        compose.waitForIdle()
        save("library-dark-list")
    }

    private fun save(name: String) {
        val dir = File(context.getExternalFilesDir(null), "qa/library").apply { mkdirs() }
        File(dir, "$name.png").outputStream().use { compose.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private companion object {
        val ListeningUiTagsSkeleton = com.n3sensei.app.feature.listening.ui.ListeningUiTags.SKELETON
    }
}
