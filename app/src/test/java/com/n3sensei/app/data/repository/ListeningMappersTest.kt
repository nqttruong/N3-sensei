package com.n3sensei.app.data.repository

import com.n3sensei.app.domain.listening.dictation.DictationEvidence
import com.n3sensei.app.domain.listening.dictation.DictationErrorType
import com.n3sensei.app.domain.listening.dictation.DictationError
import com.n3sensei.app.domain.listening.dictation.DictationRecord
import com.n3sensei.app.domain.listening.dictation.DictationTestData
import com.n3sensei.app.domain.listening.ClauseRelation
import com.n3sensei.app.domain.listening.chunk.ChunkTestData
import com.n3sensei.app.data.local.dao.ListeningPackRow
import com.n3sensei.app.data.local.entity.ListeningLessonTagEntity
import com.n3sensei.app.data.local.entity.ListeningTagKind
import com.n3sensei.app.domain.listening.ListeningAssistance
import com.n3sensei.app.domain.listening.ListeningAttempt
import com.n3sensei.app.domain.listening.ListeningImage
import com.n3sensei.app.domain.listening.ListeningLessonState
import com.n3sensei.app.domain.listening.ListeningMode
import com.n3sensei.app.domain.listening.ListeningQuestionType
import com.n3sensei.app.domain.listening.ListeningResponseFunction
import com.n3sensei.app.domain.listening.ListeningSession
import com.n3sensei.app.domain.listening.ListeningSessionSlot
import com.n3sensei.app.domain.listening.ListeningSessionStatus
import com.n3sensei.app.domain.listening.ListeningSkill
import com.n3sensei.app.domain.listening.ListeningSkillEstimate
import com.n3sensei.app.domain.listening.ListeningSlotState
import com.n3sensei.app.domain.listening.ListeningTestData
import com.n3sensei.app.domain.listening.PackStorage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class ListeningMappersTest {

    private val now = Instant.parse("2026-12-10T05:00:00Z")
    private val draft = ListeningTestData.draft()

    @Test
    fun everyLesson_survivesTheRoundTripThroughRows() {
        val withImage = draft.lessons[0].let { l ->
            l.copy(
                images = listOf(ListeningImage("img1", "images/a.webp", "f".repeat(64), "Hình minh họa")),
                questions = l.questions.map { q -> q.copy(options = q.options.mapIndexed { i, o -> if (i == 0) o.copy(imageId = "img1") else o }) },
            )
        }
        val lessons = listOf(withImage) + draft.lessons.drop(1)
        val rows = ListeningMappers.packRows(draft.info, lessons, PackStorage.FILE, "listening/p/v1", "sha", now)

        lessons.forEach { lesson ->
            val questionIds = lesson.questions.map { it.id }.toSet()
            val back = ListeningMappers.lesson(
                rows.lessons.single { it.id == lesson.id },
                // Rows are read back in any order: the mapper restores the sort order.
                rows.audio.filter { it.lessonId == lesson.id }.reversed(),
                rows.utterances.filter { it.lessonId == lesson.id }.reversed(),
                rows.questions.filter { it.lessonId == lesson.id },
                rows.options.filter { it.questionId in questionIds }.reversed(),
                rows.tags.filter { it.lessonId == lesson.id },
            )
            assertEquals(lesson, back)
        }
    }

    @Test
    fun packRows_splitTagsByKind_andKeepPackMetadata() {
        val lesson = draft.lessons[0]
        val rows = ListeningMappers.packRows(draft.info, listOf(lesson), PackStorage.ASSET, "listening/n3-listening-test", "abc", now)
        assertEquals(PackStorage.ASSET, rows.pack.storage)
        assertEquals(now.toEpochMilli(), rows.pack.installedAt)
        assertEquals(lesson.grammarTags, rows.tags.filter { it.kind == ListeningTagKind.GRAMMAR }.map { it.tag }.toSet())
        assertEquals(lesson.vocabularyTags, rows.tags.filter { it.kind == ListeningTagKind.VOCABULARY }.map { it.tag }.toSet())
        assertEquals(lesson.skillTags.map { it.name }.toSet(), rows.tags.filter { it.kind == ListeningTagKind.SKILL }.map { it.tag }.toSet())

        val pack = ListeningMappers.pack(ListeningPackRow(rows.pack, lessonCount = 1))
        assertEquals(draft.info, pack.info)
        assertEquals("listening/n3-listening-test", pack.rootPath)
        assertEquals(1, pack.lessonCount)
    }

    @Test
    fun attempt_roundTrip_keepsEveryRecordedDetail() {
        val answer = ListeningTestData.answer(
            "req-1", correct = false, sessionId = "s1", slotPosition = 3,
            assistance = ListeningAssistance(listenCount = 3, playbackSpeed = 0.85f, transcriptShown = true, hintsUsed = 2),
        ).copy(typedText = "あした", utteranceIndex = 1)
        val entity = ListeningMappers.attemptEntity(answer, attemptNumber = 2)
        assertEquals(3, entity.listenCount)
        assertEquals(0.85f, entity.playbackSpeed)
        assertEquals(true, entity.transcriptShown)
        assertEquals(2, entity.hintsUsed)
        assertEquals(4_200L, entity.responseTimeMs)
        assertEquals(ListeningAttempt(answer, 2), ListeningMappers.attempt(entity))
    }

    @Test
    fun session_roundTrip_withOptionsAndSlots() {
        val session = ListeningSession(
            "s1", ListeningMode.QUICK_RESPONSE, ListeningQuestionType.QUICK_RESPONSE, ListeningSessionStatus.PAUSED, now, now.plusSeconds(60), null,
            mapOf("examConditions" to "true", "speed" to "1.0"),
            listOf(
                ListeningSessionSlot(0, "l1", "l1-q1", null, "s1-0", "h1", ListeningSlotState.ANSWERED),
                ListeningSessionSlot(1, "l2", null, 2, "s1-1", "h2", ListeningSlotState.PENDING),
            ),
        )
        assertEquals(session, ListeningMappers.session(ListeningMappers.sessionEntity(session), ListeningMappers.slotEntities(session).reversed()))
    }

    @Test
    fun lessonStateAndSkillEstimate_roundTrip() {
        val state = ListeningLessonState("l1", ListeningMode.DICTATION, 2, now.plusSeconds(86_400), 0.8, 4, 1, now)
        assertEquals(state, ListeningMappers.lessonState(ListeningMappers.lessonStateEntity(state)))
        val unscheduled = state.copy(dueAt = null)
        assertEquals(unscheduled, ListeningMappers.lessonState(ListeningMappers.lessonStateEntity(unscheduled)))

        val estimate = ListeningSkillEstimate(ListeningSkill.PROCESSING_SPEED, -0.25, 7, 3, null)
        val stored = ListeningMappers.skillEstimate(ListeningMappers.skillStateEntity(estimate, now))
        assertEquals(estimate.copy(updatedAt = now), stored)
    }

    @Test
    fun chunkDrills_surviveTheRoundTrip_andALessonWithoutDrillsStoresAnEmptyList() {
        val lesson = ChunkTestData.lesson(drills = arrayOf(ChunkTestData.drill(groups = listOf(0..2, 1..3)), ChunkTestData.drill("d2", check = null, transfer = null)))
        val rows = ListeningMappers.packRows(draft.info, listOf(lesson, draft.lessons[1]), PackStorage.FILE, "listening/p/v1", "sha", now)
        val back = ListeningMappers.lesson(
            rows.lessons.single { it.id == lesson.id }, rows.audio.filter { it.lessonId == lesson.id }, rows.utterances.filter { it.lessonId == lesson.id },
            rows.questions.filter { it.lessonId == lesson.id }, rows.options.filter { it.questionId == lesson.questions[0].id }, rows.tags.filter { it.lessonId == lesson.id },
        )
        assertEquals(lesson, back)
        assertEquals("[]", rows.lessons.single { it.id == draft.lessons[1].id }.chunkDrillsJson)
    }

    @Test
    fun aRelationNameUnknownToThisApp_readsAsOther() {
        val stored = ListeningMappers.encodeDrills(listOf(ChunkTestData.drill())).replace("\"TOPIC\"", "\"SOMETHING_NEW\"")
        assertEquals(ClauseRelation.OTHER, ListeningMappers.decodeDrills(stored).single().relations.first().kind)
    }

    @Test
    fun responseFunctions_surviveTheRoundTrip_asTagRows() {
        val base = draft.lessons[0]
        val lesson = base.copy(responseFunctions = setOf(ListeningResponseFunction.REFUSAL, ListeningResponseFunction.DAILY_LIFE))
        val rows = ListeningMappers.packRows(draft.info, listOf(lesson), PackStorage.FILE, "listening/p/v1", "sha", now)
        assertEquals(setOf("REFUSAL", "DAILY_LIFE"), rows.tags.filter { it.kind == ListeningTagKind.FUNCTION }.map { it.tag }.toSet())
        val back = ListeningMappers.lesson(
            rows.lessons.single(), rows.audio, rows.utterances, rows.questions, rows.options,
            rows.tags + ListeningLessonTagEntity(lesson.id, ListeningTagKind.FUNCTION, "REMOVED_LATER"),
        )
        // A name unknown to this app is skipped.
        assertEquals(lesson, back)
    }

    @Test
    fun dailyPlans_surviveTheRoundTrip_andAnUnreadableRowIsDropped() {
        val sim = com.n3sensei.app.domain.listening.diagnosis.LearnerSim()
        sim.lesson("a", ListeningQuestionType.POINT_COMPREHENSION, drills = 1); sim.lesson("b", ListeningQuestionType.QUICK_RESPONSE); sim.lesson("c", dictations = 1)
        val plan = com.n3sensei.app.domain.listening.recommend.ListeningRecommender().plan(
            com.n3sensei.app.domain.listening.recommend.RecommendationInput(
                com.n3sensei.app.domain.listening.skill.SkillProfile.empty(), null, sim.lessons.values.toList(), emptyList(), now, java.time.LocalDate.of(2026, 12, 10),
                com.n3sensei.app.domain.listening.recommend.ListeningPlanSettings(30),
            ),
        ).let { p -> p.copy(items = p.items.mapIndexed { i, it -> it.copy(done = i == 0) }, gaps = listOf(com.n3sensei.app.domain.listening.recommend.ContentGap(com.n3sensei.app.domain.listening.recommend.GapKind.NO_TRANSFER_ITEM, grammarTag = "ば"))) }
        assertTrue(plan.items.size >= 3)
        val row = ListeningMappers.dailyPlanRow(plan)
        assertEquals(plan, ListeningMappers.dailyPlan(row))
        assertEquals(null, ListeningMappers.dailyPlan(row.copy(itemsJson = "[{")))
    }

    @Test
    fun diagnoses_surviveTheRoundTrip_andAnUnreadableRowMeansRecompute() {
        val sim = com.n3sensei.app.domain.listening.diagnosis.LearnerSim()
        (1..4).forEach { sim.lesson("n$it", ListeningQuestionType.POINT_COMPREHENSION); sim.exam("n$it", right = false) }
        (1..4).forEach { sim.lesson("s$it", ListeningQuestionType.POINT_COMPREHENSION, dictations = 1); sim.exam("s$it", right = true, speed = 0.85f) }
        val report = com.n3sensei.app.domain.listening.diagnosis.ListeningDiagnosisEngine.diagnose(sim.input(), "a=8")
        assertTrue(report.diagnoses.any { it.comparison != null && it.exercises.isNotEmpty() })
        val rows = ListeningMappers.diagnosisRows(report, now)
        assertEquals(report, ListeningMappers.diagnosisReport(rows))
        // Rows come back in the table's order (alphabetical): the report keeps the engine's order.
        assertEquals(report, ListeningMappers.diagnosisReport(rows.sortedBy { it.hypothesis }))
        assertEquals(null, ListeningMappers.diagnosisReport(emptyList()))
        assertEquals(null, ListeningMappers.diagnosisReport(rows.map { it.copy(status = "SOMETHING_NEW") }))
        assertEquals(null, ListeningMappers.diagnosisReport(rows.map { it.copy(supportingJson = "{") }))
    }

    @Test
    fun skillProfiles_surviveTheRoundTrip_withTheirEvolution() {
        val e = com.n3sensei.app.domain.listening.skill.SkillEvidence(
            "r1", "a|q", now, com.n3sensei.app.domain.listening.ListeningMode.EXAM, ListeningQuestionType.TASK_BASED, 4,
            setOf(com.n3sensei.app.domain.listening.ListeningSkill.INFORMATION_RETENTION), emptySet(), 1.0, listenCount = 2,
        )
        val profile = com.n3sensei.app.domain.listening.skill.SkillTrackingEngine().replay(listOf(e, e.copy(requestId = "r2", itemKey = "b|q", transcriptShown = true, at = now.plusSeconds(5))), 7)
        val back = ListeningMappers.skillProfile(ListeningMappers.skillProfileRows(profile, now), ListeningMappers.skillHistoryRows(profile))
        assertEquals(profile, back)
        // A damaged JSON column reads as empty, never a crash.
        val damaged = ListeningMappers.skillProfileRows(profile, now).map { it.copy(recentJson = "{", difficultyJson = "[1]") }
        val st = ListeningMappers.skillProfile(damaged, emptyList()).state(com.n3sensei.app.domain.listening.ListeningSkill.INFORMATION_RETENTION)
        assertEquals(emptyList<Double>(), st.recent)
        assertEquals(List(5) { 0 }, st.difficultyCounts)
    }

    @Test
    fun dictations_surviveTheRoundTrip_andALessonWithoutThemStoresAnEmptyList() {
        val lesson = DictationTestData.lesson()
        val rows = ListeningMappers.packRows(draft.info, listOf(lesson, draft.lessons[1]), PackStorage.FILE, "listening/p/v1", "sha", now)
        val back = ListeningMappers.lesson(
            rows.lessons.single { it.id == lesson.id }, rows.audio.filter { it.lessonId == lesson.id }, rows.utterances.filter { it.lessonId == lesson.id },
            rows.questions.filter { it.lessonId == lesson.id }, rows.options.filter { it.questionId == lesson.questions[0].id }, rows.tags.filter { it.lessonId == lesson.id },
        )
        assertEquals(lesson, back)
        assertEquals("[]", rows.lessons.single { it.id == draft.lessons[1].id }.dictationsJson)
    }

    @Test
    fun dictationResults_keepTheirEvidence_andUnknownNamesReadAsUnknown() {
        val record = DictationRecord(
            "r1", "dict-a", "d1", 24, 0.875, 0.95,
            listOf(
                DictationError(DictationErrorType.SPELLING, DictationEvidence.HOMOPHONE, "会う", "合う", 6, 8, 5, 7, "合う"),
                DictationError(DictationErrorType.OMISSION, DictationEvidence.MISSING_TEXT, "駅前の", "", 12, 15, 10, 10),
            ),
        )
        val row = ListeningMappers.dictationEntity(record)
        assertEquals(record, ListeningMappers.dictationRecord(row))
        val future = row.copy(errorsJson = row.errorsJson.replace("\"HOMOPHONE\"", "\"SOMETHING_NEW\"").replace("\"SPELLING\"", "\"NEW_TYPE\""))
        val read = ListeningMappers.dictationRecord(future).errors.first()
        assertEquals(DictationErrorType.UNKNOWN, read.type)
        assertEquals(DictationEvidence.NO_EVIDENCE, read.evidence)
    }
}
