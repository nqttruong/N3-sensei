package com.n3sensei.app.feature.listening

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.n3sensei.app.R
import com.n3sensei.app.core.designsystem.theme.N3SenseiTheme
import com.n3sensei.app.core.ui.state.UiState
import com.n3sensei.app.domain.listening.ListeningAnswer
import com.n3sensei.app.domain.listening.ListeningAssistance
import com.n3sensei.app.domain.listening.ListeningAttempt
import com.n3sensei.app.domain.listening.ListeningMode
import com.n3sensei.app.domain.listening.ListeningQuestionType
import com.n3sensei.app.domain.listening.ListeningResultSummary
import com.n3sensei.app.domain.listening.ListeningSkill
import com.n3sensei.app.domain.listening.ListeningTally
import com.n3sensei.app.domain.listening.recommend.DailyListeningPlan
import com.n3sensei.app.domain.listening.recommend.ListeningPlanSettings
import com.n3sensei.app.domain.listening.recommend.PlanBlock
import com.n3sensei.app.domain.listening.recommend.PlanItem
import com.n3sensei.app.domain.listening.recommend.PracticeItem
import com.n3sensei.app.domain.listening.recommend.PracticeKind
import com.n3sensei.app.domain.listening.recommend.Reason
import com.n3sensei.app.domain.listening.recommend.ReasonCode
import com.n3sensei.app.domain.listening.skill.EmaSkillModel
import com.n3sensei.app.domain.listening.skill.SkillProfile
import com.n3sensei.app.domain.listening.skill.SkillState
import com.n3sensei.app.testing.scrolledToTag
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

/** The Progress tab and the history: no data, a little, many sessions, both themes. */
@RunWith(AndroidJUnit4::class)
class ListeningProgressScreensTest {

    @get:Rule
    val compose = createComposeRule()

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private fun s(id: Int, vararg args: Any) = context.getString(id, *args)
    private val zone = ZoneOffset.UTC
    private val today = LocalDate.of(2026, 12, 16)

    private val emptyResults = ListeningResultSummary(ListeningTally.EMPTY, ListeningTally.EMPTY, ListeningTally.EMPTY, ListeningTally.EMPTY)
    private val noSkills = SkillProfile(EmaSkillModel.VERSION, emptyMap(), emptyList(), 0)
    // One skill with enough evidence; the others have too little or none.
    private val someSkills = SkillProfile(
        EmaSkillModel.VERSION,
        mapOf(
            ListeningSkill.VOCABULARY_RECOGNITION to SkillState(ListeningSkill.VOCABULARY_RECOGNITION, 0.7, evidence = 9.0, observations = 12, firstAttempts = 10, firstCorrect = 7),
            ListeningSkill.PROCESSING_SPEED to SkillState(ListeningSkill.PROCESSING_SPEED, 0.9, evidence = 0.5, observations = 1),
        ),
        emptyList(), 13,
    )

    private fun home(skills: SkillProfile, plan: PlanUi? = null, attempts: Int = 0) =
        ListeningHomeUiState(ListeningQuestionType.entries.associateWith { 2 }, false, attempts, emptyResults, skills = skills, plan = plan)

    private var n = 0
    private fun attempt(at: String, sessionId: String? = null, mode: ListeningMode = ListeningMode.EXAM, correct: Boolean? = true, lessonId: String = "a") = ListeningAttempt(
        ListeningAnswer(
            "r${n++}", sessionId, sessionId?.let { n }, lessonId, "q", null, 1, "h", ListeningQuestionType.TASK_BASED, mode, "1", null, correct,
            1.0, ListeningAssistance.NONE, 5_000, Instant.parse(at).minusSeconds(90), Instant.parse(at), 90_000,
        ),
        1,
    )

    private fun stats(period: ProgressPeriod, vararg attempts: ListeningAttempt) = ListeningProgressStats.of(attempts.toList(), period, today, zone)

