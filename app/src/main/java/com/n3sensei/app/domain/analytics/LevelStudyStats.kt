package com.n3sensei.app.domain.analytics

import com.n3sensei.app.domain.model.JlptLevel
import com.n3sensei.app.domain.model.ReviewRating
import com.n3sensei.app.domain.model.ReviewRecord
import com.n3sensei.app.domain.repository.AnalyticsRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import java.time.Instant

/**
 * Study figures of one JLPT level, or of every level together ([level] null). Counted with the
 * same rules as the Statistics screen (`AnalyticsRepository`, `docs/ANALYTICS.md`): an item's level
 * is its lesson's level; seed content and items no longer in the content are left out.
 *
 * Every content item has exactly one level, so each figure of the total equals the sum of the
 * levels' figures.
 */
data class LevelStudyStats(
    val level: JlptLevel?,
    /** Items of the level never answered (all lessons; the review queue only offers Kanji of the lessons chosen for review). */
    val newItems: Int,
    val learning: Int,
    val review: Int,
    val mastered: Int,
    /** Items with a scheduled review at or before now. */
    val due: Int,
    /** All answers ever recorded for the level's items (lượt). */
    val answers: Int,
    /** Answers to items that already had progress (first answers are not recall). */
    val reviewAnswers: Int,
    /** Review answers rated Khó, Tốt or Dễ. */
    val correctReviewAnswers: Int,
) {
    /** Items studied at least once (they have progress). */
    val learned: Int get() = learning + review + mastered

    /** [LearningAnalytics.recallRate]: correct review answers / review answers; null without any. */
    val accuracy: Double? get() = if (reviewAnswers == 0) null else correctReviewAnswers.toDouble() / reviewAnswers
}

/** [LevelStudyStats] of each level asked for, kept apart, and of every level together. */
data class LevelStatsReport(val byLevel: Map<JlptLevel, LevelStudyStats>, val total: LevelStudyStats)

/**
 * Read-only: combines the level-filtered statistics queries. Nothing is recomputed or written;
 * progress and history stay as recorded.
 */
class LevelStudyStatsUseCase(private val analytics: AnalyticsRepository) {

    fun observe(level: JlptLevel?, now: Instant, dayStart: Instant): Flow<LevelStudyStats> {
        val repo = analytics.atLevel(level)
        return combine(repo.observeStatusByType(), repo.observeDue(now, dayStart), repo.observeActivity(null, ALL_TIME_END)) { status, due, activity ->
            val counts = status.values
            val reviewAnswers = activity.reviewRatings.values.sum()
            LevelStudyStats(
                level = level,
                newItems = counts.sumOf { it.new },
                learning = counts.sumOf { it.learning },
                review = counts.sumOf { it.review },
                mastered = counts.sumOf { it.mastered },
                due = due.due,
                answers = activity.answers,
                reviewAnswers = reviewAnswers,
                correctReviewAnswers = reviewAnswers - (activity.reviewRatings[ReviewRating.AGAIN] ?: 0),
            )
        }
    }

    fun observeReport(levels: List<JlptLevel>, now: Instant, dayStart: Instant): Flow<LevelStatsReport> =
        combine(levels.map { observe(it, now, dayStart) } + observe(null, now, dayStart)) { all ->
            LevelStatsReport(byLevel = levels.zip(all.dropLast(1)).toMap(), total = all.last())
        }

    /** Latest answers of [level] (null: every level), newest first. */
    fun observeHistory(level: JlptLevel?, limit: Int): Flow<List<ReviewRecord>> = analytics.atLevel(level).observeHistory(limit)

    private companion object {
        /** "Every answer so far", including ones stamped later than this device's clock (another device's). */
        val ALL_TIME_END: Instant = Instant.ofEpochMilli(Long.MAX_VALUE)
    }
}
