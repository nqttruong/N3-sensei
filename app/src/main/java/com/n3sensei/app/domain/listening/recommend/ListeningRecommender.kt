package com.n3sensei.app.domain.listening.recommend

import com.n3sensei.app.domain.listening.ListeningAttempt
import com.n3sensei.app.domain.listening.ListeningLesson
import com.n3sensei.app.domain.listening.ListeningMode
import com.n3sensei.app.domain.listening.ListeningQuestionType
import com.n3sensei.app.domain.listening.ListeningSkill
import com.n3sensei.app.domain.listening.chunk.ChunkListeningRecords
import com.n3sensei.app.domain.listening.diagnosis.DiagnosisConfidence
import com.n3sensei.app.domain.listening.diagnosis.DiagnosisStatus
import com.n3sensei.app.domain.listening.diagnosis.DiagnosticExercise
import com.n3sensei.app.domain.listening.diagnosis.ExerciseKind
import com.n3sensei.app.domain.listening.diagnosis.ListeningHypothesis
import com.n3sensei.app.domain.listening.dictation.DictationRecords
import com.n3sensei.app.domain.listening.quick.QuickResponseMode
import com.n3sensei.app.domain.listening.skill.EvidenceLevel
import com.n3sensei.app.domain.listening.skill.MasteryBand
import com.n3sensei.app.domain.listening.skill.SkillEvidence
import com.n3sensei.app.domain.listening.skill.SkillWeights
import java.time.Duration
import java.time.Instant
import kotlin.math.abs
import kotlin.math.ceil

/**
 * Picks what to practise next and builds the daily plan. Pure and deterministic: the same input
 * always gives the same plan (ties broken by item key), so it can be tested and explained.
 *
 * Each candidate item trains some skills, with a relevance 0..1 per skill (from [SkillWeights],
 * normalised). Its priority is
 *   weakness·w + review·w + uncertainty·w + relevance·w − repetition·w − difficultyMismatch·w
 * where each part is the best (relevance × value) over the skills it trains:
 * - weakness: (target − mastery) / (target − floor), only for skills with enough evidence;
 * - review: days since the skill was last practised / [RecommendationConfig.reviewDays];
 * - uncertainty: 1 − evidence / [RecommendationConfig.certainEvidence] (exploration);
 * - relevance: how well it serves the current focus (weak skills, diagnosis hypotheses with the kind of
 *   exercise they call for), plus a favourite-topic bonus;
 * - repetition: 1 done today … 0.25 done long ago, 0.1 lesson seen in another form, 0 never seen;
 * - difficulty mismatch: |difficulty − the learner's level| / 4 (one step lower for an emerging skill).
 */
class ListeningRecommender(val config: RecommendationConfig = RecommendationConfig()) {

    data class Candidate(
        val item: PracticeItem,
        val lesson: ListeningLesson?,
        val difficulty: Int,
        val topic: String?,
        /** Relevance 0..1 per skill trained (best = 1). */
        val skills: Map<ListeningSkill, Double>,
        val minutes: Int,
        val grammarTags: Set<String>,
    ) {
        val mainSkill: ListeningSkill? get() = skills.maxWithOrNull(compareBy<Map.Entry<ListeningSkill, Double>> { it.value }.thenByDescending { it.key.ordinal })?.key
    }

    data class Parts(
        val weakness: Double, val review: Double, val uncertainty: Double, val relevance: Double, val repetition: Double, val mismatch: Double,
        val weakSkill: ListeningSkill?, val reviewSkill: ListeningSkill?, val uncertainSkill: ListeningSkill?, val reviewDays: Int?,
        val hypothesis: ListeningHypothesis?, val favoriteTopic: Boolean,
    )

    data class Scored(val candidate: Candidate, val parts: Parts, val priority: Double)

