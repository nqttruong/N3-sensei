package com.n3sensei.app.domain.course

import com.n3sensei.app.domain.edit.UserWords
import com.n3sensei.app.domain.model.GrammarPoint
import com.n3sensei.app.domain.model.ItemQuery
import com.n3sensei.app.domain.model.ItemRef
import com.n3sensei.app.domain.model.ItemType
import com.n3sensei.app.domain.model.Kanji
import com.n3sensei.app.domain.model.LessonSummary
import com.n3sensei.app.domain.model.TrackedItem
import com.n3sensei.app.domain.model.Vocabulary
import com.n3sensei.app.domain.repository.ContentRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine

/**
 * Where an item is studied in the app, from the same lists the learner sees (not from ids):
 * - a word: its group of Học → Từ vựng ("1.2") and its lesson of Học → Bài học;
 * - a kanji or grammar point: its lesson of Học → Bài học; a kanji of another level (N2), which
 *   is not in Học → Bài học: its lesson of Học → Kanji at that level ("Kanji N2 · Bài 1");
 * - the learner's own word: "Từ của tôi" (no lesson);
 * - anything not found in those lists: no lesson ([Kind.NONE]); never guessed.
 */
data class ItemLocation(
    val kind: Kind,
    /** Lesson of Học → Bài học (1, 2…), when the item is in one. */
    val courseLesson: Int? = null,
    /** Group of Học → Từ vựng ("1.2" or "3"), words only. */
    val vocabularyGroup: String? = null,
    /** Title of the item's source lesson (its pack lesson), when known. */
    val sourceTitle: String? = null,
    /** Kanji outside Học → Bài học: the JLPT level and number of its own lesson. */
    val levelLesson: Pair<String, Int>? = null,
    /** JLPT level of the course [courseLesson] / [vocabularyGroup] belong to ("N2"); null: the N3 course. */
    val courseLevel: String? = null,
) {
    enum class Kind { VOCABULARY, KANJI, GRAMMAR, MY_WORDS, NONE }

    companion object {
        val NONE = ItemLocation(Kind.NONE)
        val MY_WORDS = ItemLocation(Kind.MY_WORDS)
    }
}

/** A word written and read the same way as another one, in another lesson. */
data class SameWord(val vocabularyId: String, val location: ItemLocation)

/** Locations of every item, rebuilt from the content whenever it changes. Nothing is stored. */
class ItemLocations(
    private val byRef: Map<ItemRef, ItemLocation>,
    private val vocabulary: Map<String, Vocabulary>,
) {
    fun of(ref: ItemRef): ItemLocation = byRef[ref] ?: ItemLocation.NONE

    /**
     * Other records of the same word (same spelling and reading): packs may each have it, in
     * different lessons. The learner's own words are included, as "Từ của tôi".
     */
    fun sameWord(vocabularyId: String): List<SameWord> {
        val word = vocabulary[vocabularyId] ?: return emptyList()
        return vocabulary.values
            .filter { it.id != vocabularyId && it.expression == word.expression && it.reading == word.reading }
            .map { SameWord(it.id, of(ItemRef(ItemType.VOCABULARY, it.id))) }
    }

    companion object {
        val EMPTY = ItemLocations(emptyMap(), emptyMap())

        fun build(
            lessons: List<LessonSummary>,
            kanji: List<TrackedItem<Kanji>>,
            vocabulary: List<TrackedItem<Vocabulary>>,
            grammar: List<TrackedItem<GrammarPoint>>,
        ): ItemLocations {
            val titles = lessons.associate { it.id to it.title }
            val map = HashMap<ItemRef, ItemLocation>()
            val lessonById = lessons.associateBy { it.id }
            val levelOfLesson = lessons.associate { it.id to it.jlptLevel }
            // Each level has its own Học → Bài học and its own vocabulary groups, numbered from 1:
            // an item's location is in the course of its own level, whatever level is shown.
            for (level in lessons.map { it.jlptLevel }.distinct()) {
                val course = CourseBuilder.build(lessons, kanji, vocabulary, grammar, level)
                val courseOfWord = HashMap<String, Int>()
                course.forEach { lesson ->
                    lesson.kanji.forEach {
                        map[ItemRef(ItemType.KANJI, it.item.id)] = ItemLocation(ItemLocation.Kind.KANJI, courseLesson = lesson.number,
                            sourceTitle = titles[it.item.lessonId], courseLevel = level.takeIf { it != CourseBuilder.COURSE_LEVEL })
                    }
                    lesson.grammar.forEach {
                        map[ItemRef(ItemType.GRAMMAR, it.item.id)] = ItemLocation(ItemLocation.Kind.GRAMMAR, courseLesson = lesson.number,
                            sourceTitle = titles[it.item.lessonId], courseLevel = level.takeIf { it != CourseBuilder.COURSE_LEVEL })
                    }
                    lesson.words.forEach { courseOfWord[it.item.id] = lesson.number }
                }
                VocabularyGroups.build(lessons, vocabulary.filter { levelOfLesson[it.item.lessonId] == level }).forEach { group ->
                    group.words.forEach {
                        map[ItemRef(ItemType.VOCABULARY, it.item.id)] = ItemLocation(
                            ItemLocation.Kind.VOCABULARY,
                            courseLesson = courseOfWord[it.item.id],
                            vocabularyGroup = group.label,
                            sourceTitle = group.sourceTitle.ifEmpty { null },
                            courseLevel = level.takeIf { it != CourseBuilder.COURSE_LEVEL },
                        )
                    }
                }
            }
            // An item no course holds (should not happen with pack content): its own lesson at its level.
            for ((type, items) in listOf(ItemType.KANJI to kanji.map { it.item.id to it.item.lessonId }, ItemType.GRAMMAR to grammar.map { it.item.id to it.item.lessonId })) {
                items.forEach { (id, lessonId) ->
                    val ref = ItemRef(type, id)
                    val lesson = lessonById[lessonId]
                    if (ref !in map && lesson != null) {
                        val kind = if (type == ItemType.KANJI) ItemLocation.Kind.KANJI else ItemLocation.Kind.GRAMMAR
                        map[ref] = ItemLocation(kind, sourceTitle = lesson.title, levelLesson = lesson.jlptLevel to lesson.number)
                    }
                }
            }
            // The learner's own words (made by "Thêm từ của tôi", see UserWords.ID_PREFIX); any other
            // row in that lesson has no lesson to show.
            vocabulary.filter { it.item.lessonId == UserWords.LESSON_ID && it.item.id.startsWith(UserWords.ID_PREFIX) }
                .forEach { map[ItemRef(ItemType.VOCABULARY, it.item.id)] = ItemLocation.MY_WORDS }
            return ItemLocations(map, vocabulary.associate { it.item.id to it.item })
        }

        fun observe(contentRepository: ContentRepository): Flow<ItemLocations> = combine(
            contentRepository.observeLessons(),
            contentRepository.observeKanjiItems(ItemQuery()),
            contentRepository.observeVocabularyItems(ItemQuery(includeSaved = true)),
            contentRepository.observeGrammarItems(ItemQuery()),
        ) { lessons, kanji, vocabulary, grammar -> build(lessons, kanji, vocabulary, grammar) }
    }
}
