package com.n3sensei.app.domain.listening.recommend

import com.n3sensei.app.domain.listening.ListeningQuestionType.POINT_COMPREHENSION
import com.n3sensei.app.domain.listening.ListeningQuestionType.QUICK_RESPONSE
import com.n3sensei.app.domain.listening.ListeningQuestionType.SUMMARY_COMPREHENSION
import com.n3sensei.app.domain.listening.ListeningQuestionType.TASK_BASED
import com.n3sensei.app.domain.listening.ListeningSkill
import com.n3sensei.app.domain.listening.ListeningSkill.CONVERSATIONAL_RESPONSE
import com.n3sensei.app.domain.listening.ListeningSkill.LONG_SENTENCE_COMPREHENSION
import com.n3sensei.app.domain.listening.ListeningSkill.MAIN_IDEA_COMPREHENSION
import com.n3sensei.app.domain.listening.ListeningSkill.PROCESSING_SPEED
import com.n3sensei.app.domain.listening.diagnosis.DiagnosisConfidence
import com.n3sensei.app.domain.listening.diagnosis.DiagnosisReport
import com.n3sensei.app.domain.listening.diagnosis.DiagnosisStatus
import com.n3sensei.app.domain.listening.diagnosis.DiagnosticExercise
import com.n3sensei.app.domain.listening.diagnosis.ExerciseKind
import com.n3sensei.app.domain.listening.diagnosis.LearnerSim
import com.n3sensei.app.domain.listening.diagnosis.ListeningDiagnosisEngine
import com.n3sensei.app.domain.listening.diagnosis.ListeningHypothesis
import com.n3sensei.app.domain.listening.quick.QuickResponseMode
import com.n3sensei.app.domain.listening.skill.SkillProfile
import com.n3sensei.app.domain.listening.skill.SkillState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

class ListeningRecommenderTest {

    private val t0 = Instant.parse("2026-12-01T00:00:00Z")
    private val rec = ListeningRecommender()

    /** A small but varied content bank. */
    private fun bank(sim: LearnerSim = LearnerSim(t0)): LearnerSim = sim.apply {
        lesson("t1", TASK_BASED, difficulty = 2, topic = "office"); lesson("t2", TASK_BASED, difficulty = 3, topic = "school"); lesson("t3", TASK_BASED, difficulty = 3, topic = "shop")
        lesson("p1", POINT_COMPREHENSION, difficulty = 2, topic = "travel", drills = 1); lesson("p2", POINT_COMPREHENSION, difficulty = 3, topic = "home", drills = 1); lesson("p3", POINT_COMPREHENSION, difficulty = 4, topic = "work")
        lesson("s1", SUMMARY_COMPREHENSION, difficulty = 2, topic = "news"); lesson("s2", SUMMARY_COMPREHENSION, difficulty = 3, topic = "radio")
        lesson("d1", TASK_BASED, difficulty = 2, topic = "bank", dictations = 1); lesson("d2", TASK_BASED, difficulty = 3, topic = "post", dictations = 1)
        lesson("q1", QUICK_RESPONSE, difficulty = 2); lesson("q2", QUICK_RESPONSE, difficulty = 2); lesson("q3", QUICK_RESPONSE, difficulty = 2)
    }

    private fun profile(vararg skills: Pair<ListeningSkill, Pair<Double, Double>>, last: Instant? = null): SkillProfile {
        val given = skills.toMap()
        return SkillProfile("ema-1", ListeningSkill.entries.associateWith { s ->
            given[s]?.let { (m, e) -> SkillState(s, m, evidence = e, observations = e.toInt(), lastPracticedAt = last) } ?: SkillState(s, 0.6)
        }, emptyList(), 0)
    }

    private fun strongExcept(vararg weak: Pair<ListeningSkill, Pair<Double, Double>>, last: Instant? = null) =
        profile(*(ListeningSkill.entries.map { it to (0.8 to 8.0) } + weak.toList()).toTypedArray(), last = last)

    private fun diagnosis(h: ListeningHypothesis, confidence: DiagnosisConfidence, exercises: List<DiagnosticExercise> = emptyList()) = DiagnosisReport(
        ListeningDiagnosisEngine.VERSION, "",
        ListeningHypothesis.entries.map { if (it == h) ListeningDiagnosisEngine.empty(it).copy(status = DiagnosisStatus.HYPOTHESIS, confidence = confidence, supportWeight = 4.0, exercises = exercises) else ListeningDiagnosisEngine.empty(it) },
    )

