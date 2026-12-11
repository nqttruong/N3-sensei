package com.n3sensei.app.domain.listening.quick

import com.n3sensei.app.domain.listening.ListeningResponseFunction
import com.n3sensei.app.domain.listening.player.PlaybackSpeed
import com.n3sensei.app.domain.listening.session.ListeningSessionRules

/**
 * The reflex-training modes of Quick Response Training (not the JLPT-format session of 即時応答, which keeps
 * the exam's own conditions). Each mode is a set of [ListeningSessionRules] for the shared session engine,
 * plus how the options are presented and whether the response is timed.
 */
enum class QuickResponseMode(
    val rules: ListeningSessionRules,
    /** The options are printed while answering (else only heard, as on the test). */
    val showsOptionText: Boolean,
    /** Choosing an option submits it at once (else choose, then confirm). */
    val oneTap: Boolean,
    /** The response time is shown and counts in the reflex analysis. BEGINNER never shows a timer. */
    val timed: Boolean,
) {
    /** Replays and slower speeds, options printed, choose then confirm, no timer; transcript after answering. */
    BEGINNER(
        ListeningSessionRules(maxListens = null, canSeek = false, speeds = PlaybackSpeed.entries.toSet(), canShowTranscript = false, canUseHints = false, canAnswerEarly = true),
        showsOptionText = true, oneTap = false, timed = false,
    ),

    /** Natural speed, heard at most twice, options only heard; the response time is measured (no limit). */
    STANDARD(
        ListeningSessionRules(maxListens = 2, canSeek = false, speeds = setOf(PlaybackSpeed.NORMAL), canShowTranscript = false, canUseHints = false, canAnswerEarly = false),
        showsOptionText = false, oneTap = true, timed = true,
    ),

    /** Heard once at natural speed, options only heard, and a response time limit that grows with the difficulty. */
    CHALLENGE(
        ListeningSessionRules(maxListens = 1, canSeek = false, speeds = setOf(PlaybackSpeed.NORMAL), canShowTranscript = false, canUseHints = false, canAnswerEarly = false),
        showsOptionText = false, oneTap = true, timed = true,
    ),
    ;

    /**
     * The response time limit for an item of this difficulty (1..5), counted from the end of the last option
     * (when everything needed to answer has been heard); null: no limit. Harder lines get more time.
     */
    fun timeLimitMs(difficulty: Int): Long? =
        if (this == CHALLENGE) CHALLENGE_BASE_MS + CHALLENGE_PER_LEVEL_MS * difficulty.coerceIn(1, 5) else null

    companion object {
        const val OPTION_KEY = "quick_mode"
        const val CHALLENGE_BASE_MS = 4_000L
        const val CHALLENGE_PER_LEVEL_MS = 1_000L

        fun fromOptions(options: Map<String, String>): QuickResponseMode = entries.firstOrNull { it.name == options[OPTION_KEY] } ?: BEGINNER
    }
}

/** What the learner chose on the setup screen. Stored in the session's options so a resumed session keeps it. */
data class QuickResponseSetup(
    val mode: QuickResponseMode = QuickResponseMode.BEGINNER,
    val count: Int = 5,
    /** null: every function. */
    val function: ListeningResponseFunction? = null,
) {
    fun toOptions(): Map<String, String> = buildMap {
        put(QuickResponseMode.OPTION_KEY, mode.name)
        put(COUNT_KEY, count.toString())
        function?.let { put(FUNCTION_KEY, it.name) }
    }

    companion object {
        val COUNTS = listOf(5, 10, 20)
        private const val COUNT_KEY = "count"
        private const val FUNCTION_KEY = "function"

        fun fromOptions(options: Map<String, String>) = QuickResponseSetup(
            mode = QuickResponseMode.fromOptions(options),
            count = options[COUNT_KEY]?.toIntOrNull() ?: 5,
            function = ListeningResponseFunction.entries.firstOrNull { it.name == options[FUNCTION_KEY] },
        )
    }
}
