package com.n3sensei.app.feature.listening

import com.n3sensei.app.domain.edit.EditableField
import com.n3sensei.app.domain.edit.ExampleDraft
import com.n3sensei.app.domain.edit.SaveResult
import com.n3sensei.app.domain.listening.ListeningAnswer
import com.n3sensei.app.domain.listening.ListeningAttempt
import com.n3sensei.app.domain.listening.ListeningContentPack
import com.n3sensei.app.domain.listening.ListeningDifficultyReason
import com.n3sensei.app.domain.listening.ListeningLesson
import com.n3sensei.app.domain.listening.ListeningLessonFilter
import com.n3sensei.app.domain.listening.ListeningLessonState
import com.n3sensei.app.domain.listening.ListeningLessonSummary
import com.n3sensei.app.domain.listening.ListeningMode
import com.n3sensei.app.domain.listening.ListeningQuestionType
import com.n3sensei.app.domain.listening.ListeningResultSummary
import com.n3sensei.app.domain.listening.ListeningSelfReport
import com.n3sensei.app.domain.listening.ListeningSession
import com.n3sensei.app.domain.listening.ListeningSessionStatus
import com.n3sensei.app.domain.listening.ListeningSkillEstimate
import com.n3sensei.app.domain.listening.ListeningSkillProfile
import com.n3sensei.app.domain.listening.ListeningSlotState
import com.n3sensei.app.domain.listening.ListeningTally
import com.n3sensei.app.domain.listening.ListeningTestData
import com.n3sensei.app.domain.listening.PackStorage
import com.n3sensei.app.domain.listening.RecordListeningAttemptResult
import com.n3sensei.app.domain.listening.dictation.DictationRecord
import com.n3sensei.app.domain.listening.player.ListeningAudioPlayer
import com.n3sensei.app.domain.listening.player.PlaybackItem
import com.n3sensei.app.domain.listening.player.PlaybackSpeed
import com.n3sensei.app.domain.listening.player.PlaybackState
import com.n3sensei.app.domain.listening.player.PlaybackStatus
import com.n3sensei.app.domain.listening.session.LessonProblem
import com.n3sensei.app.domain.model.ItemType
import com.n3sensei.app.domain.repository.ListeningContentRepository
import com.n3sensei.app.domain.repository.ListeningProgressRepository
import com.n3sensei.app.domain.repository.ListeningSelfReportRepository
import com.n3sensei.app.domain.repository.UserContentRepository
import com.n3sensei.app.domain.translate.BookmarkEntry
import com.n3sensei.app.domain.translate.Language
import java.time.Instant
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOf

/** Player that records what it was asked to play. */
class RecordingPlayer(private val missingFiles: Boolean = false) : ListeningAudioPlayer {
    private val _state = MutableStateFlow(PlaybackState())
    override val state: StateFlow<PlaybackState> = _state
    var queue: List<PlaybackItem> = emptyList()
    var speed = PlaybackSpeed.NORMAL
        private set
    var released = false

    override fun setQueue(items: List<PlaybackItem>, playWhenReady: Boolean, startPositionMs: Long, startIndex: Int) {
        queue = items
        _state.value = PlaybackState(
            status = if (playWhenReady) PlaybackStatus.PLAYING else PlaybackStatus.READY, itemId = items.getOrNull(startIndex)?.id, itemIndex = startIndex,
            queueSize = items.size, positionMs = startPositionMs, durationMs = 20_000, speed = speed,
        )
    }
    override fun play() { _state.value = _state.value.copy(status = PlaybackStatus.PLAYING) }
    override fun pause() { if (_state.value.status == PlaybackStatus.PLAYING) _state.value = _state.value.copy(status = PlaybackStatus.READY) }
    override fun replay() { _state.value = _state.value.copy(status = PlaybackStatus.PLAYING, positionMs = 0) }
    override fun seekTo(positionMs: Long) = Unit
    override fun setSpeed(speed: PlaybackSpeed) { this.speed = speed }
    override fun stop() { _state.value = PlaybackState() }
    override fun release() { released = true }
    override suspend fun missingSources(items: List<PlaybackItem>): Set<String> =
        if (missingFiles) items.filterNot { it.isSilence }.map { it.uri }.toSet() else emptySet()

    fun moveTo(index: Int) { _state.value = _state.value.copy(itemIndex = index, itemId = queue[index].id) }
    fun finish() { _state.value = _state.value.copy(status = PlaybackStatus.ENDED, itemId = queue.lastOrNull()?.id, itemIndex = queue.size - 1) }
}

