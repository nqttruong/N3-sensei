package com.n3sensei.app.feature.listening

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewmodel.CreationExtras
import com.n3sensei.app.core.ui.state.UiState
import com.n3sensei.app.domain.edit.EditableField
import com.n3sensei.app.domain.listening.ListeningAnswer
import com.n3sensei.app.domain.listening.ListeningAssistance
import com.n3sensei.app.domain.listening.ListeningAttempt
import com.n3sensei.app.domain.listening.ListeningDifficultyReason
import com.n3sensei.app.domain.listening.ListeningMode
import com.n3sensei.app.domain.listening.ListeningQuestionType
import com.n3sensei.app.domain.listening.ListeningSelfReport
import com.n3sensei.app.domain.listening.ListeningSession
import com.n3sensei.app.domain.listening.ListeningSessionSlot
import com.n3sensei.app.domain.listening.ListeningSessionStatus
import com.n3sensei.app.domain.listening.ListeningSessionSummary
import com.n3sensei.app.domain.listening.ListeningSlotState
import com.n3sensei.app.domain.listening.ListeningTestData
import com.n3sensei.app.domain.listening.player.PlaybackSpeed
import com.n3sensei.app.domain.listening.session.SessionPhase
import com.n3sensei.app.domain.listening.session.SessionSetup
import com.n3sensei.app.testing.FakeContentRepository
import com.n3sensei.app.testing.MainDispatcherRule
import com.n3sensei.app.testing.TestContent
import kotlinx.coroutines.CoroutineScope
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

/** Answer review (lookups, saved words, self-reports, audio replay), the session summary, and their storage. */
class ListeningReviewTest {

    @get:Rule
    val main = MainDispatcherRule()

    private val lesson = ListeningTestData.lesson("a", ListeningQuestionType.TASK_BASED)
    private val store = FakeListeningStore(listOf(lesson, ListeningTestData.lesson("b", ListeningQuestionType.TASK_BASED, 1)))
    private val dictionary = FakeContentRepository().apply {
        vocabulary.value = listOf(TestContent.vocabulary("v-nanji", "l1", "何時", "なんじ", "mấy giờ"))
        grammar.value = listOf(TestContent.grammar("g-masu", "l1", "〜ます"))
    }
    private val myWords = FakeMyWords()
    private val vmStore = ViewModelStore()
    private val players = mutableListOf<RecordingPlayer>()
    private val player get() = players.last()

    private fun answer(requestId: String, sessionId: String? = null, position: Int? = null, lessonId: String = "a", correct: Boolean = false, assistance: ListeningAssistance = ListeningAssistance.NONE, activeMs: Long? = 30_000, option: String = "2", hash: String = lesson.contentHash) =
        ListeningAnswer(
            requestId, sessionId, position, lessonId, "$lessonId-q1", null, 1, hash, ListeningQuestionType.TASK_BASED, ListeningMode.EXAM,
            option, null, correct, if (correct) 1.0 else 0.0, assistance, 4_000, Instant.parse("2026-12-11T00:00:00Z"), Instant.parse("2026-12-11T00:01:00Z"), activeMs,
        )

