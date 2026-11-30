package com.n3sensei.app.feature.reviewsession

import com.n3sensei.app.core.ui.state.UiState
import com.n3sensei.app.domain.forecast.ReviewSessionRepository
import com.n3sensei.app.domain.forecast.ReviewSessionSummary
import com.n3sensei.app.domain.model.ItemRef
import com.n3sensei.app.domain.model.ItemType
import com.n3sensei.app.domain.model.ReviewRating
import com.n3sensei.app.domain.model.UserPreferences
import com.n3sensei.app.domain.session.AnswerOrigin
import com.n3sensei.app.domain.session.NewSession
import com.n3sensei.app.domain.session.SessionManifest
import com.n3sensei.app.domain.session.SessionSlot
import com.n3sensei.app.domain.session.SessionStatus
import com.n3sensei.app.domain.session.SlotOutcome
import com.n3sensei.app.domain.srs.ReviewLadder
import com.n3sensei.app.domain.srs.ReviewScope
import com.n3sensei.app.domain.srs.ReviewSettings
import com.n3sensei.app.domain.srs.SubmitReviewUseCase
import com.n3sensei.app.domain.srs.IntervalUnit
import com.n3sensei.app.domain.srs.ReviewInterval
import com.n3sensei.app.testing.FakeContentRepository
import com.n3sensei.app.testing.FakeProgressRepository
import com.n3sensei.app.testing.FakeUserPreferencesRepository
import com.n3sensei.app.testing.MainDispatcherRule
import com.n3sensei.app.testing.MutableClock
import com.n3sensei.app.testing.TestContent
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.time.Instant

