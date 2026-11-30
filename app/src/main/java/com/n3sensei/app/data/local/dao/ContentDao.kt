package com.n3sensei.app.data.local.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Transaction
import com.n3sensei.app.data.local.entity.ContentSourceEntity
import com.n3sensei.app.data.local.entity.ExampleSentenceEntity
import com.n3sensei.app.data.local.entity.GrammarEntity
import com.n3sensei.app.data.local.entity.GrammarExerciseEntity
import com.n3sensei.app.data.local.entity.KanjiEntity
import com.n3sensei.app.data.local.entity.TagEntity
import com.n3sensei.app.data.local.entity.UserWordEntity
import com.n3sensei.app.data.local.entity.UserWordTranslationEntity
import com.n3sensei.app.data.local.entity.VocabularyEntity
import com.n3sensei.app.data.local.model.ContentTotalsRow
import com.n3sensei.app.data.local.model.GrammarDetailRow
import com.n3sensei.app.data.local.model.GrammarItemRow
import com.n3sensei.app.data.local.model.KanjiDetailRow
import com.n3sensei.app.data.local.model.KanjiItemRow
import com.n3sensei.app.data.local.model.LessonSummaryRow
import com.n3sensei.app.data.local.model.VocabularyDetailRow
import com.n3sensei.app.data.local.model.VocabularyItemRow
import kotlinx.coroutines.flow.Flow

private const val LESSON_SUMMARY_SELECT = """
    SELECT l.*,
        (SELECT COUNT(*) FROM vocabulary v WHERE v.lesson_id = l.id) AS vocabulary_count,
        (SELECT COUNT(*) FROM kanji k WHERE k.lesson_id = l.id) AS kanji_count,
        (SELECT COUNT(*) FROM grammar g WHERE g.lesson_id = l.id) AS grammar_count
    FROM lessons l
"""

/** Read queries over shared content. Writes go through [ContentPackDao]. */
/** Content of one JLPT level (see [ContentDao.observeLevelSummaries]). */
data class LevelSummaryRow(val level: String, val lessons: Int, val vocabulary: Int, val kanji: Int, val grammar: Int)

@Dao
abstract class ContentDao {

    @Query("$LESSON_SUMMARY_SELECT ORDER BY l.pack_id, l.number")
    abstract fun observeLessonSummaries(): Flow<List<LessonSummaryRow>>

    @Query("$LESSON_SUMMARY_SELECT WHERE l.id = :id")
    abstract fun observeLessonSummary(id: String): Flow<LessonSummaryRow?>

    @Query(
        """
        SELECT (SELECT COUNT(*) FROM lessons) AS lessons,
            (SELECT COUNT(*) FROM vocabulary) AS vocabulary,
            (SELECT COUNT(*) FROM kanji) AS kanji,
            (SELECT COUNT(*) FROM grammar) AS grammar
        """,
    )
    abstract fun observeContentTotals(): Flow<ContentTotalsRow>

    @Query("SELECT * FROM content_sources ORDER BY name")
    abstract fun observeSources(): Flow<List<ContentSourceEntity>>

    // Item lists: one lesson, or every lesson (null) in course order.

    @Query(
        """
        SELECT v.* FROM vocabulary v JOIN lessons l ON l.id = v.lesson_id
        WHERE :lessonId IS NULL OR v.lesson_id = :lessonId
        ORDER BY l.pack_id, l.number, v.sort_order
        """,
    )
    abstract fun observeVocabulary(lessonId: String?): Flow<List<VocabularyEntity>>

    @Query(
        """
        SELECT k.* FROM kanji k JOIN lessons l ON l.id = k.lesson_id
        WHERE :lessonId IS NULL OR k.lesson_id = :lessonId
        ORDER BY l.pack_id, l.number, k.sort_order
        """,
    )
    abstract fun observeKanji(lessonId: String?): Flow<List<KanjiEntity>>

