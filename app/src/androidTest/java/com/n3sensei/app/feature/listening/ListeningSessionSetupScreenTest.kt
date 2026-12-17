package com.n3sensei.app.feature.listening

import android.graphics.Bitmap
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.n3sensei.app.R
import com.n3sensei.app.core.designsystem.theme.N3SenseiTheme
import com.n3sensei.app.core.ui.state.UiState
import com.n3sensei.app.domain.listening.ContentReviewStatus
import com.n3sensei.app.domain.listening.ListeningLessonSummary
import com.n3sensei.app.domain.listening.ListeningQuestionType
import com.n3sensei.app.domain.listening.player.PlaybackSpeed
import com.n3sensei.app.domain.listening.session.DifficultyBand
import com.n3sensei.app.domain.listening.session.LessonProblem
import com.n3sensei.app.domain.listening.session.SessionConditions
import com.n3sensei.app.domain.listening.session.SessionSetup
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The session setup screen: options the engine supports, counts capped to ready lessons, one start, loading. */
@RunWith(AndroidJUnit4::class)
class ListeningSessionSetupScreenTest {

    @get:Rule
    val compose = createComposeRule()

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private fun s(id: Int, vararg args: Any) = context.getString(id, *args)

    private fun summary(id: String, difficulty: Int, topic: String) =
        ListeningLessonSummary(id, "p", 1, ListeningQuestionType.POINT_COMPREHENSION, difficulty, topic, "Bài $id", 20_000, 1, ContentReviewStatus.APPROVED, "h$id")

    // 7 ready (4 easy, 3 hard; work/shop), 1 with a missing file.
    private val lessons = (1..7).map { summary("l$it", if (it <= 4) 2 else 4, if (it % 2 == 0) "work" else "shop") } + summary("broken", 2, "work")
    private val unavailable = mapOf("broken" to listOf(LessonProblem.AUDIO_FILE_MISSING))

    private val started = mutableListOf<Triple<String?, SessionSetup, PlaybackSpeed>>()

    private var dark by mutableStateOf(false)

    private fun show(initial: SessionSetup = SessionSetup(), all: List<ListeningLessonSummary> = lessons) {
        compose.setContent {
            var setup by remember { mutableStateOf(initial) }
            var speed by remember { mutableStateOf(PlaybackSpeed.NORMAL) }
            N3SenseiTheme(darkTheme = dark) {
                Surface(color = MaterialTheme.colorScheme.background) {
                    ListeningLessonListContent(
                        ListeningQuestionType.POINT_COMPREHENSION, UiState.Success(all), {},
                        setup = setup, onSetup = { setup = it }, onStart = { id, st, sp -> started += Triple(id, st, sp) },
                        unavailable = unavailable, speed = speed, onSpeed = { speed = it },
                    )
                }
            }
        }
    }

    /** The setup and its lessons are a lazy list: scroll the list to the node, then show it whole. */
    private fun tag(t: String): androidx.compose.ui.test.SemanticsNodeInteraction {
        compose.onAllNodes(androidx.compose.ui.test.hasScrollToNodeAction())[0].performScrollToNode(androidx.compose.ui.test.hasTestTag(t))
        return compose.onNodeWithTag(t).performScrollTo()
    }
    private fun summaryText() = tag(ListeningTags.SETUP_SUMMARY)
    /** The counts that can be chosen (every count is listed; one needing more ready lessons is disabled). */
    private fun countChips() = listOf(5, 10, 20).filter { compose.onAllNodes(androidx.compose.ui.test.hasTestTag(ListeningTags.count(it)) and androidx.compose.ui.test.isEnabled()).fetchSemanticsNodes().isNotEmpty() }

    @Test
    fun showsTheType_skill_readyLessons_andCapsTheCount() {
        show()
        compose.onNodeWithText("ポイント理解").assertIsDisplayed()
        compose.onNodeWithText(s(R.string.listening_type_point)).assertIsDisplayed()
        compose.onNodeWithText(s(R.string.listening_instruction_point)).assertExists()
        tag(ListeningTags.SETUP_AVAILABLE).assertTextEquals(s(R.string.listening_setup_available, 7))
        compose.onNodeWithText(s(R.string.listening_setup_not_ready, 1)).assertExists()
        // 7 ready lessons: 5 or all 7; never 10 or 20, never the broken one.
        assertEquals(listOf(5), countChips())
        tag(ListeningTags.count(10)).assertIsNotEnabled()
        tag(ListeningTags.SETUP_COUNT_LIMIT).assertTextEquals(s(R.string.listening_setup_count_limit, 7))
        tag(ListeningTags.count(null)).assertTextEquals(s(R.string.listening_setup_all_count, 7)).assertIsSelected()
        summaryText().assertTextEquals(s(R.string.listening_setup_summary, 7))
        tag(ListeningTags.count(5)).performClick()
        summaryText().assertTextEquals(s(R.string.listening_setup_summary, 5))

        // A filter updates what can be practised: 3 hard lessons, the 5 becomes all 3.
        tag(ListeningTags.difficulty(DifficultyBand.HARD)).performClick()
        assertEquals(emptyList<Int>(), countChips())
        tag(ListeningTags.count(null)).assertTextEquals(s(R.string.listening_setup_all_count, 3)).assertIsSelected()
        // 5 asked, 3 ready: said plainly; no lesson is repeated to reach 5.
        compose.onNode(androidx.compose.ui.test.hasTestTag(ListeningTags.SETUP_COUNT_SHORT)).assert(
            androidx.compose.ui.test.hasAnyDescendant(androidx.compose.ui.test.hasText(s(R.string.listening_setup_count_short, 5, 3))),
        )
        summaryText().assertTextEquals(s(R.string.listening_setup_summary, 3))
        // No medium lesson at all: that band cannot be chosen.
        tag(ListeningTags.difficulty(DifficultyBand.MEDIUM)).assertIsNotEnabled()
        tag(ListeningTags.topic("work")).performClick()
        summaryText().assertTextEquals(s(R.string.listening_setup_summary, 1))

        tag(ListeningTags.START).performClick()
        assertEquals(listOf(Triple<String?, SessionSetup, PlaybackSpeed>(null, SessionSetup(DifficultyBand.HARD, "work", null, SessionConditions.PRACTICE), PlaybackSpeed.NORMAL)), started)
    }