    /** Everything derived from the input once. */
    inner class Context(val input: RecommendationInput) {
        val profile = input.skills
        val lessonsById = input.lessons.associateBy { it.id }
        val level: Int = level(input.attempts, lessonsById)
        val weak: Map<ListeningSkill, Double> = ListeningSkill.entries.associateWith { s ->
            val st = profile.state(s)
            if (st.band == MasteryBand.INSUFFICIENT_DATA) 0.0
            else ((config.targetMastery - st.mastery) / (config.targetMastery - config.weakFloor)).coerceIn(0.0, 1.0)
        }
        /**
         * What the learner is told is weak: the bands the profile screen shows as needing work. A skill above them
         * can still rank lower than another (the weakness part of the score), but is never called weak.
         */
        fun isWeak(s: ListeningSkill) = profile.state(s).band == MasteryBand.EMERGING || profile.state(s).band == MasteryBand.DEVELOPING

        val uncertain: Map<ListeningSkill, Double> = ListeningSkill.entries.associateWith { s ->
            1.0 - (profile.state(s).evidence / config.certainEvidence).coerceIn(0.0, 1.0)
        }
        val daysSince: Map<ListeningSkill, Int?> = ListeningSkill.entries.associateWith { s ->
            profile.state(s).lastPracticedAt?.let { Duration.between(it, input.now).toDays().toInt().coerceAtLeast(0) }
        }

        /** Hypotheses worth working on (with support), strength by confidence. */
        val hypotheses: Map<ListeningHypothesis, Double> = input.diagnosis?.diagnoses.orEmpty()
            .filter { it.status == DiagnosisStatus.HYPOTHESIS }
            .associate { d -> d.hypothesis to when (d.confidence) { DiagnosisConfidence.HIGH -> 1.0; DiagnosisConfidence.MEDIUM -> 0.7; else -> 0.4 } }

        /** Focus per skill: its weakness, or the strongest hypothesis on it. */
        val focus: Map<ListeningSkill, Double> = ListeningSkill.entries.associateWith { s ->
            maxOf(weak.getValue(s), hypotheses.filterKeys { s in HYPOTHESIS_SKILLS.getValue(it) }.values.maxOrNull() ?: 0.0)
        }

        private val doneAt = mutableMapOf<String, Instant>()
        val seenLessons = mutableSetOf<String>()
        var lastQuickAt: Instant? = null

        init {
            input.attempts.forEach { a ->
                seenLessons += a.lessonId
                val at = a.answer.completedAt
                val key = when (a.answer.mode) {
                    ListeningMode.EXAM -> PracticeItem(PracticeKind.LESSON, a.lessonId).key
                    ListeningMode.CHUNK -> ChunkListeningRecords.parse(a.questionId)?.let { PracticeItem(PracticeKind.CHUNK_DRILL, a.lessonId, it.drillId).key }
                    ListeningMode.DICTATION -> DictationRecords.itemOf(a.questionId)?.let { PracticeItem(PracticeKind.DICTATION, a.lessonId, it).key }
                    ListeningMode.QUICK_RESPONSE -> { if (lastQuickAt == null || at > lastQuickAt) lastQuickAt = at; null }
                }
                if (key != null && (doneAt[key]?.let { at > it } != false)) doneAt[key] = at
            }
        }

        fun lastDone(item: PracticeItem): Instant? = doneAt[item.copy(exam = false).key]

        fun everDone(item: PracticeItem): Boolean = item.kind != PracticeKind.QUICK_SESSION && lastDone(item) != null
    }

    // ---- The learner's level ----

    /** Median difficulty of the latest first-try answers, a step up when mostly right, down when mostly wrong. */
    fun level(attempts: List<ListeningAttempt>, lessons: Map<String, ListeningLesson>): Int {
        val recent = attempts.filter { it.attemptNumber == 1 && it.correct != null && it.lessonId in lessons && (it.answer.mode == ListeningMode.EXAM || it.answer.mode == ListeningMode.QUICK_RESPONSE) }
            .sortedBy { it.answer.completedAt }.takeLast(config.levelWindow)
        if (recent.isEmpty()) return config.startDifficulty
        val base = recent.map { lessons.getValue(it.lessonId).difficulty }.sorted()[recent.size / 2]
        val accuracy = recent.count { it.correct == true }.toDouble() / recent.size
        val step = when {
            accuracy >= config.raiseLevelAt -> 1
            accuracy < config.lowerLevelBelow -> -1
            else -> 0
        }
        return (base + step).coerceIn(1, 5)
    }

