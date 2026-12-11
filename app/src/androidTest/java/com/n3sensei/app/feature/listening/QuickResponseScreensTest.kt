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
        compose.onNodeWithText("2. 選択肢2").assertIsDisplayed()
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
        compose.onNodeWithTag(ListeningTags.QUICK_NEXT).performScrollTo().performClick()
        assertEquals(1, next)
    }

    @Test
    fun aFastWrongAnswer_showsItsTime_butSaysItDoesNotCount() {
        val m = answering(QuickResponseMode.STANDARD).on(SessionEvent.Select("2"), 10_600).on(SessionEvent.Submit(false), 10_600).on(SessionEvent.AnswerSaved, 10_700)
        session(active(QuickResponseMode.STANDARD, m))
        compose.onNodeWithText(s(R.string.quick_result_wrong)).assertIsDisplayed()
        compose.onNodeWithText(s(R.string.quick_response_time, "0,6")).assertIsDisplayed()
        compose.onNodeWithText(s(R.string.quick_time_not_counted)).assertIsDisplayed()
        compose.onNodeWithText(s(R.string.quick_tag_chosen)).performScrollTo().assertIsDisplayed()
    }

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
