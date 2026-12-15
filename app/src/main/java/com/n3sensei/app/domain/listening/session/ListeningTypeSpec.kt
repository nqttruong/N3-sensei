package com.n3sensei.app.domain.listening.session

import com.n3sensei.app.domain.listening.AudioRange
import com.n3sensei.app.domain.listening.ListeningLesson
import com.n3sensei.app.domain.listening.ListeningLessonSummary
import com.n3sensei.app.domain.listening.ListeningPracticeKind
import com.n3sensei.app.domain.listening.ListeningQuestionType
import com.n3sensei.app.domain.listening.OptionPresentation
import com.n3sensei.app.domain.listening.chunk.ChunkDrillPlan
import com.n3sensei.app.domain.listening.dictation.DictationPlan

/** One part of a question's audio, in the order the type plays them. */
enum class PlaybackPart {
    /** The question (as on the test, before and/or after the dialogue). */
    QUESTION,

    /** The dialogue / monologue / situation narration (every utterance that is not the question). */
    DIALOGUE,

    /** Silent time to read the printed options (ポイント理解). */
    READING_TIME,

    /** Each spoken option in turn, with [ListeningTypeSpec.optionGapMs] between them. */
    SPOKEN_OPTIONS,
}

/**
 * How one JLPT question type is practised: the option count and presentation, the order its audio
 * is played in, the reading time and what is shown. The UI and the session read this; nothing in
 * them branches on the type itself.
 */
data class ListeningTypeSpec(
    val type: ListeningQuestionType,
    val optionCount: Int,
    val optionPresentation: OptionPresentation,
    /** Audio order of one question, as on the test. */
    val playback: List<PlaybackPart>,
    /** Silent reading time for [PlaybackPart.READING_TIME]. */
    val readingTimeMs: Long = 0,
    /** Silence between parts and between spoken options. */
    val optionGapMs: Long = 0,
    val partGapMs: Long = 0,
    /** A picture (from the pack) or the situation in words is shown before listening. */
    val showsSituation: Boolean = false,
    /** Practice shows the printed question text while listening (test conditions: heard only). */
    val questionTextInPractice: Boolean = false,
) {
    val optionsPrinted: Boolean get() = optionPresentation == OptionPresentation.PRINTED

    companion object {
        private val specs = mapOf(
            // 問題1: question, dialogue, question again; four printed options (actions).
            ListeningQuestionType.TASK_BASED to ListeningTypeSpec(
                ListeningQuestionType.TASK_BASED, 4, OptionPresentation.PRINTED,
                listOf(PlaybackPart.QUESTION, PlaybackPart.DIALOGUE, PlaybackPart.QUESTION),
                partGapMs = 1_000, questionTextInPractice = true,
            ),
            // 問題2: question, time to read the printed options, dialogue, question again.
            ListeningQuestionType.POINT_COMPREHENSION to ListeningTypeSpec(
                ListeningQuestionType.POINT_COMPREHENSION, 4, OptionPresentation.PRINTED,
                listOf(PlaybackPart.QUESTION, PlaybackPart.READING_TIME, PlaybackPart.DIALOGUE, PlaybackPart.QUESTION),
                readingTimeMs = 10_000, partGapMs = 1_000, questionTextInPractice = true,
            ),
            // 問題3: nothing printed; talk, then the question and four spoken options.
            ListeningQuestionType.SUMMARY_COMPREHENSION to ListeningTypeSpec(
                ListeningQuestionType.SUMMARY_COMPREHENSION, 4, OptionPresentation.SPOKEN,
                listOf(PlaybackPart.DIALOGUE, PlaybackPart.QUESTION, PlaybackPart.SPOKEN_OPTIONS),
                optionGapMs = 1_200, partGapMs = 1_000,
            ),
            // 問題4: a picture / situation; the narration and question, then three spoken expressions.
            ListeningQuestionType.EXPRESSION to ListeningTypeSpec(
                ListeningQuestionType.EXPRESSION, 3, OptionPresentation.SPOKEN,
                listOf(PlaybackPart.DIALOGUE, PlaybackPart.QUESTION, PlaybackPart.SPOKEN_OPTIONS),
                optionGapMs = 1_200, partGapMs = 800, showsSituation = true,
            ),
            // 問題5: one remark, then three spoken replies; nothing printed.
            ListeningQuestionType.QUICK_RESPONSE to ListeningTypeSpec(
                ListeningQuestionType.QUICK_RESPONSE, 3, OptionPresentation.SPOKEN,
                listOf(PlaybackPart.DIALOGUE, PlaybackPart.SPOKEN_OPTIONS),
                optionGapMs = 1_000, partGapMs = 800,
            ),
        )

        fun of(type: ListeningQuestionType): ListeningTypeSpec = specs.getValue(type)
    }
}

