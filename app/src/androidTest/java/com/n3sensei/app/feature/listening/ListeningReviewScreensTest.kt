package com.n3sensei.app.feature.listening

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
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
import com.n3sensei.app.domain.listening.ListeningAssistance
import com.n3sensei.app.domain.listening.ListeningDifficultyReason
import com.n3sensei.app.domain.listening.ListeningImage
import com.n3sensei.app.domain.listening.ListeningLesson
import com.n3sensei.app.domain.listening.ListeningQuestionType
import com.n3sensei.app.domain.listening.ListeningSessionSummary
import com.n3sensei.app.domain.listening.player.PlaybackSpeed
import com.n3sensei.app.domain.listening.player.PlaybackState
import com.n3sensei.app.domain.listening.player.PlaybackStatus
import com.n3sensei.app.domain.listening.session.LessonProblem
import com.n3sensei.app.domain.listening.session.ListeningPlaybackPlan
import com.n3sensei.app.domain.listening.session.ListeningSessionState
import com.n3sensei.app.domain.listening.session.SessionConditions
import com.n3sensei.app.domain.listening.session.SessionPhase
import com.n3sensei.app.domain.listening.session.SlotProgress
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The answer review, the session summary and the five question types on the session screen. */
@RunWith(AndroidJUnit4::class)
class ListeningReviewScreensTest {

    @get:Rule
    val compose = createComposeRule()

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private fun s(id: Int, vararg args: Any) = context.getString(id, *args)

    private val base: ListeningLesson = SessionTestLesson.lesson("a", ListeningQuestionType.TASK_BASED)

    // Option 3 has no explanation of its own: the review must say so, not invent one.
    private val lesson: ListeningLesson = base.copy(
        questions = listOf(base.questions.first().let { q -> q.copy(options = q.options.map { if (it.id == "3") it.copy(feedbackVi = null) else it }) }),
    )

    private fun review(
        extras: ReviewExtras = ReviewExtras(
            vocabulary = listOf(
                KeyVocabulary("何時", "なんじ", "mấy giờ", "v-nanji", canSave = false),
                KeyVocabulary("明日", "あした", "ngày mai", null, canSave = true),
            ),
            grammar = listOf(KeyGrammar("〜ます", "lịch sự", "g-masu")),
        ),
        playingClipId: String? = null,
    ) = AnswerReviewUi(
        lesson = lesson, selectedOptionId = "2", correct = false, assistance = ListeningAssistance(2, 0.8f, true, 0), responseTimeMs = 6_000,
        playback = if (playingClipId != null) PlaybackState(status = PlaybackStatus.PLAYING, itemId = playingClipId, queueSize = 1, durationMs = 2_000) else PlaybackState(),
        lessonPlaying = false, playingClipId = playingClipId, chunkPracticeOn = false, hasChunkAudio = true,
        speed = PlaybackSpeed.NORMAL, extras = extras, canReport = true, playingSegment = playingClipId,
    )

    @Test
    fun answerReview_showsResultAnswersExplanationsTranscriptAndKeyPoints() {
        var ui by mutableStateOf(review())
        val calls = mutableListOf<String>()
        compose.setContent {
            N3SenseiTheme {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    AnswerReview(
                        ui,
                        ReviewActions(
                            playLesson = { calls += "lesson" }, playSegment = { calls += "seg:$it" }, practiceChunks = { calls += "chunks" },
                            setSpeed = { calls += "speed:${it.factor}" }, toggleReason = { calls += "reason:${it.name}" }, saveWord = { calls += "save:$it" },
                            openVocabulary = { calls += "vocab:$it" }, openGrammar = { calls += "grammar:$it" },
                        ),
                    )
                }
            }
        }
        val q = lesson.questions.first()
        compose.onNodeWithText(s(R.string.listening_result_wrong)).assertIsDisplayed()
        compose.onNode(hasText("2. ${q.options[1].text}") and hasAnyAncestor(hasTestTag(ListeningTags.REVIEW_CHOSEN))).assertExists()
        compose.onNode(hasText("1. ${q.options[0].text}") and hasAnyAncestor(hasTestTag(ListeningTags.REVIEW_CORRECT))).assertExists()
        compose.onNodeWithText(q.explanationVi).assertExists()
        // Each other option: its own explanation, or a plain statement that there is none.
        compose.onAllNodes(hasText("sai") and hasAnyAncestor(hasTestTag(ListeningTags.REVIEW_OTHERS))).assertCountEquals(2)
        compose.onNodeWithText(s(R.string.listening_review_no_option_explanation)).performScrollTo().assertExists()
        compose.onNodeWithText(s(R.string.listening_review_you_chose)).assertExists()

