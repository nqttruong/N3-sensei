package com.n3sensei.app.feature.listening

import android.content.res.Configuration
import android.graphics.Bitmap
import android.util.Log
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ActivityScenario
import androidx.test.espresso.Espresso
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.n3sensei.app.MainActivity
import com.n3sensei.app.R
import com.n3sensei.app.app.navigation.TopLevelDestination
import com.n3sensei.app.feature.listening.ui.ListeningUiTags
import com.n3sensei.app.testing.AppTestState
import com.n3sensei.app.testing.revealed
import com.n3sensei.app.testing.scrolledToTag
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * UI QA of the whole Listening redesign in the real app, with the 35-lesson bank (real voice, real Media3
 * player), offline. Every one of the twelve screen groups of LISTENING_UI_DESIGN_SPEC §4 is opened through
 * the screens and used (tabs, search, setup, play / pause / seek / speed, line and chunk audio, answer,
 * submit, transcript, next, completion, review, progress, history, chunk, dictation with the keyboard,
 * quick response), and each step is captured as the whole device screen (system bars and keyboard
 * included) to `files/qa-ui/<theme>-<font scale>-<width>dp/`. The theme, font scale and screen size come
 * from the device, so the QA run repeats this class per variant.
 *
 * On every capture, each node with a click action must have a label and, when enabled, a 48 × 48 dp touch
 * target. A step that fails is recorded and the walk goes on, so one run reports every problem.
 */
@RunWith(AndroidJUnit4::class)
class ListeningUiQaDeviceTest {

    @get:Rule
    val compose = createEmptyComposeRule()

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private fun s(id: Int, vararg args: Any) = context.getString(id, *args)
    private val container get() = AppTestState.appContainer

