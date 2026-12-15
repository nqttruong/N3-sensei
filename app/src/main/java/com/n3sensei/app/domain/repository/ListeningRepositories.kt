package com.n3sensei.app.domain.repository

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
import com.n3sensei.app.domain.listening.ListeningQuestionType
import com.n3sensei.app.domain.listening.ListeningResultSummary
import com.n3sensei.app.domain.listening.ListeningSelfReport
import com.n3sensei.app.domain.listening.ListeningSession
import com.n3sensei.app.domain.listening.ListeningSessionStatus
import com.n3sensei.app.domain.listening.ListeningSkillEstimate
import com.n3sensei.app.domain.listening.ListeningSkillProfile
import com.n3sensei.app.domain.listening.PackStorage
import com.n3sensei.app.domain.listening.RecordListeningAttemptResult
import com.n3sensei.app.domain.listening.diagnosis.DiagnosisReport
import com.n3sensei.app.domain.listening.dictation.DictationRecord
import com.n3sensei.app.domain.listening.recommend.DailyListeningPlan
import com.n3sensei.app.domain.listening.session.LessonProblem
import com.n3sensei.app.domain.listening.session.ListeningLessonCheck
import com.n3sensei.app.domain.listening.skill.SkillProfile
import com.n3sensei.app.domain.listening.validation.ListeningIssue
import java.time.Instant
import java.time.LocalDate
import kotlinx.coroutines.flow.Flow

/** Listening content: installed packs and their lessons. Read-only apart from install / delete. */
interface ListeningContentRepository {
    fun observePacks(): Flow<List<ListeningContentPack>>

    suspend fun pack(packId: String): ListeningContentPack?

    /** Lessons matching [filter], in pack then sort order. */
    suspend fun lessons(filter: ListeningLessonFilter = ListeningLessonFilter()): List<ListeningLessonSummary>

    /** Installed lessons that have Chunk Listening drills, whole (pack order). */
    suspend fun chunkDrillLessons(): List<ListeningLesson> =
        lessons(ListeningLessonFilter(scope = LessonScope.ALL)).mapNotNull { lesson(it.id) }.filter { it.chunkDrills.isNotEmpty() }

    /** Installed lessons that have dictation items, whole (pack order). */
    suspend fun dictationLessons(): List<ListeningLesson> =
        lessons(ListeningLessonFilter(scope = LessonScope.ALL)).mapNotNull { lesson(it.id) }.filter { it.dictations.isNotEmpty() }

    /** The full lesson (script, audio, questions), or null if no installed pack has it. */
    suspend fun lesson(lessonId: String): ListeningLesson?

    /** The lesson's audio and picture files that are not on the device, as problems (none known without a file check). */
    suspend fun missingMedia(lesson: ListeningLesson): List<LessonProblem> = emptyList()

    /**
     * Every installed lesson of [scope] that cannot be practised in its own mode, with why ([ListeningLessonCheck.readiness]
     * and [missingMedia]); a lesson that is absent is ready. Screens show no start button for these, and sessions,
     * plans and exercises never pick them. Their learner history stays.
     */
    suspend fun unavailableLessons(scope: LessonScope = LessonScope.ALL): Map<String, List<LessonProblem>> {
        val lessons = lessons(ListeningLessonFilter(scope = scope)).mapNotNull { lesson(it.id) }
        val known = lessons.associateBy { it.id }
        return lessons.associate { it.id to (ListeningLessonCheck.readiness(it, known) + missingMedia(it)).distinct() }.filterValues { it.isNotEmpty() }
    }

    /** Content hash of each id that is installed (absent ids: not installed). */
    suspend fun contentHashes(lessonIds: Collection<String>): Map<String, String>

    /** Removes a pack's content. Learner data (attempts, sessions, states, profile) stays. */
    suspend fun deletePack(packId: String)
}

/** Where pack.json and its files come from. */
data class ListeningPackSource(val storage: PackStorage, val rootPath: String)

data class ListeningImportOptions(
    /** Release: only APPROVED lessons (D6). Tests and debug tools may accept drafts. */
    val requireApproved: Boolean = true,
    /** Re-install the same or an older version (the learner confirmed). */
    val allowSameOrOlderVersion: Boolean = false,
)

/** Result of one pack import. Learner data is never touched, whatever the outcome. */
data class ListeningImportReport(
    val outcome: Outcome,
    val packId: String?,
    val contentVersion: Int?,
    val previousVersion: Int?,
    val issues: List<ListeningIssue>,
    val lessonCount: Int = 0,
    val databaseError: String? = null,
) {
    enum class Outcome {
        /** Written in one transaction. */
        IMPORTED,

        /** Nothing written: the same version is installed. */
        UP_TO_DATE,

        /** The same version is installed, but some of its files were missing or damaged: copied again from the archive (no database change). */
        REPAIRED,

        /** Nothing written: a newer version is installed. */
        OLDER_VERSION,

        /** Nothing written: invalid pack (see issues) or a database error; the installed content is unchanged. */
        FAILED,
    }
}

interface ListeningPackInstaller {
    suspend fun import(packJson: String, source: ListeningPackSource, options: ListeningImportOptions = ListeningImportOptions()): ListeningImportReport
}

/** A listening content pack archive (.n3lpack) to install. */
sealed interface ListeningArchiveSource {
    /** A file the learner picked (a content:// or file:// URI). */
    data class LocalFile(val uri: String) : ListeningArchiveSource

    /** An archive shipped inside the app (assets/listening-packs/<name>.n3lpack). */
    data class Bundled(val name: String) : ListeningArchiveSource
}

data class ListeningImportProgress(val stage: Stage, val doneBytes: Long = 0, val totalBytes: Long? = null) {
    enum class Stage { READING, VERIFYING, SAVING }

