package com.n3sensei.app.feature.listening

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.n3sensei.app.R
import com.n3sensei.app.core.designsystem.theme.N3SenseiTheme
import com.n3sensei.app.core.ui.state.UiState
import com.n3sensei.app.domain.listening.AudioRange
import com.n3sensei.app.domain.listening.ChunkRelation
import com.n3sensei.app.domain.listening.ChunkTransfer
import com.n3sensei.app.domain.listening.ClauseRelation
import com.n3sensei.app.domain.listening.DrillOption
import com.n3sensei.app.domain.listening.DrillQuestion
import com.n3sensei.app.domain.listening.ListeningChunk
import com.n3sensei.app.domain.listening.ListeningChunkDrill
import com.n3sensei.app.domain.listening.ListeningLesson
import com.n3sensei.app.domain.listening.ListeningQuestionType
import com.n3sensei.app.domain.listening.ListeningResultSummary
import com.n3sensei.app.domain.listening.ListeningTally
import com.n3sensei.app.domain.listening.ListeningUtterance
import com.n3sensei.app.domain.listening.chunk.ChunkDrillMachine
import com.n3sensei.app.domain.listening.chunk.ChunkDrillPlan
import com.n3sensei.app.domain.listening.chunk.ChunkDrillState
import com.n3sensei.app.domain.listening.chunk.ChunkItem
import com.n3sensei.app.domain.listening.chunk.ChunkListeningStats
import com.n3sensei.app.domain.listening.chunk.ChunkStep
import com.n3sensei.app.domain.listening.chunk.DrillProblem
import com.n3sensei.app.domain.listening.chunk.ItemProgress
import com.n3sensei.app.domain.listening.chunk.Understanding
import com.n3sensei.app.domain.listening.player.PlaybackSpeed
import com.n3sensei.app.domain.listening.player.PlaybackState
import com.n3sensei.app.domain.listening.player.PlaybackStatus
import org.junit.Assert.assertEquals
import com.n3sensei.app.testing.scrolledToTag
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Chunk Listening screens: the five steps, hidden text until heard, the summary, the list and the home entry. */
@RunWith(AndroidJUnit4::class)
class ChunkListeningScreensTest {

    @get:Rule
    val compose = createComposeRule()

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private fun s(id: Int, vararg args: Any) = context.getString(id, *args)

    private val sentence = ListeningUtterance(
        0, "m", "この間買った洗濯機は、毛布も洗えるから、今年はうちで洗ってみようと思うんだ。", null, null, "Máy giặt mua hôm trước giặt được cả chăn, nên năm nay tôi định thử giặt ở nhà.",
        AudioRange("main", 10_000, 14_000),
        listOf(
            ListeningChunk(0, "この間買った洗濯機は", null, "cái máy giặt mua hôm trước", AudioRange("main", 10_000, 11_000)),
            ListeningChunk(1, "毛布も洗えるから", null, "vì giặt được cả chăn", AudioRange("main", 11_100, 12_000)),
            ListeningChunk(2, "今年はうちで", null, "năm nay ở nhà", AudioRange("main", 12_000, 12_800)),
            ListeningChunk(3, "洗ってみようと思うんだ", null, "định thử giặt", AudioRange("main", 12_800, 14_000)),
        ),
    )
    private val newSentence = ListeningUtterance(
        1, "f", "新しいパソコンは軽いから、来週の旅行に持って行ってみようと思う。", null, null, "Máy tính mới nhẹ nên tuần sau tôi định thử mang đi du lịch.",
        AudioRange("main", 15_000, 18_000),
        listOf(
            ListeningChunk(0, "新しいパソコンは軽いから", null, "máy tính mới nhẹ nên", AudioRange("main", 15_000, 16_200)),
            ListeningChunk(1, "来週の旅行に持って行ってみようと思う", null, "định thử mang đi du lịch", AudioRange("main", 16_200, 18_000)),
        ),
    )
    private val question = DrillQuestion(
        "check", "男の人は今年、何をしますか。", null,
        listOf(DrillOption("1", "毛布を家で洗う", "giặt chăn ở nhà"), DrillOption("2", "洗濯機を買う", "mua máy giặt")), "1", "Định thử giặt chăn ở nhà.",
    )
    private val drill = ListeningChunkDrill(
        "d1", 0, emptyList(),
        listOf(ChunkRelation(1, 3, ClauseRelation.REASON, "から: lý do dẫn tới dự định cuối câu."), ChunkRelation(0, 1, ClauseRelation.TOPIC, "Chủ đề của câu.")),
        question,
        ChunkTransfer(null, 1, "〜から、〜てみようと思う", question.copy(id = "transfer", prompt = "女の人は来週どうしますか。", options = listOf(DrillOption("1", "パソコンを持って行く", null), DrillOption("2", "パソコンを買う", null)))),
    )
    private val lesson: ListeningLesson = SessionTestLesson.lesson("chunk-a", ListeningQuestionType.TASK_BASED).copy(utterances = listOf(sentence, newSentence), chunkDrills = listOf(drill))
    private val plan = ChunkDrillPlan.of(lesson, drill)
    private val start: ChunkDrillState = ChunkDrillMachine.start(4, plan.groups, hasCheck = true, hasTransfer = true)