/** In-memory listening content, progress and self-reports, with the Room repositories' rules. */
class FakeListeningStore(lessons: List<ListeningLesson> = listOf(ListeningTestData.lesson("a", ListeningQuestionType.TASK_BASED))) :
    ListeningContentRepository, ListeningProgressRepository, ListeningSelfReportRepository {

    val lessons = lessons.toMutableList()
    private val pack = ListeningContentPack(ListeningTestData.info, PackStorage.FILE, "/packs/p", "x", 0, lessons.size)
    val sessions = linkedMapOf<String, ListeningSession>()
    val attempts = mutableListOf<ListeningAttempt>()
    val reports = linkedMapOf<String, ListeningSelfReport>()
    var failReports = false
    var failRecords = false
    var now: Instant = Instant.parse("2026-12-11T00:00:00Z")

    // Content
    override fun observePacks(): Flow<List<ListeningContentPack>> = flowOf(listOf(pack))
    override suspend fun pack(packId: String) = pack.takeIf { it.id == packId }
    /** Lessons whose files are "not on the device". */
    val missingMediaOf = mutableSetOf<String>()

    override suspend fun lessons(filter: ListeningLessonFilter): List<ListeningLessonSummary> =
        lessons.filter { filter.scope.includes(it.practice) && (filter.questionType == null || (it.practice == null && it.questionType == filter.questionType)) }
            .map { ListeningLessonSummary(it.id, it.packId, it.revision, it.questionType, it.difficulty, it.topic, it.title, it.durationMs, 1, it.reviewStatus, it.contentHash, it.practice) }
    override suspend fun missingMedia(lesson: ListeningLesson): List<LessonProblem> =
        if (lesson.id in missingMediaOf) listOf(LessonProblem.AUDIO_FILE_MISSING) else emptyList()
    override suspend fun lesson(lessonId: String) = lessons.firstOrNull { it.id == lessonId }
    override suspend fun contentHashes(lessonIds: Collection<String>) = lessons.filter { it.id in lessonIds }.associate { it.id to it.contentHash }
    override suspend fun deletePack(packId: String) = Unit

    // Progress
    override suspend fun recordAttempt(answer: ListeningAnswer): RecordListeningAttemptResult {
        if (failRecords) error("disk full")
        attempts.firstOrNull { it.requestId == answer.requestId }?.let { return RecordListeningAttemptResult.Duplicate(it) }
        answer.sessionId?.let { sessions[it] }?.let { s ->
            sessions[s.id] = s.copy(slots = s.slots.map { if (it.position == answer.slotPosition) it.copy(state = ListeningSlotState.ANSWERED) else it })
        }
        val number = attempts.count { it.lessonId == answer.lessonId && it.questionId == answer.questionId } + 1
        val a = ListeningAttempt(answer, number)
        attempts += a
        return RecordListeningAttemptResult.Recorded(a)
    }
    val dictationResults = mutableListOf<DictationRecord>()
    override suspend fun recordDictation(answer: ListeningAnswer, record: DictationRecord): RecordListeningAttemptResult {
        val r = recordAttempt(answer)
        if (r is RecordListeningAttemptResult.Recorded) dictationResults += record
        return r
    }
    override suspend fun dictationRecords(): List<DictationRecord> = dictationResults.toList()
    override suspend fun attempt(requestId: String) = attempts.firstOrNull { it.requestId == requestId }
    override suspend fun attemptsOfLesson(lessonId: String) = attempts.filter { it.lessonId == lessonId }
    override suspend fun attemptsOfSession(sessionId: String) = attempts.filter { it.answer.sessionId == sessionId }
    override suspend fun attemptsBetween(from: Instant?, to: Instant?) = attempts.toList()
    override fun observeAttemptCount(): Flow<Int> = flowOf(attempts.size)
    override suspend fun resultSummary(lessonId: String?, questionType: ListeningQuestionType?) =
        ListeningResultSummary(ListeningTally.EMPTY, ListeningTally.EMPTY, ListeningTally.EMPTY, ListeningTally.EMPTY)
    override suspend fun createSession(session: ListeningSession) { sessions[session.id] = session }
    override suspend fun openSession(mode: ListeningMode) = sessions.values.lastOrNull { it.status == ListeningSessionStatus.ACTIVE && it.mode == mode }
    override suspend fun session(sessionId: String) = sessions[sessionId]
    override suspend fun setSessionStatus(sessionId: String, status: ListeningSessionStatus, now: Instant) {
        sessions[sessionId] = sessions.getValue(sessionId).copy(status = status, completedAt = now)
    }
    override suspend fun markUnavailableSlots(sessionId: String, currentHashes: Map<String, String>) = 0
    override suspend fun lessonState(lessonId: String, mode: ListeningMode): ListeningLessonState? = null
    override suspend fun saveLessonState(state: ListeningLessonState) = Unit
    override suspend fun dueLessonStates(now: Instant, limit: Int): List<ListeningLessonState> = emptyList()
    override suspend fun skillProfile() = ListeningSkillProfile(emptyMap())
    override suspend fun allSelfReports() = reports.values.toList()
    val plans = sortedMapOf<java.time.LocalDate, com.n3sensei.app.domain.listening.recommend.DailyListeningPlan>()
    var planSaves = 0
    override suspend fun storedPlan(date: java.time.LocalDate) = plans[date]
    override suspend fun savePlan(plan: com.n3sensei.app.domain.listening.recommend.DailyListeningPlan) { plans[plan.date] = plan; planSaves++ }
    override suspend fun plansSince(from: java.time.LocalDate) = plans.tailMap(from).values.toList()
    var diagnoses: com.n3sensei.app.domain.listening.diagnosis.DiagnosisReport? = null
    var diagnosisSaves = 0
    override suspend fun storedDiagnoses() = diagnoses
    override suspend fun saveDiagnoses(report: com.n3sensei.app.domain.listening.diagnosis.DiagnosisReport) { diagnoses = report; diagnosisSaves++ }
    var tracked: com.n3sensei.app.domain.listening.skill.SkillProfile? = null
    var trackedSaves = 0
    override suspend fun trackedSkills() = tracked
    override suspend fun saveTrackedSkills(profile: com.n3sensei.app.domain.listening.skill.SkillProfile) { tracked = profile; trackedSaves++ }
    override suspend fun saveSkillEstimates(estimates: Collection<ListeningSkillEstimate>) = Unit

    // Self-reports
    override suspend fun saveSelfReport(requestId: String, reasons: Set<ListeningDifficultyReason>): Boolean {
        if (failReports) error("disk full")
        val a = attempt(requestId) ?: return false
        if (reasons.isEmpty()) reports.remove(requestId) else reports[requestId] = ListeningSelfReport(requestId, a.lessonId, a.answer.sessionId, reasons, now)
        return true
    }
    override suspend fun selfReport(requestId: String) = reports[requestId]
    override suspend fun selfReportsOfSession(sessionId: String) = reports.values.filter { it.sessionId == sessionId }
}

