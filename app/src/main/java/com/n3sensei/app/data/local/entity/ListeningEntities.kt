package com.n3sensei.app.data.local.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import com.n3sensei.app.domain.listening.AudioRole
import com.n3sensei.app.domain.listening.ContentReviewStatus
import com.n3sensei.app.domain.listening.ListeningDifficultyReason
import com.n3sensei.app.domain.listening.ListeningMode
import com.n3sensei.app.domain.listening.ListeningPracticeKind
import com.n3sensei.app.domain.listening.ListeningQuestionType
import com.n3sensei.app.domain.listening.ListeningSessionStatus
import com.n3sensei.app.domain.listening.ListeningSkill
import com.n3sensei.app.domain.listening.ListeningSlotState
import com.n3sensei.app.domain.listening.OptionPresentation
import com.n3sensei.app.domain.listening.PackStorage

// Listening (schema v22, docs/LISTENING_ARCHITECTURE.md §6). Two groups of tables, as Contrast Lab:
//
// - CONTENT, rooted at listening_packs and replaced when a pack is installed again (ON DELETE
//   CASCADE only inside the content tables).
// - LEARNER data (attempts, sessions, slots, lesson states, skill states): no foreign key at all,
//   keyed by stable lesson / question ids, so installing, updating or deleting a pack never deletes
//   history. Rows whose lesson left the bank stay and are skipped by content queries.
//
// Enums are stored by name; never rename an entry. JSON columns are display-only and never queried.

// ---- Content -------------------------------------------------------------------------------------

@Entity(tableName = "listening_packs")
data class ListeningPackEntity(
    @PrimaryKey val id: String,
    val title: String,
    @ColumnInfo(name = "jlpt_level") val jlptLevel: String,
    @ColumnInfo(name = "content_version") val contentVersion: Int,
    @ColumnInfo(name = "format_version") val formatVersion: Int,
    val storage: PackStorage,
    @ColumnInfo(name = "root_path") val rootPath: String,
    @ColumnInfo(name = "content_sha256") val contentSha256: String,
    @ColumnInfo(name = "license_text") val licenseText: String,
    @ColumnInfo(name = "license_verified") val licenseVerified: Boolean,
    @ColumnInfo(name = "ai_generated") val aiGenerated: Boolean,
    @ColumnInfo(name = "generator_json") val generatorJson: String,
    @ColumnInfo(name = "installed_at") val installedAt: Long,
)

@Entity(
    tableName = "listening_lessons",
    foreignKeys = [ForeignKey(entity = ListeningPackEntity::class, parentColumns = ["id"], childColumns = ["pack_id"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("pack_id"), Index(value = ["question_type", "difficulty"])],
)
data class ListeningLessonEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "pack_id") val packId: String,
    val revision: Int,
    @ColumnInfo(name = "question_type") val questionType: ListeningQuestionType,
    @ColumnInfo(name = "jlpt_level") val jlptLevel: String,
    val difficulty: Int,
    val topic: String,
    val title: String,
    @ColumnInfo(name = "situation_vi") val situationVi: String?,
    @ColumnInfo(name = "option_presentation") val optionPresentation: OptionPresentation,
    @ColumnInfo(name = "duration_ms") val durationMs: Long,
    @ColumnInfo(name = "speakers_json") val speakersJson: String,
    @ColumnInfo(name = "images_json") val imagesJson: String,
    @ColumnInfo(name = "review_status") val reviewStatus: ContentReviewStatus,
    @ColumnInfo(name = "reviewed_by") val reviewedBy: String?,
    @ColumnInfo(name = "approved_at") val approvedAt: String?,
    @ColumnInfo(name = "content_hash") val contentHash: String,
    @ColumnInfo(name = "sort_order") val sortOrder: Int,
    /** The lesson's Chunk Listening drills (v23 → v24; "[]" for none). */
    @ColumnInfo(name = "chunk_drills_json", defaultValue = "[]") val chunkDrillsJson: String = "[]",
    /** The lesson's dictation items (v24 → v25; "[]" for none). */
    @ColumnInfo(name = "dictations_json", defaultValue = "[]") val dictationsJson: String = "[]",
    /** Set for a practice lesson (v28 → v29): not a JLPT question, only its drills or dictation items are practised. */
    @ColumnInfo(name = "practice_kind") val practiceKind: ListeningPracticeKind? = null,
)

/**
 * The scores and error evidence of one dictation attempt (v25), keyed by the attempt's request id.
 * Written in the attempt's transaction; never updated.
 */
