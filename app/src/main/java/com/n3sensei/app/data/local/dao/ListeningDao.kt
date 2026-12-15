package com.n3sensei.app.data.local.dao

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Embedded
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import com.n3sensei.app.data.local.entity.ListeningAttemptEntity
import com.n3sensei.app.data.local.entity.ListeningAudioEntity
import com.n3sensei.app.data.local.entity.ListeningDailyPlanEntity
import com.n3sensei.app.data.local.entity.ListeningDiagnosisEntity
import com.n3sensei.app.data.local.entity.ListeningDictationResultEntity
import com.n3sensei.app.data.local.entity.ListeningLessonEntity
import com.n3sensei.app.data.local.entity.ListeningLessonStateEntity
import com.n3sensei.app.data.local.entity.ListeningLessonTagEntity
import com.n3sensei.app.data.local.entity.ListeningOptionEntity
import com.n3sensei.app.data.local.entity.ListeningPackEntity
import com.n3sensei.app.data.local.entity.ListeningQuestionEntity
import com.n3sensei.app.data.local.entity.ListeningSelfReportEntity
import com.n3sensei.app.data.local.entity.ListeningSessionEntity
import com.n3sensei.app.data.local.entity.ListeningSessionSlotEntity
import com.n3sensei.app.data.local.entity.ListeningSkillHistoryEntity
import com.n3sensei.app.data.local.entity.ListeningSkillProfileEntity
import com.n3sensei.app.data.local.entity.ListeningSkillStateEntity
import com.n3sensei.app.data.local.entity.ListeningUtteranceEntity
import com.n3sensei.app.domain.listening.ContentReviewStatus
import com.n3sensei.app.domain.listening.ListeningMode
import com.n3sensei.app.domain.listening.ListeningPracticeKind
import com.n3sensei.app.domain.listening.ListeningQuestionType
import com.n3sensei.app.domain.listening.ListeningSessionStatus
import com.n3sensei.app.domain.listening.ListeningSkill
import com.n3sensei.app.domain.listening.ListeningSlotState
import kotlinx.coroutines.flow.Flow

/** All content rows of one pack, written together by [ListeningDao.replacePack]. */
data class ListeningPackRows(
    val pack: ListeningPackEntity,
    val lessons: List<ListeningLessonEntity>,
    val audio: List<ListeningAudioEntity>,
    val utterances: List<ListeningUtteranceEntity>,
    val questions: List<ListeningQuestionEntity>,
    val options: List<ListeningOptionEntity>,
    val tags: List<ListeningLessonTagEntity>,
)

data class ListeningPackRow(
    @Embedded val pack: ListeningPackEntity,
    @ColumnInfo(name = "lesson_count") val lessonCount: Int,
)

data class ListeningLessonSummaryRow(
    val id: String,
    @ColumnInfo(name = "pack_id") val packId: String,
    val revision: Int,
    @ColumnInfo(name = "question_type") val questionType: ListeningQuestionType,
    val difficulty: Int,
    val topic: String,
    val title: String,
    @ColumnInfo(name = "duration_ms") val durationMs: Long,
    @ColumnInfo(name = "question_count") val questionCount: Int,
    @ColumnInfo(name = "review_status") val reviewStatus: ContentReviewStatus,
    @ColumnInfo(name = "content_hash") val contentHash: String,
    @ColumnInfo(name = "practice_kind") val practiceKind: ListeningPracticeKind? = null,
)

data class ListeningIdValueRow(val id: String, val value: String)

data class ListeningInstalledLessonRow(val id: String, val revision: Int, @ColumnInfo(name = "content_hash") val contentHash: String)

data class ListeningResultSummaryRow(
    @ColumnInfo(name = "first_answered") val firstAnswered: Int,
    @ColumnInfo(name = "first_correct") val firstCorrect: Int,
    @ColumnInfo(name = "help_answered") val helpAnswered: Int,
    @ColumnInfo(name = "help_correct") val helpCorrect: Int,
    @ColumnInfo(name = "retry_answered") val retryAnswered: Int,
    @ColumnInfo(name = "retry_correct") val retryCorrect: Int,
    @ColumnInfo(name = "exam_answered") val examAnswered: Int,
    @ColumnInfo(name = "exam_correct") val examCorrect: Int,
)

