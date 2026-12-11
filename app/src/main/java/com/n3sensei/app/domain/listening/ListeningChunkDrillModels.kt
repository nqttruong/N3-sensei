package com.n3sensei.app.domain.listening

// Chunk Listening content (docs/LISTENING_ARCHITECTURE.md §12, "Chunk Listening"): optional
// drills of a lesson, written by the pipeline next to the lesson's script. A drill takes ONE
// utterance of the lesson, already cut into ListeningChunks with timestamps, and adds what the
// five steps need: which chunks to join, how the clauses relate, a meaning check and a new
// sentence with a similar structure. Enum names are written in pack JSON: never rename an entry.

/** How one chunk (or clause) relates to another; the label shown next to the explanation. */
enum class ClauseRelation {
    /** は / が: what the sentence is about. */
    TOPIC,

    /** A clause that describes a noun (この間買った → 洗濯機). */
    MODIFIER,

    /** から / ので / て: the reason or cause. */
    REASON,

    /** たら / ば / と / なら: the condition. */
    CONDITION,

    /** けど / が / のに: a contrast. */
    CONTRAST,

    /** て / てから / それから: one thing after another. */
    SEQUENCE,

    /** ために / ように: the purpose. */
    PURPOSE,

    /** だから / ですから: the result. */
    RESULT,

    /** と思う / と言う / って: what is thought or said. */
    QUOTE,

    /** The time or place frame (今年は, うちで). */
    SETTING,
    OTHER,
}

/** "[fromChunk] relates to [toChunk] as [kind]", explained in Vietnamese. */
data class ChunkRelation(val fromChunk: Int, val toChunk: Int, val kind: ClauseRelation, val explanationVi: String)

data class DrillOption(val id: String, val text: String, val translationVi: String?)

/** A meaning question with one right option (a check of the drill's sentence, or of the new sentence). */
data class DrillQuestion(
    val id: String,
    val prompt: String,
    val promptTranslationVi: String?,
    val options: List<DrillOption>,
    val correctOptionId: String,
    val explanationVi: String,
)

/**
 * Step 5: a NEW sentence built like the drill's one, heard without its transcript, then a question
 * that needs it understood. The sentence is an utterance of a lesson of the same pack ([lessonId],
 * null = the drill's own lesson), so it has its own audio and chunks.
 */
data class ChunkTransfer(
    val lessonId: String?,
    val utteranceIndex: Int,
    /** The shared structure, shown after answering (e.g. "〜から〜てみようと思う"). */
    val structureVi: String?,
    val question: DrillQuestion,
)

/** One Chunk Listening drill on utterance [utteranceIndex] of its lesson. */
data class ListeningChunkDrill(
    /** Stable within the lesson; attempts store it. */
    val id: String,
    val utteranceIndex: Int,
    /** Step 2: runs of consecutive chunks to join, as inclusive index ranges; empty = every pair of neighbours. */
    val groups: List<IntRange>,
    val relations: List<ChunkRelation>,
    /** Step 4: a question on the sentence's meaning; null = the learner rates their understanding. */
    val check: DrillQuestion?,
    /** Step 5; null = the drill has no new sentence yet (the step is shown as not available). */
    val transfer: ChunkTransfer?,
)
