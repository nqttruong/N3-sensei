package com.n3sensei.app.domain.listening

/**
 * A word of a dictation line with its verified writings. Only these count as the same word: two
 * words that merely sound alike are never accepted for each other.
 */
data class DictationWord(
    /** As written in the line (found in order in the utterance text). */
    val text: String,
    /** Reading in kana, as spoken in the audio: writing the word in kana is accepted. */
    val reading: String?,
    /** Other verified writings (e.g. 友だち for 友達). */
    val variants: List<String> = emptyList(),
    /** Words that sound the same but are different words (会う / 合う): never accepted, explained as a writing error. */
    val homophones: List<String> = emptyList(),
)

/** One dictation item: write down one utterance of a lesson. */
data class ListeningDictation(
    val id: String,
    val utteranceIndex: Int,
    val words: List<DictationWord> = emptyList(),
    /** A similar line for the retry: another dictation item, in this lesson or in [similarLessonId] (same pack). */
    val similarId: String? = null,
    val similarLessonId: String? = null,
    /** What to listen for, shown after the answer. */
    val focusVi: String? = null,
)
