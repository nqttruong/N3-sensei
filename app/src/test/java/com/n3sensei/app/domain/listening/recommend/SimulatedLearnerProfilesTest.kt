package com.n3sensei.app.domain.listening.recommend

import com.n3sensei.app.domain.listening.ListeningQuestionType
import com.n3sensei.app.domain.listening.ListeningQuestionType.POINT_COMPREHENSION
import com.n3sensei.app.domain.listening.ListeningQuestionType.QUICK_RESPONSE
import com.n3sensei.app.domain.listening.ListeningQuestionType.SUMMARY_COMPREHENSION
import com.n3sensei.app.domain.listening.ListeningQuestionType.TASK_BASED
import com.n3sensei.app.domain.listening.ListeningSkill
import com.n3sensei.app.domain.listening.diagnosis.LearnerSim
import com.n3sensei.app.domain.listening.diagnosis.ListeningDiagnosisEngine
import com.n3sensei.app.domain.listening.skill.SkillEvidenceBuilder
import com.n3sensei.app.domain.listening.skill.SkillProfile
import com.n3sensei.app.domain.listening.skill.SkillTrackingEngine
import com.n3sensei.app.domain.listening.skill.SkillWeights
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset

/**
 * QA: simulated learners end to end. Their answers go through the real skill tracker, the real
 * diagnosis and the real recommender, so the test checks the whole chain, not hand-made profiles.
 *
 * What this shows: the plan follows the data (different weaknesses get different plans, with the
 * matching reason). What it cannot show: that following the plan improves a real learner. That needs
 * real learners over time.
 */
class SimulatedLearnerProfilesTest {

    private val t0 = Instant.parse("2026-12-01T00:00:00Z")
    private val rec = ListeningRecommender()
    private val types = listOf(TASK_BASED, POINT_COMPREHENSION, SUMMARY_COMPREHENSION, QUICK_RESPONSE)

    /** Six lessons per type (four at difficulty 2, two at 3), every one with a drill and a dictation line. */
    private fun bank() = LearnerSim(t0).apply {
        types.forEach { type ->
            (1..6).forEach { i ->
                // Tagged like the real packs: each question names the skills it tests.
                val tags = SkillWeights.primary.getValue(type) + if (type == QUICK_RESPONSE) setOf(ListeningSkill.PROCESSING_SPEED) else setOf(ListeningSkill.VOCABULARY_RECOGNITION)
                lesson("${type.name.take(4).lowercase()}$i", type, difficulty = if (i <= 4) 2 else 3, topic = "topic$i", questionTags = tags, drills = if (type == QUICK_RESPONSE) 0 else 1, dictations = if (type == QUICK_RESPONSE) 0 else 1)
            }
        }
    }

    private fun LearnerSim.ids(type: ListeningQuestionType) = lessons.values.filter { it.questionType == type }.map { it.id }

    /** Answers every lesson of every type twice; [weak] types are mostly wrong (1 in 4 right). */
    private fun learner(vararg weak: ListeningQuestionType, transcript: Boolean = false) = bank().also { lastSim += it }.apply {
        repeat(2) { round ->
            types.forEach { type ->
                ids(type).forEachIndexed { i, id ->
                    val right = if (type in weak) (i + round) % 4 == 0 else (i + round) % 6 != 0
                    if (type == QUICK_RESPONSE) quick(id, right, ms = 2_000, timer = false) else exam(id, right, transcript = transcript)
                }
            }
        }
    }

    private fun profile(sim: LearnerSim): SkillProfile =
        SkillTrackingEngine().replay(sim.attempts.mapNotNull { SkillEvidenceBuilder.of(it, sim.lessons[it.lessonId]) }, sim.attempts.size)

    private fun plan(sim: LearnerSim, minutes: Int = 15, days: Long = 1): DailyListeningPlan {
        val now = sim.attempts.lastOrNull()?.answer?.completedAt?.plus(Duration.ofDays(days)) ?: t0
        return rec.plan(
            RecommendationInput(profile(sim), ListeningDiagnosisEngine.diagnose(sim.input()), sim.lessons.values.toList(), sim.attempts.toList(), now, now.atZone(ZoneOffset.UTC).toLocalDate(), ListeningPlanSettings(minutes)),
        )
    }