    @Query(
        """
        SELECT g.* FROM grammar g JOIN lessons l ON l.id = g.lesson_id
        WHERE :lessonId IS NULL OR g.lesson_id = :lessonId
        ORDER BY l.pack_id, l.number, g.sort_order
        """,
    )
    abstract fun observeGrammar(lessonId: String?): Flow<List<GrammarEntity>>

    @Query("SELECT * FROM vocabulary WHERE id = :id")
    abstract suspend fun getVocabulary(id: String): VocabularyEntity?

    @Query("SELECT * FROM kanji WHERE id = :id")
    abstract suspend fun getKanji(id: String): KanjiEntity?

    @Query("SELECT * FROM grammar WHERE id = :id")
    abstract suspend fun getGrammar(id: String): GrammarEntity?

    @Query("SELECT * FROM content_sources WHERE id = :id")
    abstract suspend fun getSource(id: String): ContentSourceEntity?

    @Query("SELECT study_state FROM user_words WHERE vocabulary_id = :id")
    abstract suspend fun getStudyState(id: String): String?

    @Query("SELECT * FROM user_word_translations WHERE vocabulary_id = :id ORDER BY sort_order, language, text")
    abstract suspend fun getTranslations(id: String): List<UserWordTranslationEntity>

    @Query(
        """
        SELECT e.* FROM example_sentences e
        JOIN vocabulary_examples x ON x.example_id = e.id
        WHERE x.vocabulary_id = :vocabularyId ORDER BY x.sort_order
        """,
    )
    abstract suspend fun getVocabularyExamples(vocabularyId: String): List<ExampleSentenceEntity>

    @Query(
        """
        SELECT e.* FROM example_sentences e
        JOIN kanji_examples x ON x.example_id = e.id
        WHERE x.kanji_id = :kanjiId ORDER BY x.sort_order
        """,
    )
    abstract suspend fun getKanjiExamples(kanjiId: String): List<ExampleSentenceEntity>

    /** Examples the learner added to a kanji, in the order they were added. */
    @Query(
        """
        SELECT e.* FROM example_sentences e
        JOIN user_kanji_examples x ON x.example_id = e.id
        WHERE x.kanji_id = :kanjiId ORDER BY x.sort_order
        """,
    )
    abstract suspend fun getOwnKanjiExamples(kanjiId: String): List<ExampleSentenceEntity>

    /** Vocabulary the learner linked to a kanji (not the kanji's own example words). */
    @Query(
        """
        SELECT v.* FROM vocabulary v JOIN vocabulary_kanji_links x ON x.vocabulary_id = v.id
        WHERE x.kanji_id = :kanjiId ORDER BY x.created_at, v.id
        """,
    )
    abstract suspend fun getLinkedVocabulary(kanjiId: String): List<VocabularyEntity>

    /** Kanji the learner linked a word to. */
    @Query(
        """
        SELECT k.* FROM kanji k JOIN vocabulary_kanji_links x ON x.kanji_id = k.id
        WHERE x.vocabulary_id = :vocabularyId ORDER BY x.created_at, k.id
        """,
    )
    abstract suspend fun getLinkedKanji(vocabularyId: String): List<KanjiEntity>

    @Query(
        """
        SELECT e.* FROM example_sentences e
        JOIN grammar_examples x ON x.example_id = e.id
        WHERE x.grammar_id = :grammarId ORDER BY x.sort_order
        """,
    )
    abstract suspend fun getGrammarExamples(grammarId: String): List<ExampleSentenceEntity>

    @Query("SELECT * FROM grammar_exercises WHERE grammar_id = :grammarId ORDER BY sort_order")
    abstract suspend fun getGrammarExercises(grammarId: String): List<GrammarExerciseEntity>

    @Query("SELECT * FROM tags WHERE id IN (SELECT tag_id FROM vocabulary_tags) ORDER BY name")
    abstract fun observeUsedTags(): Flow<List<TagEntity>>