/** Outcome of [ListeningDao.recordAttempt]. */
sealed interface ListeningRecordRow {
    data class Recorded(val attempt: ListeningAttemptEntity) : ListeningRecordRow
    data class Duplicate(val existing: ListeningAttemptEntity) : ListeningRecordRow
    data object SlotNotPending : ListeningRecordRow
}

@Dao
abstract class ListeningDao {

    // ---- Content: write ----

    @Query("DELETE FROM listening_packs WHERE id = :packId")
    abstract suspend fun deletePack(packId: String)

    @Insert protected abstract suspend fun insertPack(pack: ListeningPackEntity)
    @Insert protected abstract suspend fun insertLessons(rows: List<ListeningLessonEntity>)
    @Insert protected abstract suspend fun insertAudio(rows: List<ListeningAudioEntity>)
    @Insert protected abstract suspend fun insertUtterances(rows: List<ListeningUtteranceEntity>)
    @Insert protected abstract suspend fun insertQuestions(rows: List<ListeningQuestionEntity>)
    @Insert protected abstract suspend fun insertOptions(rows: List<ListeningOptionEntity>)
    @Insert protected abstract suspend fun insertTags(rows: List<ListeningLessonTagEntity>)

    /**
     * Replaces the content of [rows].pack in one transaction: the old content rows go (CASCADE
     * inside the content tables only), the new ones come in. Learner tables are not touched. Any
     * failure rolls the whole replacement back, so the content installed before stays.
     */
    @Transaction
    open suspend fun replacePack(rows: ListeningPackRows) {
        deletePack(rows.pack.id)
        insertPack(rows.pack)
        insertLessons(rows.lessons)
        insertAudio(rows.audio)
        insertUtterances(rows.utterances)
        insertQuestions(rows.questions)
        insertOptions(rows.options)
        insertTags(rows.tags)
    }

    // ---- Content: read ----

    @Query(
        """
        SELECT p.*, (SELECT COUNT(*) FROM listening_lessons l WHERE l.pack_id = p.id) AS lesson_count
        FROM listening_packs p ORDER BY p.id
        """,
    )
    abstract fun observePacks(): Flow<List<ListeningPackRow>>

    @Query("SELECT p.*, (SELECT COUNT(*) FROM listening_lessons l WHERE l.pack_id = p.id) AS lesson_count FROM listening_packs p WHERE p.id = :packId")
    abstract suspend fun pack(packId: String): ListeningPackRow?

    @Query(
        """
        SELECT l.id, l.pack_id, l.revision, l.question_type, l.difficulty, l.topic, l.title, l.duration_ms,
               (SELECT COUNT(*) FROM listening_questions q WHERE q.lesson_id = l.id) AS question_count,
               l.review_status, l.content_hash, l.practice_kind
        FROM listening_lessons l
        WHERE ((:jlpt AND l.practice_kind IS NULL) OR (:practice AND l.practice_kind IS NOT NULL))
          AND (:questionType IS NULL OR l.question_type = :questionType)
          AND (:minDifficulty IS NULL OR l.difficulty >= :minDifficulty)
          AND (:maxDifficulty IS NULL OR l.difficulty <= :maxDifficulty)
          AND (:packId IS NULL OR l.pack_id = :packId)
          AND (:skill IS NULL OR EXISTS (SELECT 1 FROM listening_lesson_tags t WHERE t.lesson_id = l.id AND t.kind = 'SKILL' AND t.tag = :skill))
          AND (:grammar IS NULL OR EXISTS (SELECT 1 FROM listening_lesson_tags t WHERE t.lesson_id = l.id AND t.kind = 'GRAMMAR' AND t.tag = :grammar))
          AND (:vocabulary IS NULL OR EXISTS (SELECT 1 FROM listening_lesson_tags t WHERE t.lesson_id = l.id AND t.kind = 'VOCABULARY' AND t.tag = :vocabulary))
        ORDER BY l.pack_id, l.sort_order
        """,
    )
    abstract suspend fun lessonSummaries(
        questionType: ListeningQuestionType?,
        minDifficulty: Int?,
        maxDifficulty: Int?,
        packId: String?,
        skill: String?,
        grammar: String?,
        vocabulary: String?,
        jlpt: Boolean = true,
        practice: Boolean = false,
    ): List<ListeningLessonSummaryRow>

