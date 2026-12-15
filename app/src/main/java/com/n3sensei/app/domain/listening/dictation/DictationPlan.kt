package com.n3sensei.app.domain.listening.dictation

import com.n3sensei.app.domain.listening.AudioRange
import com.n3sensei.app.domain.listening.ListeningDictation
import com.n3sensei.app.domain.listening.ListeningLesson
import com.n3sensei.app.domain.listening.ListeningUtterance

enum class DictationProblem(val blocking: Boolean) {
    NO_UTTERANCE(true),
    NO_AUDIO(true),

    /** The audio file is not on the device (set by the screen, which can check files). */
    AUDIO_FILE_MISSING(true),

    /** Nothing to write once punctuation is removed. */
    EMPTY_LINE(true),

    /** A listed word is not in the line: ignored. */
    WORD_NOT_IN_LINE(false),

    /** The similar line is missing, unusable or the same line: the retry is skipped. */
    NO_SIMILAR(false),
}

/** One line to write: its audio and what the answer is compared with. */
data class DictationTask(
    val lesson: ListeningLesson,
    val item: ListeningDictation,
    val utterance: ListeningUtterance,
    val audio: AudioRange,
    val target: DictationTarget,
)

/** An item ready to practise: the main line and, if the content has one, a similar line for the retry. */
data class DictationPlan(
    val lesson: ListeningLesson,
    val item: ListeningDictation,
    val main: DictationTask?,
    val similar: DictationTask?,
    val problems: Set<DictationProblem>,
) {
    val usable: Boolean get() = main != null && problems.none { it.blocking }

    companion object {
        fun task(lesson: ListeningLesson, item: ListeningDictation): Pair<DictationTask?, Set<DictationProblem>> {
            val u = lesson.utterances.getOrNull(item.utteranceIndex) ?: return null to setOf(DictationProblem.NO_UTTERANCE)
            val audio = u.audio ?: return null to setOf(DictationProblem.NO_AUDIO)
            val target = DictationTarget.of(u.text, item.words, u.furigana)
            if (target.cleanText.isEmpty()) return null to setOf(DictationProblem.EMPTY_LINE)
            val problems = if (target.missingWords.isNotEmpty()) setOf(DictationProblem.WORD_NOT_IN_LINE) else emptySet()
            return DictationTask(lesson, item, u, audio, target) to problems
        }

        /** [lessons]: other lessons of the pack, for a similar line in another lesson. */
        fun of(lesson: ListeningLesson, item: ListeningDictation, lessons: Map<String, ListeningLesson> = emptyMap()): DictationPlan {
            val (main, problems) = task(lesson, item)
            val all = problems.toMutableSet()
            var similar: DictationTask? = null
            if (main != null && item.similarId != null) {
                val otherLesson = item.similarLessonId?.let { if (it == lesson.id) lesson else lessons[it] } ?: lesson.takeIf { item.similarLessonId == null }
                val otherItem = otherLesson?.dictations?.firstOrNull { it.id == item.similarId }
                val other = if (otherLesson != null && otherItem != null) task(otherLesson, otherItem).first else null
                val same = other != null && (other.lesson.id == lesson.id && other.item.utteranceIndex == item.utteranceIndex || other.target.cleanText == main.target.cleanText)
                if (other == null || same) all += DictationProblem.NO_SIMILAR else similar = other
            }
            return DictationPlan(lesson, item, main, similar, all)
        }
    }
}
