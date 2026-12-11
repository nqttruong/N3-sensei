package com.n3sensei.app.domain.listening.dictation

import com.n3sensei.app.domain.listening.dictation.DictationAligner.Op
import com.n3sensei.app.domain.listening.dictation.DictationAligner.OpType

/** Whether an error comes from hearing (the sound was not caught) or from writing (heard, written wrongly). */
enum class DictationErrorSource { LISTENING, WRITING, UNKNOWN }

enum class DictationErrorType(val source: DictationErrorSource) {
    /** Bỏ sót. */
    OMISSION(DictationErrorSource.LISTENING),

    /** Thêm từ. */
    ADDITION(DictationErrorSource.LISTENING),

    /** Nhầm trợ từ. */
    PARTICLE(DictationErrorSource.LISTENING),

    /** Nhầm âm: voicing, small kana, っ, long vowel. */
    SOUND(DictationErrorSource.LISTENING),

    /** Nhầm dạng chia động từ / tính từ. */
    CONJUGATION(DictationErrorSource.LISTENING),

    /** Không nhận diện được cách nói rút gọn. */
    CONTRACTION(DictationErrorSource.LISTENING),

    /** Nhầm cách viết: the sound was right. */
    SPELLING(DictationErrorSource.WRITING),

    /** Not enough evidence to say which. */
    UNKNOWN(DictationErrorSource.UNKNOWN),
}

/** The evidence a type was given on. */
enum class DictationEvidence {
    MISSING_TEXT,
    EXTRA_TEXT,
    PARTICLE_SWAP,
    PARTICLE_MISSING,
    PARTICLE_EXTRA,
    VOICING,
    SMALL_KANA,
    GEMINATION,
    VOWEL_LENGTH,

    /** Several of the sound differences above together. */
    SOUND_MIXED,
    CONJUGATED_FORM,

    /** Audio contracted (てる), answer written in full (ている). */
    WROTE_FULL_FORM,

    /** Audio in full, answer contracted. */
    WROTE_SHORT_FORM,

    /** A contracted form (なきゃ, ちゃう…) not caught. */
    MISHEARD_CONTRACTION,

    /** Hiragana for katakana or the reverse. */
    KANA_SCRIPT,

    /** わ / え / お for the particles は / へ / を. */
    PARTICLE_SPELLING,

    /** じ / ぢ, ず / づ. */
    JI_ZU_SPELLING,

    /** ー for a lengthening vowel or the reverse (いいなー / いいなあ): same sound. */
    LONG_VOWEL_MARK,

    /** A listed homophone: same sound, another word. */
    HOMOPHONE,

    /** Kana where the line has kanji with no verified reading: cannot be checked. */
    UNVERIFIED_KANA,

    /** Other kanji than the line's: cannot be checked (homophones are never assumed). */
    UNVERIFIED_KANJI,
    NO_EVIDENCE,
}

/** One error with its evidence. Texts are normalised; ranges index the transcript line and the typed answer. */
data class DictationError(
    val type: DictationErrorType,
    val evidence: DictationEvidence,
    val expected: String,
    val answer: String,
    val expectedStart: Int,
    val expectedEnd: Int,
    val answerStart: Int,
    val answerEnd: Int,
    /** Extra detail: the homophone, the full / short pair ("てる=ている"), the forms compared ("くれた→くれる"). */
    val note: String? = null,
) {
    val source: DictationErrorSource get() = type.source

    /** Characters it costs: the longer side. */
    val weight: Int get() = maxOf(expected.length, answer.length, 1)
}

enum class CharMark { NEUTRAL, CORRECT, WRITING, EXTRA, MISSING, WRONG }

data class DictationResult(
    val line: String,
    val answer: String,
    val errors: List<DictationError>,
    /** One mark per character of [line] (NEUTRAL: punctuation, nothing to write). */
    val lineMarks: List<CharMark>,
    /** One mark per character of [answer] (NEUTRAL: ignored punctuation / spaces). */
    val answerMarks: List<CharMark>,
    /** Characters to write along the writings chosen. */
    val expectedLength: Int,
) {
    val correct: Boolean get() = errors.isEmpty()

    /** 0..1: every error counts. */
    val accuracy: Double get() = score(errors)

    /** 0..1: writing errors (the sound was right) do not count. */
    val listeningAccuracy: Double get() = score(errors.filter { it.source != DictationErrorSource.WRITING })

    private fun score(list: List<DictationError>): Double =
        (1.0 - list.sumOf { it.weight }.toDouble() / maxOf(expectedLength, 1)).coerceIn(0.0, 1.0)
}

