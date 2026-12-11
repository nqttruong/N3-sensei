package com.n3sensei.app.domain.listening.quick

import com.n3sensei.app.domain.listening.ListeningAttempt
import com.n3sensei.app.domain.listening.ListeningMode
import com.n3sensei.app.domain.listening.ListeningResponseFunction

/** One stored quick-response answer, with what the analysis needs from its session and lesson. */
data class QuickResponseResult(
    val lessonId: String,
    val mode: QuickResponseMode,
    /** 1..5; null when the lesson is no longer installed. */
    val difficulty: Int?,
    val functions: Set<ListeningResponseFunction>,
    val correct: Boolean,
    val timedOut: Boolean,
    /** From the end of the last option to the answer (foreground time only). */
    val responseTimeMs: Long?,
) {
    /** Counts in the response-time analysis: a timed mode and a real answer. */
    val timed: Boolean get() = mode.timed && !timedOut && responseTimeMs != null

    companion object {
        /** A stored attempt (null if it is not a quick-response answer). Unanswered (no option): the time ran out. */
        fun of(attempt: ListeningAttempt, mode: QuickResponseMode, difficulty: Int?, functions: Set<ListeningResponseFunction>): QuickResponseResult? {
            val a = attempt.answer
            if (a.mode != ListeningMode.QUICK_RESPONSE) return null
            val timedOut = a.selectedOptionId == null
            return QuickResponseResult(a.lessonId, mode, difficulty, functions, a.correct == true, timedOut, a.responseTimeMs)
        }
    }
}

/**
 * Accuracy and response time of a group of answers. The response time is taken from CORRECT answers of
 * timed modes only: a fast wrong answer is not a good reflex, and the untimed beginner mode is not timed.
 */
data class QuickTally(
    val answered: Int,
    val correct: Int,
    val timedOut: Int,
    /** Response times of correct answers in timed modes, ms. */
    val correctTimesMs: List<Long>,
    /** Wrong answers given faster than [QuickResponseStats.FAST_MS] (timed modes). */
    val fastWrong: Int,
) {
    val accuracy: Double? get() = if (answered == 0) null else correct.toDouble() / answered

    /** Median response time of correct answers; null without any. */
    val medianCorrectMs: Long?
        get() {
            if (correctTimesMs.isEmpty()) return null
            val s = correctTimesMs.sorted()
            return if (s.size % 2 == 1) s[s.size / 2] else (s[s.size / 2 - 1] + s[s.size / 2]) / 2
        }

    companion object {
        val EMPTY = QuickTally(0, 0, 0, emptyList(), 0)

        fun of(results: List<QuickResponseResult>) = QuickTally(
            answered = results.size,
            correct = results.count { it.correct },
            timedOut = results.count { it.timedOut },
            correctTimesMs = results.filter { it.correct && it.timed }.mapNotNull { it.responseTimeMs },
            fastWrong = results.count { !it.correct && it.timed && (it.responseTimeMs ?: Long.MAX_VALUE) < QuickResponseStats.FAST_MS },
        )
    }
}

/** What the analysis may say about the learner's reflex, from the evidence there is. */
enum class ReflexVerdict {
    /** Fewer than [QuickResponseStats.MIN_TIMED] correct timed answers: nothing to say yet. */
    NOT_ENOUGH_DATA,

    /** Accuracy below [QuickResponseStats.ACCURACY_FIRST]: understanding first, speed does not count. */
    ACCURACY_FIRST,

    /** Accurate, but the median correct answer is slower than [QuickResponseStats.GOOD_MEDIAN_MS]. */
    ACCURATE_BUT_SLOW,

    /** Accurate (≥ [QuickResponseStats.GOOD_ACCURACY]) and quick on correct answers. */
    GOOD_REFLEX,

    /** In between: keep practising. */
    BUILDING,
}

data class QuickResponseStats(
    val total: QuickTally,
    val byDifficulty: Map<Int, QuickTally>,
    val byFunction: Map<ListeningResponseFunction, QuickTally>,
    val byMode: Map<QuickResponseMode, QuickTally>,
    val verdict: ReflexVerdict,
) {
    companion object {
        /** A wrong answer under this time is "fast but wrong" (reported, never rewarded). */
        const val FAST_MS = 1_500L
        const val MIN_TIMED = 5
        const val ACCURACY_FIRST = 0.6
        const val GOOD_ACCURACY = 0.8
        const val GOOD_MEDIAN_MS = 3_000L

        val EMPTY = QuickResponseStats(QuickTally.EMPTY, emptyMap(), emptyMap(), emptyMap(), ReflexVerdict.NOT_ENOUGH_DATA)

        fun of(results: List<QuickResponseResult>): QuickResponseStats {
            val total = QuickTally.of(results)
            return QuickResponseStats(
                total = total,
                byDifficulty = results.filter { it.difficulty != null }.groupBy { it.difficulty!! }.toSortedMap().mapValues { QuickTally.of(it.value) },
                byFunction = ListeningResponseFunction.entries.associateWith { f -> results.filter { f in it.functions } }
                    .filterValues { it.isNotEmpty() }.mapValues { QuickTally.of(it.value) },
                byMode = QuickResponseMode.entries.associateWith { m -> results.filter { it.mode == m } }
                    .filterValues { it.isNotEmpty() }.mapValues { QuickTally.of(it.value) },
                verdict = verdict(results, total),
            )
        }

        /**
         * Accuracy decides first; speed only refines it. Accuracy is that of the TIMED answers (so beginner
         * practice neither helps nor hurts), and only correct answers count towards the speed.
         */
        fun verdict(results: List<QuickResponseResult>, total: QuickTally = QuickTally.of(results)): ReflexVerdict {
            val timedModes = results.filter { it.mode.timed }
            val tally = QuickTally.of(timedModes)
            if (tally.correctTimesMs.size < MIN_TIMED) {
                // Even without enough timing data, a low accuracy is worth saying.
                val acc = tally.accuracy ?: total.accuracy
                return if (acc != null && (tally.answered.takeIf { it > 0 } ?: total.answered) >= MIN_TIMED && acc < ACCURACY_FIRST) ReflexVerdict.ACCURACY_FIRST else ReflexVerdict.NOT_ENOUGH_DATA
            }
            val acc = tally.accuracy!!
            val median = tally.medianCorrectMs!!
            return when {
                acc < ACCURACY_FIRST -> ReflexVerdict.ACCURACY_FIRST
                acc >= GOOD_ACCURACY && median <= GOOD_MEDIAN_MS -> ReflexVerdict.GOOD_REFLEX
                acc >= GOOD_ACCURACY -> ReflexVerdict.ACCURATE_BUT_SLOW
                else -> ReflexVerdict.BUILDING
            }
        }
    }
}
