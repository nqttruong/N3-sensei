package com.n3sensei.app.data.repository

import com.n3sensei.app.data.importing.ListeningMediaFiles
import com.n3sensei.app.data.local.dao.ListeningDao
import com.n3sensei.app.data.local.dao.ListeningRecordRow
import com.n3sensei.app.data.local.entity.ListeningSelfReportEntity
import com.n3sensei.app.domain.listening.LessonScope
import com.n3sensei.app.domain.listening.ListeningAnswer
import com.n3sensei.app.domain.listening.ListeningAttempt
import com.n3sensei.app.domain.listening.ListeningContentPack
import com.n3sensei.app.domain.listening.ListeningDifficultyReason
import com.n3sensei.app.domain.listening.ListeningLesson
import com.n3sensei.app.domain.listening.ListeningLessonFilter
import com.n3sensei.app.domain.listening.ListeningLessonState
import com.n3sensei.app.domain.listening.ListeningLessonSummary
import com.n3sensei.app.domain.listening.ListeningMode
import com.n3sensei.app.domain.listening.ListeningPackInfo
import com.n3sensei.app.domain.listening.ListeningQuestionType
import com.n3sensei.app.domain.listening.ListeningResultSummary
import com.n3sensei.app.domain.listening.ListeningSelfReport
import com.n3sensei.app.domain.listening.ListeningSession
import com.n3sensei.app.domain.listening.ListeningSessionStatus
import com.n3sensei.app.domain.listening.ListeningSkillEstimate
import com.n3sensei.app.domain.listening.ListeningSkillProfile
import com.n3sensei.app.domain.listening.ListeningSlotState
import com.n3sensei.app.domain.listening.ListeningTally
import com.n3sensei.app.domain.listening.PackStorage
import com.n3sensei.app.domain.listening.RecordListeningAttemptResult
import com.n3sensei.app.domain.listening.diagnosis.DiagnosisReport
import com.n3sensei.app.domain.listening.dictation.DictationRecord
import com.n3sensei.app.domain.listening.recommend.DailyListeningPlan
import com.n3sensei.app.domain.listening.session.LessonProblem
import com.n3sensei.app.domain.listening.skill.SkillProfile
import com.n3sensei.app.domain.repository.ListeningContentRepository
import com.n3sensei.app.domain.repository.ListeningProgressRepository
import com.n3sensei.app.domain.repository.ListeningSelfReportRepository
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/** Listening content in Room (docs/LISTENING_ARCHITECTURE.md §6). */
class OfflineListeningContentRepository(
    private val dao: ListeningDao,
    /** Checks files on the device; null (importer, tests): no file check. */
    private val media: ListeningMediaFiles? = null,
) : ListeningContentRepository {

    override suspend fun missingMedia(lesson: ListeningLesson): List<LessonProblem> {
        val files = media ?: return emptyList()
        val pack = pack(lesson.packId) ?: return listOf(LessonProblem.AUDIO_FILE_MISSING)
        val missing = files.missing(pack, lesson.audio.map { it.path } + lesson.images.map { it.path })
        return listOfNotNull(
            LessonProblem.AUDIO_FILE_MISSING.takeIf { lesson.audio.any { it.path in missing } },
            LessonProblem.IMAGE_FILE_MISSING.takeIf { lesson.images.any { it.path in missing } },
        )
    }

    override fun observePacks(): Flow<List<ListeningContentPack>> = dao.observePacks().map { rows -> rows.map(ListeningMappers::pack) }

    override suspend fun pack(packId: String): ListeningContentPack? = dao.pack(packId)?.let(ListeningMappers::pack)

    override suspend fun lessons(filter: ListeningLessonFilter): List<ListeningLessonSummary> = dao.lessonSummaries(
        questionType = filter.questionType,
        minDifficulty = filter.minDifficulty,
        maxDifficulty = filter.maxDifficulty,
        packId = filter.packId,
        skill = filter.skill?.name,
        grammar = filter.grammarTag,
        vocabulary = filter.vocabularyTag,
        jlpt = filter.scope != LessonScope.PRACTICE,
        // A question type is a JLPT type: it never matches a practice lesson (whose stored type is unused).
        practice = filter.scope != LessonScope.JLPT && filter.questionType == null,
    ).map(ListeningMappers::summary)

    override suspend fun chunkDrillLessons(): List<ListeningLesson> = dao.lessonIdsWithChunkDrills().mapNotNull { lesson(it) }

    override suspend fun dictationLessons(): List<ListeningLesson> = dao.lessonIdsWithDictations().mapNotNull { lesson(it) }

    override suspend fun lesson(lessonId: String): ListeningLesson? {
        val lesson = dao.lesson(lessonId) ?: return null
        val questions = dao.questions(lessonId)
        return ListeningMappers.lesson(
            lesson, dao.audio(lessonId), dao.utterances(lessonId), questions,
            if (questions.isEmpty()) emptyList() else dao.options(questions.map { it.id }),
            dao.tags(lessonId),
        )
    }

    override suspend fun contentHashes(lessonIds: Collection<String>): Map<String, String> =
        if (lessonIds.isEmpty()) emptyMap() else lessonIds.distinct().chunked(SQL_CHUNK).flatMap { dao.contentHashes(it) }.associate { it.id to it.value }

    override suspend fun deletePack(packId: String) = dao.deletePack(packId)

    /**
     * Replaces [info]'s content with [lessons] in ONE transaction (the importer validated them).
     * Learner tables are not touched.
     */
    suspend fun replacePack(info: ListeningPackInfo, lessons: List<ListeningLesson>, storage: PackStorage, rootPath: String, contentSha256: String, now: Instant) {
        dao.replacePack(ListeningMappers.packRows(info, lessons, storage, rootPath, contentSha256, now))
    }

    private companion object {
        /** Stay under SQLite's bound-parameter limit. */
        const val SQL_CHUNK = 500
    }
}