@Entity(tableName = "listening_dictation_results", indices = [Index("lesson_id")])
data class ListeningDictationResultEntity(
    @PrimaryKey @ColumnInfo(name = "request_id") val requestId: String,
    @ColumnInfo(name = "lesson_id") val lessonId: String,
    @ColumnInfo(name = "item_id") val itemId: String,
    @ColumnInfo(name = "expected_length") val expectedLength: Int,
    val accuracy: Double,
    @ColumnInfo(name = "listening_accuracy") val listeningAccuracy: Double,
    /** The errors with their evidence (JSON list). */
    @ColumnInfo(name = "errors_json") val errorsJson: String,
)

/**
 * Skill tracking (giai đoạn 7.1): the profile of one skill as computed by [modelVersion]. A cache of
 * listening_attempts (immutable): replaced as a whole when recomputed; never the source of truth.
 */
@Entity(tableName = "listening_skill_profiles")
data class ListeningSkillProfileEntity(
    @PrimaryKey val skill: ListeningSkill,
    @ColumnInfo(name = "model_version") val modelVersion: String,
    val mastery: Double,
    val evidence: Double,
    val observations: Int,
    @ColumnInfo(name = "first_attempts") val firstAttempts: Int,
    @ColumnInfo(name = "first_correct") val firstCorrect: Int,
    /** Last independent observation scores, oldest first (JSON list). */
    @ColumnInfo(name = "recent_json") val recentJson: String,
    /** Answers per difficulty 1..5 (JSON list of 5). */
    @ColumnInfo(name = "difficulty_json") val difficultyJson: String,
    @ColumnInfo(name = "last_practiced_at") val lastPracticedAt: Long?,
    @ColumnInfo(name = "assisted_observations") val assistedObservations: Int,
    @ColumnInfo(name = "assisted_result_sum") val assistedResultSum: Double,
    /** Attempts the profile was computed from. */
    @ColumnInfo(name = "source_attempts") val sourceAttempts: Int,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
)

/** Skill tracking: the score evolution, one row per skill per answer (a cache, like the profile). */
@Entity(tableName = "listening_skill_history", primaryKeys = ["skill", "request_id"], indices = [Index("skill", "at")])
data class ListeningSkillHistoryEntity(
    val skill: ListeningSkill,
    @ColumnInfo(name = "request_id") val requestId: String,
    val at: Long,
    val mastery: Double,
    val evidence: Double,
    val score: Double,
    val assisted: Boolean,
    @ColumnInfo(name = "model_version") val modelVersion: String,
)

/**
 * Error diagnosis (giai đoạn 7.2): the assessment of one hypothesis, with its evidence and exercises
 * (JSON). A cache of the attempts and self-reports, replaced as a whole when recomputed.
 */
@Entity(tableName = "listening_diagnoses")
data class ListeningDiagnosisEntity(
    @PrimaryKey val hypothesis: String,
    @ColumnInfo(name = "engine_version") val engineVersion: String,
    @ColumnInfo(name = "source_key") val sourceKey: String,
    val status: String,
    val confidence: String?,
    val observations: Int,
    @ColumnInfo(name = "support_weight") val supportWeight: Double,
    @ColumnInfo(name = "contradict_weight") val contradictWeight: Double,
    @ColumnInfo(name = "support_lessons") val supportLessons: Int,
    @ColumnInfo(name = "supporting_json") val supportingJson: String,
    @ColumnInfo(name = "contradicting_json") val contradictingJson: String,
    @ColumnInfo(name = "comparison_json") val comparisonJson: String?,
    @ColumnInfo(name = "exercises_json") val exercisesJson: String,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
)

/**
 * Daily listening plan (giai đoạn 7.3): one row per day ([date] ISO, local). Items and content gaps as
 * JSON; done flags are derived from the attempts after [createdAt].
 */
@Entity(tableName = "listening_daily_plans")
data class ListeningDailyPlanEntity(
    @PrimaryKey val date: String,
    val minutes: Int,
    @ColumnInfo(name = "config_version") val configVersion: String,
    @ColumnInfo(name = "source_attempts") val sourceAttempts: Int,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "items_json") val itemsJson: String,
    @ColumnInfo(name = "gaps_json") val gapsJson: String,
)

/** Metadata of one audio file of a lesson; [path] is relative to the pack's root. */
@Entity(
    tableName = "listening_audio",
    primaryKeys = ["lesson_id", "audio_id"],
    foreignKeys = [ForeignKey(entity = ListeningLessonEntity::class, parentColumns = ["id"], childColumns = ["lesson_id"], onDelete = ForeignKey.CASCADE)],
)
data class ListeningAudioEntity(
    @ColumnInfo(name = "lesson_id") val lessonId: String,
    @ColumnInfo(name = "audio_id") val audioId: String,
    @ColumnInfo(name = "sort_order") val sortOrder: Int,
    val role: AudioRole,
    val path: String,
    @ColumnInfo(name = "duration_ms") val durationMs: Long,
    val bytes: Long,
    val sha256: String,
)

