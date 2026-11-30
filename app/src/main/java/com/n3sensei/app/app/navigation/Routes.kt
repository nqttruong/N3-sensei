package com.n3sensei.app.app.navigation

import com.n3sensei.app.domain.model.ItemType
import com.n3sensei.app.domain.model.JlptLevel
import com.n3sensei.app.domain.srs.ReviewMode
import com.n3sensei.app.domain.srs.ReviewScope
import kotlinx.serialization.Serializable

// Every navigation route in the app is declared here, and only here.
// Each leaf route must have an AppScreen entry (enforced by tests).

@Serializable data object HomeRoute

/** Nested graph for the Learn tab; its start destination is [LearnHubRoute]. */
@Serializable data object LearnGraphRoute

@Serializable data object LearnHubRoute

@Serializable data object LessonListRoute

/** One "Bài học" lesson: [number] is its position in the course (1-based). */
/** Lesson [number] of the course of [level] ("N3", "N2"; null: N3), fixed whatever level is chosen later. */
@Serializable data class LessonDetailRoute(val number: Int, val level: String? = null)

/**
 * [status] pre-selects the learning-status filter (a LearningStatus name), [lessonId] the
 * lesson filter (e.g. "Từ của tôi").
 */
@Serializable data class VocabularyRoute(val status: String? = null, val lessonId: String? = null)

/** "Học → Từ vựng": the vocabulary in groups of at most 30 words. */
@Serializable data object VocabularyGroupsRoute

/** One vocabulary group, by [VocabularyGroup.key][com.n3sensei.app.domain.course.VocabularyGroup.key]. */
@Serializable data class VocabularyGroupRoute(val key: String)

/** "Thi thử JLPT": the exam sets in the app, with filters. */
@Serializable data object ExamListRoute

/** One exam set before it is taken: facts, rules, start or continue. */
@Serializable data class ExamIntroRoute(val examSetId: String)

/** Taking an exam: a new attempt, or [attemptId] continued. */
@Serializable data class ExamSessionRoute(val examSetId: String, val attemptId: String? = null)

/** Result of a submitted attempt (read from Room: opens again after the app was closed). */
@Serializable data class ExamResultRoute(val attemptId: String)

/** Every question of a submitted attempt; [filter] a ReviewFilter name, [position] the question to open at. */
@Serializable data class ExamReviewRoute(val attemptId: String, val filter: String = "ALL", val position: Int? = null)

/** The missed questions of a submitted attempt, analysed (category, evidence, fixes). */
@Serializable data class MistakeAnalysisRoute(val attemptId: String)

/** "Sổ lỗi sai": every question missed in submitted exams, with filters and search; [skill] pre-selects one. */
@Serializable data class ErrorNotebookRoute(val skill: String? = null)

/** "Phân tích JLPT": exam figures, error analysis, progress and today's plan. */
@Serializable data object ExamDashboardRoute

/** Contrast Lab (M5): home of the confusable groups, in the Learn tab. */
@Serializable data object ContrastHomeRoute

/** Contrast Lab library: search and filters over the published groups. */
/** [type]: optional ContrastContentType name to open the library already filtered (Home category cards). */
@Serializable data class ContrastLibraryRoute(val type: String? = null)

/** Contrast Lab compare / learning screen of one group (read only). */
@Serializable data class ContrastGroupRoute(val groupId: String)

/** Contrast Lab practice (M6): one group, or due then new groups when [groupId] is null; [resume] continues the unfinished session; [review] = due groups only (M7). */
@Serializable data class ContrastPracticeRoute(val groupId: String? = null, val resume: Boolean = false, val review: Boolean = false)

/** Contrast Lab summary of one practice session. */
@Serializable data class ContrastSummaryRoute(val sessionId: String)

/** Contrast Lab error analysis (M7). */
@Serializable data object ContrastErrorsRoute

/** Contrast Lab review queue (M7, not the app's Review tab). */
@Serializable data object ContrastReviewRoute

/** Contrast Lab progress (M7, not the app's Statistics tab). */
@Serializable data object ContrastProgressRoute

/** One skill of the exams in detail (an ExamSkill name). */
@Serializable data class SkillDetailRoute(val skill: String)

/** One error of the notebook. */
@Serializable data class ErrorDetailRoute(val errorId: Long)

/**
 * Review of errors: today's due ones (only [skill]'s, at most [limit], for a task of the daily
 * plan), or only [errorId] ("Ôn ngay").
 */