/** One item of a question's playback queue: a clip of a lesson file or a silence. */
data class PlannedClip(
    val id: String,
    val part: PlaybackPart?,
    /** Set for the clips of [PlaybackPart.SPOKEN_OPTIONS]. */
    val optionId: String? = null,
    val range: AudioRange? = null,
    /** Whole file (fallback when the lesson has no timestamps). */
    val audioId: String? = null,
    val silenceMs: Long? = null,
)

/** Builds the playback queue of a lesson from its timestamps, following [ListeningTypeSpec.playback]. */
object ListeningPlaybackPlan {

    fun of(lesson: ListeningLesson, spec: ListeningTypeSpec = ListeningTypeSpec.of(lesson.questionType)): List<PlannedClip> {
        val main = lesson.mainAudio ?: return emptyList()
        val q = lesson.questions.firstOrNull()
        val questionRange = q?.promptAudio
        val optionRanges = q?.options.orEmpty().mapNotNull { o -> o.audio?.let { o.id to it } }.toMap()
        fun overlaps(a: AudioRange, b: AudioRange) = a.audioId == b.audioId && a.startMs < b.endMs && b.startMs < a.endMs
        val dialogueRanges = lesson.utterances.mapNotNull { it.audio }
            .filter { r -> (questionRange == null || !overlaps(r, questionRange)) && optionRanges.values.none { overlaps(r, it) } }
        val dialogue = dialogueRanges.takeIf { it.isNotEmpty() && it.all { r -> r.audioId == it.first().audioId } }
            ?.let { AudioRange(it.first().audioId, it.minOf { r -> r.startMs }, it.maxOf { r -> r.endMs }) }

        // Without timestamps for the dialogue the whole file is played: it holds the item as on the test.
        if (dialogue == null) return listOf(PlannedClip("whole", null, audioId = main.id))

        val out = mutableListOf<PlannedClip>()
        fun gap(ms: Long) {
            if (ms > 0 && out.isNotEmpty() && out.last().silenceMs == null) out += PlannedClip("gap${out.size}", null, silenceMs = ms)
        }
        spec.playback.forEach { part ->
            when (part) {
                PlaybackPart.QUESTION -> questionRange?.let { gap(spec.partGapMs); out += PlannedClip("q${out.size}", part, range = it) }
                PlaybackPart.DIALOGUE -> { gap(spec.partGapMs); out += PlannedClip("d${out.size}", part, range = dialogue) }
                PlaybackPart.READING_TIME -> if (spec.readingTimeMs > 0) out += PlannedClip("read${out.size}", part, silenceMs = spec.readingTimeMs)
                PlaybackPart.SPOKEN_OPTIONS -> q?.options.orEmpty().forEachIndexed { i, o ->
                    val r = o.audio ?: return@forEachIndexed
                    gap(if (i == 0) spec.partGapMs else spec.optionGapMs)
                    out += PlannedClip("o${o.id}-${out.size}", part, optionId = o.id, range = r)
                }
            }
        }
        return out
    }
}

/** Why a lesson cannot be practised (shown instead of the question or of its start button; a session slot can be skipped). */
enum class LessonProblem {
    NO_QUESTION, WRONG_OPTION_COUNT, NO_MAIN_AUDIO, SPOKEN_OPTION_WITHOUT_AUDIO,

    /** 発話表現 without its picture: the test shows one, a written situation alone is not the item. */
    NO_SITUATION,

    /** An audio file the lesson declares is not on the device (or is empty). */
    AUDIO_FILE_MISSING,

    /** A picture the lesson declares is not on the device (or is empty). */
    IMAGE_FILE_MISSING,

