package com.n3sensei.app.domain.listening.recommend

import com.n3sensei.app.domain.listening.ListeningAttempt
import com.n3sensei.app.domain.listening.ListeningLesson
import com.n3sensei.app.domain.listening.ListeningQuestionType
import com.n3sensei.app.domain.listening.ListeningSkill
import com.n3sensei.app.domain.listening.diagnosis.DiagnosisReport
import com.n3sensei.app.domain.listening.diagnosis.ListeningHypothesis
import com.n3sensei.app.domain.listening.quick.QuickResponseMode
import com.n3sensei.app.domain.listening.skill.SkillProfile
import java.time.Instant
import java.time.LocalDate

// Adaptive Listening Recommendation (giai đoạn 7.3, docs/LISTENING_ARCHITECTURE.md §13). Offline,
// deterministic and explainable: every recommended item carries the reasons it was chosen for.
// Enum names are stored (plan JSON): never rename an entry.

/** What can be practised. */
enum class PracticeKind {
    /** One lesson in a listening session ([PracticeItem.exam]: exam conditions, else practice). */
    LESSON,

    /** A Chunk Listening drill ([PracticeItem.itemId] = drill id). */
    CHUNK_DRILL,

    /** A dictation line ([PracticeItem.itemId] = item id). */
    DICTATION,

    /** A quick-response session of [PracticeItem.count] lines in [PracticeItem.quickMode]. */
    QUICK_SESSION,
}

data class PracticeItem(
    val kind: PracticeKind,
    val lessonId: String? = null,
    val itemId: String? = null,
    /** LESSON: heard once at 1.0x without help (diagnostic and new-content checks). */
    val exam: Boolean = false,
    val quickMode: QuickResponseMode? = null,
    val count: Int = 0,
) {
    /** Identifies the content (two items with the same key practise the same thing). */
    val key: String get() = "${kind.name}|${lessonId.orEmpty()}|${itemId.orEmpty()}|${quickMode?.name.orEmpty()}"
}

/** The parts of a daily plan, in the order they are done. */
enum class PlanBlock {
    /** Checks a diagnosis hypothesis, or explores a skill without enough data. */
    DIAGNOSTIC,

    /** The skill most worth working on now. */
    FOCUS,

    /** Back to something answered wrong before, in another form, or a step easier. */
    CONSOLIDATION,

    /** New content built like what was just practised: does it transfer? */
    TRANSFER,
}

/** Why an item was recommended; each has a plain-language sentence. */
enum class ReasonCode {
    WEAK_SKILL,
    NOT_PRACTISED_RECENTLY,
    NEEDS_DATA,
    CHECK_HYPOTHESIS,
    ADDRESSES_HYPOTHESIS,
    NEW_CONTENT,
    DIFFICULTY_FIT,
    REVIEW_MISSED,
    SIMILAR_STRUCTURE,
    FAVORITE_TOPIC,
    SUBSTITUTE,
}

data class Reason(
    val code: ReasonCode,
    val skill: ListeningSkill? = null,
    val hypothesis: ListeningHypothesis? = null,
    /** Days (NOT_PRACTISED_RECENTLY, REVIEW_MISSED) or difficulty (DIFFICULTY_FIT). */
    val number: Int? = null,
    /** Topic (FAVORITE_TOPIC) or grammar point (SIMILAR_STRUCTURE). */
    val text: String? = null,
)

data class PlanItem(
    val block: PlanBlock,
    val item: PracticeItem,
    val minutes: Int,
    val reasons: List<Reason>,
    /** The priority it was ranked by (null for items not chosen by score, e.g. a hypothesis check). */
    val priority: Double? = null,
    /** No item fitted well: the closest one available instead (a content gap was recorded). */
    val substitute: Boolean = false,
    /** Done since the plan was made. */
    val done: Boolean = false,
)

enum class GapKind {
    /** No new item for a skill near the learner's level. */
    NO_NEW_ITEM_AT_LEVEL,

