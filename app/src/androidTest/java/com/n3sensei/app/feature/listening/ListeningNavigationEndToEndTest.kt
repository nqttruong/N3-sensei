package com.n3sensei.app.feature.listening

import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ActivityScenario
import androidx.test.espresso.Espresso
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.n3sensei.app.MainActivity
import com.n3sensei.app.R
import com.n3sensei.app.app.navigation.TopLevelDestination
import com.n3sensei.app.domain.listening.ListeningQuestionType
import com.n3sensei.app.domain.model.JlptLevel
import com.n3sensei.app.testing.AppTestState
import com.n3sensei.app.testing.countRows
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Before
import com.n3sensei.app.testing.revealed
import com.n3sensei.app.testing.scrolledToTag
import com.n3sensei.app.testing.scrolledToText
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The real app: Học → Nghe → empty state → (debug) sample lessons → a question type's list, then
 * back navigation, the Up button and an activity recreation. Runs on the debug build, the only one
 * with the development fixture.
 */
@RunWith(AndroidJUnit4::class)
class ListeningNavigationEndToEndTest {

    @get:Rule
    val compose = createEmptyComposeRule()

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private fun s(id: Int, vararg args: Any) = context.getString(id, *args)
    private val container get() = AppTestState.appContainer
    private val db get() = container.database

    private fun waitFor(condition: () -> Boolean) = compose.waitUntil(15_000, condition)
    private fun exists(text: String) = compose.onAllNodes(hasText(text)).fetchSemanticsNodes().isNotEmpty()
    private fun tagExists(tag: String) = compose.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty()

    @Before
    fun setUp() = AppTestState.reset(seedContent = false)

