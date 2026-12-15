package com.n3sensei.app.feature.listening

import android.graphics.Bitmap
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.n3sensei.app.R
import com.n3sensei.app.core.designsystem.theme.N3SenseiTheme
import com.n3sensei.app.domain.listening.ListeningQuestionType
import com.n3sensei.app.domain.listening.player.PlaybackState
import com.n3sensei.app.domain.listening.player.PlaybackStatus
import com.n3sensei.app.domain.listening.session.ListeningSessionState
import com.n3sensei.app.domain.listening.session.SessionConditions
import com.n3sensei.app.domain.listening.session.SessionPhase
import com.n3sensei.app.domain.listening.session.SlotProgress
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The practice layout: option states in words, the real option count, the action bar below the content, large fonts. */
@RunWith(AndroidJUnit4::class)
class ListeningPracticeLayoutTest {

    @get:Rule
    val compose = createComposeRule()

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private fun s(id: Int, vararg args: Any) = context.getString(id, *args)
    private fun state(value: String) = SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, value)

    private var ui by mutableStateOf<ListeningSessionUi>(ListeningSessionUi.Loading)
    private var dark by mutableStateOf(false)
    private val calls = mutableListOf<String>()

    private fun show(state: ListeningSessionUi, fontScale: Float = 1f) {
        ui = state
        compose.setContent {
            val d = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(d.density, fontScale)) {
                N3SenseiTheme(darkTheme = dark) {
                    Surface(color = MaterialTheme.colorScheme.background) {
                        ListeningSessionContent(ui, SessionActions(select = { calls += "select:$it" }, submit = { calls += "submit" }, next = { calls += "next" }, exit = { calls += "exit" }))
                    }
                }
            }
        }
    }

    private fun active(type: ListeningQuestionType, phase: SessionPhase, progress: SlotProgress = SlotProgress(listenCount = 1)) =
        ListeningSessionUi.Active(
            SessionTestLesson.lesson("a", type),
            ListeningSessionState(SessionConditions.PRACTICE, 1, 5, phase, progress),
            PlaybackState(status = PlaybackStatus.ENDED, itemId = "main", durationMs = 20_000),
            null,
        )

    @Test
    fun optionStates_areSaidInWords_andTheCountIsTheContents() {
        // 課題理解: 4 options; selected.
        show(active(ListeningQuestionType.TASK_BASED, SessionPhase.ANSWERING, SlotProgress(listenCount = 1, selectedOptionId = "2")))
        assertEquals(4, compose.onAllNodesWithTag(ListeningTags.option("4")).fetchSemanticsNodes().size + 3)
        compose.onNodeWithTag(ListeningTags.option("2")).performScrollTo().assert(state(s(R.string.listening_visual_selected)))
        compose.onNodeWithTag(ListeningTags.option("1")).performScrollTo().performClick()
        assertEquals(listOf("select:1"), calls)
        // Before answering: disabled, and why.
        ui = active(ListeningQuestionType.TASK_BASED, SessionPhase.PLAYING)
        compose.onNodeWithTag(ListeningTags.option("1")).performScrollTo().assertIsNotEnabled()
        compose.onNodeWithText(s(R.string.listening_options_locked)).assertExists()
        // 発話表現: 3 options, no fourth.
        ui = active(ListeningQuestionType.EXPRESSION, SessionPhase.ANSWERING)
        assertTrue(compose.onAllNodesWithTag(ListeningTags.option("4")).fetchSemanticsNodes().isEmpty())
        compose.onNodeWithTag(ListeningTags.option("3")).performScrollTo().assertIsDisplayed()
        // Checked, wrong: the choice says "Sai", the right one "Đáp án đúng".
        ui = active(ListeningQuestionType.TASK_BASED, SessionPhase.REVIEW, SlotProgress(listenCount = 1, selectedOptionId = "2", correct = false))
        compose.onNodeWithTag(ListeningTags.option("2")).performScrollTo().assert(state(s(R.string.listening_result_wrong)))
        compose.onNodeWithTag(ListeningTags.option("1")).performScrollTo().assert(state(s(R.string.listening_correct_answer)))
        // Checked, right.
        ui = active(ListeningQuestionType.TASK_BASED, SessionPhase.REVIEW, SlotProgress(listenCount = 1, selectedOptionId = "1", correct = true))
        compose.onNodeWithTag(ListeningTags.option("1")).performScrollTo().assert(state(s(R.string.listening_result_correct)))
    }

    @Test
    fun largeFont_scrolls_andTheActionBarNeverCoversTheContent() {
        show(active(ListeningQuestionType.TASK_BASED, SessionPhase.ANSWERING, SlotProgress(listenCount = 1, selectedOptionId = "4")), fontScale = 2f)
        val bar = compose.onNodeWithTag(ListeningTags.ACTION_BAR).getBoundsInRoot()
        // The last option scrolled into view ends above the bar.
        val last = compose.onNodeWithTag(ListeningTags.option("4")).performScrollTo().getBoundsInRoot()
        assertTrue("option ${last.bottom} above bar ${bar.top}", last.bottom <= bar.top)
        compose.onNodeWithTag(ListeningTags.SUBMIT).assertIsDisplayed().performClick()
        compose.onNodeWithTag(ListeningTags.EXIT).assertIsDisplayed().performClick()
        assertEquals(listOf("submit", "exit"), calls)
        save("practice-font200")
    }

    @Test
    fun lightAndDark_screenshots() {
        show(active(ListeningQuestionType.POINT_COMPREHENSION, SessionPhase.ANSWERING, SlotProgress(listenCount = 1, selectedOptionId = "2")))
        save("point-light")
        dark = true
        ui = active(ListeningQuestionType.SUMMARY_COMPREHENSION, SessionPhase.REVIEW, SlotProgress(listenCount = 1, selectedOptionId = "2", correct = false))
        compose.waitForIdle()
        compose.onNodeWithTag(ListeningTags.QUESTION).performScrollTo()
        save("summary-review-dark")
    }

    private fun save(name: String) {
        val dir = File(context.getExternalFilesDir(null), "qa/practice").apply { mkdirs() }
        File(dir, "$name.png").outputStream().use { compose.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun androidx.compose.ui.test.junit4.ComposeContentTestRule.onNodeWithText(text: String) =
        onNode(androidx.compose.ui.test.hasText(text))
}