/**
 * Compares a typed answer with a [DictationTarget]: [DictationAligner] alignment, then each run of
 * differences is typed on evidence only, in this order: writing (script, particle spelling, じ/ぢ,
 * listed homophone) → contraction → particle → sound → omission / addition → conjugation →
 * UNKNOWN. No dictionary or online model is used: a guess is never made.
 */
object DictationChecker {

    fun check(target: DictationTarget, answer: String): DictationResult {
        val norm = JapaneseText.normalize(answer)
        val alignment = DictationAligner.align(target, norm.text)
        val ops = alignment.ops
        val errors = mutableListOf<DictationError>()
        val lineMarks = MutableList(target.text.length) { CharMark.NEUTRAL }
        val answerMarks = MutableList(answer.length) { CharMark.NEUTRAL }
        fun markLine(unit: Int?, mark: CharMark) {
            val u = unit?.let(target.units::getOrNull) ?: return
            for (i in u.start until u.end) if (mark > lineMarks[i]) lineMarks[i] = mark
        }
        fun markAnswer(index: Int?, mark: CharMark) {
            val src = index?.let(norm.source::getOrNull) ?: return
            if (mark > answerMarks[src]) answerMarks[src] = mark
        }

        var i = 0
        while (i < ops.size) {
            if (ops[i].isMatch) {
                markLine(ops[i].unit, CharMark.CORRECT)
                markAnswer(ops[i].answerIndex, CharMark.CORRECT)
                i++
                continue
            }
            var j = i
            while (j < ops.size && !ops[j].isMatch) j++
            for ((from, to, error) in segments(target, ops, i, j, norm)) {
                errors += error
                val writing = error.type == DictationErrorType.SPELLING
                for (k in from until to) {
                    val op = ops[k]
                    when (op.type) {
                        OpType.DELETE -> markLine(op.unit, if (writing) CharMark.WRITING else CharMark.MISSING)
                        OpType.INSERT -> markAnswer(op.answerIndex, if (writing) CharMark.WRITING else CharMark.EXTRA)
                        else -> {
                            markLine(op.unit, if (writing) CharMark.WRITING else CharMark.WRONG)
                            markAnswer(op.answerIndex, if (writing) CharMark.WRITING else CharMark.WRONG)
                        }
                    }
                }
            }
            i = j
        }
        return DictationResult(target.text, answer, errors, lineMarks, answerMarks, alignment.expectedLength)
    }

    /**
     * The errors of one run of differences. A run is typed as a whole first (contractions, particles
     * of two characters and inflections span several characters); if that gives no evidence and the
     * run covers several units, each unit's part is typed on its own (two different errors side by
     * side, e.g. と→を next to 会→合), kept only if every part then has evidence.
     */
    private fun segments(target: DictationTarget, ops: List<Op>, from: Int, to: Int, norm: JapaneseText.Normalized): List<Triple<Int, Int, DictationError>> {
        val whole = classify(target, ops, from, to, norm)
        val cuts = (from + 1 until to).filter { ops[it].unit != ops[it - 1].unit }
        if (whole.type != DictationErrorType.UNKNOWN || cuts.isEmpty()) return listOf(Triple(from, to, whole))
        val bounds = listOf(from) + cuts + to
        val parts = bounds.zipWithNext().map { (a, b) -> Triple(a, b, classify(target, ops, a, b, norm)) }
        return if (parts.none { it.third.type == DictationErrorType.UNKNOWN }) parts else listOf(Triple(from, to, whole))
    }

    // ---- One run of differences ----

    private const val CONTEXT = 4

