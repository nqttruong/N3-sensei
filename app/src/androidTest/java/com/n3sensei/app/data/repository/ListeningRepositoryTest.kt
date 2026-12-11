package com.n3sensei.app.data.repository

import com.n3sensei.app.domain.listening.dictation.DictationStats
import com.n3sensei.app.domain.listening.dictation.DictationErrorType
import com.n3sensei.app.domain.listening.dictation.DictationProgress
import com.n3sensei.app.domain.listening.dictation.DictationRecords
import com.n3sensei.app.domain.listening.dictation.DictationChecker
import com.n3sensei.app.domain.listening.dictation.DictationPlan
import com.n3sensei.app.domain.listening.chunk.Understanding
import com.n3sensei.app.domain.listening.chunk.ItemProgress
import com.n3sensei.app.domain.listening.chunk.ChunkListeningRecords
import com.n3sensei.app.domain.listening.chunk.ChunkListeningEvidence
import com.n3sensei.app.domain.listening.chunk.ChunkItem
import com.n3sensei.app.domain.listening.chunk.ChunkDrillPlan
import org.junit.Assert.assertFalse
import com.n3sensei.app.domain.listening.ListeningDifficultyReason
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.n3sensei.app.data.importing.ListeningPackImporter
import com.n3sensei.app.data.importing.ListeningPackParser
import com.n3sensei.app.data.local.N3Database
import com.n3sensei.app.domain.listening.ContentReviewStatus
import com.n3sensei.app.domain.listening.ListeningAnswer
import com.n3sensei.app.domain.listening.ListeningAssistance
import com.n3sensei.app.domain.listening.ListeningAttemptKind
import com.n3sensei.app.domain.listening.ListeningLessonFilter
import com.n3sensei.app.domain.listening.ListeningLessonState
import com.n3sensei.app.domain.listening.ListeningMode
import com.n3sensei.app.domain.listening.ListeningQuestionType
import com.n3sensei.app.domain.listening.ListeningSession
import com.n3sensei.app.domain.listening.ListeningSessionSlot
import com.n3sensei.app.domain.listening.ListeningSessionStatus
import com.n3sensei.app.domain.listening.ListeningSkill
import com.n3sensei.app.domain.listening.ListeningSkillEstimate
import com.n3sensei.app.domain.listening.ListeningSlotState
import com.n3sensei.app.domain.listening.ListeningTally
import com.n3sensei.app.domain.listening.PackStorage
import com.n3sensei.app.domain.listening.RecordListeningAttemptResult
import com.n3sensei.app.domain.listening.validation.ListeningIssueCode
import com.n3sensei.app.domain.repository.ListeningImportOptions
import com.n3sensei.app.domain.repository.ListeningImportReport.Outcome
import com.n3sensei.app.domain.repository.ListeningPackSource
import com.n3sensei.app.testing.MutableTestClock
import com.n3sensei.app.testing.countRows
import com.n3sensei.app.testing.inMemoryDatabase
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Instant

/**
 * Listening content and learner data in Room: import (all-or-nothing, versions, review policy),
 * re-import and delete keep every learner row, attempts are numbered and idempotent, first tries are
 * kept apart from results after help, sessions resume and invalidate changed slots.
 */
@RunWith(AndroidJUnit4::class)
class ListeningRepositoryTest {

    private lateinit var db: N3Database
    private val clock = MutableTestClock(Instant.parse("2026-12-10T02:00:00Z").toEpochMilli())
    private lateinit var importer: ListeningPackImporter
    private lateinit var content: OfflineListeningContentRepository
    private lateinit var progress: OfflineListeningProgressRepository

    private val sample: String = InstrumentationRegistry.getInstrumentation().context.assets
        .open("listening-pack.sample.json").bufferedReader().use { it.readText() }
    private val source = ListeningPackSource(PackStorage.FILE, "listening/n3-listening-sample/v1")
    private val task = "n3l-sample-task-0001"
    private val response = "n3l-sample-response-0001"
    private val learnerTables = listOf("listening_attempts", "listening_sessions", "listening_session_slots", "listening_lesson_states", "listening_skill_states")

    @Before
    fun setUp() {
        db = inMemoryDatabase()
        importer = ListeningPackImporter(db.listeningDao(), clock)
        content = OfflineListeningContentRepository(db.listeningDao())
        progress = OfflineListeningProgressRepository(db.listeningDao(), clock)
    }

    @After
    fun tearDown() = db.close()

