package com.n3sensei.app.domain.listening.dictation

import com.n3sensei.app.domain.furigana.Furigana
import com.n3sensei.app.domain.listening.DictationWord

/**
 * What a dictation answer is compared with: the line split into units, in order. A unit is one
 * character of the line, or one word with all its verified writings (surface, kana reading,
 * variants). The answer may pick any writing of each word independently (mixed kanji and kana).
 */
data class DictationTarget(
    /** The line as written in the transcript. */
    val text: String,
    val units: List<Unit>,
    /** Words of the item not found in the line (ignored). */
    val missingWords: List<String> = emptyList(),
) {
    data class Unit(
        /** Range in [text]. */
        val start: Int,
        val end: Int,
        val surface: String,
        /** Normalised writings; the first is the surface. Empty for punctuation (nothing to write). */
        val writings: List<String>,
        val reading: String? = null,
        /** Normalised homophones (never accepted). */
        val homophones: List<String> = emptyList(),
    ) {
        val isWord: Boolean get() = end - start > 1 || writings.size > 1 || homophones.isNotEmpty()
    }

    /** The normalised surface, i.e. the line without punctuation. */
    val cleanText: String get() = units.joinToString("") { it.writings.firstOrNull().orEmpty() }

    companion object {
        /**
         * Units from the item's [words] (found in order in [text]) and, where no word covers it, the
         * line's furigana (`{漢字|かんじ}`, verified content too). Every other character is its own unit.
         */
        fun of(text: String, words: List<DictationWord> = emptyList(), furigana: String? = null): DictationTarget {
            data class Span(val start: Int, val end: Int, val reading: String?, val variants: List<String>, val homophones: List<String>)
            val spans = mutableListOf<Span>()
            val missing = mutableListOf<String>()
            var cursor = 0
            words.forEach { w ->
                val at = if (w.text.isEmpty()) -1 else text.indexOf(w.text, cursor)
                if (at < 0) {
                    missing += w.text
                } else {
                    spans += Span(at, at + w.text.length, w.reading, w.variants, w.homophones)
                    cursor = at + w.text.length
                }
            }
            // Furigana: only when it spells the same line.
            val rubies = furigana?.let { markup -> runCatching { Furigana.parse(markup) }.getOrNull() }
                ?.takeIf { segs -> segs.joinToString("") { it.text } == text }
            if (rubies != null) {
                var pos = 0
                rubies.forEach { seg ->
                    val s = pos
                    val e = pos + seg.text.length
                    pos = e
                    if (seg.reading == null) return@forEach
                    val same = spans.firstOrNull { it.start == s && it.end == e }
                    when {
                        same != null -> if (same.reading == null) spans[spans.indexOf(same)] = same.copy(reading = seg.reading)
                        spans.none { it.start < e && s < it.end } -> spans += Span(s, e, seg.reading, emptyList(), emptyList())
                    }
                }
            }
            spans.sortBy { it.start }

            // The line is normalised once (ー depends on the character before it), then split by unit.
            val norm = JapaneseText.normalize(text)
            fun cleanRange(s: Int, e: Int) = buildString { norm.source.forEachIndexed { n, src -> if (src in s until e) append(norm.text[n]) } }

            val units = mutableListOf<Unit>()
            var i = 0
            var k = 0
            while (i < text.length) {
                val span = spans.getOrNull(k)
                if (span != null && span.start == i) {
                    val surface = text.substring(span.start, span.end)
                    val writings = (listOf(cleanRange(span.start, span.end)) + (listOfNotNull(span.reading) + span.variants).map(JapaneseText::clean))
                        .filter { it.isNotEmpty() }.distinct()
                    val homophones = span.homophones.map(JapaneseText::clean).filter { it.isNotEmpty() && it !in writings }.distinct()
                    units += Unit(span.start, span.end, surface, writings, span.reading, homophones)
                    i = span.end
                    k++
                } else {
                    // Surrogate pairs (rare kanji) stay one unit.
                    val len = Character.charCount(text.codePointAt(i))
                    val surface = text.substring(i, i + len)
                    units += Unit(i, i + len, surface, listOf(cleanRange(i, i + len)).filter { it.isNotEmpty() })
                    i += len
                }
            }
            return DictationTarget(text, units, missing)
        }
    }
}