    private fun classify(target: DictationTarget, ops: List<Op>, from: Int, to: Int, norm: JapaneseText.Normalized): DictationError {
        val run = ops.subList(from, to)
        val e = run.filter { it.type != OpType.INSERT }.mapNotNull { it.expected }.joinToString("")
        val a = run.mapNotNull { op -> op.answerIndex?.takeIf { op.type != OpType.DELETE }?.let { norm.text[it] } }.joinToString("")
        val leftOps = ops.subList(maxOf(0, from - CONTEXT), from).takeLastWhile { it.isMatch }
        val rightOps = ops.subList(to, minOf(ops.size, to + CONTEXT)).takeWhile { it.isMatch }
        val left = leftOps.mapNotNull { it.expected }.joinToString("")
        val right = rightOps.mapNotNull { it.expected }.joinToString("")
        val eCtx = left + e + right
        val aCtx = left + a + right

        // Ranges in the line and in the typed answer.
        val units = run.filter { it.type != OpType.INSERT }.mapNotNull { it.unit }.mapNotNull(target.units::getOrNull)
        val before = ops.subList(0, from).lastOrNull { it.type != OpType.INSERT }?.unit?.let(target.units::getOrNull)
        val (es, ee) = if (units.isNotEmpty()) units.minOf { it.start } to units.maxOf { it.end } else (before?.end ?: 0).let { it to it }
        val answerIdx = run.mapNotNull { op -> op.answerIndex.takeIf { op.type != OpType.DELETE } }.mapNotNull(norm.source::getOrNull)
        val prevAnswer = ops.subList(0, from).lastOrNull { it.answerIndex != null && it.type != OpType.DELETE }?.answerIndex?.let(norm.source::getOrNull)
        val (aStart, aEnd) = if (answerIdx.isNotEmpty()) answerIdx.min() to answerIdx.max() + 1 else ((prevAnswer ?: -1) + 1).let { it to it }

        fun error(type: DictationErrorType, evidence: DictationEvidence, note: String? = null) =
            DictationError(type, evidence, e, a, es, ee, aStart, aEnd, note)

        val particleSlot = left.lastOrNull()?.let { c -> !JapaneseText.isHiragana(c) } == true ||
            (from > 0 && ops[from - 1].isMatch && endsWord(target, ops, from - 1))

        // 1. Writing: the sound was right.
        if (e.isNotEmpty() && a.isNotEmpty() && JapaneseText.toHiragana(e) == JapaneseText.toHiragana(a)) return error(DictationErrorType.SPELLING, DictationEvidence.KANA_SCRIPT)
        if (e.length == 1 && a.length == 1 && PARTICLE_SPELLING[e[0]] == a[0] && (e == "を" || particleSlot)) return error(DictationErrorType.SPELLING, DictationEvidence.PARTICLE_SPELLING)
        if (e.isNotEmpty() && e.length == a.length && jiZu(e) == jiZu(a) && e != a && JapaneseText.isKanaOnly(e)) return error(DictationErrorType.SPELLING, DictationEvidence.JI_ZU_SPELLING)
        if (e.isNotEmpty() && a.isNotEmpty() && JapaneseText.isKanaOnly(e) && JapaneseText.isKanaOnly(a) && ('ー' in e || 'ー' in a)) {
            val x = JapaneseText.toHiragana(eCtx)
            val y = JapaneseText.toHiragana(aCtx)
            if (x.length == y.length && JapaneseText.withoutLength(x) == JapaneseText.withoutLength(y)) return error(DictationErrorType.SPELLING, DictationEvidence.LONG_VOWEL_MARK)
        }
        // A listed homophone: compared as whole words (会う / 合う), not as the characters that differ.
        homophone(target, ops, run, norm.text)?.let { (word, written) ->
            return error(DictationErrorType.SPELLING, DictationEvidence.HOMOPHONE, written).copy(expected = word, answer = written)
        }

        // 2. Contractions.
        val spanStart = left.length
        val spanEnd = left.length + e.length
        for ((short, long) in CONTRACTIONS) {
            if (replacedAt(eCtx, aCtx, short, long, spanStart, spanEnd)) return error(DictationErrorType.CONTRACTION, DictationEvidence.WROTE_FULL_FORM, "$short=$long")
            if (replacedAt(eCtx, aCtx, long, short, spanStart, spanEnd)) return error(DictationErrorType.CONTRACTION, DictationEvidence.WROTE_SHORT_FORM, "$short=$long")
        }
        if (e.isNotEmpty()) {
            CLEAR_CONTRACTIONS.firstOrNull { c -> occurrences(eCtx, c).any { it <= spanStart && spanEnd <= it + c.length } }
                ?.let { return error(DictationErrorType.CONTRACTION, DictationEvidence.MISHEARD_CONTRACTION, it) }
        }

        // 3. Particles.
        if (particleSlot && (e.isEmpty() || e in PARTICLES) && (a.isEmpty() || a in PARTICLES) && e != a) {
            val evidence = when {
                e.isEmpty() -> DictationEvidence.PARTICLE_EXTRA
                a.isEmpty() -> DictationEvidence.PARTICLE_MISSING
                else -> DictationEvidence.PARTICLE_SWAP
            }
            return error(DictationErrorType.PARTICLE, evidence)
        }

        // 4. Sound: kana differing only in voicing, size, っ or length.
        if ((e.isEmpty() || JapaneseText.isKanaOnly(e)) && (a.isEmpty() || JapaneseText.isKanaOnly(a))) {
            val x = JapaneseText.toHiragana(eCtx)
            val y = JapaneseText.toHiragana(aCtx)
            val evidence = when {
                JapaneseText.unvoiced(x) == JapaneseText.unvoiced(y) -> DictationEvidence.VOICING
                JapaneseText.withoutSmallKana(x) == JapaneseText.withoutSmallKana(y) -> DictationEvidence.SMALL_KANA
                JapaneseText.withoutGemination(x) == JapaneseText.withoutGemination(y) -> DictationEvidence.GEMINATION
                JapaneseText.withoutLength(x) == JapaneseText.withoutLength(y) -> DictationEvidence.VOWEL_LENGTH
                JapaneseText.soundSkeleton(x) == JapaneseText.soundSkeleton(y) -> DictationEvidence.SOUND_MIXED
                else -> null
            }
            if (evidence != null) return error(DictationErrorType.SOUND, evidence)
        }

        // 5. Omission / addition.
        if (a.isEmpty()) return error(DictationErrorType.OMISSION, DictationEvidence.MISSING_TEXT)
        if (e.isEmpty()) return error(DictationErrorType.ADDITION, DictationEvidence.EXTRA_TEXT)

        // 6. Conjugation: same stem (kanji or katakana), another inflection written.
        conjugation(ops, from, to, e, a)?.let { return error(DictationErrorType.CONJUGATION, DictationEvidence.CONJUGATED_FORM, it) }

        // 7. Unknown, saying why when it can.
        return when {
            JapaneseText.hasKanji(e) && JapaneseText.isKanaOnly(a) -> error(DictationErrorType.UNKNOWN, DictationEvidence.UNVERIFIED_KANA)
            JapaneseText.hasKanji(e) && JapaneseText.hasKanji(a) -> error(DictationErrorType.UNKNOWN, DictationEvidence.UNVERIFIED_KANJI)
            else -> error(DictationErrorType.UNKNOWN, DictationEvidence.NO_EVIDENCE)
        }
    }