    @Query("SELECT * FROM listening_lessons WHERE id = :lessonId")
    abstract suspend fun lesson(lessonId: String): ListeningLessonEntity?

    @Query("SELECT id FROM listening_lessons WHERE chunk_drills_json != '[]' ORDER BY pack_id, sort_order")
    abstract suspend fun lessonIdsWithChunkDrills(): List<String>

    @Query("SELECT id FROM listening_lessons WHERE dictations_json != '[]' ORDER BY pack_id, sort_order")
    abstract suspend fun lessonIdsWithDictations(): List<String>

    @Query("SELECT * FROM listening_attempts WHERE mode = :mode ORDER BY completed_at, rowid")
    abstract suspend fun attemptsOfMode(mode: ListeningMode): List<ListeningAttemptEntity>

    @Query("SELECT * FROM listening_audio WHERE lesson_id = :lessonId ORDER BY sort_order")
    abstract suspend fun audio(lessonId: String): List<ListeningAudioEntity>

    @Query("SELECT * FROM listening_utterances WHERE lesson_id = :lessonId ORDER BY idx")
    abstract suspend fun utterances(lessonId: String): List<ListeningUtteranceEntity>

    @Query("SELECT * FROM listening_questions WHERE lesson_id = :lessonId ORDER BY sort_order")
    abstract suspend fun questions(lessonId: String): List<ListeningQuestionEntity>

    @Query("SELECT * FROM listening_options WHERE question_id IN (:questionIds) ORDER BY question_id, sort_order")
    abstract suspend fun options(questionIds: List<String>): List<ListeningOptionEntity>

    @Query("SELECT * FROM listening_lesson_tags WHERE lesson_id = :lessonId ORDER BY kind, tag")
    abstract suspend fun tags(lessonId: String): List<ListeningLessonTagEntity>

    @Query("SELECT id, content_hash AS value FROM listening_lessons WHERE id IN (:lessonIds)")
    abstract suspend fun contentHashes(lessonIds: List<String>): List<ListeningIdValueRow>

    /** Pack of every installed lesson (for ID_OF_ANOTHER_PACK). */
    @Query("SELECT id, pack_id AS value FROM listening_lessons")
    abstract suspend fun lessonOwners(): List<ListeningIdValueRow>

    @Query("SELECT q.id AS id, l.pack_id AS value FROM listening_questions q JOIN listening_lessons l ON l.id = q.lesson_id")
    abstract suspend fun questionOwners(): List<ListeningIdValueRow>

    @Query("SELECT id, revision, content_hash FROM listening_lessons WHERE pack_id = :packId")
    abstract suspend fun installedLessons(packId: String): List<ListeningInstalledLessonRow>

    // ---- Attempts ----

    @Query("SELECT * FROM listening_attempts WHERE request_id = :requestId")
    abstract suspend fun attempt(requestId: String): ListeningAttemptEntity?

    @Query(
        """
        SELECT COUNT(*) FROM listening_attempts
        WHERE lesson_id = :lessonId AND question_id IS :questionId AND utterance_index IS :utteranceIndex AND mode = :mode
        """,
    )
    protected abstract suspend fun countAttempts(lessonId: String, questionId: String?, utteranceIndex: Int?, mode: ListeningMode): Int

    @Insert(onConflict = OnConflictStrategy.ABORT)
    protected abstract suspend fun insertAttempt(attempt: ListeningAttemptEntity)

    @Query("SELECT * FROM listening_session_slots WHERE session_id = :sessionId AND position = :position")
    protected abstract suspend fun slot(sessionId: String, position: Int): ListeningSessionSlotEntity?

    @Query("UPDATE listening_session_slots SET state = :state WHERE session_id = :sessionId AND position = :position")
    protected abstract suspend fun setSlotState(sessionId: String, position: Int, state: ListeningSlotState)

