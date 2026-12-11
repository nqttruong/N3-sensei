package com.n3sensei.app.domain.listening.dictation

/**
 * Character-level alignment of a normalised answer with a [DictationTarget]: the edit distance
 * (Levenshtein) between the answer and the best path through the target's writings. Each word may
 * take any of its verified writings; on a tie the transcript's own writing wins.
 *
 * Costs (doubled to stay integer): same character 0; same kana in the other script (か / カ) 1;
 * kana differing only in voicing or size (か / が, や / ゃ) 1, so they pair up instead of
 * becoming a deletion plus an insertion; any other substitution, insertion or deletion 2.
 */
object DictationAligner {

    enum class OpType {
        MATCH,

        /** Same kana in hiragana / katakana. */
        SCRIPT,

        /** Kana of nearly the same sound (voicing, small / large). */
        SIMILAR,
        SUBSTITUTE,

        /** An expected character that is not in the answer. */
        DELETE,

        /** An answer character that is not expected. */
        INSERT,
    }

    data class Op(
        val type: OpType,
        /** Unit of the expected character; for an insertion, the unit of the expected character before it (null at the start). */
        val unit: Int?,
        val writing: Int?,
        val expected: Char?,
        /** Index in the normalised answer. */
        val answerIndex: Int?,
    ) {
        val isMatch: Boolean get() = type == OpType.MATCH
    }

    data class Alignment(
        val ops: List<Op>,
        /** Writing chosen for each unit that has something to write. */
        val writings: Map<Int, Int>,
        /** Doubled cost (see the class doc). */
        val cost: Int,
    ) {
        /** Expected characters along the chosen path. */
        val expectedLength: Int get() = ops.count { it.type != OpType.INSERT }
    }

    private class Node(val char: Char, val unit: Int, val writing: Int, val preds: IntArray, val last: Boolean)

    private const val START = -1
    private const val INF = Int.MAX_VALUE / 4

    // Moves stored per cell.
    private const val DIAG = 1
    private const val DEL = 2
    private const val INS = 3

    fun align(target: DictationTarget, answer: String): Alignment {
        val nodes = mutableListOf<Node>()
        var previousEnds = intArrayOf(START)
        target.units.forEachIndexed { ui, unit ->
            if (unit.writings.isEmpty()) return@forEachIndexed
            val ends = mutableListOf<Int>()
            unit.writings.forEachIndexed { wi, w ->
                w.forEachIndexed { ci, c ->
                    val preds = if (ci == 0) previousEnds else intArrayOf(nodes.size - 1)
                    nodes += Node(c, ui, wi, preds, ci == w.length - 1)
                    if (ci == w.length - 1) ends += nodes.size - 1
                }
            }
            previousEnds = ends.toIntArray()
        }
        val n = answer.length
        if (nodes.isEmpty()) {
            return Alignment(answer.indices.map { Op(OpType.INSERT, null, null, null, it) }, emptyMap(), 2 * n)
        }

        val dp = Array(nodes.size) { IntArray(n + 1) { INF } }
        val move = Array(nodes.size) { IntArray(n + 1) }
        val from = Array(nodes.size) { IntArray(n + 1) { START } }
        fun cost(p: Int, j: Int) = if (p == START) 2 * j else dp[p][j]

        nodes.forEachIndexed { v, node ->
            for (j in 0..n) {
                var best = INF
                var bestMove = 0
                var bestFrom = START
                if (j > 0) {
                    val sub = substitution(node.char, answer[j - 1])
                    node.preds.forEach { p ->
                        val c = cost(p, j - 1) + sub
                        if (c < best) { best = c; bestMove = DIAG; bestFrom = p }
                    }
                }
                node.preds.forEach { p ->
                    val c = cost(p, j) + 2
                    if (c < best) { best = c; bestMove = DEL; bestFrom = p }
                }
                if (j > 0 && dp[v][j - 1] + 2 < best) { best = dp[v][j - 1] + 2; bestMove = INS; bestFrom = v }
                dp[v][j] = best
                move[v][j] = bestMove
                from[v][j] = bestFrom
            }
        }

        var end = START
        var total = INF
        previousEnds.forEach { e -> if (dp[e][n] < total) { total = dp[e][n]; end = e } }

        val ops = ArrayDeque<Op>()
        var v = end
        var j = n
        while (v != START || j > 0) {
            if (v == START) {
                ops.addFirst(Op(OpType.INSERT, null, null, null, j - 1)); j--; continue
            }
            val node = nodes[v]
            when (move[v][j]) {
                DIAG -> {
                    ops.addFirst(Op(typeOf(node.char, answer[j - 1]), node.unit, node.writing, node.char, j - 1))
                    v = from[v][j]; j--
                }
                DEL -> {
                    ops.addFirst(Op(OpType.DELETE, node.unit, node.writing, node.char, null))
                    v = from[v][j]
                }
                else -> {
                    ops.addFirst(Op(OpType.INSERT, node.unit, null, null, j - 1)); j--
                }
            }
        }
        val writings = ops.filter { it.type != OpType.INSERT }.associate { it.unit!! to it.writing!! }
        return Alignment(ops.toList(), writings, total)
    }

    private fun typeOf(e: Char, a: Char): OpType = when {
        e == a -> OpType.MATCH
        JapaneseText.toHiragana(e) == JapaneseText.toHiragana(a) -> OpType.SCRIPT
        similar(e, a) -> OpType.SIMILAR
        else -> OpType.SUBSTITUTE
    }

    private fun substitution(e: Char, a: Char): Int = when (typeOf(e, a)) {
        OpType.MATCH -> 0
        OpType.SCRIPT, OpType.SIMILAR -> 1
        else -> 2
    }

    private fun similar(e: Char, a: Char): Boolean {
        if (!JapaneseText.isKana(e) || !JapaneseText.isKana(a)) return false
        val x = JapaneseText.withoutSmallKana(JapaneseText.unvoiced(JapaneseText.toHiragana(e.toString())))
        val y = JapaneseText.withoutSmallKana(JapaneseText.unvoiced(JapaneseText.toHiragana(a.toString())))
        return x == y || (x == "っ" && y == "つ") || (x == "つ" && y == "っ")
    }
}