    private inline fun <reified VM : ViewModel> create(key: String, crossinline make: () -> VM): VM = ViewModelProvider.create(
        vmStore,
        object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: kotlin.reflect.KClass<T>, extras: CreationExtras): T = make() as T
        },
    )[key, VM::class]

    private fun support() = ListeningReviewSupport(CoroutineScope(main.testDispatcher), dictionary, myWords, store)

    // ---- Lookups and saved words ----

    @Test
    fun keyWordsAndGrammar_useTheAppsVocabulary_andAnUnknownWordGoesToMyWords() {
        val s = support()
        s.load(lesson, requestId = null)
        val words = s.extras.value.vocabulary.associateBy { it.text }
        // In the app's vocabulary: linked, not saved again.
        assertEquals("v-nanji", words.getValue("何時").vocabularyId)
        assertEquals("mấy giờ", words.getValue("何時").meaningVi)
        assertFalse(words.getValue("何時").canSave)
        // Not in the app; the lesson's chunk gives reading and meaning.
        val ashita = words.getValue("明日")
        assertNull(ashita.vocabularyId)
        assertEquals("あした", ashita.reading)
        assertTrue(ashita.canSave)
        assertEquals("g-masu", s.extras.value.grammar.single().grammarId)

        s.saveWord("明日")
        val saved = myWords.words.values.single()
        assertEquals(mapOf(EditableField.WORD_EXPRESSION to "明日", EditableField.WORD_READING to "あした", EditableField.WORD_MEANING to "ngày mai"), saved)
        val after = s.extras.value.vocabulary.first { it.text == "明日" }
        assertEquals("user-w-1", after.vocabularyId)
        assertFalse(after.canSave)

        // Another review: the same word is now a duplicate, which opens the existing word.
        val again = support()
        again.load(lesson, requestId = null)
        again.saveWord("明日")
        assertEquals(1, myWords.words.size)
        assertEquals("user-w-1", again.extras.value.vocabulary.first { it.text == "明日" }.vocabularyId)
    }

    @Test
    fun savingAWord_canFail_withoutLosingIt() {
        myWords.fail = true
        val s = support()
        s.load(lesson, null)
        s.saveWord("明日")
        val w = s.extras.value.vocabulary.first { it.text == "明日" }
        assertTrue(w.saveFailed)
        assertTrue(w.canSave)
    }

    // ---- Self-report ----

    @Test
    fun reasons_areStoredAsTheLearnersOwnReport_andReloaded() {
        store.attempts += ListeningAttempt(answer("r1"), 1)
        val s = support()
        s.load(lesson, "r1")
        s.toggleReason(ListeningDifficultyReason.UNKNOWN_WORD)
        s.toggleReason(ListeningDifficultyReason.DISTRACTOR)
        assertEquals(setOf(ListeningDifficultyReason.UNKNOWN_WORD, ListeningDifficultyReason.DISTRACTOR), store.reports.getValue("r1").reasons)
        assertTrue(s.extras.value.reasonsSaved)
        s.toggleReason(ListeningDifficultyReason.UNKNOWN_WORD)
        assertEquals(setOf(ListeningDifficultyReason.DISTRACTOR), store.reports.getValue("r1").reasons)

        val reopened = support()
        reopened.load(lesson, "r1")
        assertEquals(setOf(ListeningDifficultyReason.DISTRACTOR), reopened.extras.value.reasons)

        store.failReports = true
        reopened.toggleReason(ListeningDifficultyReason.MEMORY)
        assertTrue(reopened.extras.value.reasonsFailed)
        assertEquals(setOf(ListeningDifficultyReason.DISTRACTOR), store.reports.getValue("r1").reasons)
    }

    @Test
    fun reasons_needAStoredAnswer() {
        val s = support()
        s.load(lesson, requestId = null)
        s.toggleReason(ListeningDifficultyReason.MEMORY)
        assertTrue(store.reports.isEmpty())
        assertTrue(s.extras.value.reasons.isEmpty())
    }

    // ---- Summary ----

    private fun session(id: String = "s1", states: List<ListeningSlotState>) = ListeningSession(
        id, ListeningMode.EXAM, ListeningQuestionType.TASK_BASED, ListeningSessionStatus.COMPLETED, Instant.EPOCH, Instant.EPOCH, Instant.EPOCH,
        mapOf("conditions" to "PRACTICE"),
        states.mapIndexed { i, st -> ListeningSessionSlot(i, if (i == 0) "a" else "b", "q", null, "req$i", "h", st) },
    )

    @Test
    fun summary_countsOnlyWhatWasRecorded() {
        val s = session(states = listOf(ListeningSlotState.ANSWERED, ListeningSlotState.ANSWERED, ListeningSlotState.PENDING, ListeningSlotState.UNAVAILABLE))
        val attempts = listOf(
            ListeningAttempt(answer("req0", "s1", 0, correct = true, assistance = ListeningAssistance(1, 1.0f, true, 0), activeMs = 40_000), attemptNumber = 1),
            ListeningAttempt(answer("req1", "s1", 1, lessonId = "b", correct = false, assistance = ListeningAssistance(3, 0.75f, false, 1), activeMs = null), attemptNumber = 2),
        )
        val reports = listOf(ListeningSelfReport("req1", "b", "s1", setOf(ListeningDifficultyReason.SOUND_RECOGNITION, ListeningDifficultyReason.MEMORY), Instant.EPOCH))
        val sum = ListeningSessionSummary.of(s, attempts, reports)
        assertEquals(4, sum.slotCount)
        assertEquals(2, sum.answered)
        assertEquals(1, sum.correct)
        assertEquals(1, sum.firstAttempts)
        assertEquals(1.0, sum.firstAttemptAccuracy!!, 0.0)
        assertEquals(0.5, sum.accuracy!!, 0.0)
        assertEquals(1, sum.skipped)
        assertEquals(1, sum.unavailable)
        assertEquals(1, sum.transcriptShown)
        assertEquals(1, sum.hintsUsed)
        assertEquals(1, sum.replayed)
        assertEquals(1, sum.slowed)
        assertEquals("activeMs, else the response time", 40_000L + 4_000L, sum.practiceMs)
        assertEquals(mapOf(ListeningDifficultyReason.SOUND_RECOGNITION to 1, ListeningDifficultyReason.MEMORY to 1), sum.reasonCounts)
    }

    @Test
    fun summary_ofAnEmptySession_hasNoAccuracy() {
        val sum = ListeningSessionSummary.of(session(states = listOf(ListeningSlotState.PENDING)), emptyList(), emptyList())
        assertNull(sum.accuracy)
        assertNull(sum.firstAttemptAccuracy)
        assertEquals(1, sum.skipped)
        assertEquals(0L, sum.practiceMs)
    }

    @Test
    fun summaryViewModel_listsTheAnswers_andHandlesAMissingSession() {
        store.sessions["s1"] = session(states = listOf(ListeningSlotState.ANSWERED, ListeningSlotState.ANSWERED))
        store.attempts += ListeningAttempt(answer("req1", "s1", 1, lessonId = "b"), 1)
        store.attempts += ListeningAttempt(answer("req0", "s1", 0, correct = true, assistance = ListeningAssistance(1, 1f, true, 0)), 1)
        val vm = create("sum") { ListeningSessionSummaryViewModel("s1", store, store, store) }
        val data = (vm.state.value as UiState.Success).data
        assertEquals(listOf("req0", "req1"), data.answers.map { it.requestId })
        assertEquals("Bài a", data.answers[0].title)
        assertTrue(data.answers[0].helped)
        assertEquals(2, data.summary.answered)
        assertEquals(UiState.NotFound, create("none") { ListeningSessionSummaryViewModel("nope", store, store, store) }.state.value)
    }

    @Test
    fun summaryViewModel_saysWhenTheSessionWasLeftUnfinished() {
        store.sessions["s2"] = session("s2", listOf(ListeningSlotState.ANSWERED, ListeningSlotState.PENDING)).copy(status = ListeningSessionStatus.PAUSED)
        store.attempts += ListeningAttempt(answer("q0", "s2", 0), 1)
        val data = (create("unfinished") { ListeningSessionSummaryViewModel("s2", store, store, store) }.state.value as UiState.Success).data
        assertFalse(data.completed)
        assertEquals(1, data.summary.answered)
        assertEquals(2, data.summary.slotCount)
        // Results by type: counts of what was answered, nothing more.
        assertEquals(listOf(Triple(ListeningQuestionType.TASK_BASED, 0, 1)), data.byType)
    }

    @Test
    fun summaryViewModel_nextStep_isTheFirstItemOfTodaysStoredPlanNotDoneYet_andNoneWithoutAPlan() {
        val clock = java.time.Clock.fixed(Instant.parse("2026-12-11T03:00:00Z"), java.time.ZoneOffset.UTC)
        store.sessions["s1"] = session(states = listOf(ListeningSlotState.ANSWERED))
        store.attempts += ListeningAttempt(answer("req0", "s1", 0), 1)
        assertNull((create("noplan") { ListeningSessionSummaryViewModel("s1", store, store, store, clock) }.state.value as UiState.Success).data.next)

        val block = com.n3sensei.app.domain.listening.recommend.PlanBlock.entries.first()
        val doneItem = com.n3sensei.app.domain.listening.recommend.PlanItem(block, com.n3sensei.app.domain.listening.recommend.PracticeItem(com.n3sensei.app.domain.listening.recommend.PracticeKind.LESSON, "a", exam = true), 3, emptyList())
        val nextItem = com.n3sensei.app.domain.listening.recommend.PlanItem(block, com.n3sensei.app.domain.listening.recommend.PracticeItem(com.n3sensei.app.domain.listening.recommend.PracticeKind.LESSON, "b", exam = true), 3, emptyList())
        // Lesson "a" was answered (EXAM mode) after the plan was made: done; "b" is next.
        store.plans[java.time.LocalDate.of(2026, 12, 11)] = com.n3sensei.app.domain.listening.recommend.DailyListeningPlan(
            java.time.LocalDate.of(2026, 12, 11), 10, listOf(doneItem, nextItem), emptyList(), "rec-1", 0, Instant.parse("2026-12-10T00:00:00Z"),
        )
        val data = (create("plan") { ListeningSessionSummaryViewModel("s1", store, store, store, clock) }.state.value as UiState.Success).data
        assertEquals("b", data.next?.item?.lessonId)
        assertEquals(mapOf("b" to "Bài b"), data.titles)
        assertEquals("the stored plan is read, not made again", 0, store.planSaves)
    }

    // ---- Answer review screen ----

    @Test
    fun answerReview_offersTheSessionsNextAnswer_byPosition() {
        store.attempts += ListeningAttempt(answer("n1", "s9", 1, lessonId = "b"), 1)
        store.attempts += ListeningAttempt(answer("n0", "s9", 0), 1)
        store.attempts += ListeningAttempt(answer("alone"), 1)
        assertEquals("n1", (reviewVm("n0").ui.value as AnswerReviewScreenUi.Ready).nextRequestId)
        assertNull((reviewVm("n1").ui.value as AnswerReviewScreenUi.Ready).nextRequestId)
        assertNull((reviewVm("alone").ui.value as AnswerReviewScreenUi.Ready).nextRequestId)
    }

    private fun reviewVm(requestId: String, key: String = requestId) = create(key) {
        ListeningAnswerReviewViewModel(requestId, store, store, { RecordingPlayer().also { players += it } }, dictionary, myWords, store)
    }

    @Test
    fun answerReview_showsTheStoredAnswer_andReplaysTheWholeQuestionLinesAndChunks() {
        store.attempts += ListeningAttempt(answer("r1", option = "3"), 1)
        val vm = reviewVm("r1")
        val ready = vm.ui.value as AnswerReviewScreenUi.Ready
        assertEquals("3", ready.review.selectedOptionId)
        assertEquals(false, ready.review.correct)
        assertFalse(ready.review.contentChanged)
        assertTrue(ready.review.hasChunkAudio)
        assertEquals("v-nanji", ready.review.extras.vocabulary.first { it.text == "何時" }.vocabularyId)

        // Whole question, in the type's order (question, dialogue, question).
        vm.playLesson()
        assertEquals(listOf("q", "d", "q"), player.queue.filterNot { it.isSilence }.map { it.id.take(1) })
        assertTrue((vm.ui.value as AnswerReviewScreenUi.Ready).review.lessonPlaying)

        // One line.
        vm.playSegment("u1")
        assertEquals(listOf(3_500L to 6_000L), player.queue.map { it.startMs to it.endMs })
        assertEquals("u1", (vm.ui.value as AnswerReviewScreenUi.Ready).review.playingClipId)

        // Chunk practice: each chunk with audio, then a pause to repeat it.
        vm.practiceChunks()
        assertEquals(listOf("c0-0", "c0-0-repeat"), player.queue.map { it.id })
        assertTrue(player.queue[1].isSilence)
        val r = (vm.ui.value as AnswerReviewScreenUi.Ready).review
        assertTrue(r.chunkPracticeOn)
        assertEquals("c0-0", r.playingClipId)

        vm.setSpeed(PlaybackSpeed.X0_75)
        assertEquals(PlaybackSpeed.X0_75, player.speed)

        vm.toggleReason(ListeningDifficultyReason.LONG_SENTENCE)
        assertEquals(setOf(ListeningDifficultyReason.LONG_SENTENCE), store.reports.getValue("r1").reasons)

        vmStore.clear()
        assertTrue(player.released)
    }

    @Test
    fun answerReview_ofAChangedLesson_saysSo_andAMissingOneIsNotFound() {
        store.attempts += ListeningAttempt(answer("old", hash = "earlier"), 1)
        assertTrue((reviewVm("old").ui.value as AnswerReviewScreenUi.Ready).review.contentChanged)
        assertEquals(AnswerReviewScreenUi.NotFound, reviewVm("missing").ui.value)
        store.attempts += ListeningAttempt(answer("gone", lessonId = "removed"), 1)
        assertEquals(AnswerReviewScreenUi.NotFound, reviewVm("gone").ui.value)
    }

    // ---- In the session ----

    @Test
    fun session_reviewPhase_loadsExtras_storesReasonsAndTheForegroundTime_andEndsWithItsId() {
        var now = 0L
        val vm = create("session") {
            ListeningSessionViewModel(
                store, store, { RecordingPlayer().also { players += it } }, Clock.fixed(Instant.parse("2026-12-11T00:00:00Z"), ZoneOffset.UTC), SavedStateHandle(),
                type = null, lessonId = "a", setup = SessionSetup(), resume = false, now = { now },
                dictionary = dictionary, userContent = myWords, selfReports = store,
            )
        }
        vm.play()
        now += 20_000
        vm.onBackground()
        now += 600_000 // in another app: not practice time
        vm.onForeground()
        vm.play()
        now += 5_000
        player.finish()
        now += 3_000
        vm.select("1")
        vm.submit()
        val active = vm.ui.value as ListeningSessionUi.Active
        assertEquals(SessionPhase.REVIEW, active.machine.phase)
        val stored = store.attempts.single()
        assertEquals(28_000L, stored.answer.activeMs)
        assertEquals("v-nanji", active.extras.vocabulary.first { it.text == "何時" }.vocabularyId)
        assertTrue(active.review().canReport)

        vm.toggleReason(ListeningDifficultyReason.GRAMMAR)
        assertEquals(setOf(ListeningDifficultyReason.GRAMMAR), store.reports.getValue(stored.requestId).reasons)

        vm.practiceChunks()
        assertEquals("c0-0", player.queue.first().id)
        assertTrue((vm.ui.value as ListeningSessionUi.Active).review().chunkPracticeOn)

        vm.next()
        val done = vm.ui.value as ListeningSessionUi.Completed
        assertEquals(stored.answer.sessionId, done.sessionId)
    }
}