    @Query("UPDATE listening_sessions SET last_activity_at = MAX(last_activity_at, :now) WHERE id = :sessionId")
    protected abstract suspend fun touchSession(sessionId: String, now: Long)

    /**
     * One answer in ONE transaction: numbered (attempts so far at the same lesson / question /
     * utterance / mode, plus one), inserted, its slot ANSWERED and its session touched. A repeated
     * request id writes nothing (Duplicate); a slot that is not PENDING writes nothing.
     * The given [attempt]'s attemptNumber is ignored.
     */
    @Transaction
    open suspend fun recordAttempt(attempt: ListeningAttemptEntity): ListeningRecordRow {
        attempt(attempt.requestId)?.let { return ListeningRecordRow.Duplicate(it) }
        val session = attempt.sessionId
        val position = attempt.slotPosition
        if (session != null && position != null) {
            val slot = slot(session, position)
            if (slot != null && slot.state != ListeningSlotState.PENDING) return ListeningRecordRow.SlotNotPending
        }
        val numbered = attempt.copy(attemptNumber = countAttempts(attempt.lessonId, attempt.questionId, attempt.utteranceIndex, attempt.mode) + 1)
        insertAttempt(numbered)
        if (session != null) {
            if (position != null) setSlotState(session, position, ListeningSlotState.ANSWERED)
            touchSession(session, attempt.completedAt)
        }
        return ListeningRecordRow.Recorded(numbered)
    }

    @Query("SELECT * FROM listening_attempts WHERE lesson_id = :lessonId ORDER BY completed_at, rowid")
    abstract suspend fun attemptsOfLesson(lessonId: String): List<ListeningAttemptEntity>

    @Query("SELECT * FROM listening_attempts WHERE session_id = :sessionId ORDER BY completed_at, rowid")
    abstract suspend fun attemptsOfSession(sessionId: String): List<ListeningAttemptEntity>

    // ---- Dictation results (v25) ----

    @Insert(onConflict = OnConflictStrategy.ABORT)
    protected abstract suspend fun insertDictationResult(row: ListeningDictationResultEntity)

    @Query("SELECT * FROM listening_dictation_results ORDER BY rowid")
    abstract suspend fun dictationResults(): List<ListeningDictationResultEntity>

    @Query("SELECT * FROM listening_dictation_results WHERE request_id = :requestId")
    abstract suspend fun dictationResult(requestId: String): ListeningDictationResultEntity?

    /** The attempt and its result in ONE transaction; a repeated request id writes neither. */
    @Transaction
    open suspend fun recordDictation(attempt: ListeningAttemptEntity, result: ListeningDictationResultEntity): ListeningRecordRow {
        val row = recordAttempt(attempt)
        if (row is ListeningRecordRow.Recorded) insertDictationResult(result)
        return row
    }

    // ---- Self-reports (v23) ----

    @Query("SELECT * FROM listening_self_reports WHERE request_id = :requestId ORDER BY reason")
    abstract suspend fun selfReportRows(requestId: String): List<ListeningSelfReportEntity>

    @Query("SELECT * FROM listening_self_reports WHERE session_id = :sessionId ORDER BY request_id, reason")
    abstract suspend fun selfReportRowsOfSession(sessionId: String): List<ListeningSelfReportEntity>

    @Query("SELECT * FROM listening_self_reports ORDER BY request_id, reason")
    abstract suspend fun allSelfReportRows(): List<ListeningSelfReportEntity>