@Entity(
    tableName = "listening_utterances",
    primaryKeys = ["lesson_id", "idx"],
    foreignKeys = [ForeignKey(entity = ListeningLessonEntity::class, parentColumns = ["id"], childColumns = ["lesson_id"], onDelete = ForeignKey.CASCADE)],
)
data class ListeningUtteranceEntity(
    @ColumnInfo(name = "lesson_id") val lessonId: String,
    val idx: Int,
    @ColumnInfo(name = "speaker_id") val speakerId: String?,
    val text: String,
    val furigana: String?,
    val reading: String?,
    @ColumnInfo(name = "translation_vi") val translationVi: String?,
    @ColumnInfo(name = "audio_id") val audioId: String?,
    @ColumnInfo(name = "start_ms") val startMs: Long?,
    @ColumnInfo(name = "end_ms") val endMs: Long?,
    /** The utterance's ListeningChunks. */
    @ColumnInfo(name = "chunks_json") val chunksJson: String,
)

@Entity(
    tableName = "listening_questions",
    foreignKeys = [ForeignKey(entity = ListeningLessonEntity::class, parentColumns = ["id"], childColumns = ["lesson_id"], onDelete = ForeignKey.CASCADE)],
    indices = [Index(value = ["lesson_id", "sort_order"], unique = true)],
)
data class ListeningQuestionEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "lesson_id") val lessonId: String,
    @ColumnInfo(name = "sort_order") val sortOrder: Int,
    val prompt: String?,
    @ColumnInfo(name = "prompt_translation_vi") val promptTranslationVi: String?,
    @ColumnInfo(name = "prompt_audio_id") val promptAudioId: String?,
    @ColumnInfo(name = "prompt_start_ms") val promptStartMs: Long?,
    @ColumnInfo(name = "prompt_end_ms") val promptEndMs: Long?,
    @ColumnInfo(name = "correct_option_id") val correctOptionId: String,
    @ColumnInfo(name = "explanation_vi") val explanationVi: String,
    /** Utterance indexes, comma-separated. */
    @ColumnInfo(name = "evidence") val evidence: String,
    /** ListeningSkill names, comma-separated. */
    @ColumnInfo(name = "skill_tags") val skillTags: String,
)

@Entity(
    tableName = "listening_options",
    primaryKeys = ["question_id", "option_id"],
    foreignKeys = [ForeignKey(entity = ListeningQuestionEntity::class, parentColumns = ["id"], childColumns = ["question_id"], onDelete = ForeignKey.CASCADE)],
)
data class ListeningOptionEntity(
    @ColumnInfo(name = "question_id") val questionId: String,
    @ColumnInfo(name = "option_id") val optionId: String,
    @ColumnInfo(name = "sort_order") val sortOrder: Int,
    val text: String,
    @ColumnInfo(name = "translation_vi") val translationVi: String?,
    @ColumnInfo(name = "audio_id") val audioId: String?,
    @ColumnInfo(name = "start_ms") val startMs: Long?,
    @ColumnInfo(name = "end_ms") val endMs: Long?,
    @ColumnInfo(name = "image_id") val imageId: String?,
    @ColumnInfo(name = "feedback_vi") val feedbackVi: String?,
)

/** Kinds of listening_lesson_tags rows. Stored; never rename. */
enum class ListeningTagKind { GRAMMAR, VOCABULARY, SKILL, FUNCTION }

/** Grammar, vocabulary and skill tags of a lesson, one row each, for filtering. */
@Entity(
    tableName = "listening_lesson_tags",
    primaryKeys = ["lesson_id", "kind", "tag"],
    foreignKeys = [ForeignKey(entity = ListeningLessonEntity::class, parentColumns = ["id"], childColumns = ["lesson_id"], onDelete = ForeignKey.CASCADE)],
    indices = [Index(value = ["kind", "tag"])],
)
data class ListeningLessonTagEntity(
    @ColumnInfo(name = "lesson_id") val lessonId: String,
    val kind: ListeningTagKind,
    val tag: String,
)

// ---- Learner data (no foreign keys) ---------------------------------------------------------------

/**
 * One answer, immutable. PRIMARY KEY request_id (idempotency). [attemptNumber] counts attempts at
 * the same (lesson, question, utterance, mode), so first tries stay distinguishable from retries.
 * Revision and content hash snapshot the lesson as answered.
 */
