package com.n3sensei.app.feature.listening

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.foundation.verticalScroll
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.n3sensei.app.R
import com.n3sensei.app.core.designsystem.theme.N3SenseiTheme
import com.n3sensei.app.core.ui.state.UiState
import com.n3sensei.app.domain.listening.ListeningMode
import com.n3sensei.app.domain.listening.ListeningQuestionType
import com.n3sensei.app.domain.listening.ListeningSkill
import com.n3sensei.app.domain.listening.diagnosis.ListeningHypothesis
import com.n3sensei.app.domain.listening.recommend.ContentGap
import com.n3sensei.app.domain.listening.recommend.ContentGapReport
import com.n3sensei.app.domain.listening.recommend.DailyListeningPlan
import com.n3sensei.app.domain.listening.recommend.GapKind
import com.n3sensei.app.domain.listening.recommend.ListeningPlanSettings
import com.n3sensei.app.domain.listening.recommend.PlanBlock
import com.n3sensei.app.domain.listening.recommend.PlanItem
import com.n3sensei.app.domain.listening.recommend.PracticeItem
import com.n3sensei.app.domain.listening.recommend.PracticeKind
import com.n3sensei.app.domain.listening.recommend.Reason
import com.n3sensei.app.domain.listening.recommend.ReasonCode
import com.n3sensei.app.domain.listening.skill.SkillEvidence
import com.n3sensei.app.domain.listening.skill.SkillProfile
import com.n3sensei.app.domain.listening.skill.SkillTrackingEngine
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Instant
import java.time.LocalDate

@RunWith(AndroidJUnit4::class)
class ListeningPlanScreensTest {

    @get:Rule
    val compose = createComposeRule()

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private fun s(id: Int, vararg args: Any) = context.getString(id, *args)

    private val check = PlanItem(PlanBlock.DIAGNOSTIC, PracticeItem(PracticeKind.DICTATION, "l1", "x1"), 2, listOf(Reason(ReasonCode.CHECK_HYPOTHESIS, hypothesis = ListeningHypothesis.SOUND_RECOGNITION)), done = true)
    private val focus = PlanItem(
        PlanBlock.FOCUS, PracticeItem(PracticeKind.CHUNK_DRILL, "l2", "d1"), 4,
        listOf(Reason(ReasonCode.WEAK_SKILL, skill = ListeningSkill.LONG_SENTENCE_COMPREHENSION), Reason(ReasonCode.DIFFICULTY_FIT, number = 3)),
    )
    private val transfer = PlanItem(PlanBlock.TRANSFER, PracticeItem(PracticeKind.LESSON, "l3", exam = true), 2, listOf(Reason(ReasonCode.SIMILAR_STRUCTURE, text = "てしまう")), substitute = false)
    private val plan = DailyListeningPlan(LocalDate.of(2026, 12, 11), 10, listOf(check, focus, transfer), emptyList(), "rec-1", 3, Instant.EPOCH)
    private val titles = mapOf("l1" to "Ngân hàng", "l2" to "Ở nhà", "l3" to "Ở trường")

    @Test
    fun thePlan_showsBlocks_plainReasons_progress_andOpensTheNextItem() {
        val opened = mutableListOf<PlanItem>()
        var minutes = 0
        compose.setContent {
            N3SenseiTheme {
                // In a scrolling column, as on the Listening home (the card is taller than the screen at a large font).
                androidx.compose.foundation.layout.Column(androidx.compose.ui.Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState())) {
                    DailyPlanCard(PlanUi(plan, titles, listOf("health", "news"), ListeningPlanSettings(10)), PlanActions(onMinutes = { minutes = it }, onOpen = { opened += it }))
                }
            }
        }
        compose.onNodeWithText(s(R.string.plan_title)).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(s(R.string.plan_total, 1, 3, 8)).performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag(PlanTags.done(0)).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("• " + s(R.string.plan_reason_check, s(R.string.diag_h_sound))).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("• " + s(R.string.plan_reason_weak, s(R.string.skill_long_sentence))).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("• " + s(R.string.plan_reason_structure, "てしまう")).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(s(R.string.plan_kind_lesson_exam, "Ở trường")).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(s(R.string.plan_continue)).performScrollTo().performClick()
        assertEquals(listOf(focus), opened)
        compose.onNodeWithTag(PlanTags.minutes(20)).performScrollTo().performClick()
        assertEquals(20, minutes)
        compose.onNodeWithTag(PlanTags.TOPICS).performScrollTo().performClick()
        compose.onNodeWithTag(PlanTags.topic("news")).performScrollTo().assertIsDisplayed()
        // A known topic id is shown by its name, as in the lesson list; an unknown one as written.
        compose.onNodeWithText(s(R.string.listening_topic_health)).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("news").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun aFinishedPlan_saysSo() {
        compose.setContent { N3SenseiTheme { DailyPlanCard(PlanUi(plan.copy(items = plan.items.map { it.copy(done = true) }), titles, emptyList(), ListeningPlanSettings(10)), PlanActions()) } }
        compose.onNodeWithTag(PlanTags.COMPLETE).assertIsDisplayed()
        compose.onAllNodes(hasTestTag(PlanTags.START)).assertCountEquals(0)
    }