    private fun input(sim: LearnerSim, skills: SkillProfile = SkillProfile.empty(), diagnosis: DiagnosisReport? = null, now: Instant = t0.plus(Duration.ofDays(1)), minutes: Int = 10, topics: Set<String> = emptySet()) =
        RecommendationInput(skills, diagnosis, sim.lessons.values.toList(), sim.attempts.toList(), now, now.atZone(ZoneOffset.UTC).toLocalDate(), ListeningPlanSettings(minutes, topics))

    private fun DailyListeningPlan.lessonIds() = items.mapNotNull { it.item.lessonId }
    private fun PlanItem.has(code: ReasonCode) = reasons.any { it.code == code }

    // ---- Cold start ----

    @Test
    fun coldStart_exploresFirst_withNewEasyContent_andNeverCallsASkillWeak() {
        val plan = rec.plan(input(bank()))
        assertEquals(PlanBlock.DIAGNOSTIC, plan.items.first().block)
        assertTrue(plan.items.first().has(ReasonCode.NEEDS_DATA))
        assertTrue(plan.items.none { it.has(ReasonCode.WEAK_SKILL) })
        assertTrue(plan.items.all { it.item.kind == PracticeKind.QUICK_SESSION || it.has(ReasonCode.NEW_CONTENT) })
        assertTrue(plan.plannedMinutes <= 10)
        assertEquals(plan.lessonIds().size, plan.lessonIds().toSet().size)
        // The start level is easy: difficulty 2 first.
        assertTrue(plan.items.filter { it.block == PlanBlock.FOCUS }.all { rec.candidates(input(bank())).first { c -> c.item.key == it.item.key }.difficulty == 2 })
    }

    @Test
    fun emptyBank_givesAnEmptyPlan() {
        val plan = rec.plan(input(LearnerSim(t0)))
        assertTrue(plan.items.isEmpty())
    }

    // ---- Learners with a weakness ----

    @Test
    fun weakLongSentences_focusOnChunkDrills_withThePlainReason() {
        val plan = rec.plan(input(bank(), strongExcept(LONG_SENTENCE_COMPREHENSION to (0.4 to 6.0)), diagnosis(ListeningHypothesis.LONG_SENTENCE, DiagnosisConfidence.HIGH)))
        val focus = plan.items.first { it.block == PlanBlock.FOCUS }
        assertEquals(PracticeKind.CHUNK_DRILL, focus.item.kind)
        assertTrue(focus.reasons.contains(Reason(ReasonCode.ADDRESSES_HYPOTHESIS, hypothesis = ListeningHypothesis.LONG_SENTENCE)))
        assertTrue(focus.reasons.contains(Reason(ReasonCode.WEAK_SKILL, skill = LONG_SENTENCE_COMPREHENSION)))
        // High confidence: nothing left to check, no diagnostic block.
        assertTrue(plan.items.none { it.block == PlanBlock.DIAGNOSTIC })
    }

    @Test
    fun weakReflex_checksTheHypothesisWithATimedSession_thenPractisesReplies() {
        val plan = rec.plan(
            input(
                bank(), strongExcept(CONVERSATIONAL_RESPONSE to (0.35 to 6.0), PROCESSING_SPEED to (0.4 to 5.0)),
                diagnosis(ListeningHypothesis.CONVERSATIONAL_REFLEX, DiagnosisConfidence.MEDIUM, listOf(DiagnosticExercise(ExerciseKind.QUICK_CHALLENGE))),
            ),
        )
        val first = plan.items.first()
        assertEquals(PlanBlock.DIAGNOSTIC, first.block)
        assertEquals(PracticeItem(PracticeKind.QUICK_SESSION, quickMode = QuickResponseMode.CHALLENGE, count = 5), first.item)
        assertEquals(listOf(Reason(ReasonCode.CHECK_HYPOTHESIS, hypothesis = ListeningHypothesis.CONVERSATIONAL_REFLEX)), first.reasons)
        val focus = plan.items.first { it.block == PlanBlock.FOCUS }
        assertEquals(QuickResponseMode.STANDARD, focus.item.quickMode)
        assertTrue(focus.has(ReasonCode.WEAK_SKILL))
    }