    // ---- Candidates ----

    fun candidates(input: RecommendationInput): List<Candidate> {
        val out = mutableListOf<Candidate>()
        input.lessons.forEach { l ->
            val questionSkills = l.questions.flatMap { it.skillTags }.toSet()
            fun skills(mode: ListeningMode, timed: Boolean = false): Map<ListeningSkill, Double> {
                val w = SkillWeights.of(SkillEvidence("", "", input.now, mode, l.jlptType, l.difficulty, questionSkills, l.skillTags, 1.0, timed = timed)).toMutableMap()
                if (mode == ListeningMode.EXAM) SkillWeights.primary[l.jlptType].orEmpty().forEach { w[it] = maxOf(w[it] ?: 0.0, SkillWeights.PRIMARY) }
                val max = w.values.maxOrNull() ?: return emptyMap()
                return w.mapValues { it.value / max }
            }
            // A practice lesson is never an exam lesson: only its drills and dictation items are candidates.
            if (l.practice == null && l.questionType != ListeningQuestionType.QUICK_RESPONSE) {
                val minutes = ceil((l.durationMs * 2 + 45_000.0 * l.questions.size) / 60_000).toInt().coerceAtLeast(2)
                out += Candidate(PracticeItem(PracticeKind.LESSON, l.id), l, l.difficulty, l.topic, skills(ListeningMode.EXAM), minutes, l.grammarTags)
            }
            l.chunkDrills.forEach { d -> out += Candidate(PracticeItem(PracticeKind.CHUNK_DRILL, l.id, d.id), l, l.difficulty, l.topic, skills(ListeningMode.CHUNK), config.chunkMinutes, l.grammarTags) }
            l.dictations.forEach { d -> out += Candidate(PracticeItem(PracticeKind.DICTATION, l.id, d.id), l, l.difficulty, l.topic, skills(ListeningMode.DICTATION), config.dictationMinutes, l.grammarTags) }
        }
        val quick = input.lessons.filter { it.jlptType == ListeningQuestionType.QUICK_RESPONSE }
        if (quick.isNotEmpty()) {
            val difficulty = quick.map { it.difficulty }.sorted()[quick.size / 2]
            listOf(QuickResponseMode.STANDARD to 0.3, QuickResponseMode.CHALLENGE to 1.0).forEach { (mode, speed) ->
                out += Candidate(
                    PracticeItem(PracticeKind.QUICK_SESSION, quickMode = mode, count = config.quickCount), null, difficulty, null,
                    mapOf(ListeningSkill.CONVERSATIONAL_RESPONSE to 1.0, ListeningSkill.PROCESSING_SPEED to speed), config.quickMinutes, emptySet(),
                )
            }
        }
        return out.filter { it.item.key !in input.exclude && it.skills.isNotEmpty() }
    }

    // ---- Scoring ----