    /** The sample with [change] applied to its JSON tree. */
    private fun sampleWith(change: JSONObject.() -> Unit): String = JSONObject(sample).apply(change).toString()

    private fun JSONObject.lesson(i: Int): JSONObject = getJSONArray("lessons").getJSONObject(i)

    private fun answer(
        requestId: String,
        lessonId: String = task,
        correct: Boolean = true,
        assistance: ListeningAssistance = ListeningAssistance.NONE,
        sessionId: String? = null,
        slot: Int? = null,
    ) = ListeningAnswer(
        requestId, sessionId, slot, lessonId, "$lessonId-q1", null, 1, "hash-$lessonId",
        if (lessonId == task) ListeningQuestionType.TASK_BASED else ListeningQuestionType.QUICK_RESPONSE,
        ListeningMode.EXAM, if (correct) "2" else "1", null, correct, if (correct) 1.0 else 0.0, assistance, 2_500,
        clock.instant().minusSeconds(40), clock.instant(),
    )

    private fun learnerCounts() = learnerTables.associateWith { db.countRows(it) }

    private suspend fun seedLearnerData() {
        progress.recordAttempt(answer("a1"))
        progress.recordAttempt(answer("a2", lessonId = response, correct = false))
        progress.createSession(
            ListeningSession(
                "s1", ListeningMode.EXAM, null, ListeningSessionStatus.ACTIVE, clock.instant(), clock.instant(), null, emptyMap(),
                listOf(
                    ListeningSessionSlot(0, task, "$task-q1", null, "s1-0", content.contentHashes(listOf(task)).getValue(task), ListeningSlotState.PENDING),
                    ListeningSessionSlot(1, response, "$response-q1", null, "s1-1", content.contentHashes(listOf(response)).getValue(response), ListeningSlotState.PENDING),
                ),
            ),
        )
        progress.saveLessonState(ListeningLessonState(task, ListeningMode.EXAM, 1, clock.instant().plusSeconds(86_400), 1.0, 1, 0, clock.instant()))
        progress.saveSkillEstimates(listOf(ListeningSkillEstimate(ListeningSkill.INFORMATION_RETENTION, 0.3, 1, 1, clock.instant())))
    }

    // ---- Import -------------------------------------------------------------------------------------

    @Test
    fun import_writesTheWholePack_andReadsBackEveryLessonAsParsed() = runTest {
        val report = importer.import(sample, source)
        assertEquals(Outcome.IMPORTED, report.outcome)
        assertEquals(2, report.lessonCount)

        val parsed = ListeningPackParser.parse(sample).draft!!
        parsed.lessons.forEach { assertEquals(it, content.lesson(it.id)) }

        val pack = content.observePacks().first().single()
        assertEquals("n3-listening-sample", pack.id)
        assertEquals(1, pack.contentVersion)
        assertEquals(PackStorage.FILE, pack.storage)
        assertEquals(source.rootPath, pack.rootPath)
        assertEquals(2, pack.lessonCount)
        assertEquals(64, pack.contentSha256.length)
        assertEquals(clock.instant().toEpochMilli(), pack.installedAtMillis)
        assertNull(content.lesson("missing"))
    }

    @Test
    fun lessons_filterByTypeDifficultySkillAndTags() = runTest {
        importer.import(sample, source)
        suspend fun ids(filter: ListeningLessonFilter) = content.lessons(filter).map { it.id }
        assertEquals(listOf(task, response), ids(ListeningLessonFilter()))
        assertEquals(listOf(response), ids(ListeningLessonFilter(questionType = ListeningQuestionType.QUICK_RESPONSE)))
        assertEquals(listOf(task), ids(ListeningLessonFilter(minDifficulty = 2)))
        assertEquals(listOf(response), ids(ListeningLessonFilter(maxDifficulty = 1)))
        assertEquals(listOf(response), ids(ListeningLessonFilter(skill = ListeningSkill.CONVERSATIONAL_RESPONSE)))
        assertEquals(listOf(task), ids(ListeningLessonFilter(grammarTag = "〜てもらう")))
        assertEquals(listOf(response), ids(ListeningLessonFilter(vocabularyTag = "席")))
        assertEquals(emptyList<String>(), ids(ListeningLessonFilter(packId = "other")))
        assertEquals(1, content.lessons().first { it.id == task }.questionCount)
    }