        // Transcript: speakers, evidence, translation off until switched on.
        compose.onNodeWithTag(ListeningTags.speaker(0)).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("女の人").assertExists()
        compose.onNodeWithText("男の人").assertExists()
        compose.onNodeWithTag(ListeningTags.evidence(1)).assertExists()
        compose.onNodeWithTag(ListeningTags.evidence(0)).assertDoesNotExist()
        compose.onNodeWithTag(ListeningTags.translation(0)).assertDoesNotExist()
        compose.onNodeWithTag(ListeningTags.TRANSLATION_TOGGLE).performScrollTo().performClick().assertIsOn()
        compose.onNodeWithTag(ListeningTags.translation(0)).assertExists()
        compose.onNodeWithText(lesson.utterances[1].translationVi!!).assertExists()

        // Audio: whole question, a line, a chunk, the chunk practice, the speed.
        compose.onNodeWithTag(ListeningTags.REPLAY_ALL).performScrollTo().performClick()
        compose.onNodeWithTag(ListeningTags.segment("u0")).performScrollTo().performClick()
        compose.onNodeWithTag(ListeningTags.segment("c0-0")).performScrollTo().performClick()
        compose.onNodeWithTag(ListeningTags.CHUNK_PRACTICE).performScrollTo().performClick()
        compose.onNodeWithTag(ListeningTags.speed(PlaybackSpeed.X0_75)).performScrollTo().performClick()

        // Key words and grammar: open in the app, or save an unknown word.
        compose.onNode(hasText(s(R.string.listening_review_open)) and hasAnyAncestor(hasTestTag(ListeningTags.keyWord("何時")))).performScrollTo().performClick()
        compose.onNode(hasText(s(R.string.listening_review_save_word)) and hasAnyAncestor(hasTestTag(ListeningTags.keyWord("明日")))).performScrollTo().performClick()
        compose.onNode(hasText(s(R.string.listening_review_open)) and hasAnyAncestor(hasTestTag(ListeningTags.keyGrammar("〜ます")))).performScrollTo().performClick()

        // Self-report: the learner's view, stored.
        compose.onNodeWithText(s(R.string.listening_reason_note)).performScrollTo().assertExists()
        compose.onNodeWithTag(ListeningTags.reason(ListeningDifficultyReason.SOUND_RECOGNITION)).performScrollTo().performClick()
        ui = review(extras = ui.extras.copy(reasons = setOf(ListeningDifficultyReason.SOUND_RECOGNITION), reasonsSaved = true), playingClipId = "u0")
        compose.onNodeWithTag(ListeningTags.reason(ListeningDifficultyReason.SOUND_RECOGNITION)).assertIsSelected()
        compose.onNodeWithTag(ListeningTags.REASON_SAVED).assertExists()
        // The line playing offers to pause it (and says it is playing to TalkBack).
        compose.onNode(hasText(s(R.string.listening_pause)) and hasAnyAncestor(hasTestTag(ListeningTags.utterance(0)))).assertExists()
        compose.onNodeWithTag(ListeningTags.segment("u0")).assert(androidx.compose.ui.test.SemanticsMatcher.expectValue(androidx.compose.ui.semantics.SemanticsProperties.StateDescription, s(R.string.listening_segment_playing)))

