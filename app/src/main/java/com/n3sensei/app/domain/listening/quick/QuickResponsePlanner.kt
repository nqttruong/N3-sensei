package com.n3sensei.app.domain.listening.quick

import com.n3sensei.app.domain.listening.ListeningLesson
import com.n3sensei.app.domain.listening.ListeningQuestionType
import com.n3sensei.app.domain.listening.session.ListeningSessionState
import com.n3sensei.app.domain.listening.session.SessionPhase

/** How the learner did on a line before (from the stored quick-response attempts). */
data class QuickResponseHistory(val attempts: Int, val lastCorrect: Boolean?)

/**
 * Picks the lines of a quick session: QUICK_RESPONSE lessons with a question (of the chosen function, if
 * any), lines never practised first, then lines last answered wrong, then the least practised; the order
 * then alternates functions so that consecutive lines do different things (request, refusal, keigo…).
 * Fewer usable lines than asked: the session is shorter.
 */
object QuickResponsePlanner {

    fun select(lessons: List<ListeningLesson>, setup: QuickResponseSetup, history: Map<String, QuickResponseHistory>): List<ListeningLesson> {
        val usable = lessons.filter {
            it.questionType == ListeningQuestionType.QUICK_RESPONSE && it.questions.isNotEmpty() &&
                (setup.function == null || setup.function in it.responseFunctions)
        }
        fun tier(l: ListeningLesson): Int {
            val h = history[l.id] ?: return 0
            return if (h.lastCorrect == false) 1 else 2
        }
        val ranked = usable.sortedWith(compareBy<ListeningLesson>({ tier(it) }, { history[it.id]?.attempts ?: 0 }, { it.sortOrder }, { it.id }))
        return diversify(ranked.take(setup.count))
    }

    /** Reorders so that two consecutive lines share no function when possible (stable otherwise). */
    fun diversify(lessons: List<ListeningLesson>): List<ListeningLesson> {
        val left = lessons.toMutableList()
        val out = mutableListOf<ListeningLesson>()
        while (left.isNotEmpty()) {
            val previous = out.lastOrNull()?.responseFunctions.orEmpty()
            val next = left.firstOrNull { previous.isEmpty() || it.responseFunctions.none { f -> f in previous } } ?: left.first()
            left.remove(next)
            out += next
        }
        return out
    }
}

/** The response time limit of the current item (CHALLENGE), as the session state sees it. */
object QuickResponseTimer {

    /** Time left to answer; null when there is no limit or the learner is not answering. */
    fun remainingMs(state: ListeningSessionState, limitMs: Long?, now: Long): Long? {
        if (limitMs == null || state.phase != SessionPhase.ANSWERING) return null
        return (limitMs - state.responseTimeMs(now)).coerceAtLeast(0)
    }

    /** The limit ran out (only foreground answering time counts: a pause or the app in background stops it). */
    fun expired(state: ListeningSessionState, limitMs: Long?, now: Long): Boolean = remainingMs(state, limitMs, now) == 0L
}
