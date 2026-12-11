package com.n3sensei.app.domain.listening.dictation

import com.n3sensei.app.domain.listening.player.PlaybackSpeed

/** Replay rules of a run, chosen before the first listen. */
enum class DictationConditions(val maxListens: Int?, val speeds: Set<PlaybackSpeed>) {
    /** Any number of listens, slower speeds allowed. */
    PRACTICE(null, PlaybackSpeed.entries.toSet()),

    /** At most three listens, at 1.0x. */
    TEST(3, setOf(PlaybackSpeed.NORMAL)),
}

/** The main line, then the similar line (if any), then the end. */
enum class DictationStage { MAIN, SIMILAR, DONE }

data class DictationProgress(
    val listens: Int = 0,
    val slowestSpeed: Float = 1.0f,
    val firstPlayedAt: Long? = null,
    val answeredAt: Long? = null,
    /** The typed answer, once submitted. */
    val answer: String? = null,
) {
    val heard: Boolean get() = listens > 0
    val submitted: Boolean get() = answer != null
}

data class DictationState(
    val conditions: DictationConditions,
    val hasSimilar: Boolean,
    val stage: DictationStage = DictationStage.MAIN,
    val main: DictationProgress = DictationProgress(),
    val similar: DictationProgress = DictationProgress(),
) {
    /** The line in progress (at the end: the last one done). */
    val current: DictationProgress
        get() = when (stage) {
            DictationStage.MAIN -> main
            DictationStage.SIMILAR -> similar
            DictationStage.DONE -> if (hasSimilar) similar else main
        }

    /** Listens left before answering (null: no limit). */
    val listensLeft: Int? get() = conditions.maxListens?.let { (it - current.listens).coerceAtLeast(0) }

    /** Playing counts (and is limited) only before the answer; afterwards it is free. */
    val canPlay: Boolean get() = current.submitted || stage == DictationStage.DONE || listensLeft != 0

    val canChangeConditions: Boolean get() = stage == DictationStage.MAIN && !main.heard
}

sealed interface DictationEvent {
    data class SetConditions(val conditions: DictationConditions) : DictationEvent
    data class Played(val speed: PlaybackSpeed) : DictationEvent
    data class Submit(val text: String) : DictationEvent
    data object Continue : DictationEvent
}

sealed interface DictationEffect {
    /** Store the answer of this line. */
    data class Save(val stage: DictationStage) : DictationEffect
}

data class DictationReduction(val state: DictationState, val effects: List<DictationEffect> = emptyList(), val rejected: Boolean = false)

/**
 * The dictation flow: listen (within the conditions) → type → submit (compared, explained) → the
 * similar line the same way → done. Pure: the caller plays audio and stores answers.
 */
object DictationMachine {

    fun start(conditions: DictationConditions, hasSimilar: Boolean) = DictationState(conditions, hasSimilar)

    fun reduce(s: DictationState, event: DictationEvent, nowMs: Long): DictationReduction {
        fun reject() = DictationReduction(s, rejected = true)
        fun update(p: DictationProgress): DictationState = if (s.stage == DictationStage.SIMILAR) s.copy(similar = p) else s.copy(main = p)
        return when (event) {
            is DictationEvent.SetConditions -> if (s.canChangeConditions) DictationReduction(s.copy(conditions = event.conditions)) else reject()

            is DictationEvent.Played -> when {
                // After the answer, listening again is free and changes nothing.
                s.stage == DictationStage.DONE || s.current.submitted -> DictationReduction(s)
                event.speed !in s.conditions.speeds || s.listensLeft == 0 -> reject()
                else -> {
                    val p = s.current
                    DictationReduction(update(p.copy(listens = p.listens + 1, slowestSpeed = minOf(p.slowestSpeed, event.speed.factor), firstPlayedAt = p.firstPlayedAt ?: nowMs)))
                }
            }

            is DictationEvent.Submit -> when {
                s.stage == DictationStage.DONE || s.current.submitted || !s.current.heard -> reject()
                JapaneseText.clean(event.text).isEmpty() -> reject()
                else -> DictationReduction(update(s.current.copy(answer = event.text, answeredAt = nowMs)), listOf(DictationEffect.Save(s.stage)))
            }

            DictationEvent.Continue -> when {
                s.stage == DictationStage.DONE || !s.current.submitted -> reject()
                s.stage == DictationStage.MAIN && s.hasSimilar -> DictationReduction(s.copy(stage = DictationStage.SIMILAR))
                else -> DictationReduction(s.copy(stage = DictationStage.DONE))
            }
        }
    }
}