    fun score(c: Candidate, ctx: Context): Scored {
        fun best(values: Map<ListeningSkill, Double>): Pair<Double, ListeningSkill?> =
            c.skills.map { (s, r) -> r * values.getValue(s) to s }.maxWithOrNull(compareBy<Pair<Double, ListeningSkill>> { it.first }.thenByDescending { it.second.ordinal })
                ?.let { if (it.first > 0) it.first to it.second else 0.0 to null } ?: (0.0 to null)
        val (weakness, weakSkill) = best(ctx.weak)
        val review = ctx.daysSince.mapValues { (_, d) -> d?.let { (it.toDouble() / config.reviewDays).coerceIn(0.0, 1.0) } ?: 0.0 }
        val (reviewNeed, reviewSkill) = best(review)
        val (uncertainty, uncertainSkill) = best(ctx.uncertain)
        // Relevance: the focus, at full value when the item is the kind of exercise a hypothesis calls for.
        var hypothesis: ListeningHypothesis? = null
        var relevance = 0.0
        c.skills.forEach { (s, r) ->
            val viaWeak = r * ctx.weak.getValue(s)
            if (viaWeak > relevance) { relevance = viaWeak; hypothesis = null }
            ctx.hypotheses.forEach { (h, strength) ->
                if (s in HYPOTHESIS_SKILLS.getValue(h)) {
                    val v = r * strength * if (c.item.kind == HYPOTHESIS_PRACTICE.getValue(h)) 1.0 else 0.75
                    if (v > relevance) { relevance = v; hypothesis = h }
                }
            }
        }
        val favorite = c.topic != null && c.topic in ctx.input.settings.favoriteTopics
        if (favorite) relevance = (relevance + config.favoriteTopicBonus).coerceAtMost(1.0)
        val repetition = repetition(c, ctx)
        val target = (ctx.level - if (c.mainSkill?.let { ctx.profile.state(it).band } == MasteryBand.EMERGING) 1 else 0).coerceIn(1, 5)
        val mismatch = abs(c.difficulty - target) / 4.0
        val priority = config.weaknessWeight * weakness + config.reviewWeight * reviewNeed + config.uncertaintyWeight * uncertainty +
            config.relevanceWeight * relevance - config.repetitionWeight * repetition - config.difficultyWeight * mismatch
        return Scored(
            c, Parts(weakness, reviewNeed, uncertainty, relevance, repetition, mismatch, weakSkill, reviewSkill, uncertainSkill, reviewSkill?.let { ctx.daysSince[it] }, hypothesis, favorite),
            priority,
        )
    }

    private fun repetition(c: Candidate, ctx: Context): Double {
        val now = ctx.input.now
        // Same day: 1. After that it falls steadily (0.8 at 1 day, 0.6 at 3, 0.4 at 7, 0.25 from 14 days), so of two
        // otherwise equal items the one done longer ago comes first and the same lessons do not return every day.
        fun byAge(at: Instant): Double {
            val hours = Duration.between(at, now).toMinutes() / 60.0
            if (hours < 24) return 1.0
            val points = REPETITION_DECAY
            val i = points.indexOfFirst { it.first > hours }
            if (i < 0) return points.last().second
            val (h0, v0) = points[i - 1]
            val (h1, v1) = points[i]
            return v0 + (v1 - v0) * (hours - h0) / (h1 - h0)
        }
        if (c.item.kind == PracticeKind.QUICK_SESSION) return ctx.lastQuickAt?.let { byAge(it) * 0.6 } ?: 0.0
        ctx.lastDone(c.item)?.let { return byAge(it) }
        return if (c.lesson != null && c.lesson.id in ctx.seenLessons) 0.1 else 0.0
    }

    private fun reasons(s: Scored, ctx: Context): List<Reason> {
        val p = s.parts
        val out = mutableListOf<Reason>()
        p.hypothesis?.let { out += Reason(ReasonCode.ADDRESSES_HYPOTHESIS, hypothesis = it) }
        if (p.weakness >= 0.2 && p.weakSkill != null && ctx.isWeak(p.weakSkill)) out += Reason(ReasonCode.WEAK_SKILL, skill = p.weakSkill)
        if (p.review >= 0.3 && p.reviewSkill != null) out += Reason(ReasonCode.NOT_PRACTISED_RECENTLY, skill = p.reviewSkill, number = p.reviewDays)
        if (p.weakness < 0.2 && p.uncertainty >= 0.5 && p.uncertainSkill != null) out += Reason(ReasonCode.NEEDS_DATA, skill = p.uncertainSkill)
        if (p.favoriteTopic) out += Reason(ReasonCode.FAVORITE_TOPIC, text = s.candidate.topic)
        if (p.repetition == 0.0 && s.candidate.lesson != null) out += Reason(ReasonCode.NEW_CONTENT)
        if (p.mismatch <= 0.25) out += Reason(ReasonCode.DIFFICULTY_FIT, number = s.candidate.difficulty)
        return out.take(3)
    }

    // ---- The plan ----