@Entity(
    tableName = "listening_attempts",
    indices = [
        Index(value = ["lesson_id", "completed_at"]),
        Index("session_id"),
        Index("completed_at"),
    ],
)
data class ListeningAttemptEntity(
    @PrimaryKey @ColumnInfo(name = "request_id") val requestId: String,
    @ColumnInfo(name = "session_id") val sessionId: String?,
    @ColumnInfo(name = "slot_position") val slotPosition: Int?,
    @ColumnInfo(name = "lesson_id") val lessonId: String,
    @ColumnInfo(name = "question_id") val questionId: String?,
    @ColumnInfo(name = "utterance_index") val utteranceIndex: Int?,
    @ColumnInfo(name = "lesson_revision") val lessonRevision: Int,
    @ColumnInfo(name = "content_hash") val contentHash: String,
    @ColumnInfo(name = "question_type") val questionType: ListeningQuestionType,
    val mode: ListeningMode,
    @ColumnInfo(name = "attempt_number") val attemptNumber: Int,
    @ColumnInfo(name = "selected_option_id") val selectedOptionId: String?,
    @ColumnInfo(name = "typed_text") val typedText: String?,
    val correct: Boolean?,
    val score: Double,
    @ColumnInfo(name = "listen_count") val listenCount: Int,
    @ColumnInfo(name = "playback_speed") val playbackSpeed: Float,
    @ColumnInfo(name = "response_time_ms") val responseTimeMs: Long?,
    @ColumnInfo(name = "transcript_shown") val transcriptShown: Boolean,
    @ColumnInfo(name = "hints_used") val hintsUsed: Int,
    @ColumnInfo(name = "started_at") val startedAt: Long,
    @ColumnInfo(name = "completed_at") val completedAt: Long,
    /** v23: foreground time on the question (listening + answering), ms. */
    @ColumnInfo(name = "active_ms") val activeMs: Long? = null,
)

/**
 * v23: the difficulty reasons the learner picked for an attempt (self-report evidence, one row per
 * reason). Replaced as a whole when the learner changes the choice.
 */
@Entity(tableName = "listening_self_reports", primaryKeys = ["request_id", "reason"], indices = [Index("session_id"), Index("lesson_id")])
data class ListeningSelfReportEntity(
    @ColumnInfo(name = "request_id") val requestId: String,
    val reason: ListeningDifficultyReason,
    @ColumnInfo(name = "lesson_id") val lessonId: String,
    @ColumnInfo(name = "session_id") val sessionId: String?,
    @ColumnInfo(name = "reported_at") val reportedAt: Long,
)

@Entity(tableName = "listening_sessions", indices = [Index("status")])
data class ListeningSessionEntity(
    @PrimaryKey val id: String,
    val mode: ListeningMode,
    @ColumnInfo(name = "question_type") val questionType: ListeningQuestionType?,
    val status: ListeningSessionStatus,
    @ColumnInfo(name = "started_at") val startedAt: Long,
    @ColumnInfo(name = "last_activity_at") val lastActivityAt: Long,
    @ColumnInfo(name = "completed_at") val completedAt: Long?,
    @ColumnInfo(name = "options_json") val optionsJson: String,
)

/** The frozen queue of a session (as review_session_slots). request_id is fixed at planning time. */
@Entity(
    tableName = "listening_session_slots",
    primaryKeys = ["session_id", "position"],
    indices = [Index(value = ["request_id"], unique = true)],
)
data class ListeningSessionSlotEntity(
    @ColumnInfo(name = "session_id") val sessionId: String,
    val position: Int,
    @ColumnInfo(name = "lesson_id") val lessonId: String,
    @ColumnInfo(name = "question_id") val questionId: String?,
    @ColumnInfo(name = "utterance_index") val utteranceIndex: Int?,
    @ColumnInfo(name = "request_id") val requestId: String,
    @ColumnInfo(name = "content_hash") val contentHash: String,
    val state: ListeningSlotState,
)

/** Review schedule of a lesson in one mode. */
@Entity(tableName = "listening_lesson_states", primaryKeys = ["lesson_id", "mode"], indices = [Index("due_at")])
data class ListeningLessonStateEntity(
    @ColumnInfo(name = "lesson_id") val lessonId: String,
    val mode: ListeningMode,
    @ColumnInfo(name = "step_index") val stepIndex: Int,
    @ColumnInfo(name = "due_at") val dueAt: Long?,
    @ColumnInfo(name = "last_score") val lastScore: Double,
    val attempts: Int,
    val lapses: Int,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
)

/** Skill estimates: a cache, recomputable from listening_attempts when the formula changes. */
@Entity(tableName = "listening_skill_states")
data class ListeningSkillStateEntity(
    @PrimaryKey val skill: ListeningSkill,
    val rating: Double,
    val attempts: Int,
    val correct: Int,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
)