    private fun ready(machine: ChunkDrillState, showText: Boolean = false, showMeaning: Boolean = false, playing: String? = null, highlighted: Int? = null, counted: Boolean? = null, unsaved: Set<String> = emptySet()) =
        ChunkDrillUi.Ready(
            plan, machine, PlaybackState(status = if (playing != null) PlaybackStatus.PLAYING else PlaybackStatus.READY), playing, highlighted,
            PlaybackSpeed.NORMAL, showText, showMeaning, unsaved, counted,
        )

    private fun stateIs(v: String) = androidx.compose.ui.test.SemanticsMatcher.expectValue(androidx.compose.ui.semantics.SemanticsProperties.StateDescription, v)

    private fun heard(m: ChunkDrillState, key: String, p: ItemProgress = ItemProgress(listens = 1)) = m.copy(items = m.items + (key to p))

    @Test
    fun step1_listensFirst_thenRates_andTextAppearsOnlyAfterAListen() {
        var ui by mutableStateOf<ChunkDrillUi>(ready(start, showText = true))
        val calls = mutableListOf<String>()
        compose.setContent {
            N3SenseiTheme {
                ChunkDrillContent(ui, ChunkDrillActions(play = { calls += "play" }, rate = { calls += "rate:$it" }, setShowMeaning = { calls += "meaning:$it" }, setSpeed = { calls += "speed:${it.factor}" }))
            }
        }
        // The drill has runs and a new sentence: five steps, the first one now.
        compose.onNodeWithText(s(R.string.chunk_step_position, 1, s(R.string.chunk_step_chunks), 5)).assertIsDisplayed()
        compose.onNode(hasTestTag(ListeningTags.chunkStepPill(ChunkStep.CHUNKS))).assert(stateIs(s(R.string.chunk_stepper_current)))
        compose.onNode(hasTestTag(ListeningTags.chunkStepPill(ChunkStep.TRANSFER))).assert(stateIs(s(R.string.chunk_stepper_next)))
        compose.onNodeWithText(s(R.string.chunk_item_chunk, 1, 4)).assertIsDisplayed()
        // Not heard yet: numbers only, no text, no rating.
        compose.onNode(hasText("1") and hasTestTag(ListeningTags.chunkBox(0))).assertExists()
        compose.onNodeWithText("この間買った洗濯機は").assertDoesNotExist()
        compose.onNodeWithTag(ListeningTags.CHUNK_RATE_CLEAR).assertDoesNotExist()
        compose.onNodeWithText(s(R.string.chunk_listen_first)).assertExists()
        compose.onNodeWithTag(ListeningTags.CHUNK_PLAY).performClick()
        compose.onNodeWithTag(com.n3sensei.app.feature.listening.ui.ListeningUiTags.SPEED).performScrollTo().performClick()
        compose.onNodeWithTag(ListeningTags.speed(PlaybackSpeed.X0_75)).performClick()
        compose.onNodeWithTag(ListeningTags.CHUNK_MEANING_TOGGLE).performClick()

        // Heard, playing, highlighted: the text shows (toggle on), the meaning does not (toggle off).
        ui = ready(heard(start, ChunkItem.chunk(0)), showText = true, playing = ChunkItem.chunk(0), highlighted = 0)
        compose.onNode(hasText("この間買った洗濯機は") and hasAnyAncestor(hasTestTag(ListeningTags.CHUNK_CARD_TEXT))).assertExists()
        compose.onNode(hasText("この間買った洗濯機は") and hasTestTag(ListeningTags.chunkBox(0))).assertExists()
        compose.onNodeWithText("cái máy giặt mua hôm trước").assertDoesNotExist()
        compose.onNodeWithText("毛布も洗えるから").assertDoesNotExist()
        // Playing: the big button pauses, the chunk in the strip says it is the one playing.
        compose.onNodeWithTag(ListeningTags.CHUNK_PLAY).assert(androidx.compose.ui.test.hasContentDescription(s(R.string.listening_pause)))
        compose.onNodeWithTag(ListeningTags.chunkBox(0)).assert(stateIs(s(R.string.listening_visual_playing)))
        compose.onNodeWithTag(ListeningTags.CHUNK_RATE_UNSURE).performScrollTo().performClick()
        assertEquals(listOf("play", "speed:0.75", "meaning:true", "rate:UNSURE"), calls)
    }

