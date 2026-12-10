package com.n3sensei.app.integration

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.n3sensei.app.data.importing.AndroidContentImportRepository
import com.n3sensei.app.data.importing.ContentPackImporter
import com.n3sensei.app.data.local.N3Database
import com.n3sensei.app.data.repository.OfflineContentRepository
import com.n3sensei.app.data.repository.OfflineProgressRepository
import com.n3sensei.app.domain.model.ItemQuery
import com.n3sensei.app.domain.model.ItemRef
import com.n3sensei.app.domain.model.ItemType
import com.n3sensei.app.domain.model.JlptLevel
import com.n3sensei.app.testing.MutableTestClock
import java.time.Clock
import java.time.Instant
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The real bundled N3 + N2 packs in Room, used through the existing learning engine: search,
 * details, flashcards, marks and review counts. Every query asked for N2 returns N2 items only, and never N3 ones.
 */
@RunWith(AndroidJUnit4::class)
class N2LearningWorkflowTest {
    private val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private val name = "n2-learning-workflow"
    private val clock = MutableTestClock(1_000_000)
    private lateinit var db: N3Database
    private lateinit var content: OfflineContentRepository
    private lateinit var progress: OfflineProgressRepository

    @Before fun setUp() = runBlocking {
        context.deleteDatabase(name)
        db = N3Database.create(context, name)
        AndroidContentImportRepository(context, ContentPackImporter(db.contentPackDao(), Clock.systemUTC())).installBundledContent()
        content = OfflineContentRepository(db.contentDao(), db.contentPackDao())
        progress = OfflineProgressRepository(db.progressDao(), Clock.systemUTC())
    }

    @After fun tearDown() {
        db.close()
        context.deleteDatabase(name)
    }

    private suspend fun levelOfLesson(): Map<String, String> = content.observeLessons().first().associate { it.id to it.jlptLevel }

    @Test fun search_inJapaneseAndVietnamese_findsN2Words_onlyAtN2() = runBlocking {
        val levels = levelOfLesson()
        val n2Words = content.observeVocabularyItems(ItemQuery(jlptLevel = "N2")).first()
        assertEquals(1228, n2Words.size)
        assertTrue(n2Words.all { levels[it.item.lessonId] == "N2" })
        val word = n2Words.first { it.item.meaningVi.length >= 4 }.item

        val byJapanese = content.observeVocabularyItems(ItemQuery(text = word.expression, jlptLevel = "N2")).first()
        assertTrue(byJapanese.any { it.item.id == word.id })
        assertTrue(byJapanese.all { levels[it.item.lessonId] == "N2" })
        val byReading = content.observeVocabularyItems(ItemQuery(text = word.reading, jlptLevel = "N2")).first()
        assertTrue(byReading.any { it.item.id == word.id })

        val vietnamese = word.meaningVi.split(',', ';', '(').first().trim()
        val byVietnamese = content.observeVocabularyItems(ItemQuery(text = vietnamese, jlptLevel = "N2")).first()
        assertTrue("'$vietnamese'", byVietnamese.any { it.item.id == word.id })
        assertTrue(byVietnamese.all { levels[it.item.lessonId] == "N2" })
        // The same text while N3 is studied: never an N2 word.
        val atN3 = content.observeVocabularyItems(ItemQuery(text = vietnamese, jlptLevel = "N3")).first()
        assertTrue(atN3.none { levels[it.item.lessonId] == "N2" })
    }

    @Test fun details_ofN2Items_haveTheirReadingsExamplesAndTranslations_asImported() = runBlocking {
        val word = content.observeVocabularyItems(ItemQuery(jlptLevel = "N2")).first().first().item
        val vocabulary = content.getVocabularyDetail(word.id)!!
        assertTrue(vocabulary.vocabulary.reading.isNotBlank())
        assertTrue(vocabulary.examples.isNotEmpty() && vocabulary.examples.all { it.japanese.isNotBlank() && it.translationVi.isNotBlank() })

        val kanji = content.observeKanjiItems(ItemQuery(jlptLevel = "N2")).first()
        assertEquals(448, kanji.size)
        val detail = content.getKanjiDetail(kanji.first { it.item.onReadings.isNotEmpty() }.item.id)!!
        assertTrue(detail.kanji.onReadings.isNotEmpty() && !detail.kanji.hanViet.isNullOrBlank())

        val grammar = content.observeGrammarItems(ItemQuery(jlptLevel = "N2")).first()
        assertEquals(138, grammar.size)
        val withExamples = grammar.map { content.getGrammarDetail(it.item.id)!! }
        assertEquals(121, withExamples.count { it.examples.isNotEmpty() }) // 17 N2 grammar points have no example in the source
        assertTrue(withExamples.all { it.exercises.isEmpty() }) // no exercise in the N2 (or N3) packs: none is made up
    }

    @Test fun flashcards_andMarks_ofN2_neverIncludeN3() = runBlocking {
        val n2Word = content.observeVocabularyItems(ItemQuery(jlptLevel = "N2")).first().first().item
        val n3Word = content.observeVocabularyItems(ItemQuery(jlptLevel = "N3")).first().first().item
        val n2Ref = ItemRef(ItemType.VOCABULARY, n2Word.id)
        assertNotNull(content.getPracticeItem(n2Ref))
        progress.setMarked(n2Ref, true)
        progress.setMarked(ItemRef(ItemType.VOCABULARY, n3Word.id), true)

        assertEquals(1, progress.observeMarkedCount(JlptLevel.N2).first())
        assertEquals(1, progress.observeMarkedCount(JlptLevel.N3).first())
        assertEquals(2, progress.observeMarkedCount(null).first())
        // "Luyện mục đã đánh dấu" of the N2 list: the practice query PracticeViewModel builds.
        val marked = content.observeVocabularyItems(ItemQuery(markedOnly = true, jlptLevel = "N2")).first().map { it.item.id }
        assertEquals(listOf(n2Word.id), marked)
    }

    @Test fun reviewQueue_ofN2_takesN2Items_only() = runBlocking {
        val levels = levelOfLesson()
        val ids = content.observeKanjiItems(ItemQuery()).first().associate { it.item.id to it.item.lessonId } +
            content.observeVocabularyItems(ItemQuery()).first().associate { it.item.id to it.item.lessonId } +
            content.observeGrammarItems(ItemQuery()).first().associate { it.item.id to it.item.lessonId }
        for (type in ItemType.entries) {
            val queue = progress.getNewItemsOfType(type, 5_000, JlptLevel.N2)
            assertTrue("$type", queue.isNotEmpty() && queue.all { levels[ids[it.id]] == "N2" })
        }
        val now = Instant.now()
        val overview = progress.observeReviewOverview(now, now.minusSeconds(3_600), now.plusSeconds(86_400), JlptLevel.N2).first()
        assertEquals(1228, overview.newByType[ItemType.VOCABULARY])
        assertEquals(138, overview.newByType[ItemType.GRAMMAR])
    }
}
