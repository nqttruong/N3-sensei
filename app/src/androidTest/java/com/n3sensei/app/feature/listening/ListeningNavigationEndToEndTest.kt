package com.n3sensei.app.feature.listening

import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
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
            ListeningQuestionType.entries.forEach { waitFor { tagExists(ListeningTags.type(it)) } }
            // The fixture declares audio files it does not ship: no type offers a lesson to start.
            compose.onNodeWithTag(ListeningTags.type(ListeningQuestionType.TASK_BASED)).performScrollTo().assertIsNotEnabled()

            // With the bundled 35-lesson bank (real audio) installed, the type opens its list: the bank's lessons can be
            // started, the fixture lesson is listed with why it cannot.
            container.bundledListeningPacks.enabled = true
            runBlocking { container.bundledListeningPacks.sync() }
            container.bundledListeningPacks.enabled = false
            scenario.recreate()
            compose.waitUntil(60_000) { compose.onAllNodes(hasTestTag(ListeningTags.type(ListeningQuestionType.TASK_BASED)) and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag(ListeningTags.type(ListeningQuestionType.TASK_BASED)).performScrollTo().performClick()
            waitFor { exists("Chuẩn bị tài liệu họp") }
            assertEquals(true, tagExists(ListeningTags.SETUP))

            // Recreating the activity (rotation, theme change) keeps the screen and its data.
            scenario.recreate()
            waitFor { exists("Chuẩn bị tài liệu họp") && tagExists(ListeningTags.LESSONS) }

            // System back: list → Listening home → Học.
            Espresso.pressBack()
            waitFor { tagExists(ListeningTags.HOME) && !tagExists(ListeningTags.LESSONS) }
            Espresso.pressBack()
            waitFor { !tagExists(ListeningTags.HOME) && exists(s(R.string.lessons_title)) && exists(s(R.string.learn_listening_title)) }

            // The Up button does the same.
            openListeningFromLearn()
            waitFor { tagExists(ListeningTags.type(ListeningQuestionType.QUICK_RESPONSE)) }
            compose.onNodeWithTag(ListeningTags.type(ListeningQuestionType.QUICK_RESPONSE)).performScrollTo().performClick()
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
}