    /** A practice lesson (Chunk Listening / dictation bank): not a JLPT question, never a session slot. */
    NOT_A_JLPT_QUESTION,

    /** A practice lesson whose drill or dictation item cannot be practised (no chunks, no audio, nothing to write…). */
    PRACTICE_ITEM_UNUSABLE,
}

/**
 * Whether a lesson can be practised, by kind (not one rule for all):
 * - a JLPT question: its question and answer, the option count of its type, the main audio, the audio of every
 *   spoken option, and for 発話表現 its picture;
 * - a Chunk Listening practice lesson: a drill whose sentence has two or more chunks, all timed ([ChunkDrillPlan]);
 * - a dictation practice lesson: an item whose line has audio and something to write ([DictationPlan]): no options.
 * Files on the device are checked by the repository ([com.n3sensei.app.domain.repository.ListeningContentRepository.missingMedia]).
 */
object ListeningLessonCheck {
    /** Problems of [lesson] as a JLPT question (a practice lesson is never one). */
    fun problems(lesson: ListeningLesson, spec: ListeningTypeSpec = ListeningTypeSpec.of(lesson.questionType)): List<LessonProblem> {
        if (lesson.practice != null) return listOf(LessonProblem.NOT_A_JLPT_QUESTION)
        val out = mutableListOf<LessonProblem>()
        val q = lesson.questions.firstOrNull()
        if (q == null || q.options.none { it.id == q.correctOptionId }) out += LessonProblem.NO_QUESTION
        if (q != null && q.options.size != spec.optionCount) out += LessonProblem.WRONG_OPTION_COUNT
        if (lesson.mainAudio == null) out += LessonProblem.NO_MAIN_AUDIO
        if (q != null && !spec.optionsPrinted && q.options.any { it.audio == null }) out += LessonProblem.SPOKEN_OPTION_WITHOUT_AUDIO
        if (spec.showsSituation && lesson.images.isEmpty()) out += LessonProblem.NO_SITUATION
        return out
    }

    /**
     * What keeps [lesson] from being practised in its own mode: a JLPT lesson as its question ([problems]), a practice
     * lesson as its drills or dictation items (at least one usable). [lessons]: other lessons of the bank (transfer and
     * similar lines may live in another lesson).
     */
    fun readiness(lesson: ListeningLesson, lessons: Map<String, ListeningLesson> = emptyMap()): List<LessonProblem> = when (lesson.practice) {
        null -> problems(lesson)
        ListeningPracticeKind.CHUNK_LISTENING ->
            if (lesson.chunkDrills.none { ChunkDrillPlan.of(lesson, it, lessons).usable }) listOf(LessonProblem.PRACTICE_ITEM_UNUSABLE) else emptyList()
        ListeningPracticeKind.DICTATION ->
            if (lesson.dictations.none { DictationPlan.of(lesson, it, lessons).usable }) listOf(LessonProblem.PRACTICE_ITEM_UNUSABLE) else emptyList()
    }
}

/** Difficulty bands offered when planning a session (lesson difficulty is 1..5). */
enum class DifficultyBand(val min: Int, val max: Int) {
    ALL(1, 5),
    EASY(1, 2),
    MEDIUM(3, 3),
    HARD(4, 5),
}

/** What the learner picked before starting: difficulty, topic, number of questions, conditions. */
data class SessionSetup(
    val difficulty: DifficultyBand = DifficultyBand.ALL,
    /** null: every topic. */
    val topic: String? = null,
    /** null: every matching lesson. */
    val count: Int? = null,
    val conditions: SessionConditions = SessionConditions.PRACTICE,
) {
    /** The lessons of a session with this setup, in pack order. */
    fun select(lessons: List<ListeningLessonSummary>): List<ListeningLessonSummary> =
        lessons.filter { it.difficulty in difficulty.min..difficulty.max && (topic == null || it.topic == topic) }
            .let { if (count != null) it.take(count) else it }

    fun toOptions(): Map<String, String> = buildMap {
        put(SessionConditions.OPTION_KEY, conditions.name)
        put("difficulty", difficulty.name)
        topic?.let { put("topic", it) }
        count?.let { put("count", it.toString()) }
    }

    companion object {
        val COUNTS = listOf(5, 10, 20)
    }
}
