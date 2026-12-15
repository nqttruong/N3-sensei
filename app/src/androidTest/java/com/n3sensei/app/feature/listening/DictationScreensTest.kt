package com.n3sensei.app.feature.listening

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.n3sensei.app.R
import com.n3sensei.app.core.designsystem.theme.N3SenseiTheme
import com.n3sensei.app.core.ui.state.UiState
import com.n3sensei.app.domain.listening.AudioRange
import com.n3sensei.app.domain.listening.DictationWord
import com.n3sensei.app.domain.listening.ListeningDictation
import com.n3sensei.app.domain.listening.ListeningQuestionType
import com.n3sensei.app.domain.listening.ListeningResultSummary
import com.n3sensei.app.domain.listening.ListeningTally
import com.n3sensei.app.domain.listening.ListeningUtterance
import com.n3sensei.app.domain.listening.dictation.DictationChecker
import com.n3sensei.app.domain.listening.dictation.DictationConditions
import com.n3sensei.app.domain.listening.dictation.DictationErrorType
import com.n3sensei.app.domain.listening.dictation.DictationMachine
import com.n3sensei.app.domain.listening.dictation.DictationPlan
import com.n3sensei.app.domain.listening.dictation.DictationProblem
import com.n3sensei.app.domain.listening.dictation.DictationProgress
import com.n3sensei.app.domain.listening.dictation.DictationStage
import com.n3sensei.app.domain.listening.dictation.DictationState
import com.n3sensei.app.domain.listening.dictation.DictationStats
import com.n3sensei.app.domain.listening.player.PlaybackSpeed
import com.n3sensei.app.domain.listening.player.PlaybackState
import com.n3sensei.app.domain.listening.player.PlaybackStatus
import org.junit.Assert.assertEquals
import com.n3sensei.app.testing.scrolledToTag
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Dictation screens: listen → type → compare and explain → similar line → summary; the list and the home entry. */
@RunWith(AndroidJUnit4::class)
class DictationScreensTest {

    @get:Rule
    val compose = createComposeRule()

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private fun s(id: Int, vararg args: Any) = context.getString(id, *args)

    private val line = "じゃあ、友達と会う場所を、駅前のレストランに変えます。"
    private val similarLine = "あ、それは昨日、夫が払ってくれたはずです。"
    private val main = ListeningDictation(
        "d1", 0,
        listOf(DictationWord("友達", "ともだち"), DictationWord("会う", "あう", homophones = listOf("合う")), DictationWord("場所", "ばしょ"), DictationWord("駅前", "えきまえ"), DictationWord("変えます", "かえます")),
        similarId = "d2", focusVi = "Trợ từ と và を.",
    )
    private val similar = ListeningDictation("d2", 1, listOf(DictationWord("昨日", "きのう"), DictationWord("夫", "おっと"), DictationWord("払って", "はらって")))
    private val lesson = SessionTestLesson.lesson("dict-a", ListeningQuestionType.TASK_BASED).copy(
        utterances = listOf(
            ListeningUtterance(0, "f", line, null, null, null, AudioRange("main", 1_000, 4_000), emptyList()),
            ListeningUtterance(1, "f", similarLine, null, null, null, AudioRange("main", 5_000, 7_500), emptyList()),
        ),
        dictations = listOf(main, similar),
    )
    private val plan = DictationPlan.of(lesson, main)
    private val start: DictationState = DictationMachine.start(DictationConditions.PRACTICE, hasSimilar = true)

    private fun ready(m: DictationState, input: String = "", playing: DictationStage? = null, unsaved: Set<DictationStage> = emptySet(), mainAnswer: String? = null, similarAnswer: String? = null) =
        DictationUi.Ready(
            plan, m, PlaybackState(status = if (playing != null) PlaybackStatus.PLAYING else PlaybackStatus.READY), playing, PlaybackSpeed.NORMAL, input,
            mainAnswer?.let { DictationChecker.check(plan.main!!.target, it) }, similarAnswer?.let { DictationChecker.check(plan.similar!!.target, it) }, unsaved,
        )