    private fun openListeningFromLearn() {
        compose.onNodeWithTag(TopLevelDestination.LEARN.testTag).performClick()
        waitFor { compose.onAllNodes(hasText(s(R.string.learn_listening_title)) and hasClickAction()).fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(hasText(s(R.string.learn_listening_title)) and hasClickAction()).performScrollTo().performClick()
        waitFor { tagExists(ListeningTags.HOME) }
    }

    @Test
    fun learnToListening_emptyState_sampleLessons_typeList_backUpAndRecreate() {
        assertNotNull("the debug build carries the fixture", container.listeningFixtureLoader)
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            openListeningFromLearn()
            waitFor { tagExists(ListeningTags.EMPTY) }
            assertEquals(0, db.countRows("listening_lessons"))

            // Debug only: load the development fixture (5 draft lessons, one per type).
            compose.onNodeWithTag(ListeningTags.FIXTURE_LOAD).performClick()
            waitFor { !tagExists(ListeningTags.EMPTY) && tagExists(ListeningTags.UNREVIEWED) }
            assertEquals(5, db.countRows("listening_lessons"))
            assertEquals(0, db.countRows("listening_attempts"))
            ListeningQuestionType.entries.forEach { waitFor { compose.revealed(ListeningTags.type(it)) } }
            // The fixture declares audio files it does not ship: no type offers a lesson to start.
            compose.scrolledToTag(ListeningTags.type(ListeningQuestionType.TASK_BASED)).assertIsNotEnabled()

            // With the bundled 35-lesson bank (real audio) installed, the type opens its list: the bank's lessons can be
            // started, the fixture lesson is listed with why it cannot.
            container.bundledListeningPacks.enabled = true
            runBlocking { container.bundledListeningPacks.sync() }
            container.bundledListeningPacks.enabled = false
            scenario.recreate()
            compose.waitUntil(60_000) { compose.revealed(ListeningTags.type(ListeningQuestionType.TASK_BASED)) && compose.onAllNodes(hasTestTag(ListeningTags.type(ListeningQuestionType.TASK_BASED)) and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
            compose.scrolledToTag(ListeningTags.type(ListeningQuestionType.TASK_BASED)).performClick()
            waitFor { tagExists(ListeningTags.SETUP) }
            listedInTheList("Chuẩn bị tài liệu họp")

            // Recreating the activity (rotation, theme change) keeps the screen and its data.
            scenario.recreate()
            waitFor { tagExists(ListeningTags.SETUP) }
            listedInTheList("Chuẩn bị tài liệu họp")

            // System back: list → Listening home → Học.
            Espresso.pressBack()
            waitFor { tagExists(ListeningTags.HOME) && !tagExists(ListeningTags.LESSONS) }
            Espresso.pressBack()
            waitFor { !tagExists(ListeningTags.HOME) && exists(s(R.string.lessons_title)) && exists(s(R.string.learn_listening_title)) }

            // The Up button does the same.
            openListeningFromLearn()
            waitFor { compose.revealed(ListeningTags.type(ListeningQuestionType.QUICK_RESPONSE)) }
            compose.scrolledToTag(ListeningTags.type(ListeningQuestionType.QUICK_RESPONSE)).performClick()
            waitFor { tagExists(ListeningTags.LESSONS) && exists("即時応答") }
            compose.onNode(hasContentDescription(s(R.string.common_navigate_up))).performClick()
            waitFor { tagExists(ListeningTags.HOME) && !tagExists(ListeningTags.LESSONS) }
        }
        // Browsing wrote no learner data.
        assertEquals(0, db.countRows("listening_attempts") + db.countRows("listening_sessions"))
    }

    @Test
    fun atLevelN2_listeningIsShownDisabled() {
        runBlocking { container.userPreferencesRepository.setStudyLevel(JlptLevel.N2) }
        ActivityScenario.launch(MainActivity::class.java).use {
            compose.onNodeWithTag(TopLevelDestination.LEARN.testTag).performClick()
            waitFor { exists(s(R.string.learn_listening_title)) }
            waitFor { exists(s(R.string.level_feature_unavailable, "N2")) }
            compose.onNode(hasText(s(R.string.learn_listening_title))).performScrollTo().assertIsNotEnabled()
        }
    }

    /** A lesson card of the lesson list (a lazy list: scrolled to). */
    private fun listedInTheList(text: String) {
        compose.onAllNodes(hasScrollToNodeAction())[0].performScrollToNode(hasText(text))
        assertEquals(true, exists(text))
    }

    private fun homeTab(t: ListeningHomeTab) = compose.onNodeWithTag(ListeningTags.homeTab(t))
    private val bottomBar get() = tagExists(TopLevelDestination.LEARN.testTag)

    /** Answers the open JLPT session in practice mode until its summary: play, answer now, first option, check, next. */
    private fun answerUntilSummary() {
        repeat(40) {
            if (tagExists(ListeningTags.SUMMARY)) return
            when {
                tagExists(ListeningTags.NEXT) -> compose.scrolledToTag(ListeningTags.NEXT).performClick()
                compose.onAllNodes(hasTestTag(ListeningTags.SUBMIT) and isEnabled()).fetchSemanticsNodes().isNotEmpty() ->
                    compose.scrolledToTag(ListeningTags.SUBMIT).performClick()
                compose.onAllNodes(hasTestTagPrefix("listening_option_") and isEnabled()).fetchSemanticsNodes().isNotEmpty() ->
                    compose.onAllNodes(hasTestTagPrefix("listening_option_") and isEnabled())[0].performScrollTo().performClick()
                tagExists(ListeningTags.ANSWER_NOW) -> compose.scrolledToTag(ListeningTags.ANSWER_NOW).performClick()
                compose.onAllNodes(hasTestTag(ListeningTags.PLAY) and isEnabled()).fetchSemanticsNodes().isNotEmpty() ->
                    compose.scrolledToTag(ListeningTags.PLAY).performClick()
            }
            compose.waitForIdle()
            Thread.sleep(300)
        }
        waitFor { tagExists(ListeningTags.SUMMARY) }
    }

    private fun hasTestTagPrefix(prefix: String) = SemanticsMatcher("testTag starts with $prefix") {
        it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith(prefix) == true
    }

    @Test
    fun theThreeTabs_keepTheirPlace_throughPractice_backAndRecreation() {
        container.bundledListeningPacks.enabled = true
        runBlocking { container.bundledListeningPacks.sync() }
        container.bundledListeningPacks.enabled = false
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            openListeningFromLearn()
            waitFor { tagExists(ListeningTags.homeTab(ListeningHomeTab.OVERVIEW)) }
            homeTab(ListeningHomeTab.OVERVIEW).assertIsSelected()
            assertEquals(true, bottomBar)

            // Progress → skill profile → back: still on Progress.
            homeTab(ListeningHomeTab.PROGRESS).performClick()
            compose.scrolledToTag(ListeningTags.SKILLS_OPEN).performClick()
            waitFor { tagExists(ProfileTags.SCREEN) && !tagExists(ListeningTags.HOME) }
            Espresso.pressBack()
            waitFor { tagExists(ListeningTags.homeTab(ListeningHomeTab.PROGRESS)) }
            homeTab(ListeningHomeTab.PROGRESS).assertIsSelected()

            // Library: search in Vietnamese without marks, filter one type, start a lesson from its row, come back
            // (after the home's data has reloaded): same tab, same search and filter, same place.
            homeTab(ListeningHomeTab.LIBRARY).performClick()
            waitFor { tagExists(ListeningTags.LIBRARY_COUNT) }
            compose.onNodeWithTag(ListeningTags.LIBRARY_SEARCH).performTextInput("cong viec")
            compose.onNodeWithTag(ListeningTags.LIBRARY_SEARCH).performImeAction()
            compose.scrolledToTag(ListeningTags.libraryType(ListeningQuestionType.TASK_BASED)).performClick()
            val lesson = "n3-task-based-01"
            compose.scrolledToTag(ListeningTags.libraryLesson(lesson))
            compose.onNode(hasTestTag(ListeningTags.libraryLessonStatus(lesson)), useUnmergedTree = true).assertExists()
            compose.scrolledToTag(ListeningTags.libraryStart(lesson)).performClick()
            waitFor { tagExists(ListeningTags.SESSION) }
            assertEquals(false, bottomBar)
            Thread.sleep(6_000) // longer than the home's WhileSubscribed timeout: it reloads on return
            Espresso.pressBack()
            waitFor { tagExists(ListeningTags.libraryLesson(lesson)) }
            homeTab(ListeningHomeTab.LIBRARY).assertIsSelected()
            compose.onNodeWithTag(ListeningTags.libraryLesson(lesson)).assertIsDisplayed()
            compose.scrolledToTag(ListeningTags.LIBRARY_SEARCH).assertTextContains("cong viec")
            compose.scrolledToTag(ListeningTags.libraryType(ListeningQuestionType.TASK_BASED)).assertIsSelected()

            // A session of several lessons of that type: the type's setup screen. A practice hides the app's
            // bottom bar and the home's tabs; leaving it returns to the list.
            compose.scrolledToTag(ListeningTags.LIBRARY_TYPE_SESSION).performClick()
            waitFor { tagExists(ListeningTags.LESSONS) }
            // Setup: the ready 課題理解 lessons, practice at 0.8x. A double tap plans one session.
            val ready = runBlocking {
                val c = container.listeningContentRepository
                val notReady = c.unavailableLessons(com.n3sensei.app.domain.listening.LessonScope.JLPT)
                c.lessons(com.n3sensei.app.domain.listening.ListeningLessonFilter(questionType = ListeningQuestionType.TASK_BASED)).count { it.id !in notReady }
            }
            compose.scrolledToTag(ListeningTags.SETUP_AVAILABLE).assertTextContains(s(R.string.listening_setup_available, ready))
            compose.scrolledToTag(ListeningTags.setupSpeed(com.n3sensei.app.domain.listening.player.PlaybackSpeed.X0_8)).performClick()
            val sessionsBefore = db.countRows("listening_sessions")
            compose.scrolledToTag(ListeningTags.START).performClick()
            runCatching { compose.onNodeWithTag(ListeningTags.START).performClick() }
            waitFor { tagExists(ListeningTags.SESSION) && tagExists(ListeningTags.PLAY) }
            assertEquals(sessionsBefore + 1, db.countRows("listening_sessions"))
            compose.scrolledToTag(com.n3sensei.app.feature.listening.ui.ListeningUiTags.SPEED).assertTextContains("0.8x")
            assertEquals(false, bottomBar)
            assertEquals(false, tagExists(ListeningTags.homeTab(ListeningHomeTab.LIBRARY)))
            Espresso.pressBack()
            waitFor { tagExists(ListeningTags.LESSONS) && !tagExists(ListeningTags.SESSION) }
            assertEquals(true, bottomBar)

            // Answering a session to the end shows its summary (the session screen is replaced, not stacked),
            // whose "done" returns to the list it was started from.
            compose.scrolledToTag(ListeningTags.START).performClick()
            waitFor { tagExists(ListeningTags.SESSION) }
            answerUntilSummary()
            assertEquals(true, bottomBar)
            // The summary is read from the answers just stored: finished, every question counted.
            waitFor { tagExists(ListeningTags.SUMMARY_HERO) }
            compose.onNode(hasText(context.getString(com.n3sensei.app.R.string.listening_session_completed)) and hasAnyAncestor(hasTestTag(ListeningTags.SUMMARY_HERO))).assertExists()
            compose.onNodeWithTag(ListeningTags.SUMMARY_LIST).performScrollToNode(hasTestTagPrefix("listening_summary_answer_"))
            // One stored answer opens its review; "next" goes through the session's answers, Back returns to the summary.
            compose.onAllNodes(hasTestTagPrefix("listening_summary_answer_"))[0].performClick()
            waitFor { tagExists(ListeningTags.REVIEW_NEXT) }
            val wasLast = compose.onAllNodes(hasTestTag(ListeningTags.REVIEW_NEXT) and hasText(context.getString(com.n3sensei.app.R.string.listening_review_back_summary))).fetchSemanticsNodes().isNotEmpty()
            compose.onNodeWithTag(ListeningTags.REVIEW_NEXT).performClick()
            compose.waitForIdle()
            // Not the last: the next answer replaced this one, and Back returns to the summary.
            if (!wasLast) {
                waitFor { tagExists(ListeningTags.REVIEW_NEXT) && !tagExists(ListeningTags.SUMMARY) }
                Espresso.pressBack()
            }
            // The summary is back (where it was scrolled to: the hero may be off screen).
            waitFor { tagExists(ListeningTags.SUMMARY) && !tagExists(ListeningTags.REVIEW_NEXT) }
            // "Tiếp tục luyện" sits in the summary's fixed action bar.
            compose.onNodeWithTag(ListeningTags.SUMMARY + "_done").performClick()
            waitFor { tagExists(ListeningTags.LESSONS) && !tagExists(ListeningTags.SUMMARY) }

            // Back to the home: still the library; a recreation (rotation, theme) keeps it too.
            Espresso.pressBack()
            waitFor { tagExists(ListeningTags.homeTab(ListeningHomeTab.LIBRARY)) }
            homeTab(ListeningHomeTab.LIBRARY).assertIsSelected()
            scenario.recreate()
            waitFor { tagExists(ListeningTags.homeTab(ListeningHomeTab.LIBRARY)) }
            homeTab(ListeningHomeTab.LIBRARY).assertIsSelected()
            waitFor { compose.revealed(ListeningTags.LIBRARY_SEARCH) }
            compose.scrolledToTag(ListeningTags.LIBRARY_SEARCH).assertTextContains("cong viec")

            // A summary's "Về tổng quan" returns to this home (not a second one), on its Overview tab.
            compose.scrolledToTag(ListeningTags.LIBRARY_TYPE_SESSION).performClick()
            waitFor { tagExists(ListeningTags.LESSONS) }
            compose.scrolledToTag(ListeningTags.START).performClick()
            waitFor { tagExists(ListeningTags.SESSION) }
            answerUntilSummary()
            compose.onNodeWithTag(ListeningTags.SUMMARY_OVERVIEW).performClick()
            waitFor { tagExists(ListeningTags.homeTab(ListeningHomeTab.OVERVIEW)) && !tagExists(ListeningTags.SUMMARY) }
            homeTab(ListeningHomeTab.OVERVIEW).assertIsSelected()

            // Progress: the period's real numbers (two sessions answered above), then the history, whose
            // session opens its summary; Back returns to the history, then to the home's Progress tab.
            homeTab(ListeningHomeTab.PROGRESS).performClick()
            waitFor { compose.revealed(ListeningTags.PROGRESS + "_lessons") }
            compose.onNodeWithTag(ListeningTags.PROGRESS_EMPTY).assertDoesNotExist()
            waitFor { compose.revealed(ListeningTags.PROGRESS_HISTORY_OPEN) }
            compose.scrolledToTag(ListeningTags.PROGRESS_HISTORY_OPEN).performClick()
            waitFor { tagExists(ListeningTags.HISTORY_LIST) }
            assertEquals(true, tagExists(ListeningTags.historyDay(java.time.LocalDate.now())))
            val sessionEntry = hasTestTagPrefix("listening_history_entry_s:")
            compose.onNodeWithTag(ListeningTags.HISTORY_LIST).performScrollToNode(sessionEntry)
            compose.onAllNodes(sessionEntry)[0].performClick()
            waitFor { tagExists(ListeningTags.SUMMARY) && !tagExists(ListeningTags.HISTORY) }
            Espresso.pressBack()
            waitFor { tagExists(ListeningTags.HISTORY_LIST) && !tagExists(ListeningTags.SUMMARY) }
            Espresso.pressBack()
            waitFor { tagExists(ListeningTags.homeTab(ListeningHomeTab.PROGRESS)) && !tagExists(ListeningTags.HISTORY) }
            homeTab(ListeningHomeTab.PROGRESS).assertIsSelected()

            // Back from the home: the Learn hub, the entry point of Listening.
            Espresso.pressBack()
            waitFor { !tagExists(ListeningTags.HOME) && exists(s(R.string.learn_listening_title)) }
        }
    }
}
