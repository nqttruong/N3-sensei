package com.n3sensei.app.domain.listening.skill

import com.n3sensei.app.domain.listening.ListeningLesson
import com.n3sensei.app.domain.listening.ListeningMode
import com.n3sensei.app.domain.listening.quick.QuickResponseMode
import com.n3sensei.app.domain.repository.ListeningContentRepository
import com.n3sensei.app.domain.repository.ListeningProgressRepository

/**
 * Keeps the stored skill profile in step with the answers: when answers were added since the last
 * computation, or the model changed, the whole profile is replayed from the immutable attempts and the
 * cache is replaced. Reading the profile never changes an attempt.
 */
class ListeningSkillTracker(
    private val content: ListeningContentRepository,
    private val progress: ListeningProgressRepository,
    private val model: SkillModel = EmaSkillModel(),
) {
    private val engine = SkillTrackingEngine(model)

    /** The current profile (recomputed and stored only if out of date). */
    suspend fun profile(): SkillProfile {
        val count = progress.attemptCount()
        val stored = progress.trackedSkills()
        if (stored != null && stored.modelVersion == model.version && stored.sourceAttempts == count) return stored
        if (count == 0 && stored == null) return SkillProfile.empty(model)
        val profile = recompute()
        progress.saveTrackedSkills(profile)
        return profile
    }

    /** Replays every answer (not stored). */
    suspend fun recompute(): SkillProfile {
        val attempts = progress.attemptsBetween(null, null)
        val lessons = mutableMapOf<String, ListeningLesson?>()
        val dictation = if (attempts.any { it.answer.mode == ListeningMode.DICTATION }) progress.dictationRecords().associate { it.requestId to it.listeningAccuracy } else emptyMap()
        val timedSessions = mutableMapOf<String, Boolean>()
        val evidence = attempts.mapNotNull { a ->
            val lesson = lessons.getOrPut(a.lessonId) { content.lesson(a.lessonId) }
            val timed = a.answer.mode == ListeningMode.QUICK_RESPONSE && a.answer.sessionId?.let { id ->
                timedSessions.getOrPut(id) { progress.session(id)?.let { QuickResponseMode.fromOptions(it.options).timed } ?: false }
            } == true
            SkillEvidenceBuilder.of(a, lesson, dictation[a.requestId], timed)
        }
        return engine.replay(evidence, attempts.size)
    }
}
