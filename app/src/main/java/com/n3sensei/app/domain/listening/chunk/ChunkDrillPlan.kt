package com.n3sensei.app.domain.listening.chunk

import com.n3sensei.app.domain.listening.AudioRange
import com.n3sensei.app.domain.listening.ChunkRelation
import com.n3sensei.app.domain.listening.DrillQuestion
import com.n3sensei.app.domain.listening.ListeningChunkDrill
import com.n3sensei.app.domain.listening.ListeningLesson
import com.n3sensei.app.domain.listening.ListeningUtterance

/** Why a drill (or one of its parts) cannot be played as written. */
enum class DrillProblem(val blocking: Boolean) {
    NO_UTTERANCE(true),

    /** The audio file is not on the device (set by the screen, which can check files). */
    AUDIO_FILE_MISSING(true),
    TOO_FEW_CHUNKS(true),
    NO_SENTENCE_AUDIO(true),
    CHUNK_WITHOUT_AUDIO(true),

    /** A chunk's audio is not inside its sentence's audio (another file, or outside the range). */
    CHUNK_OUTSIDE_SENTENCE(true),
    CHUNKS_OUT_OF_ORDER(true),

    /** A chunk's text is not found, in order, in the sentence: the chunks would not match what is heard. */
    CHUNK_TEXT_NOT_IN_SENTENCE(true),

    // Not blocking: the part is left out.
    BAD_GROUP(false),
    BAD_RELATION(false),
    BAD_CHECK_QUESTION(false),
    NO_TRANSFER_SENTENCE(false),
    TRANSFER_WITHOUT_AUDIO(false),
    TRANSFER_SAME_SENTENCE(false),
    BAD_TRANSFER_QUESTION(false),
}

/** One chunk placed on its sentence: where its text starts and where it is heard. */
data class MappedChunk(
    val index: Int,
    val text: String,
    val reading: String?,
    val meaningVi: String?,
    val range: AudioRange?,
    /** Offset of the chunk's text in the sentence; -1 when not found. */
    val textStart: Int,
)

/**
 * The chunks of one sentence mapped to its text and audio ([of]). Chunks may leave out fillers and
 * punctuation ([partial]); they must appear in order, inside the sentence's audio, without overlap.
 */
data class ChunkMap(
    val utterance: ListeningUtterance,
    val chunks: List<MappedChunk>,
    val problems: Set<DrillProblem>,
) {
    val sentence: AudioRange? get() = utterance.audio
    val timed: Boolean get() = chunks.isNotEmpty() && chunks.all { it.range != null }

    /** Text of the sentence outside every chunk, punctuation and spaces aside (fillers like うーん). */
    val partial: Boolean
        get() {
            val covered = BooleanArray(utterance.text.length)
            chunks.filter { it.textStart >= 0 }.forEach { c -> for (i in c.textStart until c.textStart + c.text.length) covered[i] = true }
            return utterance.text.indices.any { !covered[it] && !isPunctuation(utterance.text[it]) }
        }

    /** The audio of chunks [group] played as one clip (start of the first to end of the last). */
    fun rangeOf(group: IntRange): AudioRange? {
        val first = chunks.getOrNull(group.first)?.range ?: return null
        val last = chunks.getOrNull(group.last)?.range ?: return null
        if (first.audioId != last.audioId || last.endMs <= first.startMs) return null
        return AudioRange(first.audioId, first.startMs, last.endMs)
    }

    /**
     * The chunk heard at [positionMs] into a clip that starts at [clipStartMs] in the file (the
     * player reports positions from the clip's start): the highlight. Null between chunks, before
     * the first and after the last, and when the chunks have no timestamps.
     */
    fun chunkAt(clipStartMs: Long, positionMs: Long): Int? {
        if (!timed) return null
        val t = clipStartMs + positionMs
        return chunks.firstOrNull { c -> c.range!!.let { t >= it.startMs && t < it.endMs } }?.index
    }

    companion object {
        fun of(utterance: ListeningUtterance): ChunkMap {
            val problems = mutableSetOf<DrillProblem>()
            var cursor = 0
            val mapped = utterance.chunks.map { c ->
                val at = utterance.text.indexOf(c.text, cursor).also { if (it < 0) problems += DrillProblem.CHUNK_TEXT_NOT_IN_SENTENCE }
                if (at >= 0) cursor = at + c.text.length
                MappedChunk(c.index, c.text, c.reading, c.meaningVi, c.audio, at)
            }
            if (mapped.size < 2) problems += DrillProblem.TOO_FEW_CHUNKS
            val s = utterance.audio
            if (s == null) problems += DrillProblem.NO_SENTENCE_AUDIO
            if (mapped.any { it.range == null }) problems += DrillProblem.CHUNK_WITHOUT_AUDIO
            val ranges = mapped.mapNotNull { it.range }
            if (s != null && ranges.any { it.audioId != s.audioId || it.startMs < s.startMs || it.endMs > s.endMs || it.endMs <= it.startMs }) {
                problems += DrillProblem.CHUNK_OUTSIDE_SENTENCE
            }
            if (ranges.zipWithNext().any { (a, b) -> b.startMs < a.endMs }) problems += DrillProblem.CHUNKS_OUT_OF_ORDER
            return ChunkMap(utterance, mapped, problems)
        }

        private fun isPunctuation(c: Char) = c.isWhitespace() || c in "、。，．,.!?！？…・「」『』（）()〜ー―‥"
    }
}

