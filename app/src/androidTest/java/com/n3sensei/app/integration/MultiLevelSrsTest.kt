package com.n3sensei.app.integration

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.n3sensei.app.data.importing.AndroidContentImportRepository
import com.n3sensei.app.data.importing.ContentPackImporter
import com.n3sensei.app.data.local.N3Database
import com.n3sensei.app.data.repository.ContentPinResolver
import com.n3sensei.app.data.repository.OfflineAnalyticsRepository
import com.n3sensei.app.data.repository.OfflineProgressRepository
import com.n3sensei.app.data.repository.OfflineReviewSessionRepository
import com.n3sensei.app.data.sync.ContentPins
import com.n3sensei.app.domain.analytics.LevelStudyStats
import com.n3sensei.app.domain.analytics.LevelStudyStatsUseCase
import com.n3sensei.app.domain.importing.ImportOutcome
import com.n3sensei.app.domain.importing.IssueCode
import com.n3sensei.app.domain.importing.IssueSeverity
import com.n3sensei.app.domain.model.ItemRef
import com.n3sensei.app.domain.model.ItemType
import com.n3sensei.app.domain.model.JlptLevel
import com.n3sensei.app.domain.model.ReviewRating
import com.n3sensei.app.domain.model.SubmitOutcome
import com.n3sensei.app.domain.session.NewSession
import com.n3sensei.app.domain.session.NewSessionSlot
import com.n3sensei.app.domain.session.SlotOutcome
import com.n3sensei.app.domain.session.SlotReason
import com.n3sensei.app.domain.srs.ReviewSettings
import com.n3sensei.app.domain.srs.SubmitReviewUseCase
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.util.UUID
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
 * SRS with several levels, on the real bundled N3 + N2 packs in a Room file database: progress,
 * queues, statistics and history stay apart per level, sessions keep their level and frozen
 * queue across a restart, repeated answers are recorded once, and an item ID can never carry
 * one level's progress into another.
 */
@RunWith(AndroidJUnit4::class)
class MultiLevelSrsTest {
    private val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private val name = "multi-level-srs"
    private val zone = ZoneId.of("Asia/Ho_Chi_Minh")
    private var now = Instant.parse("2026-11-20T01:00:00Z")
    private lateinit var db: N3Database
    private lateinit var progress: OfflineProgressRepository
    private lateinit var submit: SubmitReviewUseCase
    private val settings = ReviewSettings()
    private val pins by lazy {
        val p = ContentPins({ path -> context.assets.open(path).use { it.readBytes().toString(Charsets.UTF_8) } }, AndroidContentImportRepository.BUNDLED_PACK_ASSETS)
        ContentPinResolver { type, id -> p.pin(type, id).let { it.packId to it.contentHash } }
    }

    @Before fun setUp() = runBlocking {
        context.deleteDatabase(name)
        open()
        AndroidContentImportRepository(context, ContentPackImporter(db.contentPackDao(), Clock.systemUTC())).installBundledContent()
        Unit
    }

    @After fun tearDown() {
        db.close()
        context.deleteDatabase(name)
    }

    private fun open() {
        db = N3Database.create(context, name)
        progress = OfflineProgressRepository(db.progressDao(), Clock.systemUTC())
        submit = SubmitReviewUseCase(progress)
    }

    private fun sessions() = OfflineReviewSessionRepository(db.reviewSessionDao(), db.sessionContinuityDao(), db, pins)

    private fun stats() = LevelStudyStatsUseCase(OfflineAnalyticsRepository(db.analyticsDao()))

    private suspend fun answer(ref: ItemRef, rating: ReviewRating, requestId: String = UUID.randomUUID().toString()) =
        submit(ref, requestId, rating, settings, now, zone)

    private suspend fun newWords(level: JlptLevel, n: Int) = progress.getNewItemsOfType(ItemType.VOCABULARY, n, level)

    private fun rows(sql: String): List<String> = db.openHelper.readableDatabase.query(sql).use { c ->
        buildList { while (c.moveToNext()) add((0 until c.columnCount).joinToString("|") { if (c.isNull(it)) "∅" else c.getString(it) }) }
    }