    @Test
    fun practice_offersTheEngineSpeeds_testConditionsDoNot() {
        show()
        PlaybackSpeed.entries.forEach { tag(ListeningTags.setupSpeed(it)).assertIsDisplayed() }
        tag(ListeningTags.setupSpeed(PlaybackSpeed.NORMAL)).assertIsSelected()
        tag(ListeningTags.setupSpeed(PlaybackSpeed.X0_8)).performClick()
        tag(ListeningTags.setupSpeed(PlaybackSpeed.X0_8)).assertIsSelected()
        tag(ListeningTags.conditions(SessionConditions.EXAM)).performClick()
        PlaybackSpeed.entries.forEach { compose.onAllNodesWithTag(ListeningTags.setupSpeed(it)).fetchSemanticsNodes().let { n -> assertEquals(0, n.size) } }
        tag(ListeningTags.SETUP_SPEED_EXAM).assertIsDisplayed()
        tag(ListeningTags.count(5)).performClick()
        tag(ListeningTags.START).performClick()
        assertEquals(Triple<String?, SessionSetup, PlaybackSpeed>(null, SessionSetup(count = 5, conditions = SessionConditions.EXAM), PlaybackSpeed.X0_8), started.single())
    }

    @Test
    fun aDoubleTap_startsOneSession_andTheButtonShowsItIsLoading() {
        show()
        tag(ListeningTags.START).performClick()
        tag(ListeningTags.START).assertIsNotEnabled()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, s(R.string.listening_visual_loading)))
        tag(ListeningTags.START).performClick()
        tag(ListeningTags.lessonStart("l1")).assertIsNotEnabled().performClick()
        compose.waitForIdle()
        assertEquals(1, started.size)
    }

    @Test
    fun oneLesson_startsWithTheChosenSpeed() {
        show()
        tag(ListeningTags.setupSpeed(PlaybackSpeed.X0_75)).performClick()
        tag(ListeningTags.lessonStart("l2")).performClick()
        assertEquals(Triple<String?, SessionSetup, PlaybackSpeed>("l2", SessionSetup(), PlaybackSpeed.X0_75), started.single())
        // The broken lesson is listed with why, without a start button.
        tag(ListeningTags.lessonUnavailable("broken")).assertExists()
        compose.onAllNodesWithTag(ListeningTags.lessonStart("broken")).fetchSemanticsNodes().let { assertEquals(0, it.size) }
    }

    @Test
    fun notEnoughLessons_saysWhy_andCannotStart() {
        // A setup whose filters match no ready lesson (e.g. restored after the content changed).
        show(SessionSetup(difficulty = DifficultyBand.MEDIUM))
        summaryText().assertTextEquals(s(R.string.listening_setup_none_filter))
        tag(ListeningTags.START).assertIsNotEnabled()
        tag(ListeningTags.difficulty(DifficultyBand.MEDIUM)).assertIsEnabled() // selected: can be seen and left
        tag(ListeningTags.difficulty(DifficultyBand.ALL)).performClick()
        tag(ListeningTags.START).assertIsEnabled()
    }

    @Test
    fun noReadyLessonOfTheType_saysSo() {
        show(all = listOf(summary("broken", 2, "work")))
        tag(ListeningTags.SETUP_AVAILABLE).assertTextEquals(s(R.string.listening_setup_available, 0))
        summaryText().assertTextEquals(s(R.string.listening_setup_none_type))
        tag(ListeningTags.START).assertIsNotEnabled()
    }

    @Test
    fun lightAndDark_screenshots() {
        show()
        save("setup-light")
        compose.runOnIdle { dark = true }
        tag(ListeningTags.START)
        save("setup-dark")
    }

    private fun save(name: String) {
        val dir = File(context.getExternalFilesDir(null), "qa/setup").apply { mkdirs() }
        File(dir, "$name.png").outputStream().use { compose.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