    fun plan(input: RecommendationInput, sourceAttempts: Int = input.attempts.size): DailyListeningPlan {
        val ctx = Context(input)
        val all = candidates(input)
        val scored = all.map { score(it, ctx) }.sortedWith(compareByDescending<Scored> { it.priority }.thenBy { it.candidate.item.key })
        val byKey = all.associateBy { it.item.key }
        val usedLessons = mutableSetOf<String>()
        val usedKeys = mutableSetOf<String>()
        val gaps = linkedSetOf<ContentGap>()
        fun free(c: Candidate) = c.item.key !in usedKeys && (c.lesson == null || c.lesson.id !in usedLessons)
        fun take(c: Candidate) { usedKeys += c.item.key; c.lesson?.let { usedLessons += it.id } }
        fun item(block: PlanBlock, c: Candidate, reasons: List<Reason>, priority: Double?, substitute: Boolean = false): PlanItem {
            take(c)
            return PlanItem(block, c.item, c.minutes, if (substitute) reasons + Reason(ReasonCode.SUBSTITUTE) else reasons, priority, substitute)
        }

        // 1. A hypothesis to check, or a skill to explore.
        val diagnostic: PlanItem? = diagnosticItem(ctx, byKey, scored, gaps, ::free, ::item)

        // 2. Focus: the best scored items; a gap when none is new near the level for the main focus skill.
        val focusQueue = scored.toMutableList()
        /** The best free item, or the best that trains [skill] strongly. */
        fun nextFocus(skill: ListeningSkill? = null): PlanItem? {
            val s = focusQueue.firstOrNull { free(it.candidate) && (skill == null || (it.candidate.skills[skill] ?: 0.0) >= STRONG) } ?: return null
            focusQueue.remove(s)
            val substitute = s.parts.repetition >= 0.4 || s.parts.mismatch > 0.25
            return item(PlanBlock.FOCUS, s.candidate, reasons(s, ctx), s.priority, substitute)
        }
        val focusSkill = ctx.focus.filterValues { it > 0 }.maxWithOrNull(compareBy<Map.Entry<ListeningSkill, Double>> { it.value }.thenByDescending { it.key.ordinal })?.key
        if (focusSkill != null) {
            val trains = all.filter { (it.skills[focusSkill] ?: 0.0) >= STRONG }
            if (trains.isEmpty()) gaps += ContentGap(GapKind.NO_ITEM_FOR_SKILL, skill = focusSkill, questionType = SKILL_TYPE[focusSkill], difficulty = ctx.level)
            else if (trains.none { !ctx.everDone(it.item) && it.lesson?.id !in ctx.seenLessons && abs(it.difficulty - ctx.level) <= 1 }) {
                gaps += ContentGap(GapKind.NO_NEW_ITEM_AT_LEVEL, skill = focusSkill, practice = trains.first().item.kind, questionType = SKILL_TYPE[focusSkill], difficulty = ctx.level)
            }
        }
        // The first focus item always works on the focus skill when the bank has anything for it, even an item seen before
        // (then marked as a substitute): new content for another skill must not crowd out the learner's weakest one.
        val focus1 = focusSkill?.let { nextFocus(it) } ?: nextFocus()

        // 3. Consolidation: back to a lesson answered wrong, in another form; else a step easier on the focus skill.
        val consolidation = consolidationItem(ctx, all, scored, focusSkill, ::free, ::item)

        // 4. New content built like what was just practised.
        val transfer = transferItem(ctx, all, gaps, ::free, ::item)

        // Fill the time: diagnostic and focus first, then the rest, then more focus.
        val wish = listOfNotNull(diagnostic, focus1, consolidation, transfer).toMutableList()
        val chosen = mutableListOf<PlanItem>()
        var minutes = 0
        fun fits(i: PlanItem) = minutes + i.minutes <= input.settings.minutes || chosen.isEmpty()
        wish.forEach { if (fits(it)) { chosen += it; minutes += it.minutes } }
        while (true) {
            val extra = nextFocus() ?: break
            if (minutes + extra.minutes > input.settings.minutes) { if (chosen.isNotEmpty()) break }
            chosen += extra
            minutes += extra.minutes
            if (minutes >= input.settings.minutes) break
        }
        val ordered = chosen.withIndex().sortedWith(compareBy<IndexedValue<PlanItem>> { it.value.block.ordinal }.thenBy { it.index }).map { it.value }
        return DailyListeningPlan(input.date, input.settings.minutes, ordered, gaps.toList(), config.version, sourceAttempts, input.now)
    }