    /** No item at all that trains the skill. */
    NO_ITEM_FOR_SKILL,

    /** A hypothesis has no new equivalent item to check it with. */
    NO_DIAGNOSTIC_ITEM,

    /** No new lesson sharing a grammar point with what was just practised. */
    NO_TRANSFER_ITEM,
}

/** What the content bank lacks, for the AI pipeline to generate. */
data class ContentGap(
    val kind: GapKind,
    val skill: ListeningSkill? = null,
    val hypothesis: ListeningHypothesis? = null,
    val practice: PracticeKind? = null,
    val questionType: ListeningQuestionType? = null,
    val difficulty: Int? = null,
    val grammarTag: String? = null,
)

data class DailyListeningPlan(
    val date: LocalDate,
    val minutes: Int,
    val items: List<PlanItem>,
    val gaps: List<ContentGap>,
    val configVersion: String,
    /** Answers the plan was computed from: more answers since means it is brought up to date. */
    val sourceAttempts: Int,
    val createdAt: Instant,
) {
    val plannedMinutes: Int get() = items.sumOf { it.minutes }
    val next: PlanItem? get() = items.firstOrNull { !it.done }
    val complete: Boolean get() = items.isNotEmpty() && items.all { it.done }
}

/** What the learner chose: the length of a session and topics they like (none = no preference). */
data class ListeningPlanSettings(val minutes: Int = DEFAULT_MINUTES, val favoriteTopics: Set<String> = emptySet()) {
    companion object {
        val MINUTES = listOf(5, 10, 15, 20, 30)
        const val DEFAULT_MINUTES = 10

        fun minutes(m: Int): Int = MINUTES.minByOrNull { kotlin.math.abs(it - m) }!!
    }
}

/**
 * Every weight and threshold of the recommender. priority =
 *   weakness·w + review·w + uncertainty·w + relevance·w − repetition·w − difficultyMismatch·w,
 * each component normalised to 0..1.
 */
data class RecommendationConfig(
    val version: String = "rec-1",
    val weaknessWeight: Double = 0.35,
    val reviewWeight: Double = 0.15,
    val uncertaintyWeight: Double = 0.20,
    val relevanceWeight: Double = 0.30,
    val repetitionWeight: Double = 0.40,
    val difficultyWeight: Double = 0.30,
    /** Mastery above which a skill is not "weak"; at or below [weakFloor] it is fully weak. */
    val targetMastery: Double = 0.80,
    val weakFloor: Double = 0.30,
    /** Days after which a skill fully needs review. */
    val reviewDays: Int = 14,
    /** Evidence at which a skill is no longer uncertain (EvidenceLevel.HIGH). */
    val certainEvidence: Double = 8.0,
    /** Difficulty for a learner without answers yet. */
    val startDifficulty: Int = 2,
    /** Recent first-try answers used for the learner's level. */
    val levelWindow: Int = 10,
    val raiseLevelAt: Double = 0.8,
    val lowerLevelBelow: Double = 0.5,
    /** Extra relevance of a lesson on a favourite topic. */
    val favoriteTopicBonus: Double = 0.25,
    /** A wrong answer is reviewed after at least this many days. */
    val minReviewGapDays: Int = 1,
    val quickCount: Int = 5,
    val chunkMinutes: Int = 4,
    val dictationMinutes: Int = 2,
    val quickMinutes: Int = 3,
)

/** Everything the recommender reads. */
data class RecommendationInput(
    val skills: SkillProfile,
    val diagnosis: DiagnosisReport?,
    /** The content bank: installed lessons. */
    val lessons: List<ListeningLesson>,
    val attempts: List<ListeningAttempt>,
    val now: Instant,
    val date: LocalDate,
    val settings: ListeningPlanSettings = ListeningPlanSettings(),
    /** Items already done today (kept when the plan is brought up to date): not chosen again. */
    val exclude: Set<String> = emptySet(),
)