        assertEquals(
            listOf("lesson", "seg:u0", "seg:c0-0", "chunks", "speed:0.75", "vocab:v-nanji", "save:明日", "grammar:g-masu", "reason:SOUND_RECOGNITION"),
            calls,
        )
    }

    @Test
    fun answerReviewScreen_notFound() {
        var back = 0
        compose.setContent { N3SenseiTheme { ListeningAnswerReviewContent(AnswerReviewScreenUi.NotFound, ReviewActions(), { back++ }) } }
        compose.onNodeWithText(s(R.string.listening_review_not_found)).assertIsDisplayed()
        compose.onNodeWithText(s(R.string.listening_session_back)).performClick()
        assertEquals(1, back)
    }

    @Test
    fun summary_showsAccuracyCompletionHelpTimeAndReasons_andOpensAnswers() {
        val summary = ListeningSessionSummary(
            slotCount = 3, answered = 2, correct = 1, firstAttempts = 2, firstAttemptsCorrect = 1, skipped = 1, unavailable = 0,
            transcriptShown = 1, hintsUsed = 0, replayed = 2, slowed = 1, practiceMs = 95_000,
            reasonCounts = mapOf(ListeningDifficultyReason.MEMORY to 1),
        )
        val data = SessionSummaryData(
            summary, SessionConditions.PRACTICE,
            listOf(SummaryAnswer("r0", 0, "Bài a", ListeningQuestionType.TASK_BASED, true, false), SummaryAnswer("r1", 1, "Bài b", ListeningQuestionType.QUICK_RESPONSE, false, true)),
        )
        val opened = mutableListOf<String>()
        var done = 0
        compose.setContent { N3SenseiTheme { ListeningSessionSummaryContent(UiState.Success(data), {}, { opened += it }, { done++ }) } }
        compose.onNode(hasText("2/3") and hasAnyAncestor(hasTestTag(ListeningTags.SUMMARY + "_completed"))).assertExists()
        compose.onNode(hasText("50% (1/2)") and hasAnyAncestor(hasTestTag(ListeningTags.SUMMARY + "_first_accuracy"))).assertExists()
        compose.onNode(hasText("1:35") and hasAnyAncestor(hasTestTag(ListeningTags.SUMMARY + "_time"))).assertExists()
        compose.onNodeWithText(s(R.string.listening_session_skipped, 1)).assertExists()
        compose.onNode(hasText("2") and hasAnyAncestor(hasTestTag(ListeningTags.SUMMARY + "_replayed"))).performScrollTo().assertExists()
        compose.onNodeWithTag(ListeningTags.SUMMARY + "_reason_MEMORY").performScrollTo().assertExists()
        compose.onNodeWithText(s(R.string.listening_reason_note)).assertExists()
        compose.onNodeWithTag(ListeningTags.summaryAnswer("r1")).performScrollTo().performClick()
        compose.onNodeWithTag(ListeningTags.SUMMARY + "_done").performScrollTo().performClick()
        assertEquals(listOf("r1"), opened)
        assertEquals(1, done)
    }

    // ---- The five types on one screen ----

    private fun answering(type: ListeningQuestionType, conditions: SessionConditions, problems: List<LessonProblem> = emptyList()): ListeningSessionUi.Active {
        val l = SessionTestLesson.lesson("t", type).let { if (type == ListeningQuestionType.EXPRESSION) it.copy(images = listOf(ListeningImage("img", "images/x.png", "0".repeat(64), "Văn phòng"))) else it }
        val phase = if (problems.isEmpty()) SessionPhase.ANSWERING else SessionPhase.IDLE
        return ListeningSessionUi.Active(
            l, ListeningSessionState(conditions, 0, 5, phase, SlotProgress(listenCount = 1)), PlaybackState(status = PlaybackStatus.READY), null,
            plan = ListeningPlaybackPlan.of(l), problems = problems, imageUri = null,
        )
    }

    @Test
    fun everyType_rendersItsInstructionsAndOptions_andAnUnusableLessonCanBeSkipped() {
        var ui by mutableStateOf<ListeningSessionUi>(ListeningSessionUi.Loading)
        var skips = 0
        compose.setContent { N3SenseiTheme { ListeningSessionContent(ui, SessionActions(skip = { skips++ })) } }
        val instruction = mapOf(
            ListeningQuestionType.TASK_BASED to R.string.listening_instruction_task,
            ListeningQuestionType.POINT_COMPREHENSION to R.string.listening_instruction_point,
            ListeningQuestionType.SUMMARY_COMPREHENSION to R.string.listening_instruction_summary,
            ListeningQuestionType.EXPRESSION to R.string.listening_instruction_expression,
            ListeningQuestionType.QUICK_RESPONSE to R.string.listening_instruction_response,
        )
        ListeningQuestionType.entries.forEach { type ->
            // Valid lesson, test conditions.
            ui = answering(type, SessionConditions.EXAM)
            compose.onNodeWithTag(ListeningTags.SESSION_PROGRESS).assertExists()
            compose.onNodeWithTag(ListeningTags.INSTRUCTION).performClick() // the card itself is not a button
            compose.onNodeWithText(s(R.string.listening_instruction_show)).performClick()
            compose.onNodeWithText(s(instruction.getValue(type))).assertExists()
            val first = (ui as ListeningSessionUi.Active).lesson.questions.first().options.first()
            if (type.optionPresentation == com.n3sensei.app.domain.listening.OptionPresentation.PRINTED) {
                compose.onNode(hasTestTag(ListeningTags.option(first.id)) and hasText(first.text, substring = true)).performScrollTo().assertExists()
            } else {
                // Spoken options: numbers only, no text, before the answer.
                compose.onNode(hasTestTag(ListeningTags.option(first.id)) and hasText(s(R.string.listening_option_number, 1), substring = true)).performScrollTo().assertExists()
                compose.onNodeWithText(first.text, substring = true).assertDoesNotExist()
            }
            compose.onNodeWithTag(ListeningTags.option(first.id)).performScrollTo().assertExists()
            compose.onNodeWithTag(ListeningTags.option("${type.optionCount + 1}")).assertDoesNotExist()
            compose.onNodeWithTag(ListeningTags.PROMPT).assertDoesNotExist()
            compose.onNodeWithTag(ListeningTags.TRANSCRIPT).assertDoesNotExist()
            if (type == ListeningQuestionType.EXPRESSION) compose.onNodeWithTag(ListeningTags.SITUATION).performScrollTo().assertExists()

            // Broken lesson: why, and skip.
            ui = answering(type, SessionConditions.PRACTICE, listOf(LessonProblem.WRONG_OPTION_COUNT))
            compose.onNodeWithTag(ListeningTags.CONTENT_PROBLEM).performScrollTo().assertIsDisplayed()
            compose.onNodeWithText("• " + s(R.string.listening_problem_option_count)).assertExists()
            compose.onNodeWithTag(ListeningTags.PLAYER).assertDoesNotExist()
            compose.onNodeWithTag(ListeningTags.SKIP).performClick()
        }
        assertEquals(5, skips)
    }
}

