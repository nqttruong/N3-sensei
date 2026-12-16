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

/** Nghe (Listening, N3 only): home of the listening practice, in the Learn tab. */
@Serializable data object ListeningHomeRoute

/** Installed listening lessons of one question type ([type]: a ListeningQuestionType name). */
@Serializable data class ListeningLessonsRoute(val type: String)

/**
 * A listening session: one lesson ([lessonId]) or the installed lessons of [type] (a
 * ListeningQuestionType name) chosen by [difficulty] (a DifficultyBand name), [topic] and [count], in
 * [conditions] (a SessionConditions name). [resume]: reopen the session left open instead.
 */
@Serializable data class ListeningSessionRoute(
    val type: String? = null,
    val lessonId: String? = null,
    val conditions: String = "PRACTICE",
    val resume: Boolean = false,
    val difficulty: String = "ALL",
    val topic: String? = null,
    val count: Int? = null,
    /** Speed chosen on the setup screen (practice only); null: 1.0x. */
    val speed: Float? = null,
)

/** Chunk Listening: the installed drills. */
@Serializable data object ChunkListeningRoute

/** One Chunk Listening drill. */
@Serializable data class ChunkDrillRoute(val lessonId: String, val drillId: String)

/** Dictation: the installed items. */
@Serializable data object DictationListRoute

/** One dictation item. */
@Serializable data class DictationRoute(val lessonId: String, val itemId: String)

/** Quick Response Training: mode, length and situations; the analysis. */
@Serializable data object QuickResponseRoute

/** One quick-response session: a new one with this setup, or the open one ([resume]). */
@Serializable data class QuickResponseSessionRoute(val mode: String = "", val count: Int = 5, val function: String? = null, val resume: Boolean = false)

/** Hồ sơ kỹ năng nghe: every skill with its real data and weekly progress; content-gap export. */
@Serializable data object ListeningSkillProfileRoute

/** Lịch sử luyện nghe: the stored answers grouped into sessions and practices, by day. */
@Serializable data object ListeningHistoryRoute

/** Phân tích nguyên nhân lỗi nghe: hypotheses with their evidence and exercises to check them. */
@Serializable data object ListeningDiagnosisRoute

/** Summary of one listening session (accuracy, completed questions, help, time, self-reports). */
@Serializable data class ListeningSessionSummaryRoute(val sessionId: String)

/** Review of one stored listening answer (the attempt with [requestId]). */
@Serializable data class ListeningAnswerReviewRoute(val requestId: String)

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
