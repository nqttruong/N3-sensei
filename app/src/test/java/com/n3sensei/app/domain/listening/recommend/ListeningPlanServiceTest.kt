package com.n3sensei.app.domain.listening.recommend

import com.n3sensei.app.domain.listening.ListeningAnswer
import com.n3sensei.app.domain.listening.ListeningAssistance
import com.n3sensei.app.domain.listening.ListeningMode
import com.n3sensei.app.domain.listening.ListeningQuestionType
import com.n3sensei.app.domain.listening.ListeningSkill
import com.n3sensei.app.domain.listening.ListeningTestData
import com.n3sensei.app.domain.listening.diagnosis.ListeningDiagnosisService
import com.n3sensei.app.domain.listening.skill.ListeningSkillTracker
import com.n3sensei.app.feature.listening.FakeListeningStore
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset

/** The daily plan over a store: made once a day, brought up to date after practice. */
class ListeningPlanServiceTest {

    private val lessons = (1..8).map { i ->
        ListeningTestData.lesson("l$i", if (i % 2 == 0) ListeningQuestionType.POINT_COMPREHENSION else ListeningQuestionType.TASK_BASED, sortOrder = i)
            .copy(difficulty = 2 + i % 2, topic = "topic$i", skillTags = setOf(ListeningSkill.VOCABULARY_RECOGNITION))
    }
    private val store = FakeListeningStore(lessons)
    private var now = Instant.parse("2026-12-11T02:00:00Z")
    private val clock = object : Clock() {
        override fun getZone(): ZoneId = ZoneOffset.UTC
        override fun withZone(zone: ZoneId?): Clock = this
        override fun instant(): Instant = now
    }
    private val settings = object : ListeningPlanSettingsStore {
        var value = ListeningPlanSettings(10)
        override suspend fun settings() = value
        override suspend fun save(settings: ListeningPlanSettings) { value = settings }
    }
    private val service = ListeningPlanService(store, store, ListeningSkillTracker(store, store), ListeningDiagnosisService(store, store, store), settings, clock)
    private var n = 0

    private suspend fun answerLesson(lessonId: String, correct: Boolean = true) {
        now = now.plusSeconds(60)
        store.recordAttempt(
            ListeningAnswer(
                "r${++n}", null, null, lessonId, "$lessonId-q1", null, 1, store.lesson(lessonId)!!.contentHash, store.lesson(lessonId)!!.questionType,
                ListeningMode.EXAM, "1", null, correct, if (correct) 1.0 else 0.0, ListeningAssistance(1, 1.0f, false, 0), 1_000, now, now,
            ),
        )
    }

    @Test
    fun thePlan_isMadeOnceADay_andStored() = runTest {
        val plan = service.today()
        assertEquals(LocalDate.of(2026, 12, 11), plan.date)
        assertTrue(plan.items.isNotEmpty())
        assertEquals(1, store.planSaves)
        assertEquals(plan, service.today())
        assertEquals(1, store.planSaves)
        // The next day: a new plan.
        now = now.plus(Duration.ofDays(1))
        assertEquals(LocalDate.of(2026, 12, 12), service.today().date)
        assertEquals(2, store.plans.size)
    }

    @Test
    fun aPlanMadeBeforeAnyPackWasInstalled_isRemade_onceLessonsExist() = runTest {
        val saved = store.lessons.toList()
        store.lessons.clear()
        assertTrue(service.today().items.isEmpty())
        store.lessons.addAll(saved) // a pack is installed the same day, no answer yet
        val plan = service.today()
        assertTrue(plan.items.isNotEmpty())
        assertEquals(plan, service.today())
    }

    @Test
    fun aPlanPointingAtARemovedLesson_isRemade() = runTest {
        val plan = service.today()
        val gone = plan.items.first { it.item.lessonId != null }.item.lessonId!!
        store.lessons.removeAll { it.id == gone }
        assertTrue(service.today().items.none { it.item.lessonId == gone })
    }

    @Test
    fun afterAnItemIsDone_itStaysDone_andTheRestIsChosenAgain() = runTest {
        val plan = service.today()
        val first = plan.items.first { it.item.kind == PracticeKind.LESSON }
        answerLesson(first.item.lessonId!!)
        val updated = service.today()
        val kept = updated.items.first { it.item.key == first.item.key }
        assertTrue(kept.done)
        assertEquals(plan.createdAt, updated.createdAt)
        assertEquals(1, updated.items.count { it.item.key == first.item.key })
        assertTrue(updated.plannedMinutes <= 10 || updated.items.count { !it.done } == 1)
        assertEquals(updated.items.first { !it.done }, updated.next)
    }

    @Test
    fun aNewLength_makesANewPlan_keepingWhatWasDone() = runTest {
        val plan = service.today()
        val first = plan.items.first { it.item.kind == PracticeKind.LESSON }
        answerLesson(first.item.lessonId!!)
        service.setSettings { it.copy(minutes = 30) }
        val longer = service.today()
        assertEquals(30, longer.minutes)
        assertTrue(longer.items.first().done)
        assertTrue(longer.plannedMinutes > plan.plannedMinutes)
    }

    @Test
    fun theGapReport_countsDaysPerGap_asJson() = runTest {
        val gap = ContentGap(GapKind.NO_ITEM_FOR_SKILL, skill = ListeningSkill.MAIN_IDEA_COMPREHENSION, questionType = ListeningQuestionType.SUMMARY_COMPREHENSION, difficulty = 3)
        listOf(9L, 10L).forEach { d ->
            store.savePlan(DailyListeningPlan(LocalDate.of(2026, 12, d.toInt()), 10, emptyList(), listOf(gap), "rec-1", 0, now))
        }
        store.savePlan(DailyListeningPlan(LocalDate.of(2026, 10, 1), 10, emptyList(), listOf(gap.copy(difficulty = 1)), "rec-1", 0, now))
        val report = service.gapReport(30)
        assertEquals(listOf(ContentGapReport.Entry(gap, 2, LocalDate.of(2026, 12, 10))), report.entries)
        val json = report.toJson()
        assertTrue(json.contains("\"format\": \"n3sensei-listening-content-gaps\""))
        assertTrue(json.contains("\"questionType\": \"SUMMARY_COMPREHENSION\""))
        assertTrue(json.contains("\"days\": 2"))
    }
}