    @Test
    fun sameOrOlderVersion_isNotReinstalled_unlessConfirmed() = runTest {
        importer.import(sampleWith { getJSONObject("pack").put("contentVersion", 3) }, source)
        assertEquals(Outcome.UP_TO_DATE, importer.import(sampleWith { getJSONObject("pack").put("contentVersion", 3) }, source).outcome)
        val older = importer.import(sample, source)
        assertEquals(Outcome.OLDER_VERSION, older.outcome)
        assertEquals(3, older.previousVersion)
        assertEquals(3, content.pack("n3-listening-sample")!!.contentVersion)

        assertEquals(Outcome.IMPORTED, importer.import(sample, source, ListeningImportOptions(allowSameOrOlderVersion = true)).outcome)
        assertEquals(1, content.pack("n3-listening-sample")!!.contentVersion)
    }

    @Test
    fun anInvalidPack_writesNothing_andKeepsTheInstalledContent() = runTest {
        importer.import(sample, source)
        val before = content.lesson(task)
        val broken = sampleWith {
            getJSONObject("pack").put("contentVersion", 2)
            lesson(0).getJSONArray("questions").getJSONObject(0).put("correctOptionId", "9")
        }
        val report = importer.import(broken, source)
        assertEquals(Outcome.FAILED, report.outcome)
        assertTrue(report.issues.any { it.code == ListeningIssueCode.ANSWER_NOT_AN_OPTION })
        assertEquals(1, content.pack("n3-listening-sample")!!.contentVersion)
        assertEquals(before, content.lesson(task))

        assertEquals(Outcome.FAILED, importer.import("{ not json", source).outcome)
    }

    @Test
    fun release_refusesUnapprovedLessons_debugMayImportThem() = runTest {
        val drafted = sampleWith { lesson(1).put("review", JSONObject().put("status", "AI_GENERATED")) }
        val refused = importer.import(drafted, source)
        assertEquals(Outcome.FAILED, refused.outcome)
        assertTrue(refused.issues.any { it.code == ListeningIssueCode.NOT_APPROVED })
        assertNull(content.pack("n3-listening-sample"))

        assertEquals(Outcome.IMPORTED, importer.import(drafted, source, ListeningImportOptions(requireApproved = false)).outcome)
        assertEquals(ContentReviewStatus.AI_GENERATED, content.lessons().single { it.id == response }.reviewStatus)
    }

    @Test
    fun aLessonIdOfAnotherPack_isRefused() = runTest {
        importer.import(sample, source)
        val thief = sampleWith { getJSONObject("pack").put("id", "another-pack") }
        val report = importer.import(thief, ListeningPackSource(PackStorage.FILE, "listening/another-pack/v1"))
        assertEquals(Outcome.FAILED, report.outcome)
        assertTrue(report.issues.any { it.code == ListeningIssueCode.ID_OF_ANOTHER_PACK })
        assertEquals(listOf("n3-listening-sample"), content.observePacks().first().map { it.id })
    }

    // ---- Re-import and delete keep learner data ----------------------------------------------------

    @Test
    fun reimportingANewVersion_keepsEveryLearnerRow_evenOfLessonsThatLeftThePack() = runTest {
        importer.import(sample, source)
        seedLearnerData()
        val learnerBefore = learnerCounts()
        val attemptsBefore = progress.attemptsOfLesson(response)
        val oldTaskHash = content.contentHashes(listOf(task)).getValue(task)

        // v2: the task lesson is reworded (revision 2), the quick-response lesson is removed.
        val v2 = sampleWith {
            getJSONObject("pack").put("contentVersion", 2)
            lesson(0).put("revision", 2).put("title", "Chuẩn bị tài liệu họp (sửa)")
            put("lessons", JSONArray().put(lesson(0)))
        }
        val report = importer.import(v2, source)
        assertEquals(Outcome.IMPORTED, report.outcome)
        assertEquals(1, report.previousVersion)
        assertTrue(report.issues.any { it.code == ListeningIssueCode.LESSON_REMOVED && it.detail == response })

        assertEquals(learnerBefore, learnerCounts())
        assertEquals(attemptsBefore, progress.attemptsOfLesson(response))
        assertNull(content.lesson(response))
        assertEquals("Chuẩn bị tài liệu họp (sửa)", content.lesson(task)!!.title)
        assertEquals(1, db.countRows("listening_lessons"))

        // The frozen session: the changed lesson and the removed one become UNAVAILABLE in place.
        val newHashes = content.contentHashes(listOf(task, response))
        assertNotEquals(oldTaskHash, newHashes.getValue(task))
        assertEquals(2, progress.markUnavailableSlots("s1", newHashes))
        assertEquals(listOf(ListeningSlotState.UNAVAILABLE, ListeningSlotState.UNAVAILABLE), progress.session("s1")!!.slots.map { it.state })
        assertEquals(ListeningSkillEstimate(ListeningSkill.INFORMATION_RETENTION, 0.3, 1, 1, clock.instant()), progress.skillProfile().estimate(ListeningSkill.INFORMATION_RETENTION))
    }