    private fun DailyListeningPlan.focus() = items.first { it.block == PlanBlock.FOCUS }
    private fun DailyListeningPlan.weakSkills() = items.flatMap { it.reasons }.filter { it.code == ReasonCode.WEAK_SKILL }.mapNotNull { it.skill }.toSet()
    private fun skillOf(type: ListeningQuestionType) = SkillWeights.primary.getValue(type).single()

    @Test
    fun eachWeakness_getsItsOwnFocus_andTheMatchingReason() {
        val weakTypes = listOf(TASK_BASED, POINT_COMPREHENSION, SUMMARY_COMPREHENSION, QUICK_RESPONSE)
        val plans = weakTypes.associateWith { plan(learner(it)) }
        plans.forEach { (type, plan) ->
            val skill = skillOf(type)
            val focus = plan.focus()
            val candidate = rec.candidates(input(learner(type))).first { it.item.key == focus.item.key }
            assertTrue("$type: focus ${focus.item} should train $skill, trains ${candidate.skills}", (candidate.skills[skill] ?: 0.0) >= ListeningRecommender.STRONG)
            assertTrue("$type: the reasons name $skill as weak: ${plan.weakSkills()}", skill in plan.weakSkills())
        }
        // Four weaknesses, four different focus items (not one plan for everybody).
        assertEquals(weakTypes.size, plans.values.map { it.focus().item.key }.toSet().size)
    }

    private fun input(sim: LearnerSim): RecommendationInput {
        val now = sim.attempts.last().answer.completedAt.plus(Duration.ofDays(1))
        return RecommendationInput(profile(sim), ListeningDiagnosisEngine.diagnose(sim.input()), sim.lessons.values.toList(), sim.attempts.toList(), now, now.atZone(ZoneOffset.UTC).toLocalDate(), ListeningPlanSettings(15))
    }

    @Test
    fun aBalancedLearner_isNotToldTheyAreWeak() {
        val plan = plan(learner())
        assertTrue(plan.weakSkills().toString(), plan.weakSkills().isEmpty())
        assertTrue(plan.items.isNotEmpty())
    }

    @Test
    fun twoWeaknesses_bothAppearInThePlan() {
        val plan = plan(learner(POINT_COMPREHENSION, QUICK_RESPONSE), minutes = 30)
        assertTrue(plan.weakSkills().toString(), plan.weakSkills().containsAll(listOf(skillOf(POINT_COMPREHENSION), skillOf(QUICK_RESPONSE))))
    }

    @Test
    fun coldStart_explores_andCallsNothingWeak() {
        val plan = plan(bank())
        assertEquals(PlanBlock.DIAGNOSTIC, plan.items.first().block)
        assertTrue(plan.items.first().reasons.any { it.code == ReasonCode.NEEDS_DATA })
        assertTrue(plan.weakSkills().isEmpty())
    }

    @Test
    fun sparseData_twoWrongAnswers_doNotMakeAWeakness() {
        val sim = bank()
        sim.exam(sim.ids(SUMMARY_COMPREHENSION)[0], right = false)
        sim.exam(sim.ids(SUMMARY_COMPREHENSION)[1], right = false)
        val plan = plan(sim)
        assertFalse(plan.weakSkills().toString(), skillOf(SUMMARY_COMPREHENSION) in plan.weakSkills())
        assertTrue(plan.items.any { it.reasons.any { r -> r.code == ReasonCode.NEEDS_DATA } })
    }

    @Test
    fun assistedAnswers_areNotTakenAsMastery() {
        // Every answer right, but with the transcript on: the plan must not treat this learner like a strong one.
        val assisted = learner(transcript = true)
        val p = profile(assisted)
        val unassisted = profile(learner())
        val retention = ListeningSkill.INFORMATION_RETENTION
        assertTrue(p.state(retention).assistedObservations > 0)
        assertTrue("assisted evidence ${p.state(retention).evidence} < unassisted ${unassisted.state(retention).evidence}", p.state(retention).evidence < unassisted.state(retention).evidence)
        val plan = plan(assisted)
        assertTrue(plan.weakSkills().isEmpty())
        assertNotEquals(plan(learner()).items.map { it.item.key }, plan.items.map { it.item.key })
    }

