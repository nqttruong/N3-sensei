package com.n3sensei.app.domain.listening.recommend

import com.n3sensei.app.domain.listening.LessonScope
import com.n3sensei.app.domain.listening.ListeningAttempt
import com.n3sensei.app.domain.listening.ListeningLesson
import com.n3sensei.app.domain.listening.ListeningLessonFilter
import com.n3sensei.app.domain.listening.ListeningMode
import com.n3sensei.app.domain.listening.chunk.ChunkListeningRecords
import com.n3sensei.app.domain.listening.diagnosis.ListeningDiagnosisService
import com.n3sensei.app.domain.listening.dictation.DictationRecords
import com.n3sensei.app.domain.listening.skill.ListeningSkillTracker
import com.n3sensei.app.domain.repository.ListeningContentRepository
import com.n3sensei.app.domain.repository.ListeningProgressRepository
import com.n3sensei.app.domain.repository.UserPreferencesRepository
import java.time.Clock
import java.time.LocalDate
import kotlinx.coroutines.flow.first

/** Where the plan settings live (the user preferences in the app; a field in tests). */
interface ListeningPlanSettingsStore {
    suspend fun settings(): ListeningPlanSettings
    suspend fun save(settings: ListeningPlanSettings)
}

class PreferencesPlanSettingsStore(private val prefs: UserPreferencesRepository) : ListeningPlanSettingsStore {
    override suspend fun settings() = prefs.preferences.first().listeningPlan
    override suspend fun save(settings: ListeningPlanSettings) = prefs.setListeningPlanSettings(settings)
}

/**
 * Today's plan: made once a day and stored; brought up to date when an answer was added (items done
 * stay, the rest is chosen again with the new profile and diagnosis), when the length changes, or on
 * request. Never more than one plan per day.
 */
class ListeningPlanService(
    private val content: ListeningContentRepository,
    private val progress: ListeningProgressRepository,
    private val skills: ListeningSkillTracker,
    private val diagnosis: ListeningDiagnosisService,
    private val settings: ListeningPlanSettingsStore,
    private val clock: Clock = Clock.systemDefaultZone(),
    private val recommender: ListeningRecommender = ListeningRecommender(),
) {
    suspend fun today(renew: Boolean = false): DailyListeningPlan {
        val s = settings.settings()
        val date = LocalDate.now(clock)
        val count = progress.attemptCount()
        val stored = progress.storedPlan(date)
        // Practice lessons too: their drills and dictation items are candidates (never exam lessons, see ListeningRecommender).
        // Only what can be practised now (content complete for its kind, files on the device): a plan never offers an
        // item that would open on "missing content", and a stored plan pointing at one is made again.
        val notReady = content.unavailableLessons()
        val installed = content.lessons(ListeningLessonFilter(scope = LessonScope.ALL)).filter { it.id !in notReady }
        if (!renew && stored != null && stored.configVersion == recommender.config.version && stored.minutes == s.minutes && stored.sourceAttempts == count &&
            !outdatedByContent(stored, installed.mapTo(HashSet()) { it.id })
        ) return stored
        val attempts = progress.attemptsBetween(null, null)
        val kept = stored?.let { PlanProgress.mark(it, attempts).items.filter { i -> i.done } }.orEmpty()
        val remaining = s.minutes - kept.sumOf { it.minutes }
        val lessons = fullLessons(installed.map { it.id })
        val now = clock.instant()
        val fresh = if (remaining <= 0 && kept.isNotEmpty()) null else recommender.plan(
            RecommendationInput(skills.profile(), runCatching { diagnosis.report() }.getOrNull(), lessons, attempts, now, date, s.copy(minutes = remaining.coerceAtLeast(1)), kept.map { it.item.key }.toSet()),
            count,
        )
        val plan = DailyListeningPlan(
            date, s.minutes, kept + fresh?.items.orEmpty(), fresh?.gaps.orEmpty(), recommender.config.version, count, stored?.createdAt ?: now,
        )
        progress.savePlan(plan)
        return plan
    }

    /**
     * A stored plan made before the content changed: empty while lessons are now installed (the learner opened
     * Listening before installing a pack), or pointing at a lesson that is gone (a pack was updated or removed).
     */
    private fun outdatedByContent(plan: DailyListeningPlan, installed: Set<String>): Boolean =
        (plan.items.isEmpty() && installed.isNotEmpty()) || plan.items.any { it.item.lessonId != null && it.item.lessonId !in installed }

    /** Full lessons, kept between plans and read again only when their content hash changed (one query for the hashes). */
    private val lessonCache = HashMap<String, ListeningLesson>()

    private suspend fun fullLessons(ids: List<String>): List<ListeningLesson> {
        val hashes = content.contentHashes(ids)
        lessonCache.keys.retainAll(hashes.keys)
        return ids.mapNotNull { id ->
            lessonCache[id]?.takeIf { it.contentHash == hashes[id] } ?: content.lesson(id)?.also { lessonCache[id] = it }
        }
    }

    suspend fun setSettings(update: (ListeningPlanSettings) -> ListeningPlanSettings) = settings.save(update(settings.settings()))

    suspend fun settings(): ListeningPlanSettings = settings.settings()

    /** Gaps recorded in the plans of the last [days] days, for the content pipeline. */
    suspend fun gapReport(days: Long = 30): ContentGapReport {
        val today = LocalDate.now(clock)
        return ContentGapReport.of(progress.plansSince(today.minusDays(days - 1)), clock.instant(), recommender.config.version)
    }
}

/** Which items of a plan were done: an answer to the same content after the plan was made. */
object PlanProgress {
    fun done(item: PracticeItem, after: List<ListeningAttempt>): Boolean = when (item.kind) {
        PracticeKind.LESSON -> after.any { it.answer.mode == ListeningMode.EXAM && it.lessonId == item.lessonId }
        PracticeKind.CHUNK_DRILL -> after.any { it.answer.mode == ListeningMode.CHUNK && it.lessonId == item.lessonId && ChunkListeningRecords.parse(it.questionId)?.drillId == item.itemId }
        PracticeKind.DICTATION -> after.any { it.answer.mode == ListeningMode.DICTATION && it.lessonId == item.lessonId && DictationRecords.itemOf(it.questionId) == item.itemId }
        PracticeKind.QUICK_SESSION -> after.count { it.answer.mode == ListeningMode.QUICK_RESPONSE } >= item.count.coerceAtLeast(1)
    }

    fun mark(plan: DailyListeningPlan, attempts: List<ListeningAttempt>): DailyListeningPlan {
        val after = attempts.filter { it.answer.completedAt >= plan.createdAt }
        return plan.copy(items = plan.items.map { if (it.done) it else it.copy(done = done(it.item, after)) })
    }
}