/** Stored-queue behaviour of [ReviewSessionViewModel] (Room v19 semantics, in memory). */
class ReviewSessionResumeTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    /** Keeps manifests like Room does: one frozen queue per session, slot outcomes set once. */
    private class QueueingSessions(private val progress: FakeProgressRepository) : ReviewSessionRepository {
        val manifests = linkedMapOf<String, SessionManifest>()
        override suspend fun start(id: String, planned: Int, at: Instant) = Unit
        override suspend fun updateAnswered(id: String, answered: Int, at: Instant) = Unit
        override suspend fun finish(id: String, at: Instant) = Unit
        override fun observeRecent(limit: Int): Flow<List<ReviewSessionSummary>> = flowOf(emptyList())

        override suspend fun startWithQueue(session: NewSession): Boolean {
            manifests[session.id] = SessionManifest(session.id, session.scopeKey, session.startedAt, session.ladder, session.timeZone,
                session.slots.mapIndexed { i, s -> SessionSlot(i, session.slotIds[i], s.requestId, s.item, s.reason) })
            return true
        }

        override suspend fun findResumable(scopeKey: String) = manifests.values.lastOrNull { it.scopeKey == scopeKey && it.status == SessionStatus.ACTIVE && it.resumable }
        override suspend fun manifest(id: String) = manifests[id]

        override suspend fun settleSlot(sessionId: String, position: Int, outcome: SlotOutcome, at: Instant): SessionManifest? {
            val m = manifests[sessionId] ?: return null
            val slots = m.slots.map { slot ->
                when {
                    slot.position != position || slot.outcome != SlotOutcome.PENDING -> slot
                    // Like Room: ANSWERED only when the record with the slot's request ID exists.
                    outcome == SlotOutcome.ANSWERED && progress.records.none { it.requestId == slot.requestId } -> slot
                    else -> slot.copy(outcome = outcome, answerOrigin = if (outcome == SlotOutcome.ANSWERED) AnswerOrigin.ANDROID else null)
                }
            }
            val done = slots.none { it.outcome == SlotOutcome.PENDING }
            return m.copy(slots = slots, status = if (done) SessionStatus.COMPLETED else m.status).also { manifests[sessionId] = it }
        }

        override suspend fun pause(id: String, at: Instant) { manifests[id]?.let { manifests[id] = it.copy(status = SessionStatus.PAUSED) } }
        override suspend fun resume(id: String, at: Instant) { manifests[id]?.let { manifests[id] = it.copy(status = SessionStatus.ACTIVE) } }

        /** What a pull of a Web answer does: record (with the slot's request ID) + slot ANSWERED by WEB. */
        fun webAnswers(sessionId: String, position: Int) {
            val m = manifests.getValue(sessionId)
            val slot = m.slots[position]
            kotlinx.coroutines.runBlocking { SubmitReviewUseCase(progress)(slot.item, slot.requestId, ReviewRating.GOOD, ReviewSettings(), Instant.EPOCH, java.time.ZoneOffset.UTC) }
            manifests[sessionId] = m.copy(slots = m.slots.map { if (it.position == position) it.copy(outcome = SlotOutcome.ANSWERED, answerOrigin = AnswerOrigin.WEB) else it })
        }
    }

    private val clock = MutableClock()
    private val content = FakeContentRepository().apply {
        vocabulary.value = (1..6).map { TestContent.vocabulary("v$it", "l1", "語$it") }
    }
    private val progress = FakeProgressRepository().apply { newItems = (1..6).map { ItemRef(ItemType.VOCABULARY, "v$it") } }
    private val prefs = FakeUserPreferencesRepository(UserPreferences(onboardingCompleted = true))
    private val sessions = QueueingSessions(progress)
    private var nextId = 0
    private var refreshed = mutableListOf<String>()

    private fun viewModel(resume: String? = null) = ReviewSessionViewModel(
        content, progress, prefs, SubmitReviewUseCase(progress), sessions, clock,
        newRequestId = { "id-${nextId++}" }, scope = ReviewScope.ALL, resumeSessionId = resume,
        refreshRemote = { refreshed += it },
    )

    private fun ReviewSessionViewModel.ui() = (state.value as UiState.Success).data
    private fun ReviewSessionViewModel.answer(rating: ReviewRating = ReviewRating.GOOD) { revealAnswer(); rate(rating) }

    @Test
    fun queueIsStoredBeforeTheFirstCard_withPositionsAndRequestIds() {
        val vm = viewModel()
        val ui = vm.ui()
        val stored = sessions.manifests.values.single()
        assertEquals(ui.sessionId, stored.id)
        assertEquals(ui.cards.map { it.ref }, stored.slots.map { it.item })
        assertEquals(ui.cards.map { it.requestId }, stored.slots.map { it.requestId })
        assertEquals((0 until 6).toList(), ui.cards.map { it.position })
        assertEquals("SCHEDULED:ALL", stored.scopeKey)
        assertEquals(ReviewLadder.DEFAULT.encode(), stored.ladder)
    }

    @Test
    fun reopeningTheScreen_continuesTheSameSessionAtItsFirstPendingCard() {
        val first = viewModel()
        repeat(2) { first.answer() }
        val id = first.ui().sessionId!!

        val reopened = viewModel() // app closed and reopened: same scope
        val ui = reopened.ui()
        assertEquals(id, ui.sessionId)
        assertTrue(ui.resumed)
        assertEquals(listOf("v3", "v4", "v5", "v6"), ui.cards.map { it.ref.id })
        assertEquals(sessions.manifests.getValue(id).slots.drop(2).map { it.requestId }, ui.cards.map { it.requestId })
        assertEquals(6, ui.sessionTotal)
        assertEquals(3, ui.displayNumber) // card 3 of 6
        assertEquals(1, sessions.manifests.size) // no new session
    }

    @Test
    fun aSlotAnsweredOnWeb_isNotAskedAgain_andNumberingFollowsTheWholeSession() {
        val first = viewModel()
        first.answer()
        val id = first.ui().sessionId!!
        sessions.webAnswers(id, 1)

        val ui = viewModel(resume = id).ui()
        assertEquals(listOf(id), refreshed)
        assertEquals("v3", ui.cards.first().ref.id)
        assertEquals(1, ui.answeredOnWeb)
        assertEquals(3, ui.displayNumber)
    }

    @Test
    fun slotAnsweredOnWebWhileOnScreen_isNotRecordedAgain() {
        val vm = viewModel()
        val id = vm.ui().sessionId!!
        sessions.webAnswers(id, 0) // pulled meanwhile
        vm.answer(ReviewRating.AGAIN)
        val ui = vm.ui()
        assertEquals(1, ui.answeredElsewhereNow)
        assertEquals(1, progress.records.count { it.requestId == sessions.manifests.getValue(id).slots[0].requestId })
        assertTrue(ui.ratings.isEmpty())
    }

    @Test
    fun completedSession_showsTheClosedNotice_insteadOfANewQueue() {
        val vm = viewModel()
        val id = vm.ui().sessionId!!
        repeat(6) { sessions.webAnswers(id, it) }
        sessions.manifests[id] = sessions.manifests.getValue(id).copy(status = SessionStatus.COMPLETED, remoteStatus = "completed")

        val reopened = viewModel(resume = id)
        assertEquals(UiState.Empty, reopened.state.value)
        val notice = assertNotNull(reopened.closed.value).let { reopened.closed.value!! }
        assertTrue(notice.completedOnWeb)
        assertEquals(6, notice.answeredOnWeb)
    }

    @Test
    fun aRemovedItem_staysInPlaceAsUnavailable_andIsNotAsked() {
        val first = viewModel()
        val id = first.ui().sessionId!!
        content.vocabulary.value = content.vocabulary.value.filterNot { it.id == "v2" }
        val ui = viewModel(resume = id).ui()
        assertEquals(listOf("v1", "v3", "v4", "v5", "v6"), ui.cards.map { it.ref.id })
        assertEquals(SlotOutcome.UNAVAILABLE, sessions.manifests.getValue(id).slots[1].outcome)
        assertEquals(1, ui.skippedMissing)
    }

    @Test
    fun theFrozenLadder_isUsedForAnswers_evenAfterSettingsChange() {
        val vm = viewModel()
        val id = vm.ui().sessionId!!
        // Settings change after the start; the stored session keeps its ladder.
        prefs.preferences.value = prefs.preferences.value.copy(reviewSettings = ReviewSettings(ladder = ReviewLadder.of(listOf(ReviewInterval(5, IntervalUnit.MINUTES), ReviewInterval(2, IntervalUnit.DAYS)))))
        val resumed = viewModel(resume = id)
        assertEquals(ReviewInterval(1, IntervalUnit.HOURS), resumed.ui().cards.first().hints[ReviewRating.GOOD])
        resumed.answer()
        assertEquals(1, progress.progress.getValue(ItemRef(ItemType.VOCABULARY, "v1")).stepIndex)
    }

    @Test
    fun answersSettleTheirSlot_andTheSessionCompletesWithTheLastOne() {
        val vm = viewModel()
        val id = vm.ui().sessionId!!
        repeat(6) { vm.answer() }
        val stored = sessions.manifests.getValue(id)
        assertTrue(stored.slots.all { it.outcome == SlotOutcome.ANSWERED })
        assertEquals(SessionStatus.COMPLETED, stored.status)
        assertNotNull(vm.ui().result)
        assertNull(kotlinx.coroutines.runBlocking { sessions.findResumable("SCHEDULED:ALL") })
        assertFalse(stored.resumable)
    }
}