    @Test
    fun sparseData_exploresAnUnknownSkill_andStillWorksOnTheKnownWeakOne() {
        val skills = profile(ListeningSkill.VOCABULARY_RECOGNITION to (0.6 to 1.0), MAIN_IDEA_COMPREHENSION to (0.4 to 4.0))
        val plan = rec.plan(input(bank(), skills))
        val diagnostic = plan.items.first { it.block == PlanBlock.DIAGNOSTIC }
        val explored = diagnostic.reasons.first { it.code == ReasonCode.NEEDS_DATA }.skill!!
        assertTrue(skills.state(explored).evidence == 0.0)
        val focus = plan.items.first { it.block == PlanBlock.FOCUS }
        assertTrue(focus.reasons.contains(Reason(ReasonCode.WEAK_SKILL, skill = MAIN_IDEA_COMPREHENSION)))
        assertTrue(focus.item.lessonId!!.startsWith("s"))
    }

    // ---- Small bank, gaps, repetition ----

    @Test
    fun aSmallBank_stillGivesAPlan_withSubstitutes_andRecordsTheGap() {
        val sim = LearnerSim(t0)
        sim.lesson("t1", TASK_BASED, difficulty = 3); sim.lesson("t2", TASK_BASED, difficulty = 3)
        sim.exam("t1", right = true); sim.exam("t2", right = true)
        val plan = rec.plan(input(sim, strongExcept(MAIN_IDEA_COMPREHENSION to (0.4 to 5.0)), now = t0.plusSeconds(3_600)))
        assertTrue(plan.items.isNotEmpty())
        assertTrue(plan.items.all { it.substitute && it.has(ReasonCode.SUBSTITUTE) })
        assertTrue(plan.gaps.contains(ContentGap(GapKind.NO_ITEM_FOR_SKILL, skill = MAIN_IDEA_COMPREHENSION, questionType = SUMMARY_COMPREHENSION, difficulty = 4)))
        assertEquals(plan.lessonIds().size, plan.lessonIds().toSet().size)
    }

    @Test
    fun aLessonIsNotRecommendedAgainRightAfterItWasDone_norTwiceInOnePlan() {
        val sim = bank()
        val day1 = rec.plan(input(sim, minutes = 30))
        assertEquals(day1.lessonIds().size, day1.lessonIds().toSet().size)
        val focus = day1.items.first { it.block == PlanBlock.FOCUS }.item
        // Done that evening.
        when (focus.kind) {
            PracticeKind.CHUNK_DRILL -> sim.drill(focus.lessonId!!, focus.itemId!!, chunksClear = true, sentenceClear = true)
            PracticeKind.DICTATION -> sim.dictate(focus.lessonId!!, focus.itemId!!)
            else -> sim.exam(focus.lessonId!!, right = true)
        }
        val now = sim.attempts.last().answer.completedAt.plus(Duration.ofHours(10))
        val day2 = rec.plan(input(sim, now = now, minutes = 30))
        assertTrue(day2.items.none { it.item.key == focus.key })
    }

    @Test
    fun aMissedLesson_comesBackInAnotherForm_twoDaysLater() {
        val sim = bank()
        sim.exam("p2", right = false)
        val plan = rec.plan(input(sim, now = sim.attempts.last().answer.completedAt.plus(Duration.ofDays(2)), minutes = 20))
        val c = plan.items.first { it.block == PlanBlock.CONSOLIDATION }
        assertEquals(PracticeItem(PracticeKind.CHUNK_DRILL, "p2", "d1"), c.item)
        assertEquals(listOf(Reason(ReasonCode.REVIEW_MISSED, number = 2)), c.reasons)
    }

    // ---- Transfer ----

    @Test
    fun afterAStructure_aNewLessonWithTheSameStructure_isTheTransferCheck() {
        val sim = bank()
        sim.lessons["p2"] = sim.lessons.getValue("p2").copy(grammarTags = setOf("てしまう"))
        sim.lessons["t3"] = sim.lessons.getValue("t3").copy(grammarTags = setOf("てしまう", "ば"))
        sim.lessons["s2"] = sim.lessons.getValue("s2").copy(grammarTags = setOf("ば"))
        sim.drill("p2", "d1", chunksClear = true, sentenceClear = false)
        val plan = rec.plan(input(sim, minutes = 30))
        val transfer = plan.items.first { it.block == PlanBlock.TRANSFER }
        assertEquals(PracticeItem(PracticeKind.LESSON, "t3", exam = true), transfer.item)
        assertEquals(Reason(ReasonCode.SIMILAR_STRUCTURE, text = "てしまう"), transfer.reasons.first())
        assertFalse(transfer.substitute)
    }

