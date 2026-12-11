package com.n3sensei.app.domain.listening.chunk

import com.n3sensei.app.domain.listening.ListeningAnswer
import com.n3sensei.app.domain.listening.ListeningAssistance
import com.n3sensei.app.domain.listening.ListeningAttempt
import com.n3sensei.app.domain.listening.ListeningLesson
import com.n3sensei.app.domain.listening.ListeningMode
import com.n3sensei.app.domain.listening.ListeningTally
import java.time.Instant

/**
 * Chunk Listening results are ordinary [ListeningAttempt]s in mode [ListeningMode.CHUNK]: one per
 * finished item (chunk, joined run, sentence, new sentence), on the drill's lesson and utterance.
 * The item is in the question id: `chunk:<drillId>:<item>`, and for the new sentence
 * `chunk:<drillId>:transfer:<lessonId>#<utterance>`, so that the sentence itself is known.
 * Attempt numbers then count per drill and item (the repository's rule), which tells a first
 * encounter from a repeat.
 */
object ChunkListeningRecords {

    private const val PREFIX = "chunk:"

    data class ItemRef(val drillId: String, val key: String, val transferLessonId: String? = null, val transferUtterance: Int? = null) {
        val kind: ChunkItem.Kind? get() = ChunkItem.kindOf(key)
    }

    fun questionId(drillId: String, key: String, transfer: TransferPlan? = null): String =
        if (key == ChunkItem.TRANSFER && transfer != null) "$PREFIX$drillId:$key:${transfer.lesson.id}#${transfer.map.utterance.index}"
        else "$PREFIX$drillId:$key"

    fun parse(questionId: String?): ItemRef? {
        if (questionId == null || !questionId.startsWith(PREFIX)) return null
        val parts = questionId.removePrefix(PREFIX).split(':')
        if (parts.size < 2 || parts[0].isEmpty() || ChunkItem.kindOf(parts[1]) == null) return null
        if (parts[1] == ChunkItem.TRANSFER && parts.size == 3) {
            val target = parts[2].split('#')
            return ItemRef(parts[0], parts[1], target.getOrNull(0), target.getOrNull(1)?.toIntOrNull())
        }
        return ItemRef(parts[0], parts[1])
    }

    /** The attempt to store for item [key], finished at [completedAt]. */
    fun answer(
        requestId: String,
        plan: ChunkDrillPlan,
        key: String,
        progress: ItemProgress,
        completedAt: Instant,
    ): ListeningAnswer {
        val lesson: ListeningLesson = plan.lesson
        val selfRated = progress.understanding != null
        return ListeningAnswer(
            requestId = requestId, sessionId = null, slotPosition = null, lessonId = lesson.id,
            questionId = questionId(plan.drill.id, key, plan.transfer), utteranceIndex = plan.drill.utteranceIndex,
            lessonRevision = lesson.revision, contentHash = lesson.contentHash, questionType = lesson.questionType, mode = ListeningMode.CHUNK,
            selectedOptionId = progress.selectedOptionId ?: progress.understanding?.name, typedText = null,
            // A self-rating has no right answer: correct stays null, the rating is the score.
            correct = if (selfRated) null else progress.correct,
            score = if (selfRated) (if (progress.understanding == Understanding.CLEAR) 1.0 else 0.0) else if (progress.correct == true) 1.0 else 0.0,
            assistance = ListeningAssistance(
                listenCount = progress.listens, playbackSpeed = progress.slowestSpeed,
                transcriptShown = progress.transcriptShown, hintsUsed = if (progress.meaningShown) 1 else 0,
            ),
            responseTimeMs = null,
            startedAt = progress.firstPlayedAt?.let(Instant::ofEpochMilli) ?: completedAt,
            completedAt = completedAt,
        )
    }
}