    @Test
    fun theHome_showsThePlan_whenLessonsAreInstalled() {
        val data = ListeningHomeUiState(ListeningQuestionType.entries.associateWith { 2 }, false, 0, com.n3sensei.app.domain.listening.ListeningResultSummary(com.n3sensei.app.domain.listening.ListeningTally.EMPTY, com.n3sensei.app.domain.listening.ListeningTally.EMPTY, com.n3sensei.app.domain.listening.ListeningTally.EMPTY, com.n3sensei.app.domain.listening.ListeningTally.EMPTY), plan = PlanUi(plan, titles, emptyList(), ListeningPlanSettings(10)))
        val opened = mutableListOf<PlanItem>()
        compose.setContent { N3SenseiTheme { ListeningHomeContent(UiState.Success(data), {}, {}, planActions = PlanActions(onOpen = { opened += it })) } }
        compose.onNodeWithTag(PlanTags.CARD).assertIsDisplayed()
        // "Luyện nghe cá nhân hóa" is the plan: it says how many are left and opens the next one.
        val row = ListeningTags.mode(ListeningPracticeMode.PERSONALIZED)
        compose.onNode(hasText(s(R.string.personal_home_left, 2)) and hasAnyAncestor(hasTestTag(row)), useUnmergedTree = true).assertExists()
        compose.onNodeWithTag(row).performScrollTo().performClick()
        assertEquals(listOf(focus), opened)
    }

    @Test
    fun aFinishedPlan_leavesThePersonalizedRow_withoutAnAction() {
        val done = plan.copy(items = plan.items.map { it.copy(done = true) })
        val data = ListeningHomeUiState(ListeningQuestionType.entries.associateWith { 2 }, false, 0, com.n3sensei.app.domain.listening.ListeningResultSummary(com.n3sensei.app.domain.listening.ListeningTally.EMPTY, com.n3sensei.app.domain.listening.ListeningTally.EMPTY, com.n3sensei.app.domain.listening.ListeningTally.EMPTY, com.n3sensei.app.domain.listening.ListeningTally.EMPTY), plan = PlanUi(done, titles, emptyList(), ListeningPlanSettings(10)))
        compose.setContent { N3SenseiTheme { ListeningHomeContent(UiState.Success(data), {}, {}) } }
        val row = ListeningTags.mode(ListeningPracticeMode.PERSONALIZED)
        compose.onNodeWithTag(row).performScrollTo().assertHasNoClickAction()
        compose.onNode(hasText(s(R.string.personal_home_done)) and hasAnyAncestor(hasTestTag(row)), useUnmergedTree = true).assertExists()
    }

    @Test
    fun theSkillProfile_showsRealDataOnly_weeklyProgress_andTheGapExport() {
        val e = SkillEvidence("r", "i", Instant.parse("2026-12-01T10:00:00Z"), ListeningMode.EXAM, ListeningQuestionType.TASK_BASED, 3, setOf(ListeningSkill.INFORMATION_RETENTION), emptySet(), 1.0)
        val profile: SkillProfile = SkillTrackingEngine().replay((0 until 4).map { e.copy(requestId = "r$it", itemKey = "i$it", at = e.at.plusSeconds(it * 60L)) })
        val gaps = ContentGapReport(Instant.EPOCH, "rec-1", listOf(ContentGapReport.Entry(ContentGap(GapKind.NO_ITEM_FOR_SKILL, skill = ListeningSkill.MAIN_IDEA_COMPREHENSION), 2, LocalDate.of(2026, 12, 10))))
        var exported: ContentGapReport? = null
        compose.setContent { N3SenseiTheme { ListeningSkillProfileContent(UiState.Success(SkillProfileUi(profile, gaps)), {}, onExport = { exported = it }) } }
        val retention = ListeningSkill.INFORMATION_RETENTION
        compose.onNodeWithTag(ProfileTags.skill(retention)).performScrollTo()
        compose.onNodeWithText(s(R.string.profile_first_try, 4, 4)).performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag(ProfileTags.trend(retention)).performScrollTo().assertIsDisplayed()
        val week = com.n3sensei.app.domain.listening.skill.SkillProgress.weeks(profile, retention).single()
        compose.onNodeWithText(
            s(R.string.profile_week, week.weekStart.format(java.time.format.DateTimeFormatter.ofPattern("dd/MM")), 4, s(bandRes(week.bandAtEnd))),
        ).performScrollTo().assertIsDisplayed()
        // A skill without answers says so: nothing invented.
        compose.onNodeWithTag(ProfileTags.skill(ListeningSkill.MAIN_IDEA_COMPREHENSION)).performScrollTo()
        compose.onNode(hasText(s(R.string.profile_no_answers)) and hasAnyAncestor(hasTestTag(ProfileTags.skill(ListeningSkill.MAIN_IDEA_COMPREHENSION)))).assertIsDisplayed()
        compose.onNodeWithText(s(R.string.profile_gaps_count, 1)).performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag(ProfileTags.EXPORT).performScrollTo().performClick()
        assertEquals(gaps, exported)
    }
}