    @Test
    fun noData_saysSo_everySkillIsInsufficient_andNothingIsZeroScored() {
        compose.setContent {
            N3SenseiTheme {
                ListeningHomeContent(
                    UiState.Success(home(noSkills)), {}, {}, initialTab = ListeningHomeTab.PROGRESS,
                    progress = ProgressUi(UiState.Success(stats(ProgressPeriod.WEEK)), ProgressPeriod.WEEK, {}, {}),
                    onOpenHistory = {},
                )
            }
        }
        compose.scrolledToTag(ListeningTags.PROGRESS_EMPTY)
        compose.onNode(hasText(s(R.string.progress_empty_period)) and hasAnyAncestor(hasTestTag(ListeningTags.PROGRESS))).assertExists()
        compose.onNodeWithTag(ListeningTags.PROGRESS + "_accuracy").assertDoesNotExist()
        compose.scrolledToTag(ListeningTags.PROGRESS_CHART_EMPTY)
        compose.onNodeWithTag(ListeningTags.PROGRESS_CHART_BARS).assertDoesNotExist()
        ListeningSkill.entries.forEach { skill ->
            compose.scrolledToTag(ListeningTags.skillBand(skill))
            compose.onNode(hasText(s(R.string.skill_band_insufficient)) and hasAnyAncestor(hasTestTag(ListeningTags.skillBand(skill))), useUnmergedTree = true).assertExists()
        }
        compose.onNodeWithTag(ListeningTags.PROGRESS_TIPS).assertDoesNotExist()
        compose.scrolledToTag(ListeningTags.PROGRESS_HISTORY_OPEN)
    }

    @Test
    fun someData_realNumbers_chart_periods_tips_andTheWayToHistory() {
        val week = stats(
            ProgressPeriod.WEEK,
            attempt("2026-12-15T09:00:00Z", sessionId = "s1"),
            attempt("2026-12-16T09:00:00Z", sessionId = "s1", correct = false, lessonId = "b"),
        )
        var period by mutableStateOf(ProgressPeriod.WEEK)
        val plan = DailyListeningPlan(
            today, 10,
            listOf(
                PlanItem(PlanBlock.entries.first(), PracticeItem(PracticeKind.LESSON, "a"), 3, listOf(Reason(ReasonCode.WEAK_SKILL, skill = ListeningSkill.PROCESSING_SPEED))),
                PlanItem(PlanBlock.entries.first(), PracticeItem(PracticeKind.LESSON, "b"), 3, listOf(Reason(ReasonCode.NEW_CONTENT)), done = true),
            ),
            emptyList(), "rec-1", 2, Instant.parse("2026-12-16T00:00:00Z"),
        )
        val calls = mutableListOf<String>()
        compose.setContent {
            N3SenseiTheme {
                ListeningHomeContent(
                    UiState.Success(home(someSkills, PlanUi(plan, mapOf("a" to "Bài a"), emptyList(), ListeningPlanSettings(10)), attempts = 2)), {}, {},
                    initialTab = ListeningHomeTab.PROGRESS,
                    planActions = PlanActions(onOpen = { calls += "plan:${it.item.lessonId}" }),
                    progress = ProgressUi(UiState.Success(week), period, { period = it; calls += "period:${it.name}" }, {}),
                    onOpenHistory = { calls += "history" },
                    onOpenProfile = { calls += "profile" },
                )
            }
        }
        compose.scrolledToTag(ListeningTags.progressPeriod(ProgressPeriod.WEEK)).assertIsSelected()
        compose.onNode(hasText("3 phút") and hasAnyAncestor(hasTestTag(ListeningTags.PROGRESS + "_time"))).assertExists()
        compose.onNode(hasText("2") and hasAnyAncestor(hasTestTag(ListeningTags.PROGRESS + "_lessons"))).assertExists()
        compose.onNode(hasText("50%") and hasAnyAncestor(hasTestTag(ListeningTags.PROGRESS + "_accuracy"))).assertExists()
        compose.onNode(hasText(s(R.string.progress_accuracy_detail, 1, 2)) and hasAnyAncestor(hasTestTag(ListeningTags.PROGRESS + "_accuracy"))).assertExists()
        compose.scrolledToTag(ListeningTags.PROGRESS_CHART_BARS)
        compose.onNodeWithTag(ListeningTags.PROGRESS_CHART_EMPTY).assertDoesNotExist()
        // The skill with evidence shows its band; the one with one answer is "not enough data" (no score shown).
        compose.scrolledToTag(ListeningTags.skillBand(ListeningSkill.VOCABULARY_RECOGNITION))
        compose.onNode(hasText(s(R.string.skill_band_solid)) and hasAnyAncestor(hasTestTag(ListeningTags.skillBand(ListeningSkill.VOCABULARY_RECOGNITION))), useUnmergedTree = true).assertExists()
        compose.onNode(hasText(s(R.string.skill_band_insufficient)) and hasAnyAncestor(hasTestTag(ListeningTags.skillBand(ListeningSkill.PROCESSING_SPEED))), useUnmergedTree = true).assertExists()
        // Tips: the plan's items not done yet, with their reasons.
        compose.scrolledToTag(ListeningTags.progressTip(0))
        compose.onNodeWithTag(ListeningTags.progressTip(1)).assertDoesNotExist()
        compose.onNode(hasText(s(R.string.plan_open)) and hasAnyAncestor(hasTestTag(ListeningTags.progressTip(0)))).performClick()
        compose.scrolledToTag(ListeningTags.PROGRESS_HISTORY_OPEN).performClick()
        compose.scrolledToTag(ListeningTags.progressPeriod(ProgressPeriod.ALL)).performClick()
        compose.scrolledToTag(ListeningTags.progressPeriod(ProgressPeriod.ALL)).assertIsSelected()
        assertEquals(listOf("plan:a", "history", "period:ALL"), calls)
    }