    @Test
    fun lightAndDark_screenshots() {
        var dark by mutableStateOf(false)
        val m = heard(start.copy(position = 1, items = mapOf(ChunkItem.chunk(0) to ItemProgress(1, understanding = Understanding.CLEAR))), ChunkItem.chunk(1))
        var ui by mutableStateOf<ChunkDrillUi>(ready(m, showText = true, showMeaning = true, playing = ChunkItem.chunk(1), highlighted = 1))
        compose.setContent {
            N3SenseiTheme(darkTheme = dark) {
                androidx.compose.material3.Surface(color = androidx.compose.material3.MaterialTheme.colorScheme.background) { ChunkDrillContent(ui, ChunkDrillActions()) }
            }
        }
        save("chunk-light")
        dark = true
        ui = ready(heard(start.copy(step = ChunkStep.COMBINE, position = 0, items = (0..3).associate { ChunkItem.chunk(it) to ItemProgress(1, understanding = if (it == 2) Understanding.UNSURE else Understanding.CLEAR) }), ChunkItem.group(0..1)), showText = true)
        compose.waitForIdle()
        save("combine-dark")
        ui = ready(heard(start.copy(step = ChunkStep.NATURAL), ChunkItem.SENTENCE, ItemProgress(1, selectedOptionId = "2", correct = false)).copy(naturalHeard = true, showingFeedback = true), showText = true)
        compose.waitForIdle()
        save("natural-dark")
    }

    private fun save(name: String) {
        val dir = java.io.File(context.getExternalFilesDir(null), "qa/chunk").apply { mkdirs() }
        java.io.File(dir, "$name.png").outputStream().use {
            compose.onRoot().captureToImage().asAndroidBitmap().compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
        }
    }

    @Test
    fun step2_joinsNeighbours_andExplainsHowTheyRelate_afterAListen() {
        val m = start.copy(step = ChunkStep.COMBINE, position = 0, items = (0..3).associate { ChunkItem.chunk(it) to ItemProgress(1, understanding = Understanding.CLEAR) })
        var ui by mutableStateOf<ChunkDrillUi>(ready(m))
        compose.setContent { N3SenseiTheme { ChunkDrillContent(ui, ChunkDrillActions()) } }
        compose.onNodeWithText(s(R.string.chunk_item_group, 1, 2, 1, 3)).assertIsDisplayed()
        compose.onNodeWithTag(ListeningTags.chunkRelation(0, 1)).assertDoesNotExist()
        ui = ready(heard(m, ChunkItem.group(0..1)))
        compose.onNodeWithTag(ListeningTags.chunkRelation(0, 1)).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Chủ đề của câu.").assertExists()
        // The relation 2→4 is not inside the run 1–2.
        compose.onNodeWithTag(ListeningTags.chunkRelation(1, 3)).assertDoesNotExist()
    }