    /** 0..1 while the size is known, otherwise null (indeterminate). */
    val fraction: Float? get() = totalBytes?.takeIf { it > 0 }?.let { (doneBytes.toFloat() / it).coerceIn(0f, 1f) }
}

/**
 * Installs content pack archives: unzip into a private staging directory with limits and path checks,
 * verify the manifest (versions, every file's size and sha256, audio and pictures readable), move the
 * directory into place, then import pack.json in one Room transaction. Any failure leaves the
 * installed content and every learner record as they were.
 */
interface ListeningArchiveInstaller {
    /** Names of the archives shipped with the app (empty when none). */
    suspend fun bundledArchives(): List<String>

    suspend fun install(
        source: ListeningArchiveSource,
        allowSameOrOlderVersion: Boolean = false,
        onProgress: (ListeningImportProgress) -> Unit = {},
    ): ListeningImportReport
}

/** Learner data of the Listening module. Attempts are immutable: there is no update or delete. */
/**
 * The learner's self-reported difficulty reasons per answer (Listening only). Evidence of what the
 * learner felt, never a conclusion about a weakness.
 */
interface ListeningSelfReportRepository {
    /**
     * Replaces the reasons of the attempt [requestId] (empty clears them). False when no such attempt
     * is stored (nothing written).
     */
    suspend fun saveSelfReport(requestId: String, reasons: Set<ListeningDifficultyReason>): Boolean

    suspend fun selfReport(requestId: String): ListeningSelfReport?

    suspend fun selfReportsOfSession(sessionId: String): List<ListeningSelfReport>

    /** Every stored report (error diagnosis reads them as the learner's view). */
    suspend fun allSelfReports(): List<ListeningSelfReport> = emptyList()
}

interface ListeningProgressRepository {
    /**
     * Stores [answer] with its attempt number, and in the SAME transaction marks its session slot
     * ANSWERED and touches the session. A repeated request id writes nothing.
     */
    suspend fun recordAttempt(answer: ListeningAnswer): RecordListeningAttemptResult

    suspend fun attempt(requestId: String): ListeningAttempt?

    /** Attempts of a lesson, oldest first. */
    suspend fun attemptsOfLesson(lessonId: String): List<ListeningAttempt>

    suspend fun attemptsOfSession(sessionId: String): List<ListeningAttempt>

    /** Attempts completed in [from, to) (both null: all), oldest first. */
    suspend fun attemptsBetween(from: Instant?, to: Instant?): List<ListeningAttempt>

    /** A dictation answer and its scores / error evidence, in ONE transaction; a repeated request id writes nothing. */
    suspend fun recordDictation(answer: ListeningAnswer, record: DictationRecord): RecordListeningAttemptResult = recordAttempt(answer)

    /** Every stored dictation result, oldest first. */
    suspend fun dictationRecords(): List<DictationRecord> = emptyList()

    /** Every attempt in [mode], oldest first. */
    suspend fun attemptsOfMode(mode: ListeningMode): List<ListeningAttempt> = attemptsBetween(null, null).filter { it.answer.mode == mode }

    fun observeAttemptCount(): Flow<Int>

    /** Results split into first try / after help / retry (optionally for one lesson or question type). */
    suspend fun resultSummary(lessonId: String? = null, questionType: ListeningQuestionType? = null): ListeningResultSummary

    // ---- Sessions ----

    /** Stores [session] with its slots; an ACTIVE or PAUSED session already there becomes ABANDONED in the same transaction. */
    suspend fun createSession(session: ListeningSession)

    /** The ACTIVE or PAUSED session, if any. */
    suspend fun openSession(mode: ListeningMode = ListeningMode.EXAM): ListeningSession?

    suspend fun session(sessionId: String): ListeningSession?

    suspend fun setSessionStatus(sessionId: String, status: ListeningSessionStatus, now: Instant)

    /** Marks the PENDING slots whose lesson is gone or changed (hash differs) UNAVAILABLE; returns how many. */
    suspend fun markUnavailableSlots(sessionId: String, currentHashes: Map<String, String>): Int

    // ---- Schedule and skill profile ----

    suspend fun lessonState(lessonId: String, mode: ListeningMode): ListeningLessonState?

    suspend fun saveLessonState(state: ListeningLessonState)

    suspend fun dueLessonStates(now: Instant, limit: Int): List<ListeningLessonState>

    suspend fun skillProfile(): ListeningSkillProfile

    suspend fun saveSkillEstimates(estimates: Collection<ListeningSkillEstimate>)

    // ---- Skill tracking (giai đoạn 7.1): a cache of the attempts, recomputed by ListeningSkillTracker ----

    /** Stored answers (all modes). */
    suspend fun attemptCount(): Int = attemptsBetween(null, null).size

    /** The stored profile with its score evolution; null before the first computation. */
    suspend fun trackedSkills(): SkillProfile? = null

    /** Replaces the stored profile and evolution. */
    suspend fun saveTrackedSkills(profile: SkillProfile) = Unit

    // ---- Error diagnosis (giai đoạn 7.2): a cache, recomputed by ListeningDiagnosisService ----

    suspend fun storedDiagnoses(): DiagnosisReport? = null

    suspend fun saveDiagnoses(report: DiagnosisReport) = Unit

    // ---- Daily listening plan (giai đoạn 7.3): one per day ----

    suspend fun storedPlan(date: LocalDate): DailyListeningPlan? = null

    /** Replaces the plan of its date. */
    suspend fun savePlan(plan: DailyListeningPlan) = Unit

    /** Plans from [from] (inclusive), oldest first. */
    suspend fun plansSince(from: LocalDate): List<DailyListeningPlan> = emptyList()
}