    @Test
    fun history_empty_saysSo() {
        compose.setContent { N3SenseiTheme { ListeningHistoryContent(UiState.Success(emptyList()), {}, {}, {}, zone = zone, today = today) } }
        compose.onNodeWithTag(ListeningTags.HISTORY_EMPTY).assertExists()
        compose.onNodeWithTag(ListeningTags.HISTORY_LIST).assertDoesNotExist()
    }

    @Test
    fun history_groupsByDay_opensSummariesAndReviews_andNotTheRest() {
        val days = ListeningHistory.days(
            listOf(
                attempt("2026-12-15T09:00:00Z", sessionId = "s1"),
                attempt("2026-12-15T09:02:00Z", sessionId = "s1", correct = false),
                attempt("2026-12-16T08:00:00Z", mode = ListeningMode.CHUNK, correct = null),
                attempt("2026-12-16T10:00:00Z"),
            ),
            mapOf("a" to "Bài a"), zone,
        )
        val opened = mutableListOf<String>()
        compose.setContent { N3SenseiTheme { ListeningHistoryContent(UiState.Success(days), {}, { opened += "session:$it" }, { opened += "answer:$it" }, zone = zone, today = today) } }
        compose.onNode(hasText(s(R.string.history_today)) and hasAnyAncestor(hasTestTag(ListeningTags.historyDay(today)))).assertExists()
        compose.onNode(hasText(s(R.string.history_yesterday)) and hasAnyAncestor(hasTestTag(ListeningTags.historyDay(today.minusDays(1))))).assertExists()
        val session = days[1].entries.single()
        val chunk = days[0].entries.first { it.mode == ListeningMode.CHUNK }
        val single = days[0].entries.first { it.mode == ListeningMode.EXAM }
        compose.onNode(hasText(s(R.string.history_result, 1, 2, 50)) and hasAnyAncestor(hasTestTag(ListeningTags.historyEntry(session.key))), useUnmergedTree = true).assertExists()
        compose.onNode(hasText(s(R.string.history_no_grade)) and hasAnyAncestor(hasTestTag(ListeningTags.historyEntry(chunk.key))), useUnmergedTree = true).assertExists()
        compose.onNodeWithTag(ListeningTags.historyEntry(chunk.key)).assertHasNoClickAction()
        compose.onNodeWithTag(ListeningTags.historyEntry(single.key)).assertHasClickAction().performClick()
        compose.onNodeWithTag(ListeningTags.HISTORY_LIST).performScrollToNode(hasTestTag(ListeningTags.historyEntry(session.key)))
        compose.onNodeWithTag(ListeningTags.historyEntry(session.key)).performClick()
        assertEquals(listOf("answer:${single.reviewRequestId}", "session:s1"), opened)
    }