    @Query("DELETE FROM listening_self_reports WHERE request_id = :requestId")
    protected abstract suspend fun deleteSelfReport(requestId: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    protected abstract suspend fun insertSelfReportRows(rows: List<ListeningSelfReportEntity>)

    /** Replaces the reasons of one attempt in one transaction (an empty list clears them). */
    @Transaction
    open suspend fun replaceSelfReport(requestId: String, rows: List<ListeningSelfReportEntity>) {
        deleteSelfReport(requestId)
        if (rows.isNotEmpty()) insertSelfReportRows(rows)
    }

    @Query(
        """
        SELECT * FROM listening_attempts
        WHERE (:from IS NULL OR completed_at >= :from) AND (:to IS NULL OR completed_at < :to)
        ORDER BY completed_at, rowid
        """,
    )
    abstract suspend fun attemptsBetween(from: Long?, to: Long?): List<ListeningAttemptEntity>

    @Query("SELECT COUNT(*) FROM listening_attempts")
    abstract fun observeAttemptCount(): Flow<Int>

    /** Graded attempts split as ListeningAttemptKind (help = transcript or hint). */
    @Query(
        """
        SELECT
          COALESCE(SUM(CASE WHEN transcript_shown = 0 AND hints_used = 0 AND attempt_number = 1 THEN 1 ELSE 0 END), 0) AS first_answered,
          COALESCE(SUM(CASE WHEN transcript_shown = 0 AND hints_used = 0 AND attempt_number = 1 AND correct = 1 THEN 1 ELSE 0 END), 0) AS first_correct,
          COALESCE(SUM(CASE WHEN transcript_shown = 1 OR hints_used > 0 THEN 1 ELSE 0 END), 0) AS help_answered,
          COALESCE(SUM(CASE WHEN (transcript_shown = 1 OR hints_used > 0) AND correct = 1 THEN 1 ELSE 0 END), 0) AS help_correct,
          COALESCE(SUM(CASE WHEN transcript_shown = 0 AND hints_used = 0 AND attempt_number > 1 THEN 1 ELSE 0 END), 0) AS retry_answered,
          COALESCE(SUM(CASE WHEN transcript_shown = 0 AND hints_used = 0 AND attempt_number > 1 AND correct = 1 THEN 1 ELSE 0 END), 0) AS retry_correct,
          COALESCE(SUM(CASE WHEN transcript_shown = 0 AND hints_used = 0 AND attempt_number = 1 AND listen_count <= 1 AND playback_speed = 1.0 THEN 1 ELSE 0 END), 0) AS exam_answered,
          COALESCE(SUM(CASE WHEN transcript_shown = 0 AND hints_used = 0 AND attempt_number = 1 AND listen_count <= 1 AND playback_speed = 1.0 AND correct = 1 THEN 1 ELSE 0 END), 0) AS exam_correct
        FROM listening_attempts
        WHERE correct IS NOT NULL AND mode = 'EXAM'
          AND (:lessonId IS NULL OR lesson_id = :lessonId)
          AND (:questionType IS NULL OR question_type = :questionType)
        """,
    )
    abstract suspend fun resultSummary(lessonId: String?, questionType: ListeningQuestionType?): ListeningResultSummaryRow

    // ---- Sessions ----

    /** Only sessions of the same mode: a quick-response session does not end an open exam session. */
    @Query("UPDATE listening_sessions SET status = 'ABANDONED', last_activity_at = MAX(last_activity_at, :now) WHERE status IN ('ACTIVE', 'PAUSED') AND mode = :mode")
    protected abstract suspend fun abandonOpenSessions(now: Long, mode: ListeningMode)

    @Insert protected abstract suspend fun insertSession(session: ListeningSessionEntity)
    @Insert protected abstract suspend fun insertSlots(slots: List<ListeningSessionSlotEntity>)

    @Transaction
    open suspend fun createSession(session: ListeningSessionEntity, slots: List<ListeningSessionSlotEntity>) {
        abandonOpenSessions(session.startedAt, session.mode)
        insertSession(session)
        insertSlots(slots)
    }

    @Query("SELECT * FROM listening_sessions WHERE status IN ('ACTIVE', 'PAUSED') AND mode = :mode ORDER BY last_activity_at DESC LIMIT 1")
    abstract suspend fun openSession(mode: ListeningMode): ListeningSessionEntity?

    @Query("SELECT * FROM listening_sessions WHERE id = :sessionId")
    abstract suspend fun session(sessionId: String): ListeningSessionEntity?

    @Query("SELECT * FROM listening_session_slots WHERE session_id = :sessionId ORDER BY position")
    abstract suspend fun slots(sessionId: String): List<ListeningSessionSlotEntity>

    @Query(
        """
        UPDATE listening_sessions SET status = :status, last_activity_at = MAX(last_activity_at, :now),
          completed_at = CASE WHEN :status = 'COMPLETED' THEN :now ELSE completed_at END
        WHERE id = :sessionId
        """,
    )
    abstract suspend fun setSessionStatus(sessionId: String, status: ListeningSessionStatus, now: Long)

    @Query("UPDATE listening_session_slots SET state = 'UNAVAILABLE' WHERE session_id = :sessionId AND position IN (:positions) AND state = 'PENDING'")
    abstract suspend fun markSlotsUnavailable(sessionId: String, positions: List<Int>): Int

    // ---- Lesson states and skill profile ----

    @Query("SELECT * FROM listening_lesson_states WHERE lesson_id = :lessonId AND mode = :mode")
    abstract suspend fun lessonState(lessonId: String, mode: ListeningMode): ListeningLessonStateEntity?

    @Upsert
    abstract suspend fun upsertLessonState(state: ListeningLessonStateEntity)

    @Query("SELECT * FROM listening_lesson_states WHERE due_at IS NOT NULL AND due_at <= :now ORDER BY due_at LIMIT :limit")
    abstract suspend fun dueLessonStates(now: Long, limit: Int): List<ListeningLessonStateEntity>

    @Query("SELECT * FROM listening_skill_states")
    abstract suspend fun skillStates(): List<ListeningSkillStateEntity>

    @Upsert
    abstract suspend fun upsertSkillStates(states: List<ListeningSkillStateEntity>)

    // ---- Skill tracking (a cache of the attempts) ----

    @Query("SELECT COUNT(*) FROM listening_attempts")
    abstract suspend fun attemptCount(): Int

    @Query("SELECT * FROM listening_skill_profiles")
    abstract suspend fun skillProfiles(): List<ListeningSkillProfileEntity>

    @Query("SELECT * FROM listening_skill_history ORDER BY at, request_id")
    abstract suspend fun skillHistory(): List<ListeningSkillHistoryEntity>

    @Query("SELECT * FROM listening_skill_history WHERE skill = :skill ORDER BY at, request_id")
    abstract suspend fun skillHistory(skill: ListeningSkill): List<ListeningSkillHistoryEntity>

    @Query("DELETE FROM listening_skill_profiles")
    protected abstract suspend fun clearSkillProfiles()

    @Query("DELETE FROM listening_skill_history")
    protected abstract suspend fun clearSkillHistory()

    @Insert protected abstract suspend fun insertSkillProfiles(rows: List<ListeningSkillProfileEntity>)

    @Insert protected abstract suspend fun insertSkillHistory(rows: List<ListeningSkillHistoryEntity>)

    @Query("SELECT * FROM listening_daily_plans WHERE date = :date")
    abstract suspend fun dailyPlan(date: String): ListeningDailyPlanEntity?

    @Query("SELECT * FROM listening_daily_plans WHERE date >= :from ORDER BY date")
    abstract suspend fun dailyPlansSince(from: String): List<ListeningDailyPlanEntity>

    @Upsert
    abstract suspend fun upsertDailyPlan(plan: ListeningDailyPlanEntity)

    @Query("SELECT * FROM listening_diagnoses ORDER BY hypothesis")
    abstract suspend fun diagnoses(): List<ListeningDiagnosisEntity>

    @Query("DELETE FROM listening_diagnoses")
    protected abstract suspend fun clearDiagnoses()

    @Insert protected abstract suspend fun insertDiagnoses(rows: List<ListeningDiagnosisEntity>)

    /** Replaces the stored diagnosis in one transaction. */
    @Transaction
    open suspend fun replaceDiagnoses(rows: List<ListeningDiagnosisEntity>) {
        clearDiagnoses()
        insertDiagnoses(rows)
    }

    /** Replaces the whole cache in one transaction (a reader sees the old or the new profile, never a mix). */
    @Transaction
    open suspend fun replaceSkillTracking(profiles: List<ListeningSkillProfileEntity>, history: List<ListeningSkillHistoryEntity>) {
        clearSkillProfiles()
        clearSkillHistory()
        insertSkillProfiles(profiles)
        history.chunked(500).forEach { insertSkillHistory(it) }
    }
}
