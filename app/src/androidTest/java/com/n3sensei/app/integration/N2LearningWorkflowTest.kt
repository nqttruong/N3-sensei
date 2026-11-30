package com.n3sensei.app.integration

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.n3sensei.app.data.importing.AndroidContentImportRepository
import com.n3sensei.app.data.importing.ContentPackImporter
import com.n3sensei.app.data.local.N3Database
import com.n3sensei.app.data.local.entity.SyncedAttemptAnswerEntity
import com.n3sensei.app.data.local.entity.SyncedExamEntity
import com.n3sensei.app.data.local.entity.SyncedQuestionEntity
import com.n3sensei.app.data.repository.OfflineContentRepository
import com.n3sensei.app.data.repository.OfflineErrorRepository
import com.n3sensei.app.data.repository.OfflineExamRepository
import com.n3sensei.app.data.repository.OfflineProgressRepository
import com.n3sensei.app.domain.dashboard.ExamDashboardManager
import com.n3sensei.app.domain.exam.AnswerInput
import com.n3sensei.app.domain.exam.ExamSet
import com.n3sensei.app.domain.exam.ExamSetFilter
import com.n3sensei.app.domain.repository.SaveExamResult
import com.n3sensei.app.domain.mistakes.ErrorReviewSessionManager
import com.n3sensei.app.domain.mistakes.MistakeAnalysisManager
import com.n3sensei.app.domain.model.ItemQuery
import com.n3sensei.app.domain.model.ItemRef
import com.n3sensei.app.domain.model.ItemType
import com.n3sensei.app.domain.model.JlptLevel
import com.n3sensei.app.domain.model.UserPreferences
import com.n3sensei.app.testing.ExamTestData
import com.n3sensei.app.testing.ExamTestData.Q_KANJI
import com.n3sensei.app.testing.ExamTestData.SET_ID
import com.n3sensei.app.testing.InMemoryPreferencesRepository
import com.n3sensei.app.testing.MutableTestClock
import java.time.Clock
import java.time.Instant
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The real bundled N3 + N2 packs in Room, used through the existing learning engine: search,
 * details, flashcards, marks, review counts, exams, the error notebook, JLPT analysis and Web
 * mistakes. Every query asked for N2 returns N2 items only, and never N3 ones.
 */
@RunWith(AndroidJUnit4::class)
class N2LearningWorkflowTest {
    private val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private val name = "n2-learning-workflow"
    private val clock = MutableTestClock(1_000_000)
    private lateinit var db: N3Database
    private lateinit var content: OfflineContentRepository
    private lateinit var progress: OfflineProgressRepository
    private var attemptIds = 0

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

    private fun n2Copy(base: ExamSet) = base.copy(
        id = "n2", jlptLevel = "N2", sections = base.sections.map { it.copy(id = "n2-${it.id}") }, passages = emptyList(),
        questions = base.questions.map { it.copy(id = "n2-${it.id}", sectionId = "n2-${it.sectionId}", passageId = null) },
    )

    @Test fun exams_errors_andAnalysis_followTheLevel_andAnswerIndexIsZeroBased() = runBlocking {
        val exams = OfflineExamRepository(db, clock) { "attempt-${++attemptIds}" }
        val errors = OfflineErrorRepository(db, clock)
        val base = ExamTestData.set()
        assertEquals(SaveExamResult.Saved, exams.saveExamSet(base))
        assertEquals(SaveExamResult.Saved, exams.saveExamSet(n2Copy(base)))
        assertEquals(setOf("n2"), exams.observeExamSets(ExamSetFilter(jlptLevel = "N2")).first().map { it.id }.toSet())

        // Q_KANJI's answer is option 0 ("けいけん"): index 0 is right, 1 is wrong. No shift anywhere.
        val kanjiQuestion = base.questions.single { it.id == Q_KANJI }
        assertEquals(0, kanjiQuestion.answerIndex)
        val n3Attempt = exams.startAttempt(SET_ID)!!
        assertTrue(exams.answer(n3Attempt.id, Q_KANJI, AnswerInput.Choice(0), 1_000)!!.isCorrect)
        exams.submit(n3Attempt.id)
        val n2Attempt = exams.startAttempt("n2")!!
        assertFalse(exams.answer(n2Attempt.id, "n2-$Q_KANJI", AnswerInput.Choice(1), 1_000)!!.isCorrect)
        exams.submit(n2Attempt.id)

        val all = errors.observeErrors().first()
        val n2Errors = all.filter { it.jlptLevel == "N2" }
        assertTrue(n2Errors.isNotEmpty() && n2Errors.all { it.record.questionId.startsWith("n2-") })
        val later = clock.millis() + 400L * 24 * 3_600_000
        assertEquals(n2Errors.size, errors.observeDueCount(later, "N2").first())
        assertEquals(all.size - n2Errors.size, errors.observeDueCount(later, "N3").first())
        clock.advance(400L * 24 * 3_600_000)
        val session = ErrorReviewSessionManager(errors, exams, clock).dueSession(level = "N2")
        assertTrue(session.isNotEmpty() && session.all { it.error.jlptLevel == "N2" })

        // JLPT analysis and weak points count the set of the level shown only.
        val atN2 = InMemoryPreferencesRepository(UserPreferences(studyLevel = JlptLevel.N2))
        val dashboard = ExamDashboardManager(exams, errors, progress, content, atN2, clock).load()
        assertEquals(n2Errors.count { it.isOpen }, dashboard.overview.openErrors)
        val weakAtN2 = MistakeAnalysisManager(exams, content, progress, level = { "N2" }).weakness()
        val weakAll = MistakeAnalysisManager(exams, content, progress).weakness()
        assertTrue(weakAtN2.weakness.skills.sumOf { it.answered } < weakAll.weakness.skills.sumOf { it.answered })
    }

    @Test fun webMistakes_carryTheLevelOfTheirExam() = runBlocking {
        val sync = db.syncDao()
        sync.putExam(SyncedExamEntity("jlpt:e2", "e2", "Đề N2", "", "N2", null, null, "", false, 1))
        sync.putExam(SyncedExamEntity("jlpt:e3", "e3", "Đề N3", "", "N3", null, null, "", false, 1))
        sync.putQuestion(SyncedQuestionEntity("jlpt:q2", "q2", "jlpt:e2", null, 1, "choice", "N2?", listOf("a", "b"), 1, true, false, 1))
        sync.putQuestion(SyncedQuestionEntity("jlpt:q3", "q3", "jlpt:e3", null, 1, "choice", "N3?", listOf("a", "b"), 0, true, false, 1))
        sync.putAnswer(SyncedAttemptAnswerEntity("a2", "jlpt:t", "jlpt:q2", 1, 0, 1, false, 1, false))
        sync.putAnswer(SyncedAttemptAnswerEntity("a3", "jlpt:t", "jlpt:q3", 1, 1, 0, false, 1, false))
        assertEquals(setOf("jlpt:q2", "jlpt:q3"), sync.observeMistakes().first().map { it.id }.toSet())
        assertEquals(mapOf("jlpt:q2" to "N2", "jlpt:q3" to "N3"), sync.observeQuestionLevels().first().associate { it.id to it.level })
    }
}