    @Query(
        """
        SELECT t.* FROM tags t
        JOIN vocabulary_tags x ON x.tag_id = t.id
        WHERE x.vocabulary_id = :vocabularyId ORDER BY t.name
        """,
    )
    abstract suspend fun getVocabularyTags(vocabularyId: String): List<TagEntity>

    // Detail reads run in one transaction so the item, its examples and source are consistent
    // even if a content pack is replaced concurrently.

    @Transaction
    open suspend fun getVocabularyDetail(id: String): VocabularyDetailRow? {
        val vocabulary = getVocabulary(id) ?: return null
        val source = getSource(vocabulary.sourceId) ?: return null
        return VocabularyDetailRow(
            vocabulary, getVocabularyExamples(id), getVocabularyTags(id), source, getLinkedKanji(id),
            saved = getStudyState(id) == UserWordEntity.SAVED,
            translations = getTranslations(id),
        )
    }

    @Transaction
    open suspend fun getKanjiDetail(id: String): KanjiDetailRow? {
        val kanji = getKanji(id) ?: return null
        val source = getSource(kanji.sourceId) ?: return null
        return KanjiDetailRow(kanji, getKanjiExamples(id) + getOwnKanjiExamples(id), source, getLinkedVocabulary(id))
    }

    @Transaction
    open suspend fun getGrammarDetail(id: String): GrammarDetailRow? {
        val grammar = getGrammar(id) ?: return null
        val source = getSource(grammar.sourceId) ?: return null
        return GrammarDetailRow(grammar, getGrammarExamples(id), source, getGrammarExercises(id))
    }

    // Search over normalized search_text: `pattern` = SqlLike.contains(SearchText.normalize(query));
    // exact matches on the raw query rank first.

    @Query(
        """
        SELECT * FROM vocabulary
        WHERE (:lessonId IS NULL OR lesson_id = :lessonId)
            AND search_text LIKE :pattern ESCAPE '\'
        ORDER BY CASE WHEN expression = :query OR reading = :query THEN 0 ELSE 1 END,
            lesson_id, sort_order
        LIMIT :limit OFFSET :offset
        """,
    )
    abstract suspend fun searchVocabulary(
        query: String,
        pattern: String,
        lessonId: String?,
        limit: Int,
        offset: Int,
    ): List<VocabularyEntity>

    @Query(
        """
        SELECT * FROM kanji
        WHERE (:lessonId IS NULL OR lesson_id = :lessonId)
            AND search_text LIKE :pattern ESCAPE '\'
        ORDER BY CASE WHEN character = :query THEN 0 ELSE 1 END, lesson_id, sort_order
        LIMIT :limit OFFSET :offset
        """,
    )
    abstract suspend fun searchKanji(
        query: String,
        pattern: String,
        lessonId: String?,
        limit: Int,
        offset: Int,
    ): List<KanjiEntity>

    @Query(
        """
        SELECT * FROM grammar
        WHERE (:lessonId IS NULL OR lesson_id = :lessonId)
            AND search_text LIKE :pattern ESCAPE '\'
        ORDER BY CASE WHEN pattern = :query THEN 0 ELSE 1 END, lesson_id, sort_order
        LIMIT :limit OFFSET :offset
        """,
    )
    abstract suspend fun searchGrammar(
        query: String,
        pattern: String,
        lessonId: String?,
        limit: Int,
        offset: Int,
    ): List<GrammarEntity>

    // Browse queries: optional filters (null = any), learner state joined in. `pattern` is a
    // LIKE pattern over normalized search_text; `query` is the raw text for exact-match ranking.
    // A negative `limit` means no limit.