    @Test
    fun history_ofManySessions_scrollsToTheOldest() {
        val attempts = (0 until 400).map { i -> attempt(Instant.parse("2026-12-16T09:00:00Z").minusSeconds(i * 3_600L * 5).toString(), sessionId = "s$i") }
        val days = ListeningHistory.days(attempts, emptyMap(), zone)
        compose.setContent { N3SenseiTheme { ListeningHistoryContent(UiState.Success(days), {}, {}, {}, zone = zone, today = today) } }
        val oldest = days.last()
        compose.onNodeWithTag(ListeningTags.HISTORY_LIST).performScrollToNode(hasTestTag(ListeningTags.historyEntry(oldest.entries.last().key)))
        compose.onNodeWithTag(ListeningTags.historyEntry(oldest.entries.last().key)).assertExists()
        compose.onNodeWithTag(ListeningTags.historyDay(oldest.date)).assertExists()
    }

    @Test
    fun lightAndDark_screenshots() {
        var dark by mutableStateOf(false)
        var history by mutableStateOf(false)
        val week = stats(
            ProgressPeriod.WEEK,
            attempt("2026-12-11T09:00:00Z", sessionId = "s0"), attempt("2026-12-13T09:00:00Z", sessionId = "s1"),
            attempt("2026-12-13T09:10:00Z", sessionId = "s1", correct = false), attempt("2026-12-16T09:00:00Z", mode = ListeningMode.DICTATION, correct = false),
        )
        val days = ListeningHistory.days(
            listOf(
                attempt("2026-12-15T09:00:00Z", sessionId = "s1"), attempt("2026-12-15T09:02:00Z", sessionId = "s1", correct = false),
                attempt("2026-12-16T08:00:00Z", mode = ListeningMode.CHUNK, correct = null), attempt("2026-12-16T10:00:00Z"),
                attempt("2026-12-10T10:00:00Z", mode = ListeningMode.QUICK_RESPONSE, sessionId = "q1"),
            ),
            mapOf("a" to "Bài a"), zone,
        )
        compose.setContent {
            N3SenseiTheme(darkTheme = dark) {
                androidx.compose.material3.Surface(color = androidx.compose.material3.MaterialTheme.colorScheme.background) {
                    if (history) {
                        ListeningHistoryContent(UiState.Success(days), {}, {}, {}, zone = zone, today = today)
                    } else {
                        ListeningHomeContent(
                            UiState.Success(home(someSkills, attempts = 4)), {}, {}, initialTab = ListeningHomeTab.PROGRESS,
                            progress = ProgressUi(UiState.Success(week), ProgressPeriod.WEEK, {}, {}), onOpenHistory = {},
                        )
                    }
                }
            }
        }
        save("progress-light")
        dark = true
        compose.waitForIdle()
        save("progress-dark")
        compose.scrolledToTag(ListeningTags.skillBand(ListeningSkill.REDUCED_SPEECH_RECOGNITION))
        save("progress-skills-dark")
        history = true
        compose.waitForIdle()
        save("history-dark")
        dark = false
        compose.waitForIdle()
        save("history-light")
    }

    private fun save(name: String) {
        val dir = java.io.File(context.getExternalFilesDir(null), "qa/progress").apply { mkdirs() }
        java.io.File(dir, "$name.png").outputStream().use {
            compose.onRoot().captureToImage().asAndroidBitmap().compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
        }
    }
}