    /** The op at [index] is the last character of a word unit (content words are followed by particles). */
    private fun endsWord(target: DictationTarget, ops: List<Op>, index: Int): Boolean {
        val unit = ops[index].unit ?: return false
        val u = target.units.getOrNull(unit) ?: return false
        if (!u.isWord) return false
        val next = ops.subList(index + 1, ops.size).firstOrNull { it.type != OpType.INSERT }
        return next?.unit != unit
    }

    /** A listed homophone written for one word: (the word as expected, what the answer wrote for it), if it is one. */
    private fun homophone(target: DictationTarget, ops: List<Op>, run: List<Op>, answer: String): Pair<String, String>? {
        val unit = run.mapNotNull { it.unit }.toSet().singleOrNull() ?: return null
        val u = target.units.getOrNull(unit) ?: return null
        if (u.homophones.isEmpty()) return null
        val written = ops.filter { it.unit == unit && it.type != OpType.DELETE }.mapNotNull { it.answerIndex }.joinToString("") { answer[it].toString() }
        if (written !in u.homophones) return null
        val writing = run.firstNotNullOfOrNull { it.writing } ?: 0
        return u.writings.getOrElse(writing) { u.writings.first() } to written
    }

    private fun replacedAt(eCtx: String, aCtx: String, from: String, to: String, spanStart: Int, spanEnd: Int): Boolean =
        occurrences(eCtx, from).any { at ->
            val overlaps = at < maxOf(spanEnd, spanStart + 1) && spanStart <= at + from.length
            overlaps && eCtx.substring(0, at) + to + eCtx.substring(at + from.length) == aCtx
        }