    @Test
    fun reimportingTheSameContent_keepsSlotsAvailable() = runTest {
        importer.import(sample, source)
        seedLearnerData()
        importer.import(sample, source, ListeningImportOptions(allowSameOrOlderVersion = true))
        assertEquals(0, progress.markUnavailableSlots("s1", content.contentHashes(listOf(task, response))))
        assertEquals(2, progress.session("s1")!!.slots.count { it.state == ListeningSlotState.PENDING })
    }

    @Test
    fun deletingAPack_removesItsContent_andKeepsLearnerData() = runTest {
        importer.import(sample, source)
        seedLearnerData()
        val before = learnerCounts()
        content.deletePack("n3-listening-sample")
        listOf("listening_packs", "listening_lessons", "listening_audio", "listening_utterances", "listening_questions", "listening_options", "listening_lesson_tags")
            .forEach { assertEquals(it, 0, db.countRows(it)) }
        assertEquals(before, learnerCounts())
        assertEquals(2, progress.attemptsBetween(null, null).size)
    }

    // ---- Attempts ------------------------------------------------------------------------------------

    @Test
    fun attempts_areNumberedPerQuestion_idempotent_andKeepEveryDetail() = runTest {
        val first = progress.recordAttempt(answer("r1", correct = false)) as RecordListeningAttemptResult.Recorded
        assertEquals(1, first.attempt.attemptNumber)
        assertEquals(ListeningAttemptKind.FIRST_TRY, first.attempt.kind)

        val helped = ListeningAssistance(listenCount = 3, playbackSpeed = 0.85f, transcriptShown = true, hintsUsed = 1)
        clock.advance(60_000)
        val second = progress.recordAttempt(answer("r2", assistance = helped)) as RecordListeningAttemptResult.Recorded
        assertEquals(2, second.attempt.attemptNumber)
        assertEquals(ListeningAttemptKind.AFTER_HELP, second.attempt.kind)

        // Another question has its own count.
        assertEquals(1, (progress.recordAttempt(answer("r3", lessonId = response)) as RecordListeningAttemptResult.Recorded).attempt.attemptNumber)

        // A repeated submit writes nothing and returns the stored attempt.
        val again = progress.recordAttempt(answer("r1", correct = true))
        assertEquals(RecordListeningAttemptResult.Duplicate(first.attempt), again)
        assertEquals(3, db.countRows("listening_attempts"))

        val stored = progress.attempt("r2")!!
        assertEquals(helped, stored.answer.assistance)
        assertEquals(2_500L, stored.answer.responseTimeMs)
        assertEquals(clock.instant(), stored.answer.completedAt)
        assertEquals(listOf("r1", "r2"), progress.attemptsOfLesson(task).map { it.requestId })
        assertEquals(listOf("r2", "r3"), progress.attemptsBetween(clock.instant(), null).map { it.requestId })
        assertEquals(3, progress.observeAttemptCount().first())
    }

    @Test
    fun resultSummary_keepsFirstTriesApartFromResultsAfterHelp() = runTest {
        progress.recordAttempt(answer("t1", correct = false)) // first try, wrong
        progress.recordAttempt(answer("t2", assistance = ListeningAssistance.NONE.copy(transcriptShown = true))) // after help, right
        progress.recordAttempt(answer("t3")) // retry, right
        progress.recordAttempt(answer("q1", lessonId = response, assistance = ListeningAssistance(2, 1.0f, false, 0))) // first try, replayed
        progress.recordAttempt(answer("q2", lessonId = response, assistance = ListeningAssistance.NONE.copy(hintsUsed = 2), correct = false)) // after help, wrong

        val all = progress.resultSummary()
        assertEquals(ListeningTally(2, 1), all.firstTry)
        assertEquals(ListeningTally(2, 1), all.afterHelp)
        assertEquals(ListeningTally(1, 1), all.retry)
        // Exam conditions: first tries heard once at 1.0x (the replayed one is excluded).
        assertEquals(ListeningTally(1, 0), all.examConditions)

        val quick = progress.resultSummary(questionType = ListeningQuestionType.QUICK_RESPONSE)
        assertEquals(ListeningTally(1, 1), quick.firstTry)
        assertEquals(ListeningTally(1, 0), quick.afterHelp)
        assertEquals(ListeningTally(1, 0), progress.resultSummary(lessonId = task).firstTry)
    }