/** "Từ của tôi": records added words; one spelling+reading is a duplicate. */
class FakeMyWords : UserContentRepository {
    val words = linkedMapOf<String, Map<EditableField, String>>()
    var fail = false
    override suspend fun addWord(values: Map<EditableField, String>, linkedKanji: Set<String>, allowDuplicate: Boolean): SaveResult {
        if (fail) return SaveResult.Failed
        words.entries.firstOrNull { it.value[EditableField.WORD_EXPRESSION] == values[EditableField.WORD_EXPRESSION] && it.value[EditableField.WORD_READING] == values[EditableField.WORD_READING] }
            ?.let { return SaveResult.DuplicateWord(it.key, "Từ của tôi") }
        val id = "user-w-${words.size + 1}"
        words[id] = values
        return SaveResult.Saved(id)
    }
    override suspend fun saveBookmark(entry: BookmarkEntry) = error("unused")
    override fun observeBookmark(sourceLanguage: Language, key: String): Flow<String?> = error("unused")
    override suspend fun load(type: ItemType, id: String) = error("unused")
    override suspend fun save(type: ItemType, id: String, values: Map<EditableField, String>, linkedKanji: Set<String>?, allowDuplicate: Boolean) = error("unused")
    override suspend fun revert(type: ItemType, id: String) = error("unused")
    override suspend fun deleteWord(id: String) = error("unused")
    override suspend fun kanjiChoices(text: String) = error("unused")
    override suspend fun kanjiExamples(kanjiId: String) = error("unused")
    override suspend fun saveKanjiExample(kanjiId: String, exampleId: String?, draft: ExampleDraft) = error("unused")
    override suspend fun deleteKanjiExample(exampleId: String) = error("unused")
    override suspend fun countOrphans() = error("unused")
}