/** Step 5 resolved: the new sentence, its chunks and the question. */
data class TransferPlan(val lesson: ListeningLesson, val map: ChunkMap, val structureVi: String?, val question: DrillQuestion)

/**
 * A drill checked against its lesson ([of]): the chunk map of its sentence, the groups to join
 * (the pack's, or every pair of neighbours), the relations, check and new sentence that are valid.
 * Invalid optional parts are left out and listed in [problems]; a blocking problem makes the drill
 * unusable ([usable] false), never a crash.
 */
data class ChunkDrillPlan(
    val lesson: ListeningLesson,
    val drill: ListeningChunkDrill,
    val map: ChunkMap?,
    val groups: List<IntRange>,
    val relations: List<ChunkRelation>,
    val check: DrillQuestion?,
    val transfer: TransferPlan?,
    val problems: Set<DrillProblem>,
) {
    val usable: Boolean get() = map != null && problems.none { it.blocking }

    companion object {
        /** [lessons]: the lessons of the pack by id, to find the new sentence (the drill's own lesson is enough when it is there). */
        fun of(lesson: ListeningLesson, drill: ListeningChunkDrill, lessons: Map<String, ListeningLesson> = emptyMap()): ChunkDrillPlan {
            val problems = mutableSetOf<DrillProblem>()
            val utterance = lesson.utterances.getOrNull(drill.utteranceIndex)
            if (utterance == null) {
                return ChunkDrillPlan(lesson, drill, null, emptyList(), emptyList(), null, null, setOf(DrillProblem.NO_UTTERANCE))
            }
            val map = ChunkMap.of(utterance)
            problems += map.problems
            val n = map.chunks.size

            val groups = if (drill.groups.isEmpty()) {
                (0 until n - 1).map { it..it + 1 }
            } else {
                drill.groups.filter { g -> g.first >= 0 && g.last < n && g.last > g.first }.also { if (it.size != drill.groups.size) problems += DrillProblem.BAD_GROUP }
            }
            val relations = drill.relations.filter { r -> r.fromChunk in 0 until n && r.toChunk in 0 until n && r.fromChunk != r.toChunk && r.explanationVi.isNotBlank() }
            if (relations.size != drill.relations.size) problems += DrillProblem.BAD_RELATION

            val check = drill.check?.takeIf(::valid)
            if (drill.check != null && check == null) problems += DrillProblem.BAD_CHECK_QUESTION

            val transfer = drill.transfer?.let { t ->
                val tLesson = if (t.lessonId == null || t.lessonId == lesson.id) lesson else lessons[t.lessonId]
                val tUtterance = tLesson?.utterances?.getOrNull(t.utteranceIndex)
                when {
                    tLesson == null || tUtterance == null -> { problems += DrillProblem.NO_TRANSFER_SENTENCE; null }
                    tLesson.id == lesson.id && t.utteranceIndex == drill.utteranceIndex || tUtterance.text == utterance.text -> {
                        problems += DrillProblem.TRANSFER_SAME_SENTENCE; null
                    }
                    tUtterance.audio == null -> { problems += DrillProblem.TRANSFER_WITHOUT_AUDIO; null }
                    !valid(t.question) -> { problems += DrillProblem.BAD_TRANSFER_QUESTION; null }
                    else -> TransferPlan(tLesson, ChunkMap.of(tUtterance), t.structureVi, t.question)
                }
            }
            return ChunkDrillPlan(lesson, drill, map, groups, relations, check, transfer, problems)
        }

        /** At least two options with distinct ids and texts, the answer among them, a prompt and an explanation. */
        fun valid(q: DrillQuestion): Boolean =
            q.options.size >= 2 && q.options.map { it.id }.distinct().size == q.options.size && q.options.none { it.text.isBlank() } &&
                q.options.any { it.id == q.correctOptionId } && q.prompt.isNotBlank() && q.explanationVi.isNotBlank()
    }
}