    @Query(
        """
        SELECT v.*,
            (m.item_id IS NOT NULL) AS is_marked,
            p.state AS progress_state,
            EXISTS (SELECT 1 FROM user_words s WHERE s.vocabulary_id = v.id AND s.study_state = 'SAVED') AS is_saved
        FROM vocabulary v
        JOIN lessons l ON l.id = v.lesson_id
        LEFT JOIN learning_progress p ON p.item_type = 'VOCABULARY' AND p.item_id = v.id
        LEFT JOIN item_marks m ON m.item_type = 'VOCABULARY' AND m.item_id = v.id
        WHERE (:lessonId IS NULL OR v.lesson_id = :lessonId)
            AND (:level IS NULL OR l.jlpt_level = :level)
            AND (:tagId IS NULL OR EXISTS (
                SELECT 1 FROM vocabulary_tags t WHERE t.vocabulary_id = v.id AND t.tag_id = :tagId))
            AND (:status IS NULL OR (:status = 'NEW' AND p.item_id IS NULL) OR p.state = :status)
            AND (:markedOnly = 0 OR m.item_id IS NOT NULL)
            AND (:pattern IS NULL OR v.search_text LIKE :pattern ESCAPE '\')
            AND (:userWordsOnly = 0 OR (v.lesson_id = 'user-words-l1' AND v.id LIKE 'user-w-%'
                AND EXISTS (SELECT 1 FROM user_words u WHERE u.vocabulary_id = v.id)))
            AND (:includeSaved = 1 OR $STUDIED_WORD)
        ORDER BY CASE WHEN v.expression = :query OR v.reading = :query THEN 0 ELSE 1 END,
            l.jlpt_level DESC, l.pack_id, l.number, v.sort_order
        LIMIT :limit
        """,
    )
    abstract fun observeVocabularyItems(
        lessonId: String?,
        tagId: String?,
        status: String?,
        markedOnly: Boolean,
        pattern: String?,
        query: String?,
        limit: Int,
        // Literals above match UserWords.LESSON_ID and UserWords.ID_PREFIX.
        userWordsOnly: Boolean = false,
        /** Also "Dịch nhanh" bookmarks not studied yet (lists of words only, never study flows). */
        includeSaved: Boolean = false,
        /** JLPT level code of the word's lesson; null: every level. */
        level: String? = null,
    ): Flow<List<VocabularyItemRow>>

    @Query(
        """
        SELECT k.*,
            (m.item_id IS NOT NULL) AS is_marked,
            p.state AS progress_state
        FROM kanji k
        JOIN lessons l ON l.id = k.lesson_id
        LEFT JOIN learning_progress p ON p.item_type = 'KANJI' AND p.item_id = k.id
        LEFT JOIN item_marks m ON m.item_type = 'KANJI' AND m.item_id = k.id
        WHERE (:lessonId IS NULL OR k.lesson_id = :lessonId)
            AND (:level IS NULL OR l.jlpt_level = :level)
            AND (:status IS NULL OR (:status = 'NEW' AND p.item_id IS NULL) OR p.state = :status)
            AND (:markedOnly = 0 OR m.item_id IS NOT NULL)
            AND (:pattern IS NULL OR k.search_text LIKE :pattern ESCAPE '\')
        ORDER BY CASE WHEN k.character = :query THEN 0 ELSE 1 END, l.jlpt_level DESC, l.pack_id, l.number, k.sort_order
        LIMIT :limit
        """,
    )
    abstract fun observeKanjiItems(
        lessonId: String?,
        status: String?,
        markedOnly: Boolean,
        pattern: String?,
        query: String?,
        limit: Int,
        level: String?,
    ): Flow<List<KanjiItemRow>>

    @Query(
        """
        SELECT g.*,
            (m.item_id IS NOT NULL) AS is_marked,
            p.state AS progress_state
        FROM grammar g
        JOIN lessons l ON l.id = g.lesson_id
        LEFT JOIN learning_progress p ON p.item_type = 'GRAMMAR' AND p.item_id = g.id
        LEFT JOIN item_marks m ON m.item_type = 'GRAMMAR' AND m.item_id = g.id
        WHERE (:lessonId IS NULL OR g.lesson_id = :lessonId)
            AND (:level IS NULL OR l.jlpt_level = :level)
            AND (:status IS NULL OR (:status = 'NEW' AND p.item_id IS NULL) OR p.state = :status)
            AND (:markedOnly = 0 OR m.item_id IS NOT NULL)
            AND (:pattern IS NULL OR g.search_text LIKE :pattern ESCAPE '\')
        ORDER BY CASE WHEN g.pattern = :query THEN 0 ELSE 1 END, l.jlpt_level DESC, l.pack_id, l.number, g.sort_order
        LIMIT :limit
        """,
    )
    abstract fun observeGrammarItems(
        lessonId: String?,
        status: String?,
        markedOnly: Boolean,
        pattern: String?,
        query: String?,
        limit: Int,
        /** JLPT level code of the pattern's lesson; null: every level. */
        level: String? = null,
    ): Flow<List<GrammarItemRow>>