    // ---- Sessions, schedule, skill profile ------------------------------------------------------------

    @Test
    fun session_slotIsAnsweredOnce_inTheSameTransactionAsTheAttempt() = runTest {
        val t0 = clock.instant()
        val session = ListeningSession(
            "s1", ListeningMode.EXAM, ListeningQuestionType.TASK_BASED, ListeningSessionStatus.ACTIVE, t0, t0, null, mapOf("examConditions" to "true"),
            listOf(ListeningSessionSlot(0, task, "$task-q1", null, "s1-0", "h", ListeningSlotState.PENDING), ListeningSessionSlot(1, response, "$response-q1", null, "s1-1", "h", ListeningSlotState.PENDING)),
        )
        progress.createSession(session)
        assertEquals(session, progress.openSession())

        clock.advance(30_000)
        assertTrue(progress.recordAttempt(answer("s1-0", sessionId = "s1", slot = 0)) is RecordListeningAttemptResult.Recorded)
        // Another answer to the same slot (new request id) writes nothing.
        assertEquals(RecordListeningAttemptResult.SlotNotPending, progress.recordAttempt(answer("other", sessionId = "s1", slot = 0)))
        val resumed = progress.openSession()!!
        assertEquals(1, resumed.answeredCount)
        assertEquals(1, resumed.nextPendingSlot!!.position)
        assertEquals(clock.instant(), resumed.lastActivityAt)
        assertEquals(1, progress.attemptsOfSession("s1").size)

        progress.setSessionStatus("s1", ListeningSessionStatus.COMPLETED, clock.instant())
        assertNull(progress.openSession())
        assertEquals(clock.instant(), progress.session("s1")!!.completedAt)
    }

    @Test
    fun aNewSession_abandonsTheOpenOne() = runTest {
        val t0 = clock.instant()
        fun session(id: String) = ListeningSession(id, ListeningMode.DICTATION, null, ListeningSessionStatus.ACTIVE, t0, t0, null, emptyMap(), listOf(ListeningSessionSlot(0, task, null, 1, "$id-0", "h", ListeningSlotState.PENDING)))
        progress.createSession(session("s1"))
        progress.setSessionStatus("s1", ListeningSessionStatus.PAUSED, t0)
        progress.createSession(session("s2"))
        assertEquals(ListeningSessionStatus.ABANDONED, progress.session("s1")!!.status)
        assertEquals("s2", progress.openSession(ListeningMode.DICTATION)!!.id)
    }

    @Test
    fun skillTracking_isStoredAsACache_replacedWhole_andRecomputedFromTheAttempts() = runTest {
        importer.import(sample, source)
        assertNull(progress.trackedSkills())
        repeat(3) { progress.recordAttempt(answer("sk$it", correct = it != 1)) }
        assertEquals(3, progress.attemptCount())
        val tracker = com.n3sensei.app.domain.listening.skill.ListeningSkillTracker(content, progress)
        val first = tracker.profile()
        assertEquals(first, progress.trackedSkills())
        assertTrue(first.history.isNotEmpty())
        val points = first.history.filter { it.skill == ListeningSkill.INFORMATION_RETENTION }
        assertEquals(listOf("sk0", "sk1", "sk2"), points.map { it.requestId })
        // A new answer: the cache is replaced as a whole (no leftover rows), the attempts untouched.
        clock.advance(60_000)
        progress.recordAttempt(answer("sk3"))
        val second = tracker.profile()
        assertEquals(4, second.sourceAttempts)
        assertEquals(second, progress.trackedSkills())
        assertEquals(second.history.size, progress.trackedSkills()!!.history.size)
        assertEquals(4, progress.attemptsBetween(null, null).size)
    }