    @Test
    fun withoutALessonOfTheSameStructure_theGapIsRecorded_andNewContentIsChecked() {
        val sim = bank()
        sim.lessons["p2"] = sim.lessons.getValue("p2").copy(grammarTags = setOf("わけにはいかない"))
        sim.drill("p2", "d1", chunksClear = true, sentenceClear = true)
        val plan = rec.plan(input(sim, minutes = 30))
        val transfer = plan.items.first { it.block == PlanBlock.TRANSFER }
        assertTrue(transfer.substitute)
        assertTrue(transfer.item.exam)
        assertTrue(plan.gaps.any { it.kind == GapKind.NO_TRANSFER_ITEM && it.grammarTag == "わけにはいかない" })
    }

    // ---- Length, settings, scoring ----

    @Test
    fun everySessionLength_isRespected() {
        val sizes = ListeningPlanSettings.MINUTES.map { m ->
            val plan = rec.plan(input(bank(), strongExcept(LONG_SENTENCE_COMPREHENSION to (0.5 to 5.0)), minutes = m))
            assertTrue("$m min: ${plan.plannedMinutes}", plan.plannedMinutes <= m || plan.items.size == 1)
            plan.items.size
        }
        assertTrue(sizes.zipWithNext().all { (a, b) -> b >= a })
        assertTrue(sizes.last() > sizes.first())
    }

    @Test
    fun aFavoriteTopic_breaksATie_andIsGivenAsAReason() {
        val sim = LearnerSim(t0)
        sim.lesson("a", TASK_BASED, difficulty = 2, topic = "plain"); sim.lesson("b", TASK_BASED, difficulty = 2, topic = "anime")
        val inp = input(sim, topics = setOf("anime"))
        val ctx = rec.Context(inp)
        val scores = rec.candidates(inp).associate { it.item.lessonId to rec.score(it, ctx) }
        assertTrue(scores.getValue("b").priority > scores.getValue("a").priority)
        assertTrue(rec.plan(inp).items.any { it.item.lessonId == "b" && it.reasons.contains(Reason(ReasonCode.FAVORITE_TOPIC, text = "anime")) })
    }

    @Test
    fun scoreParts_areNormalised_andWeightsComeFromTheConfiguration() {
        val inp = input(bank(), strongExcept(LONG_SENTENCE_COMPREHENSION to (0.4 to 6.0), last = t0.minus(Duration.ofDays(30))))
        val ctx = rec.Context(inp)
        rec.candidates(inp).map { rec.score(it, ctx).parts }.forEach { p ->
            listOf(p.weakness, p.review, p.uncertainty, p.relevance, p.repetition, p.mismatch).forEach { assertTrue(it in 0.0..1.0) }
        }
        // Only review counts: the item trains a skill not practised for 30 days.
        val onlyReview = ListeningRecommender(RecommendationConfig(weaknessWeight = 0.0, uncertaintyWeight = 0.0, relevanceWeight = 0.0, repetitionWeight = 0.0, difficultyWeight = 0.0))
        val c = onlyReview.candidates(inp).first()
        assertEquals(1.0 * 0.15, onlyReview.score(c, onlyReview.Context(inp)).priority, 1e-9)
    }

    @Test
    fun theLevel_followsRecentFirstTries() {
        val sim = bank()
        assertEquals(2, rec.level(sim.attempts, sim.lessons))
        listOf("t2", "t3", "p2", "s2", "d2").forEach { sim.exam(it, right = true) }
        assertEquals(4, rec.level(sim.attempts, sim.lessons))
        val weak = bank(LearnerSim(t0))
        listOf("t2", "t3", "p2", "s2", "d2").forEach { weak.exam(it, right = false) }
        assertEquals(2, rec.level(weak.attempts, weak.lessons))
    }

    @Test
    fun theSameInput_givesTheSamePlan() {
        val skills = strongExcept(MAIN_IDEA_COMPREHENSION to (0.45 to 4.0))
        assertEquals(rec.plan(input(bank(), skills)), rec.plan(input(bank(), skills)))
    }

    @Test
    fun itemsAlreadyDoneToday_areExcluded() {
        val inp = input(bank())
        val first = rec.plan(inp)
        val again = rec.plan(inp.copy(exclude = first.items.map { it.item.key }.toSet()))
        assertTrue(again.items.none { i -> first.items.any { it.item.key == i.item.key } })
        assertNotNull(again.items.firstOrNull())
        assertNotEquals(first.items.first().item, again.items.first().item)
        assertEquals(LocalDate.of(2026, 12, 2), first.date)
    }
}