    private fun diagnosticItem(
        ctx: Context, byKey: Map<String, Candidate>, scored: List<Scored>, gaps: MutableSet<ContentGap>,
        free: (Candidate) -> Boolean, item: (PlanBlock, Candidate, List<Reason>, Double?, Boolean) -> PlanItem,
    ): PlanItem? {
        val toCheck = ctx.input.diagnosis?.diagnoses.orEmpty()
            .filter { (it.status == DiagnosisStatus.HYPOTHESIS && it.confidence != DiagnosisConfidence.HIGH) || it.status == DiagnosisStatus.UNCLEAR }
            .sortedWith(compareBy<com.n3sensei.app.domain.listening.diagnosis.ListeningDiagnosis> { it.status != DiagnosisStatus.HYPOTHESIS }.thenByDescending { it.supportWeight }.thenBy { it.hypothesis })
        for (d in toCheck) {
            val c = d.exercises.asSequence().mapNotNull { e -> byKey[practice(e, config).key]?.let { it.copy(item = practice(e, config)) } }.firstOrNull { free(it) }
            if (c != null) return item(PlanBlock.DIAGNOSTIC, c, listOf(Reason(ReasonCode.CHECK_HYPOTHESIS, hypothesis = d.hypothesis)), null, false)
            gaps += ContentGap(GapKind.NO_DIAGNOSTIC_ITEM, hypothesis = d.hypothesis, practice = HYPOTHESIS_PRACTICE[d.hypothesis])
        }
        // Exploration: the skill with the least evidence that some item trains strongly.
        val unknown = ListeningSkill.entries.filter { ctx.profile.state(it).confidence == EvidenceLevel.NONE || ctx.profile.state(it).confidence == EvidenceLevel.LOW }
            .sortedWith(compareBy<ListeningSkill> { ctx.profile.state(it).evidence }.thenBy { it.ordinal })
        for (skill in unknown) {
            val best = scored.filter { free(it.candidate) && (it.candidate.skills[skill] ?: 0.0) >= STRONG }
                .maxWithOrNull(compareBy<Scored> { (it.candidate.skills[skill] ?: 0.0) - it.parts.repetition - it.parts.mismatch }.thenByDescending { it.candidate.item.key })
            if (best != null) return item(PlanBlock.DIAGNOSTIC, best.candidate, listOf(Reason(ReasonCode.NEEDS_DATA, skill = skill)) + reasons(best, ctx).filter { it.code != ReasonCode.NEEDS_DATA }.take(2), best.priority, false)
            gaps += ContentGap(GapKind.NO_ITEM_FOR_SKILL, skill = skill, questionType = SKILL_TYPE[skill], difficulty = ctx.level)
        }
        return null
    }