    @Test
    fun step3_isOptional_andRecommendedWhenAChunkWasUnclear() {
        val unclear = start.copy(step = ChunkStep.SLOW, items = mapOf(ChunkItem.chunk(1) to ItemProgress(1, understanding = Understanding.UNSURE)))
        var ui by mutableStateOf<ChunkDrillUi>(ready(unclear))
        var next = 0
        compose.setContent { N3SenseiTheme { ChunkDrillContent(ui, ChunkDrillActions(next = { next++ })) } }
        compose.onNodeWithText(s(R.string.chunk_slow_recommended)).assertIsDisplayed()
        // Only slower speeds are offered (the speed menu).
        compose.onNodeWithTag(com.n3sensei.app.feature.listening.ui.ListeningUiTags.SPEED).performScrollTo().performClick()
        compose.onNodeWithTag(ListeningTags.speed(PlaybackSpeed.X1_25)).assertDoesNotExist()
        compose.onNodeWithTag(ListeningTags.speed(PlaybackSpeed.X0_75)).assertExists()
        androidx.test.espresso.Espresso.pressBack() // close the menu
        compose.onNodeWithText(s(R.string.chunk_skip_slow)).performScrollTo().performClick()
        ui = ready(start.copy(step = ChunkStep.SLOW))
        compose.onNodeWithText(s(R.string.chunk_slow_optional)).assertIsDisplayed()
        assertEquals(1, next)
    }

    @Test
    fun step4_asksTheMeaning_onlyAfterTheNaturalSpeed_thenExplains() {
        val m = start.copy(step = ChunkStep.NATURAL)
        var ui by mutableStateOf<ChunkDrillUi>(ready(m))
        val answers = mutableListOf<String>()
        compose.setContent { N3SenseiTheme { ChunkDrillContent(ui, ChunkDrillActions(answer = { answers += it })) } }
        compose.onNodeWithTag(ListeningTags.CHUNK_QUESTION).assertDoesNotExist()
        ui = ready(heard(m, ChunkItem.SENTENCE).copy(naturalHeard = true))
        compose.onNodeWithText(question.prompt).assertIsDisplayed()
        compose.onNodeWithTag(ListeningTags.chunkOption("2")).performScrollTo().performClick()
        ui = ready(heard(m, ChunkItem.SENTENCE, ItemProgress(1, selectedOptionId = "2", correct = false)).copy(naturalHeard = true, showingFeedback = true))
        compose.onNodeWithTag(ListeningTags.CHUNK_FEEDBACK).performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag(ListeningTags.CHUNK_FEEDBACK).assert(hasText(s(R.string.listening_result_wrong)))
        // The chosen option says it in words too; the right one is marked.
        compose.onNodeWithTag(ListeningTags.chunkOption("2")).assert(stateIs(s(R.string.listening_result_wrong)))
        compose.onNodeWithTag(ListeningTags.chunkOption("1")).assert(stateIs(s(R.string.listening_correct_answer)))
        compose.onNodeWithText(question.explanationVi).assertExists()
        compose.onNodeWithText("giặt chăn ở nhà").assertExists()
        compose.onNodeWithText(s(R.string.chunk_to_transfer)).performScrollTo().assertIsDisplayed()
        assertEquals(listOf("2"), answers)
    }

    @Test
    fun step5_keepsTheNewSentenceHidden_untilAnswered() {
        val m = start.copy(step = ChunkStep.TRANSFER)
        var ui by mutableStateOf<ChunkDrillUi>(ready(heard(m, ChunkItem.TRANSFER), showText = true, showMeaning = true))
        compose.setContent { N3SenseiTheme { ChunkDrillContent(ui, ChunkDrillActions()) } }
        compose.onNodeWithText(s(R.string.chunk_transfer_hidden)).assertIsDisplayed()
        compose.onNodeWithText("女の人は来週どうしますか。").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(newSentence.text).assertDoesNotExist()
        compose.onNodeWithText(newSentence.translationVi!!).assertDoesNotExist()
        compose.onNodeWithTag(ListeningTags.chunkBox(0)).assertDoesNotExist()

        ui = ready(heard(m, ChunkItem.TRANSFER, ItemProgress(1, selectedOptionId = "1", correct = true)).copy(showingFeedback = true))
        compose.onNodeWithTag(ListeningTags.CHUNK_TRANSCRIPT).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(newSentence.text).assertExists()
        compose.onNodeWithText(s(R.string.chunk_transfer_structure, "〜から、〜てみようと思う")).assertExists()
        compose.onNodeWithText(s(R.string.chunk_to_summary)).performScrollTo().assertIsDisplayed()
    }