/** [level]: due errors of that JLPT level only (from Ôn tập); null: every level (e.g. from a reminder). */
@Serializable data class ErrorReviewRoute(val errorId: Long? = null, val skill: String? = null, val limit: Int? = null, val level: String? = null)

/** Weak points over all submitted exams. */
@Serializable data object WeaknessRoute

/** "Từ của tôi": only the words the learner added. */
@Serializable data object MyWordsRoute

@Serializable data class VocabularyDetailRoute(val vocabularyId: String)

/** [status] pre-selects the learning-status filter (a LearningStatus name). */
@Serializable data class KanjiRoute(val status: String? = null)

@Serializable data class KanjiDetailRoute(val kanjiId: String)

/** The learner's edit of a kanji (kept apart from its pack). */
@Serializable data class KanjiEditRoute(val kanjiId: String)

/** Edit of a pack word (kept apart from its pack) or of one of the learner's own words. */
@Serializable data class VocabularyEditRoute(val vocabularyId: String)

/** New word for "Từ của tôi". */
@Serializable data object AddWordRoute

/** [status] pre-selects the learning-status filter (a LearningStatus name). */
@Serializable data class GrammarRoute(val status: String? = null)

@Serializable data class GrammarDetailRoute(val grammarId: String)

/** The learner's edit of a grammar point (kept apart from its pack). */
@Serializable data class GrammarEditRoute(val grammarId: String)

/** Practice one lesson's items, or marked items (optionally within [lessonId]). */
/** [courseLesson]: the items of a "Bài học" lesson (by number) instead of a pack lesson. */
@Serializable data class PracticeRoute(
    val lessonId: String? = null,
    val markedOnly: Boolean = false,
    val courseLesson: Int? = null,
    /** Practice one vocabulary group of "Học → Từ vựng". */
    val vocabularyGroup: String? = null,
    /** Level of the course [courseLesson] belongs to (null: N3). */
    val courseLevel: String? = null,
    /** Marked items of this JLPT level only ("N2"); null: every level (e.g. items just marked from a mistake). */
    val level: String? = null,
)

/** Session result travels as arguments: it is not persisted anywhere. */
@Serializable
data class PracticeResultRoute(
    val lessonId: String?,
    val markedOnly: Boolean,
    val total: Int,
    val again: Int,
    val hard: Int,
    val good: Int,
    val easy: Int,
    val durationSeconds: Long,
    val courseLesson: Int? = null,
    val vocabularyGroup: String? = null,
    val courseLevel: String? = null,
    val level: String? = null,
)

@Serializable data object ReviewRoute

/** Scheduled review session; answers are saved to the schedule. */
/**
 * A review session over one content type ([type], an `ItemType` name; null = all three mixed)
 * in [mode] (a `ReviewMode` name). Names, not enums, so an unknown value from an older back
 * stack falls back to the usual session.
 */
@Serializable
data class ReviewSessionRoute(
    val type: String? = null,
    val mode: String = ReviewMode.SCHEDULED.name,
    /** Continue this stored session (Review screen, "Phiên đang dở"). */
    val sessionId: String? = null,
    /** JLPT level code the session is limited to; null: every level. */
    val level: String? = null,
) {
    constructor(scope: ReviewScope) : this(scope.type?.name, scope.mode.name, level = scope.level?.code)

    val scope: ReviewScope
        get() = ReviewScope(
            type = type?.let { name -> ItemType.entries.firstOrNull { it.name == name } },
            mode = ReviewMode.entries.firstOrNull { it.name == mode } ?: ReviewMode.SCHEDULED,
            level = JlptLevel.fromCode(level),
        )
}

/** The end of a review session; [type] and [mode] are the session's, for "Ôn tiếp". */
@Serializable
data class ReviewResultRoute(
    val total: Int,
    val again: Int,
    val hard: Int,
    val good: Int,
    val easy: Int,
    val durationSeconds: Long,
    val type: String? = null,
    val mode: String = ReviewMode.SCHEDULED.name,
)

@Serializable data object StatsRoute

@Serializable data object SettingsRoute

@Serializable data object ReviewSettingsRoute
@Serializable data object KanjiReviewLessonsRoute

@Serializable data object ReminderSettingsRoute
@Serializable data object WidgetSettingsRoute

/** The lessons one kind of study reminder (an ItemType name) is taken from. */
@Serializable data class ReminderLessonsRoute(val type: String)
