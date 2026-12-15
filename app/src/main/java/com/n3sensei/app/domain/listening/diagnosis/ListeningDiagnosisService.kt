package com.n3sensei.app.domain.listening.diagnosis

import com.n3sensei.app.domain.listening.LessonScope
import com.n3sensei.app.domain.listening.ListeningLesson
import com.n3sensei.app.domain.listening.ListeningLessonFilter
import com.n3sensei.app.domain.listening.ListeningLessonSummary
import com.n3sensei.app.domain.listening.ListeningMode
import com.n3sensei.app.domain.listening.ListeningSelfReport
import com.n3sensei.app.domain.listening.quick.QuickResponseMode
import com.n3sensei.app.domain.repository.ListeningContentRepository
import com.n3sensei.app.domain.repository.ListeningProgressRepository
import com.n3sensei.app.domain.repository.ListeningSelfReportRepository

/**
 * Gathers what [ListeningDiagnosisEngine] reads and keeps the stored report in step: recomputed only
 * when answers, self-reports, the installed lessons or the engine version changed. The stored report
 * is a cache of the (immutable) answers.
 */
class ListeningDiagnosisService(
    private val content: ListeningContentRepository,
    private val progress: ListeningProgressRepository,
    private val reports: ListeningSelfReportRepository,
) {
    suspend fun report(): DiagnosisReport {
        // Practice lessons too: their drills and dictation items are exercises (never exams, see DiagnosticExercisePlanner).
        val notReady = content.unavailableLessons()
        val summaries = content.lessons(ListeningLessonFilter(scope = LessonScope.ALL)).filter { it.id !in notReady }
        val selfReports = reports.allSelfReports()
        val count = progress.attemptCount()
        val key = sourceKey(count, selfReports, summaries)
        progress.storedDiagnoses()?.takeIf { it.engineVersion == ListeningDiagnosisEngine.VERSION && it.sourceKey == key }?.let { return it }
        val report = ListeningDiagnosisEngine.diagnose(input(summaries, selfReports), key)
        if (count > 0) progress.saveDiagnoses(report)
        return report
    }

    private suspend fun input(summaries: List<ListeningLessonSummary>, selfReports: List<ListeningSelfReport>): DiagnosisInput {
        val attempts = progress.attemptsBetween(null, null)
        val lessons: Map<String, ListeningLesson> = summaries.mapNotNull { content.lesson(it.id) }.associateBy { it.id }
        val dictation = if (attempts.any { it.answer.mode == ListeningMode.DICTATION }) progress.dictationRecords().associateBy { it.requestId } else emptyMap()
        val timed = attempts.filter { it.answer.mode == ListeningMode.QUICK_RESPONSE }.mapNotNull { it.answer.sessionId }.toSet()
            .filter { id -> progress.session(id)?.let { QuickResponseMode.fromOptions(it.options).timed } == true }.toSet()
        return DiagnosisInput(attempts, lessons, dictation, selfReports, timed)
    }

    companion object {
        /** Deterministic across runs (String hashes only). */
        fun sourceKey(attempts: Int, selfReports: List<ListeningSelfReport>, lessons: List<ListeningLessonSummary>): String {
            val reported = selfReports.sortedBy { it.requestId }.joinToString(",") { r -> r.requestId + ":" + r.reasons.map { it.name }.sorted().joinToString("+") }
            val content = lessons.map { "${it.id}@${it.contentHash}" }.sorted().joinToString(",")
            return "a=$attempts;r=${selfReports.size}/${reported.hashCode()};c=${lessons.size}/${content.hashCode()}"
        }
    }
}