    @Test
    fun done_summarisesTheRun_saysWhatCounts_andReplaysFreely() {
        val items = (0..3).associate { ChunkItem.chunk(it) to ItemProgress(listens = 2, understanding = if (it == 1) Understanding.UNSURE else Understanding.CLEAR) } +
            plan.groups.associate { ChunkItem.group(it) to ItemProgress(1, understanding = Understanding.CLEAR) } +
            mapOf(ChunkItem.SENTENCE to ItemProgress(3, slowestSpeed = 0.75f, selectedOptionId = "1", correct = true), ChunkItem.TRANSFER to ItemProgress(1, selectedOptionId = "1", correct = true))
        val m = start.copy(step = ChunkStep.DONE, items = items)
        val calls = mutableListOf<String>()
        compose.setContent {
            N3SenseiTheme { ChunkDrillContent(ready(m, counted = false), ChunkDrillActions(playFree = { calls += it }, restart = { calls += "restart" }, back = { calls += "back" })) }
        }
        compose.onNodeWithText(s(R.string.chunk_summary_chunks, 3, 4)).assertIsDisplayed()
        compose.onNodeWithText(s(R.string.chunk_summary_groups, 3, 3)).assertIsDisplayed()
        compose.onNodeWithText(s(R.string.chunk_summary_check_right)).assertIsDisplayed()
        compose.onNodeWithTag(ListeningTags.CHUNK_TRANSFER_RESULT).assertIsDisplayed()
        compose.onNodeWithTag(ListeningTags.CHUNK_NOT_COUNTED).assertIsDisplayed()
        compose.onNodeWithText(s(R.string.chunk_summary_listens, 4 * 2 + 3 + 3 + 1)).assertExists()
        compose.onNodeWithText(s(R.string.chunk_summary_speed, "0.75x")).assertExists()
        // The sentence and its relations, free to replay.
        compose.onNodeWithText(sentence.text).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("から: lý do dẫn tới dự định cuối câu.").performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag(ListeningTags.chunkFree(ChunkItem.SENTENCE)).performScrollTo().performClick()
        compose.onNodeWithTag(ListeningTags.chunkFree(ChunkItem.group(1..2))).performScrollTo().performClick()
        compose.onNodeWithText("今年はうちで").performScrollTo().performClick()
        compose.onNodeWithTag(ListeningTags.CHUNK_RESTART).performScrollTo().performClick()
        compose.onNodeWithTag(ListeningTags.CHUNK_DONE).performClick()
        assertEquals(listOf(ChunkItem.SENTENCE, "group/1-2", "chunk/2", "restart", "back"), calls)
    }

    @Test
    fun unusableAndMissingDrills_andUnsavedResults() {
        var ui by mutableStateOf<ChunkDrillUi>(ChunkDrillUi.Unusable("Bài x", setOf(DrillProblem.CHUNK_WITHOUT_AUDIO, DrillProblem.BAD_GROUP)))
        var retries = 0
        compose.setContent { N3SenseiTheme { ChunkDrillContent(ui, ChunkDrillActions(retrySave = { retries++ })) } }
        compose.onNodeWithText(s(R.string.chunk_drill_unusable_explained)).assertIsDisplayed()
        compose.onNodeWithText("• " + s(R.string.chunk_problem_chunk_audio)).assertIsDisplayed()
        compose.onNodeWithText("• " + s(R.string.chunk_problem_other)).assertDoesNotExist()
        ui = ChunkDrillUi.NotFound
        compose.onNodeWithText(s(R.string.chunk_drill_not_found)).assertIsDisplayed()
        ui = ready(start, unsaved = setOf("chunk/0"))
        compose.onNodeWithTag(ListeningTags.CHUNK_UNSAVED).assertIsDisplayed()
        compose.onNodeWithText(s(R.string.listening_retry)).performClick()
        assertEquals(1, retries)
    }