    @Test
    fun beforeTheAnswer_theLineIsHidden_andSubmitNeedsAListen() {
        var ui by mutableStateOf<DictationUi>(ready(start))
        val calls = mutableListOf<String>()
        compose.setContent {
            N3SenseiTheme {
                DictationContent(ui, DictationActions(play = { calls += "play" }, setInput = { calls += "input:$it" }, submit = { calls += "submit" }, setConditions = { calls += "cond:$it" }))
            }
        }
        compose.onNodeWithText(s(R.string.dictation_stage_main)).assertIsDisplayed()
        compose.onNodeWithText(line).assertDoesNotExist()
        compose.onNodeWithText(s(R.string.dictation_listen_first)).assertIsDisplayed()
        compose.onNodeWithTag(ListeningTags.DICTATION_SUBMIT).assertIsNotEnabled()
        compose.onNodeWithTag(ListeningTags.dictationConditions(DictationConditions.TEST)).performClick()
        compose.onNodeWithTag(ListeningTags.DICTATION_PLAY).performClick()
        compose.onNodeWithTag(ListeningTags.DICTATION_INPUT).performTextInput("じゃあ")

        val heard = start.copy(main = DictationProgress(listens = 1))
        ui = ready(heard, input = "じゃあ友達と")
        compose.onNodeWithText(s(R.string.dictation_listens, 1)).assertIsDisplayed()
        compose.onNodeWithTag(ListeningTags.DICTATION_SUBMIT).assertIsEnabled().performClick()
        // Conditions are locked once listening started.
        compose.onNodeWithTag(ListeningTags.dictationConditions(DictationConditions.TEST)).assertIsNotEnabled()
        compose.onNodeWithText(s(R.string.dictation_conditions_locked)).assertIsDisplayed()
        assertEquals(listOf("cond:TEST", "play", "input:じゃあ", "submit"), calls)
    }

    @Test
    fun testConditions_showTheListensLeft_andNoSlowerSpeed() {
        val m = DictationMachine.start(DictationConditions.TEST, true).copy(main = DictationProgress(listens = 3))
        compose.setContent { N3SenseiTheme { DictationContent(ready(m), DictationActions()) } }
        compose.onNodeWithTag(ListeningTags.dictationConditions(DictationConditions.TEST)).assertIsSelected()
        compose.onNodeWithText(s(R.string.dictation_listens_left, 3, 3)).assertIsDisplayed()
        compose.onNodeWithText(s(R.string.dictation_no_listens_left)).assertIsDisplayed()
        compose.onNodeWithTag(ListeningTags.DICTATION_PLAY).assertIsNotEnabled()
        compose.onNodeWithTag(ListeningTags.speed(PlaybackSpeed.X0_75)).assertDoesNotExist()
    }

    @Test
    fun afterTheAnswer_theLineAndTheAnswerAreMarked_andEachErrorIsExplained() {
        val typed = "じゃあ友達を合う場所を駅前のレストランに変えます"
        val m = start.copy(main = DictationProgress(listens = 2, answer = typed))
        var next = 0
        compose.setContent { N3SenseiTheme { DictationContent(ready(m, mainAnswer = typed), DictationActions(next = { next++ })) } }
        compose.onNodeWithTag(ListeningTags.DICTATION_LINE).assertIsDisplayed()
        compose.onNodeWithText(line).assertIsDisplayed()
        compose.onNodeWithText(typed).assertIsDisplayed()
        val result = DictationChecker.check(plan.main!!.target, typed)
        assertEquals(listOf(DictationErrorType.PARTICLE, DictationErrorType.SPELLING), result.errors.map { it.type })
        compose.onNodeWithText(s(R.string.dictation_score_listening, percent(result.listeningAccuracy))).assertIsDisplayed()
        compose.onNodeWithText(s(R.string.dictation_score_note)).assertIsDisplayed()
        compose.onNodeWithTag(ListeningTags.dictationError(0)).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(s(R.string.dictation_type_particle)).assertExists()
        compose.onNodeWithText(s(R.string.dictation_ev_particle_swap)).assertExists()
        compose.onNodeWithText(s(R.string.dictation_error_compare, "と", "を")).assertExists()
        compose.onNodeWithTag(ListeningTags.dictationError(1)).performScrollTo()
        compose.onNodeWithText(s(R.string.dictation_type_spelling)).assertExists()
        compose.onNodeWithText(s(R.string.dictation_ev_homophone, "合う", "会う")).assertExists()
        compose.onNodeWithText(s(R.string.dictation_focus, "Trợ từ と và を.")).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(s(R.string.dictation_to_similar)).performScrollTo().performClick()
        assertEquals(1, next)
    }