/** Learner data of Listening in Room. Attempts are immutable. */
class OfflineListeningProgressRepository(
    private val dao: ListeningDao,
    private val clock: Clock,
) : ListeningProgressRepository, ListeningSelfReportRepository {

    override suspend fun saveSelfReport(requestId: String, reasons: Set<ListeningDifficultyReason>): Boolean {
        val attempt = dao.attempt(requestId) ?: return false
        val now = clock.millis()
        dao.replaceSelfReport(requestId, reasons.sortedBy { it.ordinal }.map { ListeningSelfReportEntity(requestId, it, attempt.lessonId, attempt.sessionId, now) })
        return true
    }

    override suspend fun selfReport(requestId: String): ListeningSelfReport? = selfReports(dao.selfReportRows(requestId)).firstOrNull()

    override suspend fun selfReportsOfSession(sessionId: String): List<ListeningSelfReport> = selfReports(dao.selfReportRowsOfSession(sessionId))

    override suspend fun allSelfReports(): List<ListeningSelfReport> = selfReports(dao.allSelfReportRows())

    override suspend fun storedPlan(date: LocalDate): DailyListeningPlan? = dao.dailyPlan(date.toString())?.let(ListeningMappers::dailyPlan)

    override suspend fun savePlan(plan: DailyListeningPlan) = dao.upsertDailyPlan(ListeningMappers.dailyPlanRow(plan))

    override suspend fun plansSince(from: LocalDate): List<DailyListeningPlan> = dao.dailyPlansSince(from.toString()).mapNotNull(ListeningMappers::dailyPlan)

    override suspend fun storedDiagnoses(): DiagnosisReport? = ListeningMappers.diagnosisReport(dao.diagnoses())

    override suspend fun saveDiagnoses(report: DiagnosisReport) = dao.replaceDiagnoses(ListeningMappers.diagnosisRows(report, clock.instant()))

    private fun selfReports(rows: List<ListeningSelfReportEntity>) = rows.groupBy { it.requestId }.map { (id, list) ->
        ListeningSelfReport(id, list.first().lessonId, list.first().sessionId, list.map { it.reason }.toSet(), Instant.ofEpochMilli(list.maxOf { it.reportedAt }))
    }

    override suspend fun recordAttempt(answer: ListeningAnswer): RecordListeningAttemptResult {
        require(answer.score in 0.0..1.0) { "score must be in 0..1" }
        require(answer.assistance.listenCount >= 0 && answer.assistance.hintsUsed >= 0) { "counts must be ≥ 0" }
        require(answer.assistance.playbackSpeed > 0f) { "playback speed must be > 0" }
        return when (val row = dao.recordAttempt(ListeningMappers.attemptEntity(answer))) {
            is ListeningRecordRow.Recorded -> RecordListeningAttemptResult.Recorded(ListeningMappers.attempt(row.attempt))
            is ListeningRecordRow.Duplicate -> RecordListeningAttemptResult.Duplicate(ListeningMappers.attempt(row.existing))
            ListeningRecordRow.SlotNotPending -> RecordListeningAttemptResult.SlotNotPending
        }
    }

    override suspend fun recordDictation(answer: ListeningAnswer, record: DictationRecord): RecordListeningAttemptResult {
        require(answer.requestId == record.requestId) { "the record belongs to another answer" }
        require(answer.score in 0.0..1.0 && record.listeningAccuracy in 0.0..1.0) { "score must be in 0..1" }
        return when (val row = dao.recordDictation(ListeningMappers.attemptEntity(answer), ListeningMappers.dictationEntity(record))) {
            is ListeningRecordRow.Recorded -> RecordListeningAttemptResult.Recorded(ListeningMappers.attempt(row.attempt))
            is ListeningRecordRow.Duplicate -> RecordListeningAttemptResult.Duplicate(ListeningMappers.attempt(row.existing))
            ListeningRecordRow.SlotNotPending -> RecordListeningAttemptResult.SlotNotPending
        }
    }

    override suspend fun dictationRecords(): List<DictationRecord> = dao.dictationResults().map(ListeningMappers::dictationRecord)

    override suspend fun attempt(requestId: String): ListeningAttempt? = dao.attempt(requestId)?.let(ListeningMappers::attempt)

    override suspend fun attemptsOfLesson(lessonId: String): List<ListeningAttempt> = dao.attemptsOfLesson(lessonId).map(ListeningMappers::attempt)

    override suspend fun attemptsOfSession(sessionId: String): List<ListeningAttempt> = dao.attemptsOfSession(sessionId).map(ListeningMappers::attempt)

    override suspend fun attemptsBetween(from: Instant?, to: Instant?): List<ListeningAttempt> =
        dao.attemptsBetween(from?.toEpochMilli(), to?.toEpochMilli()).map(ListeningMappers::attempt)

    override suspend fun attemptsOfMode(mode: ListeningMode): List<ListeningAttempt> = dao.attemptsOfMode(mode).map(ListeningMappers::attempt)

    override fun observeAttemptCount(): Flow<Int> = dao.observeAttemptCount()

    override suspend fun resultSummary(lessonId: String?, questionType: ListeningQuestionType?): ListeningResultSummary {
        val r = dao.resultSummary(lessonId, questionType)
        return ListeningResultSummary(
            firstTry = ListeningTally(r.firstAnswered, r.firstCorrect),
            afterHelp = ListeningTally(r.helpAnswered, r.helpCorrect),
            retry = ListeningTally(r.retryAnswered, r.retryCorrect),
            examConditions = ListeningTally(r.examAnswered, r.examCorrect),
        )
    }

    override suspend fun createSession(session: ListeningSession) {
        require(session.slots.map { it.position }.toSet().size == session.slots.size) { "slot positions must be unique" }
        dao.createSession(ListeningMappers.sessionEntity(session), ListeningMappers.slotEntities(session))
    }

    override suspend fun openSession(mode: ListeningMode): ListeningSession? = dao.openSession(mode)?.let { ListeningMappers.session(it, dao.slots(it.id)) }

    override suspend fun session(sessionId: String): ListeningSession? = dao.session(sessionId)?.let { ListeningMappers.session(it, dao.slots(it.id)) }

    override suspend fun setSessionStatus(sessionId: String, status: ListeningSessionStatus, now: Instant) =
        dao.setSessionStatus(sessionId, status, now.toEpochMilli())

    override suspend fun markUnavailableSlots(sessionId: String, currentHashes: Map<String, String>): Int {
        val stale = dao.slots(sessionId).filter { it.state == ListeningSlotState.PENDING && currentHashes[it.lessonId] != it.contentHash }.map { it.position }
        return if (stale.isEmpty()) 0 else dao.markSlotsUnavailable(sessionId, stale)
    }

    override suspend fun attemptCount(): Int = dao.attemptCount()

    override suspend fun trackedSkills(): SkillProfile? {
        val rows = dao.skillProfiles()
        if (rows.isEmpty()) return null
        return ListeningMappers.skillProfile(rows, dao.skillHistory())
    }

    override suspend fun saveTrackedSkills(profile: SkillProfile) {
        val now = clock.instant()
        dao.replaceSkillTracking(ListeningMappers.skillProfileRows(profile, now), ListeningMappers.skillHistoryRows(profile))
    }

    override suspend fun lessonState(lessonId: String, mode: ListeningMode): ListeningLessonState? =
        dao.lessonState(lessonId, mode)?.let(ListeningMappers::lessonState)

    override suspend fun saveLessonState(state: ListeningLessonState) = dao.upsertLessonState(ListeningMappers.lessonStateEntity(state))

    override suspend fun dueLessonStates(now: Instant, limit: Int): List<ListeningLessonState> =
        dao.dueLessonStates(now.toEpochMilli(), limit).map(ListeningMappers::lessonState)

    override suspend fun skillProfile(): ListeningSkillProfile =
        ListeningSkillProfile(dao.skillStates().map(ListeningMappers::skillEstimate).associateBy { it.skill })

    override suspend fun saveSkillEstimates(estimates: Collection<ListeningSkillEstimate>) {
        if (estimates.isEmpty()) return
        val now = clock.instant()
        dao.upsertSkillStates(estimates.map { ListeningMappers.skillStateEntity(it, now) })
    }
}