    @Test
    fun helpToggles_reflectTheirState() {
        compose.setContent { N3SenseiTheme { ChunkDrillContent(ready(start, showText = true), ChunkDrillActions()) } }
        compose.onNodeWithTag(ListeningTags.CHUNK_TEXT_TOGGLE).assertIsOn()
        compose.onNodeWithText(s(R.string.chunk_help_note)).assertIsDisplayed()
    }

    // ---- List and home ----

    @Test
    fun list_showsDrillsAndWhatCounts_andOpensThem() {
        val stats = ChunkListeningStats(1, ListeningTally(4, 3), ListeningTally(3, 3), ListeningTally(1, 1), 2, 1.5, 1)
        val entries = listOf(
            ChunkDrillEntry("chunk-a", "d1", "Bài a", ListeningQuestionType.TASK_BASED, 3, 4, true, true, 1, true),
            ChunkDrillEntry("chunk-b", "d1", "Bài b", ListeningQuestionType.POINT_COMPREHENSION, 2, 3, false, true, 0, null),
            ChunkDrillEntry("chunk-c", "d1", "Bài c", ListeningQuestionType.TASK_BASED, 2, 0, false, false, 0, null),
        )
        val opened = mutableListOf<String>()
        var state by mutableStateOf<UiState<ChunkListeningListData>>(UiState.Success(ChunkListeningListData(entries, stats)))
        compose.setContent { N3SenseiTheme { ChunkListeningListContent(state, { l, d -> opened += "$l/$d" }, {}) } }
        // The new-sentence figure is a tile: its label and its value, only from counted answers.
        compose.onNodeWithText(s(R.string.chunk_stat_new_sentences)).assertIsDisplayed()
        compose.onNode(androidx.compose.ui.test.hasText("1/1") and androidx.compose.ui.test.hasAnyAncestor(androidx.compose.ui.test.hasTestTag(ListeningTags.CHUNK_STATS)), useUnmergedTree = true).assertExists()
        compose.onNodeWithText(s(R.string.chunk_stats_not_counted, 2)).assertIsDisplayed()
        compose.onNodeWithText(s(R.string.chunk_stats_self_rated_note)).assertIsDisplayed()
        compose.onNodeWithText(s(R.string.chunk_drill_done, 1)).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(s(R.string.chunk_drill_no_transfer)).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(s(R.string.chunk_drill_unusable)).performScrollTo().assertIsDisplayed()
        // No sentence text in the list: listening first.
        compose.onNodeWithText(sentence.text).assertDoesNotExist()
        compose.onNodeWithTag(ListeningTags.chunkDrill("chunk-a", "d1")).performScrollTo().performClick()
        compose.onNodeWithTag(ListeningTags.chunkDrill("chunk-c", "d1")).performScrollTo().performClick()
        assertEquals(listOf("chunk-a/d1"), opened)
        state = UiState.Empty
        compose.onNodeWithText(s(R.string.chunk_list_empty)).assertIsDisplayed()
    }

    @Test
    fun home_opensChunkListening_whenDrillsAreInstalled() {
        val noResults = ListeningResultSummary(ListeningTally.EMPTY, ListeningTally.EMPTY, ListeningTally.EMPTY, ListeningTally.EMPTY)
        val stats = ChunkListeningStats(2, ListeningTally(8, 6), ListeningTally(6, 5), ListeningTally(2, 1), 0, 1.4, 0)
        val data = ListeningHomeUiState(ListeningQuestionType.entries.associateWith { 1 }, false, 0, noResults, chunk = ChunkHomeInfo(3, stats))
        var opened = 0
        compose.setContent { N3SenseiTheme { ListeningHomeContent(UiState.Success(data), {}, {}, onOpenChunk = { opened++ }) } }
        compose.onNodeWithText(s(R.string.chunk_home_drills, 3)).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(s(R.string.chunk_home_progress, 2, 1, 2)).assertIsDisplayed()
        compose.scrolledToTag(ListeningTags.mode(ListeningPracticeMode.CHUNK)).assertHasClickAction().performClick()
        assertEquals(1, opened)
    }
}
