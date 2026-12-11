package com.n3sensei.app.domain.listening.chunk

/**
 * The five steps of a Chunk Listening drill:
 * 1. [CHUNKS] each chunk, heard and rated one by one;
 * 2. [COMBINE] runs of neighbouring chunks joined;
 * 3. [SLOW] the whole sentence slower, only if needed (it can be skipped);
 * 4. [NATURAL] the whole sentence at 1.0x, then its meaning check (or a self-rating);
 * 5. [TRANSFER] a new sentence built the same way, heard without transcript, and its question.
 */
enum class ChunkStep { CHUNKS, COMBINE, SLOW, NATURAL, TRANSFER, DONE }

/** The learner's own rating of a chunk or a joined run ("Hiểu rồi" / "Chưa chắc"): evidence, not a grade. */
enum class Understanding { CLEAR, UNSURE }

/** Keys of what is tracked in a drill: one per chunk, one per joined run, the sentence and the new sentence. */
object ChunkItem {
    fun chunk(index: Int) = "chunk/$index"
    fun group(group: IntRange) = "group/${group.first}-${group.last}"
    const val SENTENCE = "sentence"
    const val TRANSFER = "transfer"

    enum class Kind { CHUNK, GROUP, SENTENCE, TRANSFER }

    fun kindOf(key: String): Kind? = when {
        key.startsWith("chunk/") -> Kind.CHUNK
        key.startsWith("group/") -> Kind.GROUP
        key == SENTENCE -> Kind.SENTENCE
        key == TRANSFER -> Kind.TRANSFER
        else -> null
    }
}

/** What happened on one item; becomes one stored attempt when the item is finished. */
data class ItemProgress(
    val listens: Int = 0,
    /** The slowest speed it was heard at (1.0 = natural). */
    val slowestSpeed: Float = 1.0f,
    /** The Vietnamese meaning was shown (help). */
    val meaningShown: Boolean = false,
    /** The Japanese text was shown (help). */
    val transcriptShown: Boolean = false,
    val understanding: Understanding? = null,
    val selectedOptionId: String? = null,
    val correct: Boolean? = null,
    /** Wall-clock millis of the first play. */
    val firstPlayedAt: Long? = null,
) {
    val heard: Boolean get() = listens > 0
    val finished: Boolean get() = understanding != null || selectedOptionId != null
}

data class ChunkDrillState(
    val step: ChunkStep,
    val chunkCount: Int,
    val groups: List<IntRange>,
    val hasCheck: Boolean,
    val hasTransfer: Boolean,
    /** Position in the step: the chunk (CHUNKS) or the run (COMBINE). */
    val position: Int = 0,
    val items: Map<String, ItemProgress> = emptyMap(),
    /** The sentence was heard at 1.0x in step 4 (needed before its check). */
    val naturalHeard: Boolean = false,
    /** A question was answered: its feedback is shown until [ChunkDrillEvent.Continue]. */
    val showingFeedback: Boolean = false,
) {
    val currentItem: String?
        get() = when (step) {
            ChunkStep.CHUNKS -> ChunkItem.chunk(position)
            ChunkStep.COMBINE -> groups.getOrNull(position)?.let(ChunkItem::group)
            ChunkStep.SLOW, ChunkStep.NATURAL -> ChunkItem.SENTENCE
            ChunkStep.TRANSFER -> ChunkItem.TRANSFER
            ChunkStep.DONE -> null
        }

    fun item(key: String): ItemProgress = items[key] ?: ItemProgress()

    val current: ItemProgress get() = currentItem?.let(::item) ?: ItemProgress()

    /** A chunk or run was rated "not sure" or needed its meaning: step 3 (slower) is suggested rather than skipped. */
    val slowRecommended: Boolean
        get() = items.any { (k, v) ->
            val kind = ChunkItem.kindOf(k)
            (kind == ChunkItem.Kind.CHUNK || kind == ChunkItem.Kind.GROUP) && (v.understanding == Understanding.UNSURE || v.meaningShown)
        }

    /** Step number shown to the learner (1..5); DONE is 5. */
    val stepNumber: Int get() = minOf(step.ordinal + 1, 5)
}

sealed interface ChunkDrillEvent {
    /** The current item started playing at [speed]. */
    data class Played(val speed: Float) : ChunkDrillEvent
    data object ShowMeaning : ChunkDrillEvent
    data object ShowTranscript : ChunkDrillEvent
    data class Rate(val understanding: Understanding) : ChunkDrillEvent
    data class Answer(val optionId: String, val correct: Boolean) : ChunkDrillEvent

    /** Past a question's feedback, or past step 3 (heard slower, or not needed). */
    data object Continue : ChunkDrillEvent
}

sealed interface ChunkDrillEffect {
    /** Item [key] is finished: store it. */
    data class Save(val key: String) : ChunkDrillEffect
}

