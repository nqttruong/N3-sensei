package com.n3sensei.app.domain.model

/**
 * A JLPT level, declared easiest first (N5 … N1).
 *
 * Stored everywhere as its [code] ("N3"), the text the database already uses in `lessons`,
 * `vocabulary`, `content_packs`, `exam_sets`, `error_records`, `contrast_*` and
 * `review_sessions` (Room v20). In SQL, `ORDER BY jlpt_level DESC` therefore also sorts easiest
 * first ("N5" > "N4" > … > "N1"), the same order as [entries].
 *
 * Content keeps one row per item whatever its level: an item's level is its lesson's level, so
 * its id, its progress and its sync identity never depend on the level.
 */
enum class JlptLevel(val code: String) {
    N5("N5"), N4("N4"), N3("N3"), N2("N2"), N1("N1");

    companion object {
        /** Level of content that never stated one: every pack before N2 was N3. */
        val DEFAULT = N3

        /** "N2", "n2", " JLPT N2 " -> [N2]; anything else -> null (never guessed). */
        fun fromCode(code: String?): JlptLevel? {
            val c = code?.trim()?.uppercase()?.removePrefix("JLPT")?.trim() ?: return null
            return entries.firstOrNull { it.code == c }
        }

        /** Known codes of [codes], easiest first; unknown codes are left out. */
        fun sortedCodes(codes: Collection<String>): List<String> = codes.mapNotNull(::fromCode).distinct().sorted().map { it.code }
    }
}

/** Content of one JLPT level: lessons and items whose lesson carries [level] (a code, e.g. "N2"). */
data class LevelSummary(val level: String, val lessons: Int, val vocabulary: Int, val kanji: Int, val grammar: Int) {
    val jlptLevel: JlptLevel? get() = JlptLevel.fromCode(level)
}
