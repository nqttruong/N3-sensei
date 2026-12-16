package com.n3sensei.app.feature.listening

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.junit.Assert.assertTrue
import com.n3sensei.app.domain.listening.session.PlannedClip
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.size
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.n3sensei.app.R
import com.n3sensei.app.core.designsystem.theme.N3SenseiTheme
import com.n3sensei.app.domain.listening.ListeningQuestionType
import com.n3sensei.app.domain.listening.ListeningResponseFunction
import com.n3sensei.app.domain.listening.player.PlaybackState
import com.n3sensei.app.domain.listening.player.PlaybackStatus
import com.n3sensei.app.domain.listening.quick.QuickResponseMode
import com.n3sensei.app.domain.listening.quick.QuickResponseResult
import com.n3sensei.app.domain.listening.quick.QuickResponseSetup
import com.n3sensei.app.domain.listening.quick.QuickResponseStats
import com.n3sensei.app.domain.listening.session.ListeningSessionMachine
import com.n3sensei.app.domain.listening.session.ListeningSessionState
import com.n3sensei.app.domain.listening.session.SessionConditions
import com.n3sensei.app.domain.listening.session.SessionEvent
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Quick Response screens: setup and analysis, answering in each mode, pause, review, summary. */
@RunWith(AndroidJUnit4::class)
class QuickResponseScreensTest {

    @get:Rule
    val compose = createComposeRule()

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private fun s(id: Int, vararg args: Any) = context.getString(id, *args)

    private val lesson = SessionTestLesson.lesson("qr-a", ListeningQuestionType.QUICK_RESPONSE)
        .copy(responseFunctions = setOf(ListeningResponseFunction.REQUEST, ListeningResponseFunction.WORK))
    private val other = SessionTestLesson.lesson("qr-b", ListeningQuestionType.QUICK_RESPONSE, sortOrder = 1)
        .copy(responseFunctions = setOf(ListeningResponseFunction.REFUSAL, ListeningResponseFunction.DAILY_LIFE))

    private fun ListeningSessionState.on(e: SessionEvent, at: Long) = ListeningSessionMachine.reduce(this, e, at, 0).state

    private fun answering(mode: QuickResponseMode) =
        ListeningSessionState.start(SessionConditions.PRACTICE, 0, 5, mode.rules).on(SessionEvent.Play, 0).on(SessionEvent.AudioEnded, 10_000)

    private fun active(mode: QuickResponseMode, machine: ListeningSessionState, remaining: Long? = null, paused: Boolean = false, missing: Int = 0) =
        QuickResponseUi.Active(
            lesson, QuickResponseSetup(mode, 5), machine, PlaybackState(status = PlaybackStatus.READY), null, emptyList(), emptyList(),
            mode.timeLimitMs(lesson.difficulty), remaining, paused, missing,
        )

    private fun session(ui: QuickResponseUi, actions: QuickResponseActions = QuickResponseActions()) =
        compose.setContent { N3SenseiTheme { QuickResponseContent(ui, actions) } }