    private fun consolidationItem(
        ctx: Context, all: List<Candidate>, scored: List<Scored>, focusSkill: ListeningSkill?,
        free: (Candidate) -> Boolean, item: (PlanBlock, Candidate, List<Reason>, Double?, Boolean) -> PlanItem,
    ): PlanItem? {
        val now = ctx.input.now
        val missed = ctx.input.attempts.filter { it.attemptNumber == 1 && it.correct == false && it.lessonId in ctx.lessonsById }
            .groupBy { it.lessonId }
            .mapValues { (_, list) -> list.maxOf { it.answer.completedAt } }
            .filter { (lessonId, _) ->
                val last = ctx.input.attempts.filter { it.lessonId == lessonId }.maxOf { it.answer.completedAt }
                Duration.between(last, now).toDays() >= config.minReviewGapDays
            }
        val lessonFocus = { id: String -> all.filter { it.lesson?.id == id }.maxOfOrNull { c -> c.skills.entries.maxOf { it.value * ctx.focus.getValue(it.key) } } ?: 0.0 }
        val order = missed.keys.sortedWith(compareByDescending<String> { lessonFocus(it) }.thenBy { missed.getValue(it) }.thenBy { it })
        for (lessonId in order) {
            val options = all.filter { it.lesson?.id == lessonId && free(it) && !ctx.everDone(it.item) }
                .sortedBy { listOf(PracticeKind.CHUNK_DRILL, PracticeKind.DICTATION, PracticeKind.LESSON).indexOf(it.item.kind) }
            val retry = all.firstOrNull { it.lesson?.id == lessonId && it.item.kind == PracticeKind.LESSON && free(it) }
            val c = options.firstOrNull() ?: retry ?: continue
            val days = Duration.between(missed.getValue(lessonId), now).toDays().toInt()
            return item(PlanBlock.CONSOLIDATION, c, listOf(Reason(ReasonCode.REVIEW_MISSED, number = days)), null, false)
        }
        if (focusSkill == null) return null
        val easier = scored.firstOrNull { free(it.candidate) && (it.candidate.skills[focusSkill] ?: 0.0) >= STRONG && it.candidate.difficulty < ctx.level }
            ?: return null
        val because = listOfNotNull(Reason(ReasonCode.WEAK_SKILL, skill = focusSkill).takeIf { ctx.isWeak(focusSkill) }, Reason(ReasonCode.DIFFICULTY_FIT, number = easier.candidate.difficulty))
        return item(PlanBlock.CONSOLIDATION, easier.candidate, because, easier.priority, false)
    }

    private fun transferItem(
        ctx: Context, all: List<Candidate>, gaps: MutableSet<ContentGap>,
        free: (Candidate) -> Boolean, item: (PlanBlock, Candidate, List<Reason>, Double?, Boolean) -> PlanItem,
    ): PlanItem? {
        val fresh = all.filter { it.item.kind == PracticeKind.LESSON && it.lesson != null && it.lesson.id !in ctx.seenLessons && free(it) }
            .map { it.copy(item = it.item.copy(exam = true)) }
        val recent = ctx.input.attempts.sortedByDescending { it.answer.completedAt }.map { it.lessonId }.distinct()
            .mapNotNull { ctx.lessonsById[it] }.filter { it.grammarTags.isNotEmpty() }.take(5)
        for (practised in recent) {
            val best = fresh.map { it to (it.grammarTags intersect practised.grammarTags) }.filter { it.second.isNotEmpty() }
                .maxWithOrNull(compareBy<Pair<Candidate, Set<String>>> { it.second.size }.thenByDescending { abs(it.first.difficulty - ctx.level) }.thenByDescending { it.first.item.key })
            if (best != null) {
                return item(PlanBlock.TRANSFER, best.first, listOf(Reason(ReasonCode.SIMILAR_STRUCTURE, text = best.second.sorted().first()), Reason(ReasonCode.NEW_CONTENT)), null, false)
            }
        }
        recent.firstOrNull()?.let { gaps += ContentGap(GapKind.NO_TRANSFER_ITEM, practice = PracticeKind.LESSON, questionType = it.jlptType, difficulty = it.difficulty, grammarTag = it.grammarTags.sorted().first()) }
        // No shared structure: new content near the level, same kind of question as the latest practised.
        val type = recent.firstOrNull()?.jlptType
        val c = fresh.sortedWith(compareBy<Candidate> { if (type != null && it.lesson?.jlptType == type) 0 else 1 }.thenBy { abs(it.difficulty - ctx.level) }.thenBy { it.item.key }).firstOrNull()
            ?: return null
        return item(PlanBlock.TRANSFER, c, listOf(Reason(ReasonCode.NEW_CONTENT), Reason(ReasonCode.DIFFICULTY_FIT, number = c.difficulty)), null, recent.isNotEmpty())
    }