    @Test
    fun diagnosis_isStoredAsACache_withTheSelfReports_andReplacedWhole() = runTest {
        importer.import(sample, source)
        assertNull(progress.storedDiagnoses())
        repeat(3) { progress.recordAttempt(answer("dg$it", correct = false)) }
        progress.saveSelfReport("dg0", setOf(ListeningDifficultyReason.UNKNOWN_WORD))
        progress.saveSelfReport("dg1", setOf(ListeningDifficultyReason.UNKNOWN_WORD, ListeningDifficultyReason.MEMORY))
        assertEquals(setOf("dg0", "dg1"), progress.allSelfReports().map { it.requestId }.toSet())
        val service = com.n3sensei.app.domain.listening.diagnosis.ListeningDiagnosisService(content, progress, progress)
        val first = service.report()
        assertEquals(first, progress.storedDiagnoses())
        assertEquals(com.n3sensei.app.domain.listening.diagnosis.ListeningHypothesis.entries.size, first.diagnoses.size)
        assertEquals(2, first.of(com.n3sensei.app.domain.listening.diagnosis.ListeningHypothesis.VOCABULARY_GAP).observations)
        clock.advance(60_000)
        progress.recordAttempt(answer("dg3", correct = true))
        val second = service.report()
        assertTrue(second.sourceKey != first.sourceKey)
        assertEquals(second, progress.storedDiagnoses())
        assertEquals(4, progress.attemptsBetween(null, null).size)
    }

    @Test
    fun dailyPlan_isStoredPerDay_markedDoneAfterPractice_andGapsAreReported() = runTest {
        importer.import(sample, source)
        val settings = object : com.n3sensei.app.domain.listening.recommend.ListeningPlanSettingsStore {
            var value = com.n3sensei.app.domain.listening.recommend.ListeningPlanSettings(30)
            override suspend fun settings() = value
            override suspend fun save(settings: com.n3sensei.app.domain.listening.recommend.ListeningPlanSettings) { value = settings }
        }
        val tracker = com.n3sensei.app.domain.listening.skill.ListeningSkillTracker(content, progress)
        val planner = com.n3sensei.app.domain.listening.recommend.ListeningPlanService(
            content, progress, tracker, com.n3sensei.app.domain.listening.diagnosis.ListeningDiagnosisService(content, progress, progress), settings, clock,
        )
        val plan = planner.today()
        assertTrue(plan.items.isNotEmpty())
        assertEquals(plan, progress.storedPlan(plan.date))
        // The sample has two lessons: each is in the plan once, in whichever form was chosen.
        val lessonItem = plan.items.first { it.item.lessonId == task }
        clock.advance(60_000)
        val base = answer("pl1", lessonId = task)
        progress.recordAttempt(
            when (lessonItem.item.kind) {
                com.n3sensei.app.domain.listening.recommend.PracticeKind.CHUNK_DRILL ->
                    base.copy(mode = ListeningMode.CHUNK, questionId = com.n3sensei.app.domain.listening.chunk.ChunkListeningRecords.questionId(lessonItem.item.itemId!!, "sentence"))
                com.n3sensei.app.domain.listening.recommend.PracticeKind.DICTATION ->
                    base.copy(mode = ListeningMode.DICTATION, questionId = com.n3sensei.app.domain.listening.dictation.DictationRecords.questionId(lessonItem.item.itemId!!))
                else -> base
            },
        )
        val updated = planner.today()
        assertTrue(updated.items.first { it.item.key == lessonItem.item.key }.done)
        assertEquals(updated, progress.storedPlan(plan.date))
        assertEquals(listOf(updated), progress.plansSince(plan.date.minusDays(1)))
        assertTrue(planner.gapReport().toJson().contains("n3sensei-listening-content-gaps"))
    }

    @Test
    fun aQuickResponseSession_keepsTheOpenExamSession_andTheOtherWayRound() = runTest {
        val t0 = clock.instant()
        fun session(id: String, mode: ListeningMode) =
            ListeningSession(id, mode, ListeningQuestionType.QUICK_RESPONSE, ListeningSessionStatus.ACTIVE, t0, t0, null, mapOf("quick_mode" to "CHALLENGE"), listOf(ListeningSessionSlot(0, response, "$response-q1", null, "$id-0", "h", ListeningSlotState.PENDING)))
        progress.createSession(session("exam", ListeningMode.EXAM))
        progress.createSession(session("q1", ListeningMode.QUICK_RESPONSE))
        assertEquals(ListeningSessionStatus.ACTIVE, progress.session("exam")!!.status)
        assertEquals("exam", progress.openSession()!!.id)
        assertEquals("q1", progress.openSession(ListeningMode.QUICK_RESPONSE)!!.id)
        // A new quick session ends only the previous quick one.
        progress.createSession(session("q2", ListeningMode.QUICK_RESPONSE))
        assertEquals(ListeningSessionStatus.ABANDONED, progress.session("q1")!!.status)
        assertEquals(ListeningSessionStatus.ACTIVE, progress.session("exam")!!.status)
        assertEquals(mapOf("quick_mode" to "CHALLENGE"), progress.openSession(ListeningMode.QUICK_RESPONSE)!!.options)
        // A timed-out quick answer (no option) is stored and closes its slot.
        val timedOut = answer("q2-0", sessionId = "q2", slot = 0).let { it.copy(mode = ListeningMode.QUICK_RESPONSE, lessonId = response, questionId = "$response-q1", questionType = ListeningQuestionType.QUICK_RESPONSE, selectedOptionId = null, correct = false, score = 0.0) }
        assertTrue(progress.recordAttempt(timedOut) is RecordListeningAttemptResult.Recorded)
        val stored = progress.attemptsOfMode(ListeningMode.QUICK_RESPONSE).single()
        assertNull(stored.answer.selectedOptionId)
        assertEquals(false, stored.correct)
        assertEquals(1, progress.session("q2")!!.answeredCount)
    }

