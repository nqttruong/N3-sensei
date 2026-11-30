package com.n3sensei.app.domain.repository

import com.n3sensei.app.domain.model.ContentPackInfo
import com.n3sensei.app.domain.model.ContentSource
import com.n3sensei.app.domain.model.ContentTotals
import com.n3sensei.app.domain.model.GrammarDetail
import com.n3sensei.app.domain.model.GrammarPoint
import com.n3sensei.app.domain.model.ItemQuery
import com.n3sensei.app.domain.model.ItemRef
import com.n3sensei.app.domain.model.Kanji
import com.n3sensei.app.domain.model.KanjiWord
import com.n3sensei.app.domain.model.KanjiDetail
import com.n3sensei.app.domain.model.LessonSummary
import com.n3sensei.app.domain.model.Tag
import com.n3sensei.app.domain.model.TrackedItem
import com.n3sensei.app.domain.model.Vocabulary
import com.n3sensei.app.domain.model.VocabularyDetail
import com.n3sensei.app.domain.practice.PracticeItem
import com.n3sensei.app.domain.model.LevelSummary
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf

/** Read access to shared learning content. */
interface ContentRepository {
    fun observeLessons(): Flow<List<LessonSummary>>

    /** Content per JLPT level, easiest level first (lessons, words, kanji, grammar points). */
    fun observeLevels(): Flow<List<LevelSummary>> = flowOf(emptyList())

    /** Emits null when the lesson does not exist. */
    fun observeLesson(id: String): Flow<LessonSummary?>

    fun observeContentTotals(): Flow<ContentTotals>

    fun observeSources(): Flow<List<ContentSource>>

    fun observePacks(): Flow<List<ContentPackInfo>>

    fun observeTags(): Flow<List<Tag>>

    // Browsing with filters and the learner's status/marks. Text search is accent- and
    // case-insensitive for Vietnamese and treats hiragana and katakana alike. Results are
    // capped at MAX_PAGE_SIZE while searching; unlimited otherwise.
    fun observeVocabularyItems(query: ItemQuery): Flow<List<TrackedItem<Vocabulary>>>
    fun observeKanjiItems(query: ItemQuery): Flow<List<TrackedItem<Kanji>>>
    fun observeGrammarItems(query: ItemQuery): Flow<List<TrackedItem<GrammarPoint>>>

    /** Items of one lesson in lesson order, or of all lessons when [lessonId] is null. */
    fun observeVocabulary(lessonId: String? = null): Flow<List<Vocabulary>>
    fun observeKanji(lessonId: String? = null): Flow<List<Kanji>>
    fun observeGrammar(lessonId: String? = null): Flow<List<GrammarPoint>>

    /** The item as a flashcard, or null when it no longer exists. */
    suspend fun getPracticeItem(ref: ItemRef): PracticeItem?

    /** Every word shown with a kanji: its example words in pack order, then the vocabulary the learner linked. */
    suspend fun getKanjiWords(kanjiId: String): List<KanjiWord>

    /** Returns null when the item does not exist (e.g. removed by a content update). */
    suspend fun getVocabularyDetail(id: String): VocabularyDetail?
    suspend fun getKanjiDetail(id: String): KanjiDetail?
    suspend fun getGrammarDetail(id: String): GrammarDetail?

    /**
     * Substring search, optionally within one lesson; a blank [query] returns an empty list.
     * [limit] is clamped to 1..[MAX_PAGE_SIZE]; use [offset] for further pages.
     */
    suspend fun searchVocabulary(query: String, lessonId: String? = null, limit: Int = DEFAULT_PAGE_SIZE, offset: Int = 0): List<Vocabulary>
    suspend fun searchKanji(query: String, lessonId: String? = null, limit: Int = DEFAULT_PAGE_SIZE, offset: Int = 0): List<Kanji>
    suspend fun searchGrammar(query: String, lessonId: String? = null, limit: Int = DEFAULT_PAGE_SIZE, offset: Int = 0): List<GrammarPoint>

    companion object {
        const val DEFAULT_PAGE_SIZE = 30
        const val MAX_PAGE_SIZE = 100
    }
}