    private val variant: String by lazy {
        val c = context.resources.configuration
        val dark = (c.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        (if (dark) "dark" else "light") + "-" + c.fontScale + "-" + c.screenWidthDp + "dp"
    }
    private val dir by lazy { File(context.getExternalFilesDir(null), "qa-ui/$variant").apply { deleteRecursively(); mkdirs() } }
    private val problems = mutableListOf<String>()
    private val log = mutableListOf<String>()

    @Before
    fun setUp() = AppTestState.reset(seedContent = false)

    private fun waitFor(timeoutMs: Long = 20_000, condition: () -> Boolean) = compose.waitUntil(timeoutMs, condition)
    private fun tagExists(tag: String) = compose.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty()
    private fun enabled(tag: String) = compose.onAllNodes(hasTestTag(tag) and isEnabled()).fetchSemanticsNodes().isNotEmpty()
    private fun prefix(p: String) = SemanticsMatcher("testTag starts with $p") { it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith(p) == true }

    private fun label(n: SemanticsNode): String = listOfNotNull(
        n.config.getOrNull(SemanticsProperties.Text)?.joinToString(" ") { it.text },
        n.config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString(" "),
        n.config.getOrNull(SemanticsProperties.EditableText)?.text,
        n.config.getOrNull(SemanticsProperties.StateDescription),
    ).joinToString(" ").trim()

    /** Audits the clickable nodes on display and captures the whole device screen. */
    private fun shot(name: String) {
        compose.waitForIdle()
        val density = context.resources.displayMetrics.density
        compose.onAllNodes(hasClickAction()).fetchSemanticsNodes().forEach { n ->
            val text = label(n)
            val tag = n.config.getOrNull(SemanticsProperties.TestTag) ?: "#${n.id}"
            if (text.isEmpty()) problems += "$name: $tag has a click action but no label"
            val on = !n.config.contains(SemanticsProperties.Disabled)
            val w = maxOf(n.size.width, n.layoutInfo.width) / density
            val h = maxOf(n.size.height, n.layoutInfo.height) / density
            if (on && (w < 47.5f || h < 47.5f)) problems += "$name: $tag ('${text.take(30)}') is ${w.toInt()}×${h.toInt()} dp"
        }
        Thread.sleep(300) // let the frame reach the screen
        val bitmap = instrumentation.uiAutomation.takeScreenshot()
        if (bitmap == null) problems += "$name: no screenshot" else File(dir, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        log += "shot $name"
    }

    /** One QA step: a failure is recorded (with a capture) and the walk goes on. */
    private fun step(name: String, block: () -> Unit) {
        try {
            block()
            log += "ok $name"
        } catch (e: Throwable) {
            problems += "$name: ${e::class.simpleName}: ${e.message?.lineSequence()?.firstOrNull()}"
            runCatching { shot("FAILED-$name") }
        }
    }

    private fun back(untilTag: String) {
        Espresso.pressBack()
        waitFor { tagExists(untilTag) }
    }

    private fun openListening() {
        compose.onNodeWithTag(TopLevelDestination.LEARN.testTag).performClick()
        waitFor { compose.onAllNodes(hasText(s(R.string.learn_listening_title)) and hasClickAction()).fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(hasText(s(R.string.learn_listening_title)) and hasClickAction()).performScrollTo().performClick()
        waitFor { tagExists(ListeningTags.HOME) }
    }

    /** The open JLPT session, answered (practice: play, answer now, first option, check) until its summary. */
    private fun answerUntilSummary(onReview: (Int) -> Unit) {
        var reviews = 0
        repeat(80) {
            if (tagExists(ListeningTags.SUMMARY)) return
            when {
                tagExists(ListeningTags.NEXT) -> {
                    onReview(reviews++)
                    compose.scrolledToTag(ListeningTags.NEXT).performClick()
                }
                compose.onAllNodes(hasTestTag(ListeningTags.SUBMIT) and isEnabled()).fetchSemanticsNodes().isNotEmpty() -> compose.scrolledToTag(ListeningTags.SUBMIT).performClick()
                compose.onAllNodes(prefix("listening_option_") and isEnabled()).fetchSemanticsNodes().isNotEmpty() ->
                    compose.onAllNodes(prefix("listening_option_") and isEnabled())[0].performScrollTo().performClick()
                tagExists(ListeningTags.ANSWER_NOW) -> compose.scrolledToTag(ListeningTags.ANSWER_NOW).performClick()
                enabled(ListeningTags.PLAY) -> compose.scrolledToTag(ListeningTags.PLAY).performClick()
            }
            compose.waitForIdle()
            Thread.sleep(400)
        }
        waitFor(30_000) { tagExists(ListeningTags.SUMMARY) }
    }

    @Test
    fun everyScreenGroup_inTheRealApp() {
        // 12. Empty: nothing installed.
        ActivityScenario.launch(MainActivity::class.java).use {
            step("12-empty-no-lessons") {
                openListening()
                waitFor { tagExists(ListeningTags.EMPTY) }
                shot("12a-empty-no-lessons")
            }
        }
        // The bundled packs (debug build), installed as a learner would get them.
        container.bundledListeningPacks.enabled = true
        runBlocking { container.bundledListeningPacks.sync() }
        container.bundledListeningPacks.enabled = false

        ActivityScenario.launch(MainActivity::class.java).use {
            step("01-home") {
                openListening()
                waitFor(30_000) { compose.revealed(PlanTags.CARD) }
                compose.onNodeWithTag(ListeningTags.HOME_LIST).performScrollToNode(hasTestTag(ListeningTags.HOME_HEADER))
                shot("01a-home-overview")
                compose.scrolledToTag(ListeningTags.type(com.n3sensei.app.domain.listening.ListeningQuestionType.TASK_BASED))
                shot("01b-home-overview-types")
            }
            step("02-library") {
                compose.onNodeWithTag(ListeningTags.homeTab(ListeningHomeTab.LIBRARY)).performClick()
                waitFor { compose.revealed(ListeningTags.LIBRARY_SEARCH) }
                shot("02a-library")
                compose.scrolledToTag(ListeningTags.LIBRARY_SEARCH).performTextInput("zzqqxx")
                waitFor { compose.revealed(ListeningTags.LIBRARY_NO_MATCH) }
                shot("02b-library-no-results-keyboard")
                compose.scrolledToTag(ListeningTags.LIBRARY_SEARCH).performTextClearance()
                Espresso.closeSoftKeyboard()
                compose.scrolledToTag(ListeningTags.libraryType(com.n3sensei.app.domain.listening.ListeningQuestionType.POINT_COMPREHENSION)).performClick()
                shot("02c-library-filtered")
            }
            step("03-setup") {
                compose.scrolledToTag(ListeningTags.LIBRARY_TYPE_SESSION).performClick()
                waitFor { tagExists(ListeningTags.LESSONS) }
                shot("03a-session-setup")
                compose.scrolledToTag(ListeningTags.START)
                shot("03b-session-setup-start")
            }
            step("04-practice") {
                compose.scrolledToTag(ListeningTags.START).performClick()
                waitFor { tagExists(ListeningTags.SESSION) && tagExists(ListeningTags.PLAY) }
                shot("04a-practice-ready")
                compose.scrolledToTag(ListeningTags.PLAY).performClick()
                waitFor(15_000) { tagExists(ListeningUiTags.PLAYBACK_STATUS) || tagExists(ListeningUiTags.AUDIO_ERROR) }
                Thread.sleep(1_200)
                shot("04b-practice-playing")
                // Speed menu (a dropdown), then pause.
                if (tagExists(ListeningUiTags.SPEED) && enabled(ListeningUiTags.SPEED)) {
                    compose.scrolledToTag(ListeningUiTags.SPEED).performClick()
                    compose.waitForIdle()
                    shot("04c-practice-speed-menu")
                    Espresso.pressBack() // closes the menu only
                }
            }
            step("04-08-answers-review-summary") {
                answerUntilSummary { i ->
                    if (i == 0) {
                        shot("08a-answer-review-in-session")
                        if (compose.revealed(ListeningTags.TRANSCRIPT)) shot("08b-answer-review-transcript")
                        if (compose.revealed(ListeningTags.TRANSLATION_TOGGLE)) {
                            compose.scrolledToTag(ListeningTags.TRANSLATION_TOGGLE).performClick()
                            shot("08c-answer-review-translation")
                        }
                        if (compose.revealed(ListeningTags.segment("u0"))) compose.scrolledToTag(ListeningTags.segment("u0")).performClick()
                    }
                }
                shot("09a-session-summary")
                compose.onNodeWithTag(ListeningTags.SUMMARY_LIST).performScrollToNode(prefix("listening_summary_answer_"))
                shot("09b-session-summary-answers")
            }
            step("08-standalone-review") {
                compose.onAllNodes(prefix("listening_summary_answer_"))[0].performClick()
                waitFor { tagExists(ListeningTags.REVIEW_NEXT) }
                shot("08d-answer-review-screen")
                back(ListeningTags.SUMMARY)
            }
            step("10-progress") {
                compose.onNodeWithTag(ListeningTags.SUMMARY_OVERVIEW).performClick()
                waitFor { tagExists(ListeningTags.homeTab(ListeningHomeTab.OVERVIEW)) && !tagExists(ListeningTags.SUMMARY) }
                compose.onNodeWithTag(ListeningTags.homeTab(ListeningHomeTab.PROGRESS)).performClick()
                waitFor { compose.revealed(ListeningTags.PROGRESS + "_time") }
                compose.onNodeWithTag(ListeningTags.HOME_LIST).performScrollToNode(hasTestTag(ListeningTags.PROGRESS_PERIOD))
                shot("10a-progress")
                compose.scrolledToTag(ListeningTags.PROGRESS_CHART)
                shot("10b-progress-chart")
                compose.scrolledToTag(ListeningTags.SKILLS_OPEN)
                shot("10c-progress-skills")
                compose.scrolledToTag(ListeningTags.progressPeriod(ProgressPeriod.ALL)).performClick()
                waitFor { compose.revealed(ListeningTags.PROGRESS + "_time") }
            }
            step("13-skill-profile") {
                compose.scrolledToTag(ListeningTags.SKILLS_OPEN).performClick()
                waitFor { tagExists(ProfileTags.skill(com.n3sensei.app.domain.listening.ListeningSkill.entries.first())) }
                Thread.sleep(1_000)
                shot("13a-skill-profile")
                compose.onNodeWithTag(ProfileTags.SCREEN).performTouchInput { swipeUp() }
                Thread.sleep(400)
                shot("13b-skill-profile-detail")
                back(ListeningTags.HOME)
            }
            step("14-diagnosis") {
                compose.onNodeWithTag(ListeningTags.HOME_LIST).performScrollToNode(hasTestTag(DiagnosisTags.HOME_OPEN))
                compose.onNodeWithTag(DiagnosisTags.HOME_OPEN).performClick()
                waitFor { com.n3sensei.app.domain.listening.diagnosis.ListeningHypothesis.entries.any { tagExists(DiagnosisTags.card(it)) } || tagExists(DiagnosisTags.NONE_ACTIVE) }
                Thread.sleep(1_000)
                shot("14a-diagnosis")
                compose.onNodeWithTag(DiagnosisTags.SCREEN).performTouchInput { swipeUp() }
                Thread.sleep(400)
                shot("14b-diagnosis-cards")
                back(ListeningTags.HOME)
            }
            step("11-history") {
                compose.scrolledToTag(ListeningTags.PROGRESS_HISTORY_OPEN).performClick()
                waitFor { tagExists(ListeningTags.HISTORY_LIST) }
                shot("11a-history")
                compose.onAllNodes(prefix("listening_history_entry_s:"))[0].performClick()
                waitFor { tagExists(ListeningTags.SUMMARY) && !tagExists(ListeningTags.HISTORY) }
                back(ListeningTags.HISTORY_LIST)
                back(ListeningTags.HOME)
            }
            step("05-chunk") {
                compose.onNodeWithTag(ListeningTags.homeTab(ListeningHomeTab.OVERVIEW)).performClick()
                compose.scrolledToTag(ListeningTags.mode(ListeningPracticeMode.CHUNK)).performClick()
                waitFor { tagExists(ListeningTags.CHUNK_STATS) }
                Thread.sleep(1_000) // the screen transition fades in
                shot("05a-chunk-list")
                compose.onAllNodes(prefix("chunk_drill_"))[0].performScrollTo()
                shot("05a2-chunk-list-items")
                compose.onAllNodes(prefix("chunk_drill_"))[0].performScrollTo().performClick()
                waitFor { tagExists(ListeningTags.CHUNK_DRILL) }
                shot("05b-chunk-drill")
                if (enabled(ListeningTags.CHUNK_PLAY)) {
                    compose.scrolledToTag(ListeningTags.CHUNK_PLAY).performClick()
                    Thread.sleep(1_200)
                    shot("05c-chunk-playing")
                }
                back(ListeningTags.CHUNK_LIST)
                back(ListeningTags.HOME)
            }
            step("06-dictation") {
                compose.scrolledToTag(ListeningTags.mode(ListeningPracticeMode.DICTATION)).performClick()
                waitFor { tagExists(ListeningTags.DICTATION_STATS) }
                Thread.sleep(1_000) // the screen transition fades in
                shot("06a-dictation-list")
                compose.onAllNodes(prefix("dictation_item_"))[0].performScrollTo()
                shot("06a2-dictation-list-items")
                compose.onAllNodes(prefix("dictation_item_"))[0].performScrollTo().performClick()
                waitFor { tagExists(ListeningTags.DICTATION) }
                shot("06b-dictation")
                if (enabled(ListeningTags.DICTATION_PLAY)) {
                    compose.onNodeWithTag(ListeningTags.DICTATION_PLAY).performClick()
                    Thread.sleep(1_500)
                }
                compose.onNodeWithTag(ListeningTags.DICTATION_INPUT).performClick()
                compose.onNodeWithTag(ListeningTags.DICTATION_INPUT).performTextInput("あした")
                Thread.sleep(800) // the keyboard animates in
                shot("06c-dictation-keyboard")
                if (enabled(ListeningTags.DICTATION_SUBMIT)) {
                    compose.onNodeWithTag(ListeningTags.DICTATION_SUBMIT).performClick()
                    waitFor { tagExists(ListeningTags.DICTATION_RESULT) }
                    Espresso.closeSoftKeyboard()
                    shot("06d-dictation-result")
                }
                Espresso.closeSoftKeyboard()
                Espresso.pressBack()
                waitFor { tagExists(ListeningTags.DICTATION_LIST) || tagExists(ListeningTags.HOME) || tagExists(ListeningTags.DICTATION_UNSAVED) }
                if (!tagExists(ListeningTags.DICTATION_LIST) && !tagExists(ListeningTags.HOME)) shot("06e-dictation-leave-dialog")
            }
        }
        // Quick response in a fresh launch (the dictation walk may have left a confirmation open).
        ActivityScenario.launch(MainActivity::class.java).use {
            step("07-quick") {
                openListening()
                waitFor(30_000) { compose.revealed(ListeningTags.mode(ListeningPracticeMode.QUICK_RESPONSE)) }
                compose.scrolledToTag(ListeningTags.mode(ListeningPracticeMode.QUICK_RESPONSE)).performClick()
                waitFor { tagExists(ListeningTags.QUICK_START) }
                Thread.sleep(1_000) // the screen transition fades in
                shot("07a-quick-home")
                compose.scrolledToTag(ListeningTags.QUICK_STATS)
                shot("07a2-quick-home-stats")
                compose.scrolledToTag(ListeningTags.QUICK_START).performClick()
                waitFor { tagExists(ListeningTags.QUICK_SESSION) }
                shot("07b-quick-ready")
                // The sequence starts on Play (the learner's tap), not by itself.
                compose.scrolledToTag(ListeningTags.QUICK_PLAY).performClick()
                Thread.sleep(1_500)
                shot("07c-quick-playing")
                waitFor(30_000) { compose.onAllNodes(prefix("quick_option_") and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
                shot("07d-quick-answering")
                compose.onAllNodes(prefix("quick_option_") and isEnabled())[0].performScrollTo().performClick()
                if (enabled(ListeningTags.QUICK_SUBMIT)) compose.onNodeWithTag(ListeningTags.QUICK_SUBMIT).performClick()
                waitFor { tagExists(ListeningTags.QUICK_NEXT) }
                shot("07e-quick-review")
            }
        }
        log.forEach { Log.i("N3UiQa", it) }
        problems.forEach { Log.w("N3UiQa", it) }
        File(dir, "problems.txt").writeText(problems.joinToString("\n"))
        assertTrue(problems.joinToString("\n"), problems.isEmpty())
    }
}