    @Test
    fun lessonStates_andSkillProfile() = runTest {
        val now = clock.instant()
        progress.saveLessonState(ListeningLessonState(task, ListeningMode.EXAM, 0, now.minusSeconds(60), 0.0, 1, 1, now))
        progress.saveLessonState(ListeningLessonState(task, ListeningMode.DICTATION, 2, now.plusSeconds(3_600), 0.9, 3, 0, now))
        progress.saveLessonState(ListeningLessonState(response, ListeningMode.EXAM, 1, null, 1.0, 1, 0, now))
        assertEquals(listOf(task to ListeningMode.EXAM), progress.dueLessonStates(now, 10).map { it.lessonId to it.mode })
        assertEquals(0.9, progress.lessonState(task, ListeningMode.DICTATION)!!.lastScore, 1e-9)

        assertEquals(0, progress.skillProfile().weakest.size)
        progress.saveSkillEstimates(
            listOf(
                ListeningSkillEstimate(ListeningSkill.PROCESSING_SPEED, -0.5, 4, 1, null),
                ListeningSkillEstimate(ListeningSkill.VOCABULARY_RECOGNITION, 0.4, 6, 5, now),
            ),
        )
        progress.saveSkillEstimates(listOf(ListeningSkillEstimate(ListeningSkill.PROCESSING_SPEED, -0.2, 5, 2, now)))
        val profile = progress.skillProfile()
        assertEquals(listOf(ListeningSkill.PROCESSING_SPEED, ListeningSkill.VOCABULARY_RECOGNITION), profile.weakest.map { it.skill })
        assertEquals(-0.2, profile.estimate(ListeningSkill.PROCESSING_SPEED).rating, 1e-9)
        assertNotNull(profile.estimate(ListeningSkill.PROCESSING_SPEED).updatedAt)
    }

    @Test
    fun selfReports_andPracticeTime_areStoredPerAttempt_andReplacedAsAWhole() = runTest {
        progress.recordAttempt(answer("r1", sessionId = null).copy(activeMs = 42_000))
        assertEquals(42_000L, progress.attempt("r1")!!.answer.activeMs)
        progress.recordAttempt(answer("r0"))
        assertEquals(null, progress.attempt("r0")!!.answer.activeMs)

        assertFalse("no attempt, nothing written", progress.saveSelfReport("missing", setOf(ListeningDifficultyReason.MEMORY)))
        assertTrue(progress.saveSelfReport("r1", setOf(ListeningDifficultyReason.UNKNOWN_WORD, ListeningDifficultyReason.DISTRACTOR)))
        assertEquals(setOf(ListeningDifficultyReason.UNKNOWN_WORD, ListeningDifficultyReason.DISTRACTOR), progress.selfReport("r1")!!.reasons)
        assertEquals(task, progress.selfReport("r1")!!.lessonId)
        progress.saveSelfReport("r1", setOf(ListeningDifficultyReason.GRAMMAR))
        assertEquals(setOf(ListeningDifficultyReason.GRAMMAR), progress.selfReport("r1")!!.reasons)
        assertEquals(1, db.countRows("listening_self_reports"))
        progress.saveSelfReport("r1", emptySet())
        assertEquals(null, progress.selfReport("r1"))
        // The attempt itself is never touched by a report.
        assertEquals(1, progress.attemptsOfLesson(task).count { it.requestId == "r1" })
    }

