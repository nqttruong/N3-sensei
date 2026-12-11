package com.n3sensei.app.domain.listening.dictation

import java.text.Normalizer

/**
 * Text normalisation and character facts for Japanese dictation. Only differences of presentation
 * are removed (Unicode form, full / half width, spaces, punctuation); kana vs kanji, katakana vs
 * hiragana and homophones are NOT folded here: they are decided by the target's verified writings.
 */
object JapaneseText {

    /** [text] normalised; [source] maps each of its characters to the index in the original. */
    data class Normalized(val text: String, val source: List<Int>)

    /** Punctuation, brackets, quotes, spaces and symbols that do not change what was said. */
    private val IGNORED: Set<Char> = (
        "、。，．,.!?！？「」『』（）()[]［］【】〈〉《》〔〕｛｝{}…‥・:;：；\"'“”‘’〝〟`´〜～~♪*＊/／\\" +
            "　 \t\n\r "
        ).toSet()

    /** Dashes typed for a long vowel after kana become ー; elsewhere they are ignored. */
    private val DASHES = "-‐‑‒–—―−－ｰ".toSet()

    private const val VOICED_MARK = '゙'
    private const val SEMI_VOICED_MARK = '゚'

    fun normalize(raw: String): Normalized {
        val out = StringBuilder()
        val source = mutableListOf<Int>()
        var i = 0
        while (i < raw.length) {
            val cp = raw.codePointAt(i)
            val len = Character.charCount(cp)
            val piece = Normalizer.normalize(String(Character.toChars(cp)), Normalizer.Form.NFKC)
            for (c0 in piece) {
                val c = c0.lowercaseChar()
                when {
                    c == VOICED_MARK || c == SEMI_VOICED_MARK -> {
                        // Half-width ｶﾞ or a separate ゛: join to the kana before it.
                        if (out.isNotEmpty()) {
                            val joined = Normalizer.normalize("${out.last()}$c", Normalizer.Form.NFC)
                            if (joined.length == 1) out.setCharAt(out.length - 1, joined[0])
                        }
                    }
                    c in DASHES || c == 'ー' -> if (out.isNotEmpty() && isKana(out.last())) { out.append('ー'); source += i }
                    c in IGNORED || c.isWhitespace() -> Unit
                    else -> { out.append(c); source += i }
                }
            }
            i += len
        }
        return Normalized(out.toString(), source)
    }

    fun clean(raw: String): String = normalize(raw).text

    // ---- Character classes ----

    fun isHiragana(c: Char) = c in 'ぁ'..'ゖ' || c == 'ゝ' || c == 'ゞ'
    fun isKatakana(c: Char) = c in 'ァ'..'ヺ' || c == 'ヽ' || c == 'ヾ'
    fun isKana(c: Char) = isHiragana(c) || isKatakana(c) || c == 'ー'
    fun isKanji(c: Char) = c in '一'..'鿿' || c in '㐀'..'䶿' || c == '々' || c == '〆' || c in '豈'..'﫿'

    fun isKanaOnly(s: String) = s.isNotEmpty() && s.all(::isKana)
    fun hasKanji(s: String) = s.any(::isKanji)

    /** Katakana as hiragana (same sound, different script); ー is kept. */
    fun toHiragana(c: Char): Char = if (c in 'ァ'..'ヶ') c - 0x60 else c
    fun toHiragana(s: String): String = buildString { s.forEach { append(toHiragana(it)) } }

    // ---- Sound reductions (evidence for "nhầm âm") ----

    private val SMALL = mapOf('ぁ' to 'あ', 'ぃ' to 'い', 'ぅ' to 'う', 'ぇ' to 'え', 'ぉ' to 'お', 'ゃ' to 'や', 'ゅ' to 'ゆ', 'ょ' to 'よ', 'ゎ' to 'わ')

    private val VOWELS = mapOf(
        'a' to "あかがさざただなはばぱまやらわぁゃゎ",
        'i' to "いきぎしじちぢにひびぴみりぃ",
        'u' to "うくぐすずつづぬふぶぷむゆるぅゅ",
        'e' to "えけげせぜてでねへべぺめれぇ",
        'o' to "おこごそぞとどのほぼぽもよろをぉょ",
    )
    private val vowelOf: Map<Char, Char> = VOWELS.flatMap { (v, chars) -> chars.map { it to v } }.toMap()
    private val bareVowel = mapOf('あ' to 'a', 'い' to 'i', 'う' to 'u', 'え' to 'e', 'お' to 'o')

    /** Without dakuten / handakuten: が → か, ぱ → は. */
    fun unvoiced(s: String): String = Normalizer.normalize(Normalizer.normalize(s, Normalizer.Form.NFD).filter { it != VOICED_MARK && it != SEMI_VOICED_MARK }, Normalizer.Form.NFC)

    fun withoutSmallKana(s: String): String = buildString { s.forEach { append(SMALL[it] ?: it) } }

    fun withoutGemination(s: String): String = s.filter { it != 'っ' }

    /** Without long vowels: ー, and a vowel that lengthens the one before (おう, えい, ああ…). */
    fun withoutLength(s: String): String {
        val out = StringBuilder()
        s.forEach { c ->
            if (c == 'ー') return@forEach
            val v = bareVowel[c]
            val prev = out.lastOrNull()?.let { vowelOf[it] ?: bareVowel[it] }
            val lengthens = v != null && prev != null && (prev == v || (v == 'u' && prev == 'o') || (v == 'i' && prev == 'e'))
            if (!lengthens) out.append(c)
        }
        return out.toString()
    }

    /** Hiragana with every sound reduction applied: two lines equal here differ only in voicing, small kana, っ or length. */
    fun soundSkeleton(s: String): String = withoutLength(withoutGemination(withoutSmallKana(unvoiced(toHiragana(s)))))
}
