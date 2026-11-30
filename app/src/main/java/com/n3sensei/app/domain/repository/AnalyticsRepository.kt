package com.n3sensei.app.domain.repository

import com.n3sensei.app.domain.model.JlptLevel
import com.n3sensei.app.domain.analytics.ActivityTotals
import com.n3sensei.app.domain.analytics.DueCounts
import com.n3sensei.app.domain.analytics.PriorityItem
import com.n3sensei.app.domain.analytics.StatusByType
import com.n3sensei.app.domain.analytics.TimeBucket
import com.n3sensei.app.domain.analytics.TypeActivity
import com.n3sensei.app.domain.analytics.TroubleItem
import com.n3sensei.app.domain.forecast.ScheduledItem
import com.n3sensei.app.domain.model.ItemType
import com.n3sensei.app.domain.model.ReviewRecord
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import java.time.Instant

/**
 * Aggregates over review history and progress, computed in the database. All queries exclude
 * seed/test content and items that no longer exist. [from] null means "since the beginning".
 */
interface AnalyticsRepository {
    /** The same statistics counted over one JLPT level only (null: every level). */
    fun atLevel(level: JlptLevel?): AnalyticsRepository = this

    fun observeActivity(from: Instant?, to: Instant): Flow<ActivityTotals>

    /** Answers grouped into 15-minute blocks within [from, to). */
    fun observeTimeBuckets(from: Instant, to: Instant): Flow<List<TimeBucket>>

    /** Start of every 15-minute block that contains at least one answer (for streaks). */
    fun observeStudyBuckets(): Flow<List<Instant>>

    fun observeStatusByType(): Flow<StatusByType>

    fun observeDue(now: Instant, dayStart: Instant): Flow<DueCounts>

    /** Scheduled due times in [from, to), in 15-minute blocks ([TimeBucket.answers] = items). */
    fun observeDueBuckets(from: Instant, to: Instant): Flow<List<TimeBucket>>

    /** Answers per content type in [from, to). */
    fun observeAnswersByType(from: Instant?, to: Instant): Flow<Map<ItemType, Int>>

    /** Answers, items and review ratings of each type in [from, to) (every type present, zero when none). */
    fun observeActivityByType(from: Instant?, to: Instant): Flow<Map<ItemType, TypeActivity>>

    /** [observeTimeBuckets] split by content type (types without answers are left out). */
    fun observeTimeBucketsByType(from: Instant, to: Instant): Flow<Map<ItemType, List<TimeBucket>>>

    fun observePriorityItems(now: Instant, limit: Int): Flow<List<PriorityItem>>

    /** The stored schedule (step + due time) of every scheduled item. */
    fun observeSchedule(): Flow<List<ScheduledItem>>

    /** Items with the most "Quên" + "Khó" answers in the period, most first. */
    fun observeTroubleItems(from: Instant?, to: Instant, limit: Int): Flow<List<TroubleItem>>

    /** Latest answers (of this repository's level), newest first; same exclusions as the other figures. */
    fun observeHistory(limit: Int): Flow<List<ReviewRecord>> = flowOf(emptyList())
}