    @Test
    fun setup_choosesModeCountAndSituation_andShowsTheAnalysisByDifficulty() {
        val results = listOf(
            QuickResponseResult("qr-a", QuickResponseMode.STANDARD, 2, lesson.responseFunctions, true, false, 2_000),
            QuickResponseResult("qr-a", QuickResponseMode.STANDARD, 2, lesson.responseFunctions, false, false, 700),
            QuickResponseResult("qr-b", QuickResponseMode.CHALLENGE, 4, other.responseFunctions, false, true, 7_000),
        )
        val data = QuickResponseHomeData(listOf(lesson, other), QuickResponseStats.of(results), OpenQuickSession(2, 5, QuickResponseSetup(QuickResponseMode.CHALLENGE, 5)))
        var setup = QuickResponseSetup()
        val started = mutableListOf<QuickResponseSetup>()
        var resumed = 0
        compose.setContent {
            N3SenseiTheme {
                val ui = androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf<QuickResponseHomeUi>(QuickResponseHomeUi.Ready(data, setup)) }
                fun update(s: QuickResponseSetup) { setup = s; ui.value = QuickResponseHomeUi.Ready(data, s) }
                QuickResponseHomeContent(
                    ui.value, onMode = { update(setup.copy(mode = it)) }, onCount = { update(setup.copy(count = it)) },
                    onFunction = { update(setup.copy(function = it)) }, onStart = { started += it }, onResume = { resumed++ },
                )
            }
        }
        // The open session can be resumed.
        compose.onNodeWithText(s(R.string.quick_resume_progress, 2, 5, s(R.string.quick_mode_challenge))).assertIsDisplayed()
        compose.onNodeWithText(s(R.string.listening_resume_action)).performClick()
        assertEquals(1, resumed)
        // Mode: the explanation follows the choice; no timer in the beginner mode.
        compose.onNodeWithTag(ListeningTags.quickMode(QuickResponseMode.BEGINNER)).assertIsSelected()
        compose.onNodeWithText(s(R.string.quick_mode_beginner_note)).assertIsDisplayed()
        compose.onNodeWithTag(ListeningTags.quickMode(QuickResponseMode.CHALLENGE)).performClick()
        compose.onNodeWithText(s(R.string.quick_mode_challenge_note, "5,0", "9,0")).assertIsDisplayed()
        // Situations with their counts.
        compose.onNodeWithText(s(R.string.quick_function_count, s(R.string.quick_function_refusal), 1)).performScrollTo().performClick()
        // Only one refusal line: the session would be shorter, and the button says how long.
        compose.onNodeWithTag(ListeningTags.quickCount(10)).performScrollTo().performClick()
        compose.onNodeWithTag(ListeningTags.QUICK_SHORT).performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag(ListeningTags.QUICK_START).performScrollTo().performClick()
        assertEquals(listOf(QuickResponseSetup(QuickResponseMode.CHALLENGE, 10, ListeningResponseFunction.REFUSAL)), started)
        // Analysis: by difficulty, the fast wrong answer reported, no verdict on so little.
        compose.onNodeWithTag(ListeningTags.quickDifficulty(2)).performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag(ListeningTags.quickDifficulty(4)).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(s(R.string.quick_fast_wrong, 1)).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(s(R.string.quick_verdict_not_enough)).performScrollTo().assertIsDisplayed()
    }

    @Test
    fun challenge_showsTheCountdown_andSpokenOptionsAsNumbers_oneTapAnswers() {
        val chosen = mutableListOf<String>()
        var paused = 0
        session(active(QuickResponseMode.CHALLENGE, answering(QuickResponseMode.CHALLENGE), remaining = 2_300), QuickResponseActions(select = { chosen += it }, pauseSession = { paused++ }))
        compose.onNodeWithTag(ListeningTags.QUICK_COUNTDOWN).assertIsDisplayed()
        compose.onNodeWithText(s(R.string.quick_time_left, 3)).assertIsDisplayed()
        // Options only heard: numbers, not the text.
        compose.onNodeWithText(s(R.string.quick_option_number, "2")).assertIsDisplayed()
        compose.onAllNodesWithText("2. 選択肢2").assertCountEquals(0)
        compose.onAllNodesWithTag(ListeningTags.QUICK_SUBMIT).assertCountEquals(0)
        compose.onAllNodesWithTag(ListeningTags.QUICK_REPLAY).assertCountEquals(0) // heard once
        compose.onNodeWithTag(ListeningTags.quickOption("2")).performClick()
        assertEquals(listOf("2"), chosen)
        compose.onNodeWithTag(ListeningTags.QUICK_PAUSE).performClick()
        assertEquals(1, paused)
    }

    @Test
    fun paused_hidesTheOptions_untilResumed() {
        var resumed = 0
        session(active(QuickResponseMode.CHALLENGE, answering(QuickResponseMode.CHALLENGE), remaining = 4_000, paused = true), QuickResponseActions(resumeSession = { resumed++ }))
        compose.onNodeWithText(s(R.string.quick_paused_challenge)).assertIsDisplayed()
        compose.onAllNodesWithTag(ListeningTags.quickOption("1")).assertCountEquals(0)
        compose.onAllNodesWithTag(ListeningTags.QUICK_COUNTDOWN).assertCountEquals(0)
        compose.onNodeWithTag(ListeningTags.QUICK_RESUME_SESSION).performClick()
        assertEquals(1, resumed)
    }

    @Test
    fun beginner_printsTheOptions_noTimer_chooseThenConfirm() {
        val m = answering(QuickResponseMode.BEGINNER)
        session(active(QuickResponseMode.BEGINNER, m))
        compose.onNode(hasTestTag(ListeningTags.quickOption("2")) and hasText("選択肢2", substring = true)).assertIsDisplayed()
        compose.onNodeWithText(s(R.string.quick_status_choose_untimed)).assertIsDisplayed()
        compose.onAllNodesWithTag(ListeningTags.QUICK_COUNTDOWN).assertCountEquals(0)
        compose.onNodeWithTag(ListeningTags.QUICK_REPLAY).assertIsDisplayed()
        compose.onNodeWithTag(ListeningTags.QUICK_SUBMIT).assertIsNotEnabled()
    }

    @Test
    fun beginner_withAChoice_canConfirm() {
        session(active(QuickResponseMode.BEGINNER, answering(QuickResponseMode.BEGINNER).on(SessionEvent.Select("1"), 11_000)))
        compose.onNodeWithTag(ListeningTags.QUICK_SUBMIT).assertIsEnabled()
    }

    @Test
    fun afterATimeOut_theAnswerContextAndOptionsAreExplained() {
        var next = 0
        val m = answering(QuickResponseMode.CHALLENGE).on(SessionEvent.TimeUp, 17_000).on(SessionEvent.AnswerSaved, 17_100)
        session(active(QuickResponseMode.CHALLENGE, m), QuickResponseActions(next = { next++ }))
        compose.onNodeWithText(s(R.string.quick_result_timeout)).assertIsDisplayed()
        compose.onNodeWithText(s(R.string.quick_timeout_note)).assertIsDisplayed()
        compose.onAllNodesWithTag(ListeningTags.QUICK_TIME).assertCountEquals(0)
        compose.onNodeWithText(s(R.string.quick_correct_answer, "1")).assertIsDisplayed()
        // Context: the line, its translation, the explanation and the situation tags.
        compose.onNodeWithText(lesson.questions[0].explanationVi!!).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(s(R.string.quick_function_request)).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(lesson.utterances[1].translationVi!!).performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag(ListeningTags.quickReviewOption("2")).performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag(ListeningTags.QUICK_NEXT).performClick()
        assertEquals(1, next)
    }

    @Test
    fun aFastWrongAnswer_showsItsTime_butSaysItDoesNotCount() {
        val m = answering(QuickResponseMode.STANDARD).on(SessionEvent.Select("2"), 10_600).on(SessionEvent.Submit(false), 10_600).on(SessionEvent.AnswerSaved, 10_700)
        session(active(QuickResponseMode.STANDARD, m))
        compose.onNodeWithTag(ListeningTags.QUICK_RESULT).assert(androidx.compose.ui.test.hasAnyDescendant(hasText(s(R.string.quick_result_wrong))))
        // The chosen option says it was wrong, the right one is marked.
        compose.onNodeWithTag(ListeningTags.quickReviewAnswer("2")).performScrollTo().assert(stateIs(s(R.string.listening_result_wrong)))
        compose.onNodeWithTag(ListeningTags.quickReviewAnswer("1")).assert(stateIs(s(R.string.listening_correct_answer)))
        compose.onNodeWithText(s(R.string.quick_response_time, "0,6")).assertIsDisplayed()
        compose.onNodeWithText(s(R.string.quick_time_not_counted)).assertIsDisplayed()
        compose.onNodeWithText(s(R.string.quick_tag_chosen)).performScrollTo().assertIsDisplayed()
    }

    @Test
    fun whilePlaying_theSequenceShowsTheClipNow_andTheOptionBeingRead() {
        val plan = listOf(
            PlannedClip("u0", null), PlannedClip("u1", null),
            PlannedClip("o1", null, optionId = "1"), PlannedClip("o2", null, optionId = "2"), PlannedClip("o3", null, optionId = "3"),
        )
        val playing = ListeningSessionState.start(SessionConditions.PRACTICE, 0, 5, QuickResponseMode.STANDARD.rules).on(SessionEvent.Play, 0)
        var paused = 0
        session(
            active(QuickResponseMode.STANDARD, playing).copy(plan = plan, playback = PlaybackState(status = PlaybackStatus.PLAYING, itemId = "o2", itemIndex = 3, queueSize = 5)),
            QuickResponseActions(pauseSession = { paused++ }),
        )
        // The line (two clips together), then options 1, 2, 3: option 2 now.
        compose.onNodeWithTag(ListeningTags.quickSequence(0)).assert(stateIs(s(R.string.chunk_stepper_done)))
        compose.onNodeWithTag(ListeningTags.quickSequence(1)).assert(stateIs(s(R.string.chunk_stepper_done)))
        compose.onNodeWithTag(ListeningTags.quickSequence(2)).assert(stateIs(s(R.string.listening_visual_playing)))
        compose.onNodeWithTag(ListeningTags.quickSequence(3)).assert(stateIs(s(R.string.chunk_stepper_next)))
        compose.onAllNodesWithTag(ListeningTags.quickSequence(4)).assertCountEquals(0)
        compose.onNode(hasTestTag(ListeningTags.quickOption("2")) and hasText(s(R.string.listening_option_speaking), substring = true)).assertExists()
        compose.onNodeWithText(s(R.string.quick_status_option, "2")).assertIsDisplayed()
        // Options are heard, not chosen, before the end (STANDARD cannot answer early).
        compose.onNodeWithTag(ListeningTags.quickOption("1")).assertIsNotEnabled()
        compose.onNodeWithTag(ListeningTags.QUICK_PAUSE).performClick()
        assertEquals(1, paused)
    }

    @Test
    fun beginner_listeningToAnOption_neverChoosesIt() {
        val calls = mutableListOf<String>()
        session(active(QuickResponseMode.BEGINNER, answering(QuickResponseMode.BEGINNER)), QuickResponseActions(playSegment = { calls += "play:$it" }, select = { calls += "select:$it" }))
        val id = ListeningLessonAudio.optionSegment("2")
        compose.onNodeWithTag(ListeningTags.segment(id)).performScrollTo().performClick()
        assertEquals(listOf("play:$id"), calls)
        compose.onNodeWithTag(ListeningTags.quickOption("2")).performScrollTo().performClick()
        assertEquals(listOf("play:$id", "select:2"), calls)
    }

    @Test
    fun standardAndChallenge_offerNoOptionAudioOnItsOwn() {
        var ui by mutableStateOf<QuickResponseUi>(active(QuickResponseMode.STANDARD, answering(QuickResponseMode.STANDARD)))
        compose.setContent { N3SenseiTheme { QuickResponseContent(ui, QuickResponseActions()) } }
        compose.onAllNodesWithTag(ListeningTags.segment(ListeningLessonAudio.optionSegment("1"))).assertCountEquals(0)
        compose.onNodeWithText(s(R.string.quick_one_tap_hint)).assertIsDisplayed()
        ui = active(QuickResponseMode.CHALLENGE, answering(QuickResponseMode.CHALLENGE), remaining = 4_000)
        compose.waitForIdle()
        compose.onAllNodesWithTag(ListeningTags.segment(ListeningLessonAudio.optionSegment("1"))).assertCountEquals(0)
    }

    @Test
    fun aSmallScreen_keepsTheConfirmButtonInView_andTheOptionsReachable() {
        compose.setContent {
            N3SenseiTheme {
                androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.size(320.dp, 480.dp)) {
                    QuickResponseContent(active(QuickResponseMode.BEGINNER, answering(QuickResponseMode.BEGINNER).on(SessionEvent.Select("1"), 11_000)), QuickResponseActions())
                }
            }
        }
        compose.onNodeWithTag(ListeningTags.QUICK_SUBMIT).assertIsDisplayed().assertIsEnabled()
        val bar = compose.onNodeWithTag(ListeningTags.QUICK_ACTION_BAR).fetchSemanticsNode().boundsInRoot
        compose.onNodeWithTag(ListeningTags.quickOption("3")).performScrollTo().assertIsDisplayed()
        val last = compose.onNodeWithTag(ListeningTags.quickOption("3")).fetchSemanticsNode().boundsInRoot
        assertTrue("option $last under the bar $bar", last.bottom <= bar.top + 1f)
    }

    @Test
    fun lightAndDark_screenshots() {
        var dark by mutableStateOf(false)
        val plan = listOf(PlannedClip("u0", null), PlannedClip("o1", null, optionId = "1"), PlannedClip("o2", null, optionId = "2"), PlannedClip("o3", null, optionId = "3"))
        val playing = ListeningSessionState.start(SessionConditions.PRACTICE, 0, 5, QuickResponseMode.STANDARD.rules).on(SessionEvent.Play, 0)
        var ui by mutableStateOf<QuickResponseUi>(active(QuickResponseMode.STANDARD, playing).copy(plan = plan, playback = PlaybackState(status = PlaybackStatus.PLAYING, itemId = "o1", itemIndex = 1, queueSize = 4, positionMs = 800, durationMs = 2_000)))
        compose.setContent {
            N3SenseiTheme(darkTheme = dark) {
                androidx.compose.material3.Surface(color = androidx.compose.material3.MaterialTheme.colorScheme.background) { QuickResponseContent(ui, QuickResponseActions()) }
            }
        }
        save("playing-light")
        ui = active(QuickResponseMode.BEGINNER, answering(QuickResponseMode.BEGINNER).on(SessionEvent.Select("2"), 11_000)).copy(plan = plan)
        compose.waitForIdle()
        save("beginner-light")
        dark = true
        ui = active(QuickResponseMode.CHALLENGE, answering(QuickResponseMode.CHALLENGE), remaining = 2_300).copy(plan = plan)
        compose.waitForIdle()
        save("challenge-dark")
        ui = active(QuickResponseMode.STANDARD, answering(QuickResponseMode.STANDARD).on(SessionEvent.Select("2"), 10_600).on(SessionEvent.Submit(false), 10_600).on(SessionEvent.AnswerSaved, 10_700))
        compose.waitForIdle()
        save("review-dark")
    }

    private fun save(name: String) {
        val dir = java.io.File(context.getExternalFilesDir(null), "qa/quick").apply { mkdirs() }
        java.io.File(dir, "$name.png").outputStream().use {
            compose.onRoot().captureToImage().asAndroidBitmap().compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
        }
    }

    private fun stateIs(v: String) = androidx.compose.ui.test.SemanticsMatcher.expectValue(androidx.compose.ui.semantics.SemanticsProperties.StateDescription, v)

    @Test
    fun aShortSession_saysSo_andTheSummaryOffersANewSession() {
        session(active(QuickResponseMode.STANDARD, ListeningSessionState.start(SessionConditions.PRACTICE, 0, 2, QuickResponseMode.STANDARD.rules), missing = 3))
        compose.onNodeWithText(s(R.string.quick_session_short, 2, 3)).assertIsDisplayed()
        compose.onNodeWithTag(ListeningTags.quickOption("1")).assertIsNotEnabled()
        compose.onNodeWithText(s(R.string.quick_listen_first)).assertIsDisplayed()
    }

    @Test
    fun summary_showsTheSessionAnalysis() {
        var again = 0
        val stats = QuickResponseStats.of(listOf(QuickResponseResult("qr-a", QuickResponseMode.BEGINNER, 3, emptySet(), true, false, 4_000)))
        session(QuickResponseUi.Completed(QuickResponseSetup(QuickResponseMode.BEGINNER, 5), stats, 1, "s"), QuickResponseActions(newSession = { again++ }))
        compose.onNodeWithText(s(R.string.quick_summary_untimed)).assertIsDisplayed()
        compose.onNodeWithText(s(R.string.quick_summary_skipped, 1)).performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag(ListeningTags.QUICK_NEW_SESSION).performScrollTo().performClick()
        assertEquals(1, again)
    }
}