/**
 * Which Chunk Listening results may raise an ability estimate. Only understanding a sentence the
 * learner has NOT practised counts: the new sentence of step 5, answered at the first encounter,
 * without transcript or meaning. Not counted:
 * - self-ratings of chunks, runs and the sentence (the learner's view, not a test);
 * - the drill's own sentence and its check (heard chunk by chunk just before: recall, not transfer);
 * - a new sentence met before (the same drill again, another drill with the same sentence), or one
 *   the learner already practised as a drill sentence: answering it again shows memory.
 */
object ChunkListeningEvidence {

    /** Request ids of the attempts that count, among [attempts] (all CHUNK attempts of the learner, any order). */
    fun countable(attempts: List<ListeningAttempt>): Set<String> {
        val seenSentences = mutableSetOf<Pair<String, Int>>()
        val counted = mutableSetOf<String>()
        attempts.filter { it.answer.mode == ListeningMode.CHUNK }
            .sortedWith(compareBy<ListeningAttempt> { it.answer.completedAt }.thenBy { it.attemptNumber })
            .forEach { a ->
                val ref = ChunkListeningRecords.parse(a.questionId) ?: return@forEach
                if (ref.kind == ChunkItem.Kind.TRANSFER) {
                    val target = ref.transferLessonId?.let { l -> ref.transferUtterance?.let { l to it } }
                    if (target != null && target !in seenSentences && a.attemptNumber == 1 && !a.answer.assistance.usedHelp && a.correct != null) {
                        counted += a.requestId
                    }
                    target?.let { seenSentences += it }
                } else {
                    a.answer.utteranceIndex?.let { seenSentences += a.lessonId to it }
                }
            }
        return counted
    }
}

/** What Chunk Listening shows on the Listening home and at the end of a drill. */
data class ChunkListeningStats(
    /** Drills with at least one finished item. */
    val drillsPractised: Int,
    /** Chunks rated "Hiểu rồi" / all chunk ratings (the learner's own view). */
    val chunks: ListeningTally,
    /** Joined runs rated "Hiểu rồi" / all run ratings. */
    val groups: ListeningTally,
    /** New sentences understood at the first encounter, without help: the only part that counts as ability. */
    val newSentences: ListeningTally,
    /** New sentences answered again, or after help: shown apart, never counted. */
    val newSentencesNotCounted: Int,
    /** Average plays per finished item. */
    val averageListens: Double?,
    /** Items heard slower than 1.0x. */
    val slowedItems: Int,
) {
    companion object {
        val EMPTY = ChunkListeningStats(0, ListeningTally.EMPTY, ListeningTally.EMPTY, ListeningTally.EMPTY, 0, null, 0)

        fun of(attempts: List<ListeningAttempt>): ChunkListeningStats {
            val chunk = attempts.filter { it.answer.mode == ListeningMode.CHUNK }
            if (chunk.isEmpty()) return EMPTY
            val refs = chunk.mapNotNull { a -> ChunkListeningRecords.parse(a.questionId)?.let { a to it } }
            fun ratings(kind: ChunkItem.Kind) = refs.filter { it.second.kind == kind }.let { list ->
                ListeningTally(list.size, list.count { it.first.answer.score >= 1.0 })
            }
            val counted = ChunkListeningEvidence.countable(chunk)
            val transfers = refs.filter { it.second.kind == ChunkItem.Kind.TRANSFER }.map { it.first }
            return ChunkListeningStats(
                drillsPractised = refs.map { it.first.lessonId to it.second.drillId }.distinct().size,
                chunks = ratings(ChunkItem.Kind.CHUNK),
                groups = ratings(ChunkItem.Kind.GROUP),
                newSentences = ListeningTally(counted.size, transfers.count { it.requestId in counted && it.correct == true }),
                newSentencesNotCounted = transfers.count { it.requestId !in counted },
                averageListens = chunk.map { it.answer.assistance.listenCount }.average(),
                slowedItems = chunk.count { it.answer.assistance.playbackSpeed < 1.0f },
            )
        }
    }
}