    @Test
    fun aCorrectAnswer_saysSo() {
        val m = start.copy(main = DictationProgress(listens = 1, answer = "じゃあともだちとあうばしょをえきまえのレストランにかえます"))
        compose.setContent { N3SenseiTheme { DictationContent(ready(m, mainAnswer = m.main.answer), DictationActions()) } }
        compose.onNodeWithText(s(R.string.dictation_all_correct)).assertIsDisplayed()
        compose.onNodeWithText(s(R.string.dictation_score_listening, 100)).assertIsDisplayed()
        compose.onNodeWithText(s(R.string.dictation_errors_title)).assertDoesNotExist()
    }

    @Test
    fun theSimilarLine_thenTheSummary_withFreeReplays() {
        val mainTyped = "じゃあ友達と会う場所を駅前のレストランに変えます"
        val simTyped = "あそれは昨日夫が払ってくれるはずです"
        var ui by mutableStateOf<DictationUi>(ready(start.copy(stage = DictationStage.SIMILAR, main = DictationProgress(1, answer = mainTyped)), mainAnswer = mainTyped))
        val calls = mutableListOf<String>()
        compose.setContent {
            N3SenseiTheme { DictationContent(ui, DictationActions(playLine = { calls += it.name }, restart = { calls += "restart" }, back = { calls += "back" })) }
        }
        compose.onNodeWithText(s(R.string.dictation_stage_similar)).assertIsDisplayed()
        compose.onNodeWithText(similarLine).assertDoesNotExist()

        ui = ready(
            start.copy(stage = DictationStage.DONE, main = DictationProgress(1, answer = mainTyped), similar = DictationProgress(1, answer = simTyped)),
            mainAnswer = mainTyped, similarAnswer = simTyped,
        )
        compose.onNodeWithTag(ListeningTags.DICTATION_SUMMARY).assertIsDisplayed()
        compose.onNodeWithText(s(R.string.dictation_summary_main, 100, 100)).assertIsDisplayed()
        val sim = DictationChecker.check(plan.similar!!.target, simTyped)
        compose.onNodeWithText(s(R.string.dictation_summary_similar, percent(sim.listeningAccuracy), percent(sim.accuracy))).assertIsDisplayed()
        compose.onNodeWithTag(ListeningTags.dictationLine(DictationStage.MAIN)).performClick()
        compose.onNodeWithTag(ListeningTags.dictationLine(DictationStage.SIMILAR)).performScrollTo().performClick()
        compose.onNodeWithTag(ListeningTags.DICTATION_RESTART).performScrollTo().performClick()
        compose.onNodeWithTag(ListeningTags.DICTATION_DONE).performClick()
        assertEquals(listOf("MAIN", "SIMILAR", "restart", "back"), calls)
    }