    private fun exec(sql: String) = db.openHelper.writableDatabase.execSQL(sql)

    private fun progressOf(refs: List<ItemRef>) = rows(
        "SELECT * FROM learning_progress WHERE item_type || ':' || item_id IN (${refs.joinToString { "'${it.type}:${it.id}'" }}) ORDER BY item_id",
    )

    @Test fun studyN3_switchToN2_backToN3_keepsEachLevelsProgressQueuesAndStatisticsApart() = runBlocking {
        // N3: 4 words, one forgotten later.
        val n3 = newWords(JlptLevel.N3, 4)
        n3.forEach { assertEquals(SubmitOutcome.APPLIED, answer(it, ReviewRating.GOOD)) }
        val n3Snapshot = progressOf(n3)

        // Switch to N2: its own new queue, nothing of N3 in it.
        val n2 = newWords(JlptLevel.N2, 3)
        assertTrue(n2.none { it in n3 })
        n2.forEach { answer(it, ReviewRating.EASY) }
        assertEquals("N2 answers never touch N3 progress", n3Snapshot, progressOf(n3))

        // Later, both levels are due; each due queue holds its own level only.
        now = now.plusSeconds(3 * 86_400)
        val dueN3 = progress.getDueItems(now, 100, JlptLevel.N3)
        val dueN2 = progress.getDueItems(now, 100, JlptLevel.N2)
        assertEquals(n3.toSet(), dueN3.toSet())
        assertEquals(n2.toSet(), dueN2.toSet())
        assertEquals((n3 + n2).toSet(), progress.getDueItems(now, 100, null).toSet())

        // Back to N3: answer two reviews (one Quên); N2 progress is untouched.
        val n2Snapshot = progressOf(n2)
        answer(n3[0], ReviewRating.AGAIN)
        answer(n3[1], ReviewRating.GOOD)
        assertEquals(n2Snapshot, progressOf(n2))
        assertTrue(progress.getNewItemsOfType(ItemType.VOCABULARY, 10, JlptLevel.N3).none { it in n3 })

        val dayStart = now.atZone(zone).toLocalDate().atStartOfDay(zone).toInstant()
        val report = stats().observeReport(listOf(JlptLevel.N3, JlptLevel.N2), now, dayStart).first()
        val s3 = report.byLevel.getValue(JlptLevel.N3)
        val s2 = report.byLevel.getValue(JlptLevel.N2)
        assertEquals(4, s3.learned)
        assertEquals(3, s2.learned)
        assertEquals(6, s3.answers) // 4 first answers + 2 reviews
        assertEquals(2, s3.reviewAnswers)
        assertEquals(0.5, s3.accuracy!!, 1e-9)
        assertEquals(3, s2.answers)
        assertEquals(null, s2.accuracy) // only first answers: no recall yet
        assertEquals(1228 + 448 + 138 - 3, s2.newItems) // every N2 vocabulary, kanji and grammar item not answered yet
        assertEquals(3, s2.due) // N2 words still due; the two answered N3 words are not
        assertEquals(2, s3.due)
        // Total = sum of the levels, field by field.
        val sum = LevelStudyStats(null, s3.newItems + s2.newItems, s3.learning + s2.learning, s3.review + s2.review, s3.mastered + s2.mastered,
            s3.due + s2.due, s3.answers + s2.answers, s3.reviewAnswers + s2.reviewAnswers, s3.correctReviewAnswers + s2.correctReviewAnswers)
        assertEquals(sum, report.total)

        // History per level: only that level's items, newest first.
        val h3 = stats().observeHistory(JlptLevel.N3, 50).first()
        val h2 = stats().observeHistory(JlptLevel.N2, 50).first()
        assertEquals(6, h3.size)
        assertTrue(h3.all { it.item in n3 } && h2.all { it.item in n2 })
        assertEquals(n3[1], h3.first().item)
        assertEquals(9, stats().observeHistory(null, 50).first().size)
    }