data class ChunkDrillResult(val state: ChunkDrillState, val effects: List<ChunkDrillEffect> = emptyList(), val rejected: Boolean = false)

/**
 * Pure rules of the five steps. Listening comes first: nothing can be rated or answered before it
 * was heard, the meaning and the transcript only open after a first listen, and the new sentence
 * keeps both hidden until it is answered. Every finished item is saved once ([ChunkDrillEffect.Save]).
 * An event the rules do not allow is rejected and changes nothing.
 */
object ChunkDrillMachine {

    fun start(chunkCount: Int, groups: List<IntRange>, hasCheck: Boolean, hasTransfer: Boolean) =
        ChunkDrillState(ChunkStep.CHUNKS, chunkCount, groups, hasCheck, hasTransfer)

    fun reduce(state: ChunkDrillState, event: ChunkDrillEvent, nowMs: Long): ChunkDrillResult {
        val key = state.currentItem ?: return reject(state)
        val item = state.item(key)
        fun update(p: ItemProgress) = state.copy(items = state.items + (key to p))
        return when (event) {
            is ChunkDrillEvent.Played -> {
                if (item.finished && state.step == ChunkStep.TRANSFER) {
                    // Replaying the new sentence after answering is free and not recorded.
                    return ChunkDrillResult(state)
                }
                val p = item.copy(listens = item.listens + 1, slowestSpeed = minOf(item.slowestSpeed, event.speed), firstPlayedAt = item.firstPlayedAt ?: nowMs)
                val s = update(p)
                ChunkDrillResult(if (state.step == ChunkStep.NATURAL && event.speed == 1.0f) s.copy(naturalHeard = true) else s)
            }

            ChunkDrillEvent.ShowMeaning, ChunkDrillEvent.ShowTranscript -> {
                if (!item.heard && !item.finished) return reject(state)
                if (state.step == ChunkStep.TRANSFER && !item.finished) return reject(state)
                if (item.finished) return ChunkDrillResult(state) // after answering: help is free, nothing recorded
                val p = if (event == ChunkDrillEvent.ShowMeaning) item.copy(meaningShown = true) else item.copy(transcriptShown = true)
                ChunkDrillResult(update(p))
            }

            is ChunkDrillEvent.Rate -> when {
                item.finished || state.showingFeedback -> reject(state)
                state.step == ChunkStep.CHUNKS || state.step == ChunkStep.COMBINE -> {
                    if (!item.heard) return reject(state)
                    ChunkDrillResult(advance(update(item.copy(understanding = event.understanding))), listOf(ChunkDrillEffect.Save(key)))
                }
                state.step == ChunkStep.NATURAL && !state.hasCheck -> {
                    if (!state.naturalHeard) return reject(state)
                    ChunkDrillResult(afterSentence(update(item.copy(understanding = event.understanding))), listOf(ChunkDrillEffect.Save(key)))
                }
                else -> reject(state)
            }

            is ChunkDrillEvent.Answer -> when {
                item.finished || state.showingFeedback -> reject(state)
                state.step == ChunkStep.NATURAL && state.hasCheck && state.naturalHeard ||
                    state.step == ChunkStep.TRANSFER && item.heard -> ChunkDrillResult(
                    update(item.copy(selectedOptionId = event.optionId, correct = event.correct)).copy(showingFeedback = true),
                    listOf(ChunkDrillEffect.Save(key)),
                )
                else -> reject(state)
            }

            ChunkDrillEvent.Continue -> when {
                state.step == ChunkStep.SLOW -> ChunkDrillResult(state.copy(step = ChunkStep.NATURAL))
                state.showingFeedback && state.step == ChunkStep.NATURAL -> ChunkDrillResult(afterSentence(state.copy(showingFeedback = false)))
                state.showingFeedback && state.step == ChunkStep.TRANSFER -> ChunkDrillResult(state.copy(step = ChunkStep.DONE, showingFeedback = false))
                else -> reject(state)
            }
        }
    }

    /** Next chunk / run, or the next step when the step is through. */
    private fun advance(s: ChunkDrillState): ChunkDrillState = when (s.step) {
        ChunkStep.CHUNKS ->
            if (s.position + 1 < s.chunkCount) s.copy(position = s.position + 1)
            else if (s.groups.isNotEmpty()) s.copy(step = ChunkStep.COMBINE, position = 0)
            else s.copy(step = ChunkStep.SLOW, position = 0)
        ChunkStep.COMBINE -> if (s.position + 1 < s.groups.size) s.copy(position = s.position + 1) else s.copy(step = ChunkStep.SLOW, position = 0)
        else -> s
    }

    private fun afterSentence(s: ChunkDrillState) = s.copy(step = if (s.hasTransfer) ChunkStep.TRANSFER else ChunkStep.DONE)

    private fun reject(state: ChunkDrillState) = ChunkDrillResult(state, rejected = true)
}