    @Test
    fun unusableMissingAndUnsaved() {
        var ui by mutableStateOf<DictationUi>(DictationUi.Unusable("Bài x", setOf(DictationProblem.NO_AUDIO, DictationProblem.NO_SIMILAR)))
        var retries = 0
        compose.setContent { N3SenseiTheme { DictationContent(ui, DictationActions(retrySave = { retries++ })) } }
        compose.onNodeWithText(s(R.string.dictation_unusable_explained)).assertIsDisplayed()
        compose.onNodeWithText("• " + s(R.string.dictation_problem_audio)).assertIsDisplayed()
        compose.onNodeWithText("• " + s(R.string.dictation_problem_other)).assertDoesNotExist()
        ui = DictationUi.NotFound
        compose.onNodeWithText(s(R.string.dictation_not_found)).assertIsDisplayed()
        ui = ready(start, unsaved = setOf(DictationStage.MAIN))
        compose.onNodeWithTag(ListeningTags.DICTATION_UNSAVED).assertIsDisplayed()
        compose.onNodeWithText(s(R.string.listening_retry)).performClick()
        assertEquals(1, retries)
    }

    // ---- List and home ----

    @Test
    fun list_showsItemsAndFirstTryAverages_andOpensThem() {
        val stats = DictationStats(2, 3, 2, 0.8, 0.7, mapOf(DictationErrorType.PARTICLE to 2, DictationErrorType.SOUND to 1))
        val items = listOf(
            DictationEntry("dict-a", "d1", "Bài a", ListeningQuestionType.TASK_BASED, 2, true, true, 2, 0.75),
            DictationEntry("dict-a", "d3", "Bài a", ListeningQuestionType.TASK_BASED, 2, false, false, 0, null),
        )
        val opened = mutableListOf<String>()
        var state by mutableStateOf<UiState<DictationListData>>(UiState.Success(DictationListData(items, stats)))
        compose.setContent { N3SenseiTheme { DictationListContent(state, { l, i -> opened += "$l/$i" }, {}) } }
        compose.onNodeWithText(s(R.string.dictation_stats_listening, 80)).assertIsDisplayed()
        compose.onNodeWithText(s(R.string.dictation_stats_note)).assertIsDisplayed()
        compose.onNodeWithText(s(R.string.dictation_stats_errors, "${s(R.string.dictation_type_particle)} (2) · ${s(R.string.dictation_type_sound)} (1)")).assertIsDisplayed()
        compose.onNodeWithText(s(R.string.dictation_item_first, 75)).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(s(R.string.dictation_item_unusable)).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(line).assertDoesNotExist()
        compose.onNodeWithTag(ListeningTags.dictationItem("dict-a", "d1")).performScrollTo().performClick()
        compose.onNodeWithTag(ListeningTags.dictationItem("dict-a", "d3")).performScrollTo().performClick()
        assertEquals(listOf("dict-a/d1"), opened)
        state = UiState.Empty
        compose.onNodeWithText(s(R.string.dictation_list_empty)).assertIsDisplayed()
    }

    @Test
    fun home_opensDictation_whenItemsAreInstalled() {
        val noResults = ListeningResultSummary(ListeningTally.EMPTY, ListeningTally.EMPTY, ListeningTally.EMPTY, ListeningTally.EMPTY)
        val stats = DictationStats(4, 5, 4, 0.9, 0.85, emptyMap())
        val data = ListeningHomeUiState(ListeningQuestionType.entries.associateWith { 1 }, false, 0, noResults, dictation = DictationHomeInfo(5, stats))
        var opened = 0
        compose.setContent { N3SenseiTheme { ListeningHomeContent(UiState.Success(data), {}, {}, onOpenDictation = { opened++ }) } }
        compose.onNodeWithText(s(R.string.dictation_home_items, 5)).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(s(R.string.dictation_home_progress, 4, 90)).assertIsDisplayed()
        compose.scrolledToTag(ListeningTags.mode(ListeningPracticeMode.DICTATION)).assertHasClickAction().performClick()
        assertEquals(1, opened)
    }
}