    @Test fun aRepeatedReviewEvent_isRecordedOnce_andLeavesTheScheduleAsTheFirstAnswerSetIt() = runBlocking {
        val word = newWords(JlptLevel.N2, 1).single()
        val requestId = UUID.randomUUID().toString()
        assertEquals(SubmitOutcome.APPLIED, answer(word, ReviewRating.GOOD, requestId))
        val after = progressOf(listOf(word))
        now = now.plusSeconds(3_600)
        assertEquals(SubmitOutcome.DUPLICATE, answer(word, ReviewRating.GOOD, requestId))
        assertEquals(SubmitOutcome.DUPLICATE, answer(word, ReviewRating.AGAIN, requestId)) // other rating, same event
        assertEquals(after, progressOf(listOf(word)))
        assertEquals(listOf("1"), rows("SELECT COUNT(*) FROM review_records WHERE request_id = '$requestId'"))
    }

    @Test fun n3AndN2Sessions_inParallel_resumeAfterARestart_withTheirSlotsLevelsAndZone() = runBlocking {
        val repo = sessions()
        fun session(level: JlptLevel, items: List<ItemRef>, key: String) = NewSession(
            id = UUID.randomUUID().toString(), scopeKey = key, startedAt = now, ladder = settings.ladder.encode(), timeZone = zone.id,
            slots = items.map { NewSessionSlot(it, SlotReason.NEW, UUID.randomUUID().toString()) },
            slotIds = items.map { UUID.randomUUID().toString() }, jlptLevel = level.code,
        )
        val s3 = session(JlptLevel.N3, newWords(JlptLevel.N3, 3), "SCHEDULED:ALL")
        val s2 = session(JlptLevel.N2, newWords(JlptLevel.N2, 3), "SCHEDULED:ALL:N2")
        assertTrue(repo.startWithQueue(s3))
        assertTrue(repo.startWithQueue(s2))
        // First slot of each answered; a stop after the N2 answer but before its slot update.
        answer(s3.slots[0].item, ReviewRating.GOOD, s3.slots[0].requestId)
        repo.settleSlot(s3.id, 0, SlotOutcome.ANSWERED, now)
        answer(s2.slots[0].item, ReviewRating.GOOD, s2.slots[0].requestId)

        db.close() // app restart
        open()
        val reopened = sessions()
        val r3 = requireNotNull(reopened.findResumable("SCHEDULED:ALL"))
        val r2 = requireNotNull(reopened.findResumable("SCHEDULED:ALL:N2"))
        assertEquals(s3.id, r3.id)
        assertEquals(s2.id, r2.id)
        assertEquals("N3", r3.jlptLevel)
        assertEquals("N2", r2.jlptLevel)
        assertEquals(zone.id, r2.timeZone)
        assertEquals(now, r2.startedAt)
        for ((new, stored) in listOf(s3 to r3, s2 to r2)) {
            assertEquals(new.slots.map { it.item }, stored.slots.map { it.item })
            assertEquals(new.slots.map { it.requestId }, stored.slots.map { it.requestId })
            assertEquals(new.slotIds, stored.slots.map { it.slotId })
            assertEquals(listOf(0, 1, 2), stored.slots.map { it.position })
        }
        // The interrupted N2 answer was reconciled from its record, not asked again.
        assertEquals(listOf(SlotOutcome.ANSWERED, SlotOutcome.PENDING, SlotOutcome.PENDING), r2.slots.map { it.outcome })
        assertEquals(listOf(1, 2), r3.pending.map { it.position })
    }