    /**
     * Content per JLPT level (the level of each item's lesson), for level choices. The learner's
     * own words ("Từ của tôi") are not course content of any level and are left out.
     */
    @Query(
        """
        SELECT l.jlpt_level AS level, COUNT(*) AS lessons,
            (SELECT COUNT(*) FROM vocabulary v JOIN lessons x ON x.id = v.lesson_id
                WHERE x.jlpt_level = l.jlpt_level AND x.id != 'user-words-l1') AS vocabulary,
            (SELECT COUNT(*) FROM kanji k JOIN lessons x ON x.id = k.lesson_id WHERE x.jlpt_level = l.jlpt_level) AS kanji,
            (SELECT COUNT(*) FROM grammar g JOIN lessons x ON x.id = g.lesson_id WHERE x.jlpt_level = l.jlpt_level) AS grammar
        FROM lessons l WHERE l.id != 'user-words-l1'
        GROUP BY l.jlpt_level ORDER BY l.jlpt_level DESC
        """,
    )
    abstract fun observeLevelSummaries(): Flow<List<LevelSummaryRow>>

    // --- "Dịch nhanh" dictionary lookups. Candidates only: the caller keeps exact matches. ---

    /** Words written or read [text], or with [text] among several forms (`代わる・替わる`). */
    @Query(
        """
        SELECT * FROM vocabulary
        WHERE expression = :text OR reading = :text
            OR (instr(expression, '・') > 0 AND instr(expression, :text) > 0)
            OR (instr(reading, '・') > 0 AND instr(reading, :text) > 0)
        ORDER BY id
        """,
    )
    abstract suspend fun vocabularyByJapanese(text: String): List<VocabularyEntity>

    /** Words whose normalized text contains [normalizedQuery] (a prefilter for meaning lookups). */
    @Query("SELECT * FROM vocabulary WHERE search_text LIKE '%' || :normalizedQuery || '%' ESCAPE '\\' ORDER BY id")
    abstract suspend fun vocabularyContaining(normalizedQuery: String): List<VocabularyEntity>

    @Query("SELECT * FROM kanji WHERE character = :character ORDER BY id")
    abstract suspend fun kanjiByCharacter(character: String): List<KanjiEntity>

    /** The kanji's example words (N3.pdf groups and the learner's own), each once. */
    @Query(
        """
        SELECT DISTINCT e.* FROM example_sentences e
        WHERE e.id IN (SELECT example_id FROM kanji_examples UNION SELECT example_id FROM user_kanji_examples)
        ORDER BY e.id
        """,
    )
    abstract suspend fun kanjiWords(): List<ExampleSentenceEntity>

    /** Changes whenever content or the learner's words or edits change. */
    @Query(
        """
        SELECT (SELECT IFNULL(group_concat(id || ':' || version, ','), '') FROM (SELECT id, version FROM content_packs ORDER BY id))
            || '|' || (SELECT COUNT(*) || ':' || IFNULL(MAX(updated_at), 0) FROM user_words)
            || '|' || (SELECT COUNT(*) || ':' || IFNULL(MAX(updated_at), 0) FROM user_content_edits)
            || '|' || (SELECT COUNT(*) FROM user_kanji_examples)
        """,
    )
    abstract suspend fun dictionaryVersion(): String
}