    private fun occurrences(text: String, part: String): List<Int> {
        val out = mutableListOf<Int>()
        var at = text.indexOf(part)
        while (at >= 0) { out += at; at = text.indexOf(part, at + 1) }
        return out
    }

    private fun jiZu(s: String) = JapaneseText.toHiragana(s).replace('ぢ', 'じ').replace('づ', 'ず')

    private fun conjugation(ops: List<Op>, from: Int, to: Int, e: String, a: String): String? {
        if (!(e.isEmpty() || e.all(JapaneseText::isHiragana)) || !(a.isEmpty() || a.all(JapaneseText::isHiragana))) return null
        val prefix = StringBuilder()
        var k = from - 1
        while (k >= 0 && ops[k].isMatch && ops[k].expected?.let(JapaneseText::isHiragana) == true) { prefix.insert(0, ops[k].expected!!); k-- }
        // The stem ends in kanji (変えます) or katakana (コピーします, a noun + する).
        val stem = ops.getOrNull(k)?.takeIf { it.isMatch }?.expected
        if (stem == null || !(JapaneseText.isKanji(stem) || JapaneseText.isKatakana(stem) || stem == 'ー')) return null
        val suffix = StringBuilder()
        var m = to
        while (m < ops.size && ops[m].isMatch && ops[m].expected?.let(JapaneseText::isHiragana) == true) { suffix.append(ops[m].expected!!); m++ }
        val eRun = "$prefix$e$suffix"
        val aRun = "$prefix$a$suffix"
        return if (eRun != aRun && inflection(eRun) && inflection(aRun)) "$eRun→$aRun" else null
    }

    /** One optional stem kana, then only inflection endings / auxiliaries. */
    private fun inflection(run: String): Boolean {
        if (run.isEmpty()) return false
        fun tokens(s: String): Boolean {
            val ok = BooleanArray(s.length + 1)
            ok[0] = true
            for (i in 0 until s.length) if (ok[i]) INFLECTIONS.forEach { t -> if (s.startsWith(t, i)) ok[i + t.length] = true }
            return ok[s.length]
        }
        return tokens(run) || tokens(run.substring(1))
    }

    private val PARTICLE_SPELLING = mapOf('は' to 'わ', 'へ' to 'え', 'を' to 'お')

    private val PARTICLES = setOf("は", "が", "を", "に", "で", "へ", "と", "も", "の", "や", "か", "から", "まで", "より", "しか", "だけ", "ほど", "など")

    /** (contracted, full). */
    private val CONTRACTIONS = listOf(
        "てる" to "ている", "てた" to "ていた", "てる" to "ておる", "とく" to "ておく", "どく" to "でおく",
        "ちゃう" to "てしまう", "ちゃった" to "てしまった", "じゃう" to "でしまう", "じゃった" to "でしまった",
        "ちゃ" to "ては", "じゃ" to "では", "なきゃ" to "なければ", "なくちゃ" to "なくては",
        "んだ" to "のだ", "んです" to "のです", "んで" to "ので", "って" to "という", "って" to "と", "てく" to "ていく",
        "けど" to "けれど", "けど" to "けれども",
    )

    /** Contracted forms that occur in little else, so a mistake inside them is evidence. */
    private val CLEAR_CONTRACTIONS = listOf("なきゃ", "なくちゃ", "ちゃった", "じゃった", "ちゃう", "じゃう")

    private val INFLECTIONS = listOf(
        "ませんでした", "ましょう", "ません", "ました", "ます", "まし",
        "なかった", "なければ", "なくて", "なく", "ない", "なきゃ", "ず",
        "たかった", "たくない", "たく", "たい", "たら", "だら", "たり", "だり", "た", "だ", "て", "で",
        "ている", "ていた", "てる", "てた", "ておく", "とく", "てしまう", "ちゃう", "ちゃった",
        "よう", "う", "る", "れる", "られる", "せる", "させる", "れ", "られ", "せ", "させ", "ば",
        "っ", "ん", "い", "いる", "いた", "く", "かった", "くて", "くない", "け",
        "くれ", "くれる", "くれた", "もらう", "もらった", "あげる", "あげた", "み", "みる", "みた", "みよう",
        "おく", "おいた", "しまう", "しまった", "なる", "なり", "なっ", "なら", "なれ",
        "です", "でした", "でしょう", "だろう", "はず", "の", "よ", "ね", "か", "な", "わ", "じゃない",
    )
}