    @Test
    fun selfReports_ofASession() = runTest {
        val s = progress.createSessionFor("s1", task)
        progress.recordAttempt(answer(s.slots[0].requestId, sessionId = "s1", slot = 0))
        progress.saveSelfReport(s.slots[0].requestId, setOf(ListeningDifficultyReason.SOUND_RECOGNITION))
        assertEquals(listOf(setOf(ListeningDifficultyReason.SOUND_RECOGNITION)), progress.selfReportsOfSession("s1").map { it.reasons })
        assertTrue(progress.selfReportsOfSession("other").isEmpty())
    }

    private suspend fun OfflineListeningProgressRepository.createSessionFor(id: String, lessonId: String): ListeningSession {
        val session = ListeningSession(
            id, ListeningMode.EXAM, ListeningQuestionType.TASK_BASED, ListeningSessionStatus.ACTIVE, clock.instant(), clock.instant(), null, emptyMap(),
            listOf(ListeningSessionSlot(0, lessonId, "$lessonId-q1", null, "$id-req0", "hash-$lessonId", ListeningSlotState.PENDING)),
        )
        createSession(session)
        return session
    }

    @Test
    fun chunkDrills_areStoredWithTheLesson_andChunkAttemptsStayOutOfTheTestResults() = runTest {
        importer.import(sample, source)
        val drillLessons = content.chunkDrillLessons()
        assertEquals(listOf(task), drillLessons.map { it.id })
        val lesson = drillLessons.single()
        assertEquals(ListeningPackParser.parse(sample).draft!!.lessons.first { it.id == task }.chunkDrills, lesson.chunkDrills)
        val plan = ChunkDrillPlan.of(lesson, lesson.chunkDrills.single())
        assertTrue(plan.usable)

        progress.recordAttempt(answer("exam1"))
        val chunk = ChunkListeningRecords.answer("run:chunk/0", plan, ChunkItem.chunk(0), ItemProgress(listens = 2, understanding = Understanding.CLEAR), clock.instant())
        val transfer = ChunkListeningRecords.answer("run:transfer", plan, ChunkItem.TRANSFER, ItemProgress(listens = 1, selectedOptionId = "1", correct = true), clock.instant())
        progress.recordAttempt(chunk)
        progress.recordAttempt(transfer)
        assertEquals(listOf("run:chunk/0", "run:transfer"), progress.attemptsOfMode(ListeningMode.CHUNK).map { it.requestId })
        assertEquals(listOf("exam1"), progress.attemptsOfMode(ListeningMode.EXAM).map { it.requestId })
        // The exam summary counts exam answers only.
        assertEquals(1, progress.resultSummary().firstTry.answered)
        // A repeat of the same item is numbered 2.
        progress.recordAttempt(transfer.copy(requestId = "run2:transfer"))
        assertEquals(2, progress.attempt("run2:transfer")!!.attemptNumber)
        assertEquals(setOf("run:transfer"), ChunkListeningEvidence.countable(progress.attemptsOfMode(ListeningMode.CHUNK)))
    }

    @Test
    fun dictations_areStoredWithTheLesson_andAnAnswerIsStoredWithItsEvidence_once() = runTest {
        importer.import(sample, source)
        val lesson = content.dictationLessons().single()
        assertEquals(task, lesson.id)
        assertEquals(ListeningPackParser.parse(sample).draft!!.lessons.first { it.id == task }.dictations, lesson.dictations)
        val plan = DictationPlan.of(lesson, lesson.dictations.first())
        assertTrue(plan.usable)
        val main = plan.main!!

        val typed = "分かりました。じゃあ、確認してもらってから、コピーしました。"
        val result = DictationChecker.check(main.target, typed)
        val answer = DictationRecords.answer("run:main", main, DictationProgress(listens = 2, answer = typed), result, clock.instant())
        val record = DictationRecords.record("run:main", main, result)
        assertTrue(progress.recordDictation(answer, record) is RecordListeningAttemptResult.Recorded)
        // A repeated request writes neither the attempt nor the result.
        assertTrue(progress.recordDictation(answer, record) is RecordListeningAttemptResult.Duplicate)
        assertEquals(listOf(record), progress.dictationRecords())
        val stored = progress.attemptsOfMode(ListeningMode.DICTATION).single()
        assertEquals(typed, stored.answer.typedText)
        assertEquals(DictationErrorType.CONJUGATION, progress.dictationRecords().single().errors.single().type)
        // Not part of the test results.
        assertEquals(0, progress.resultSummary().firstTry.answered)
        val stats = DictationStats.of(progress.attemptsOfMode(ListeningMode.DICTATION), progress.dictationRecords())
        assertEquals(1, stats.firstTries)
    }
}