    @Test fun onResume_anItemNowAtAnotherLevelOrInAnotherPack_becomesUnavailableInPlace() = runBlocking {
        val repo = sessions()
        val items = newWords(JlptLevel.N2, 3)
        val session = NewSession(
            id = UUID.randomUUID().toString(), scopeKey = "SCHEDULED:ALL:N2", startedAt = now, ladder = settings.ladder.encode(), timeZone = zone.id,
            slots = items.map { NewSessionSlot(it, SlotReason.NEW, UUID.randomUUID().toString()) },
            slotIds = items.map { UUID.randomUUID().toString() }, jlptLevel = "N2",
        )
        repo.startWithQueue(session)
        assertEquals(listOf("n2-vocab"), rows("SELECT DISTINCT source_pack_id FROM review_session_slots WHERE session_id = '${session.id}'"))

        // Content changes after the start: the second word is moved into an N3 lesson (another
        // level), the third keeps its level but its ID now belongs to another pack.
        val n3Lesson = rows("SELECT id FROM lessons WHERE jlpt_level = 'N3' AND pack_id = 'mimikara-n3-vocab' ORDER BY number LIMIT 1").single()
        exec("UPDATE vocabulary SET lesson_id = '$n3Lesson', sort_order = 100000 WHERE id = '${items[1].id}'")
        exec("INSERT INTO content_packs (id, title, version, source_id, is_seed, imported_at, jlpt_level) SELECT 'other-n2', 'Khác', 1, source_id, 0, 0, 'N2' FROM content_packs WHERE id = 'n2-vocab'")
        exec("INSERT INTO lessons (id, pack_id, number, title, description, jlpt_level) VALUES ('other-n2-l1', 'other-n2', 1, 'Bài', NULL, 'N2')")
        exec("UPDATE vocabulary SET lesson_id = 'other-n2-l1', sort_order = 100001 WHERE id = '${items[2].id}'")

        val resumed = requireNotNull(repo.prepareResume(session.id))
        assertEquals(listOf(SlotOutcome.PENDING, SlotOutcome.UNAVAILABLE, SlotOutcome.UNAVAILABLE), resumed.slots.map { it.outcome })
        assertEquals(items, resumed.slots.map { it.item }) // positions and items unchanged
        assertEquals(0, rows("SELECT COUNT(*) FROM learning_progress").single().toInt()) // nothing reset or written
    }

    @Test fun aPackReusingAnotherPacksItemId_isRefused_andProgressOfOrphanIdsIsKeptNotReset() = runBlocking {
        val n3Word = newWords(JlptLevel.N3, 1).single()
        answer(n3Word, ReviewRating.GOOD)
        val before = progressOf(listOf(n3Word))
        val importer = ContentPackImporter(db.contentPackDao(), Clock.systemUTC())
        fun pack(id: String, vocabularyId: String) = """
            {
              "format": "n3sensei-content-pack", "formatVersion": 1,
              "pack": { "id": "$id", "title": "Gói thử N2", "version": 1, "jlptLevel": "N2" },
              "sources": [ { "id": "s-$id", "name": "Nguồn thử", "license": "CC BY 4.0" } ],
              "lessons": [ { "id": "$id-l1", "number": 1, "title": "Bài 1",
                "vocabulary": [ { "id": "$vocabularyId", "expression": "会議", "reading": "かいぎ", "meaningVi": "cuộc họp" } ] } ]
            }
        """.trimIndent()

        // Same ID as an installed N3 word: refused, nothing written, the N3 word keeps its progress.
        val refused = importer.import(pack("test-n2", n3Word.id))
        assertEquals(ImportOutcome.FAILED, refused.outcome)
        assertTrue(refused.issues.any { it.code == IssueCode.ID_OF_ANOTHER_PACK && it.severity == IssueSeverity.FATAL })
        assertEquals(listOf("mimikara-n3-vocab"), rows("SELECT l.pack_id FROM vocabulary v JOIN lessons l ON l.id = v.lesson_id WHERE v.id = '${n3Word.id}'"))
        assertEquals(0, rows("SELECT COUNT(*) FROM content_packs WHERE id = 'test-n2'").single().toInt())
        assertEquals(before, progressOf(listOf(n3Word)))

        // An ID whose content was removed but whose progress remains: imported with a warning, progress kept as is.
        exec("INSERT INTO learning_progress VALUES ('VOCABULARY', 'legacy-v1', 'REVIEW', 3, 2880, 1790000000000, 1789000000000, 4, 1, 1780000000000, 1789000000000)")
        val legacy = rows("SELECT * FROM learning_progress WHERE item_id = 'legacy-v1'")
        val reattached = importer.import(pack("test-n2", "legacy-v1"))
        assertEquals(ImportOutcome.IMPORTED, reattached.outcome)
        assertTrue(reattached.issues.any { it.code == IssueCode.PROGRESS_REATTACHED && it.detail == "legacy-v1" })
        assertEquals(legacy, rows("SELECT * FROM learning_progress WHERE item_id = 'legacy-v1'"))
    }
}