    @Test
    fun repeatedAttempts_onOneLesson_doNotBringItBackTheSameDay_andCountLessThanNewOnes() {
        val sim = bank()
        val id = sim.ids(TASK_BASED)[0]
        repeat(10) { sim.exam(id, right = true) }
        val plan = rec.plan(
            RecommendationInput(profile(sim), ListeningDiagnosisEngine.diagnose(sim.input()), sim.lessons.values.toList(), sim.attempts.toList(),
                sim.attempts.last().answer.completedAt.plusSeconds(600), t0.atZone(ZoneOffset.UTC).toLocalDate(), ListeningPlanSettings(30)),
        )
        assertTrue(plan.items.none { it.item.kind == PracticeKind.LESSON && it.item.lessonId == id })
        // Ten repeats of one item are weaker evidence than ten different items.
        val repeated = profile(sim).state(ListeningSkill.INFORMATION_RETENTION)
        val varied = bank().apply { ids(TASK_BASED).take(5).forEach { exam(it, true); exam(it, true) } }.let { profile(it).state(ListeningSkill.INFORMATION_RETENTION) }
        assertTrue("repeated ${repeated.evidence} < varied ${varied.evidence}", repeated.evidence < varied.evidence)
    }

    /** What finishing [item] records (summaries still answered wrong, everything else right). */
    private fun done(sim: LearnerSim, item: PracticeItem) {
        when (item.kind) {
            PracticeKind.LESSON -> sim.exam(item.lessonId!!, right = sim.lessons.getValue(item.lessonId).questionType != SUMMARY_COMPREHENSION)
            PracticeKind.CHUNK_DRILL -> sim.drill(item.lessonId!!, item.itemId!!, chunksClear = true, sentenceClear = true)
            PracticeKind.DICTATION -> sim.dictate(item.lessonId!!, item.itemId!!)
            PracticeKind.QUICK_SESSION -> sim.ids(QUICK_RESPONSE).take(item.count).forEach { sim.quick(it, right = true, ms = 1_500, timer = item.quickMode?.name == "CHALLENGE") }
        }
    }

    @Test
    fun theWeakestSkill_isTheFirstFocus_evenWhenItsLessonsWereAllSeen() {
        // Every summary lesson was answered (wrong) yesterday; new dictations exist for other skills.
        val plan = plan(learner(SUMMARY_COMPREHENSION))
        val focus = plan.focus()
        assertEquals(SUMMARY_COMPREHENSION, sim(focus).questionType)
        assertTrue(focus.substitute)
        assertTrue(plan.gaps.any { it.kind == GapKind.NO_NEW_ITEM_AT_LEVEL && it.skill == ListeningSkill.MAIN_IDEA_COMPREHENSION })
    }

    private val lastSim = mutableListOf<LearnerSim>()
    private fun sim(item: PlanItem) = lastSim.last().lessons.getValue(item.item.lessonId!!)

    @Test
    fun theSameLearner_theNextDay_getsTheLessonNotDoneYesterday_first() {
        val sim = learner(SUMMARY_COMPREHENSION)
        val day1 = plan(sim)
        // The learner does every item of day 1 (and still gets the summaries wrong), then plans day 2.
        day1.items.forEach { done(sim, it.item) }
        val day2 = plan(sim)
        val keysDay1 = day1.items.map { it.item.copy(exam = false).key }.toSet()
        val focusDay1 = day1.focus().item
        val focusDay2 = day2.focus().item
        // Still on the weak skill, but not the lesson of yesterday: of the equally easy ones, one not done yesterday comes first.
        assertEquals(PracticeKind.LESSON, focusDay2.kind)
        assertEquals(SUMMARY_COMPREHENSION, sim.lessons.getValue(focusDay2.lessonId!!).questionType)
        assertNotEquals(focusDay1.lessonId, focusDay2.lessonId)
        assertNotEquals(keysDay1, day2.items.map { it.item.copy(exam = false).key }.toSet())
        assertTrue(skillOf(SUMMARY_COMPREHENSION) in day2.weakSkills())
    }
}