    companion object {
        /** A candidate trains a skill "strongly" at this relevance. */
        const val STRONG = 0.6

        /** (hours since an item was done, repetition penalty) after the first day; see repetition(). */
        private val REPETITION_DECAY = listOf(24.0 to 0.8, 72.0 to 0.6, 168.0 to 0.4, 336.0 to 0.25)

        val HYPOTHESIS_SKILLS: Map<ListeningHypothesis, Set<ListeningSkill>> = mapOf(
            ListeningHypothesis.VOCABULARY_GAP to setOf(ListeningSkill.VOCABULARY_RECOGNITION),
            ListeningHypothesis.GRAMMAR_GAP to setOf(ListeningSkill.GRAMMAR_RECOGNITION),
            ListeningHypothesis.SOUND_RECOGNITION to setOf(ListeningSkill.VOCABULARY_RECOGNITION, ListeningSkill.REDUCED_SPEECH_RECOGNITION),
            ListeningHypothesis.PROCESSING_SPEED to setOf(ListeningSkill.PROCESSING_SPEED),
            ListeningHypothesis.LONG_SENTENCE to setOf(ListeningSkill.LONG_SENTENCE_COMPREHENSION),
            ListeningHypothesis.INFORMATION_RETENTION to setOf(ListeningSkill.INFORMATION_RETENTION),
            ListeningHypothesis.MAIN_IDEA to setOf(ListeningSkill.MAIN_IDEA_COMPREHENSION),
            ListeningHypothesis.CONVERSATIONAL_REFLEX to setOf(ListeningSkill.CONVERSATIONAL_RESPONSE, ListeningSkill.PROCESSING_SPEED),
            ListeningHypothesis.REDUCED_SPEECH to setOf(ListeningSkill.REDUCED_SPEECH_RECOGNITION),
        )

        /** The kind of exercise each hypothesis calls for. */
        val HYPOTHESIS_PRACTICE: Map<ListeningHypothesis, PracticeKind> = mapOf(
            ListeningHypothesis.VOCABULARY_GAP to PracticeKind.CHUNK_DRILL,
            ListeningHypothesis.GRAMMAR_GAP to PracticeKind.CHUNK_DRILL,
            ListeningHypothesis.SOUND_RECOGNITION to PracticeKind.DICTATION,
            ListeningHypothesis.PROCESSING_SPEED to PracticeKind.LESSON,
            ListeningHypothesis.LONG_SENTENCE to PracticeKind.CHUNK_DRILL,
            ListeningHypothesis.INFORMATION_RETENTION to PracticeKind.LESSON,
            ListeningHypothesis.MAIN_IDEA to PracticeKind.LESSON,
            ListeningHypothesis.CONVERSATIONAL_REFLEX to PracticeKind.QUICK_SESSION,
            ListeningHypothesis.REDUCED_SPEECH to PracticeKind.DICTATION,
        )

        /** The question type built for a skill (for content-gap reports). */
        val SKILL_TYPE: Map<ListeningSkill, ListeningQuestionType> = mapOf(
            ListeningSkill.INFORMATION_RETENTION to ListeningQuestionType.TASK_BASED,
            ListeningSkill.LONG_SENTENCE_COMPREHENSION to ListeningQuestionType.POINT_COMPREHENSION,
            ListeningSkill.MAIN_IDEA_COMPREHENSION to ListeningQuestionType.SUMMARY_COMPREHENSION,
            ListeningSkill.CONVERSATIONAL_RESPONSE to ListeningQuestionType.QUICK_RESPONSE,
            ListeningSkill.PROCESSING_SPEED to ListeningQuestionType.QUICK_RESPONSE,
        )

        fun practice(e: DiagnosticExercise, config: RecommendationConfig = RecommendationConfig()): PracticeItem = when (e.kind) {
            ExerciseKind.CHUNK_DRILL -> PracticeItem(PracticeKind.CHUNK_DRILL, e.lessonId, e.itemId)
            ExerciseKind.DICTATION -> PracticeItem(PracticeKind.DICTATION, e.lessonId, e.itemId)
            ExerciseKind.EXAM_LESSON -> PracticeItem(PracticeKind.LESSON, e.lessonId)
            ExerciseKind.QUICK_CHALLENGE -> PracticeItem(PracticeKind.QUICK_SESSION, quickMode = QuickResponseMode.CHALLENGE, count = config.quickCount)
        }
    }
}
