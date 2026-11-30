package com.n3sensei.app.feature.reviewsession

import com.n3sensei.app.core.ui.state.UiState
import com.n3sensei.app.domain.forecast.ReviewSessionRepository
import com.n3sensei.app.domain.forecast.ReviewSessionSummary
import com.n3sensei.app.domain.model.ItemRef
import com.n3sensei.app.domain.model.ItemType
import com.n3sensei.app.domain.model.JlptLevel
import com.n3sensei.app.domain.model.ReviewRating
import com.n3sensei.app.domain.model.UserPreferences
import com.n3sensei.app.domain.session.AnswerOrigin
import com.n3sensei.app.domain.session.NewSession
import com.n3sensei.app.domain.session.SessionManifest
import com.n3sensei.app.domain.session.SessionSlot
import com.n3sensei.app.domain.session.SessionStatus
import com.n3sensei.app.domain.session.SlotOutcome
import com.n3sensei.app.domain.srs.ReviewScope
import com.n3sensei.app.domain.srs.SubmitReviewUseCase
import com.n3sensei.app.testing.FakeContentRepository
import com.n3sensei.app.testing.FakeProgressRepository
import com.n3sensei.app.testing.FakeUserPreferencesRepository
import com.n3sensei.app.testing.MainDispatcherRule
import com.n3sensei.app.testing.MutableClock
import com.n3sensei.app.testing.TestContent
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.time.Instant
import java.time.ZoneId

/**
 * Review sessions with several JLPT levels: a session keeps the level it was built for, a level
 * switch never touches a queue in progress, N3 and N2 sessions live side by side, and a resumed
 * session answers with its own level, ladder and time zone.
 */
class MultiLevelSessionTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    /** Room semantics in memory, including the level stored with each session (v20). */
    private class Sessions(private val progress: FakeProgressRepository) : ReviewSessionRepository {
        val manifests = linkedMapOf<String, SessionManifest>()
        override suspend fun start(id: String, planned: Int, at: Instant) = Unit
        override suspend fun updateAnswered(id: String, answered: Int, at: Instant) = Unit
        override suspend fun finish(id: String, at: Instant) = Unit
        override fun observeRecent(limit: Int): Flow<List<ReviewSessionSummary>> = flowOf(emptyList())

        override suspend fun startWithQueue(session: NewSession): Boolean {
            manifests[session.id] = SessionManifest(
                session.id, session.scopeKey, session.startedAt, session.ladder, session.timeZone,
                session.slots.mapIndexed { i, s -> SessionSlot(i, session.slotIds[i], s.requestId, s.item, s.reason) },
                jlptLevel = session.jlptLevel,
            )
            return true
        }

        override suspend fun findResumable(scopeKey: String) =
            manifests.values.lastOrNull { it.scopeKey == scopeKey && it.status == SessionStatus.ACTIVE && it.resumable }

        override suspend fun manifest(id: String) = manifests[id]

        override suspend fun settleSlot(sessionId: String, position: Int, outcome: SlotOutcome, at: Instant): SessionManifest? {
            val m = manifests[sessionId] ?: return null
            val slots = m.slots.map { slot ->
                when {
                    slot.position != position || slot.outcome != SlotOutcome.PENDING -> slot
                    outcome == SlotOutcome.ANSWERED && progress.records.none { it.requestId == slot.requestId } -> slot
                    else -> slot.copy(outcome = outcome, answerOrigin = if (outcome == SlotOutcome.ANSWERED) AnswerOrigin.ANDROID else null)
                }
            }
            val done = slots.none { it.outcome == SlotOutcome.PENDING }
            return m.copy(slots = slots, status = if (done) SessionStatus.COMPLETED else m.status).also { manifests[sessionId] = it }
        }
    }

    private val clock = MutableClock()
    private val n3 = (1..4).map { ItemRef(ItemType.VOCABULARY, "n3v-$it") }
    private val n2 = (1..4).map { ItemRef(ItemType.VOCABULARY, "n2v-$it") }
    private val content = FakeContentRepository().apply {
        vocabulary.value = (n3 + n2).map { TestContent.vocabulary(it.id, if (it.id.startsWith("n3")) "l-n3" else "l-n2", it.id) }
    }
    private val progress = FakeProgressRepository().apply {
        newItems = n3 + n2
        levelOf = n3.associateWith { JlptLevel.N3 } + n2.associateWith { JlptLevel.N2 }
    }
    private val prefs = FakeUserPreferencesRepository(UserPreferences(onboardingCompleted = true, studyLevel = JlptLevel.N3))
    private val sessions = Sessions(progress)
    private var nextId = 0

    private fun viewModel(resume: String? = null) = ReviewSessionViewModel(
        content, progress, prefs, SubmitReviewUseCase(progress), sessions, clock,
        newRequestId = { "id-${nextId++}" }, scope = ReviewScope.ALL, resumeSessionId = resume,
    )

    private fun study(level: JlptLevel) {
        prefs.preferences.value = prefs.preferences.value.copy(studyLevel = level)
    }

    private fun ReviewSessionViewModel.ui() = (state.value as UiState.Success).data
    private fun ReviewSessionViewModel.answer(rating: ReviewRating = ReviewRating.GOOD) { revealAnswer(); rate(rating) }

    @Test
    fun aSession_keepsItsLevelAndQueue_whenTheStudyLevelSwitchesMidSession() {
        study(JlptLevel.N2)
        val vm = viewModel()
        val queue = vm.ui().cards.map { it.ref }
        assertEquals(n2, queue)
        assertEquals("N2", vm.ui().sessionLevel)
        vm.answer()

        study(JlptLevel.N3) // switched on Trang chủ while the session screen stays open
        repeat(3) { vm.answer() }
        val stored = sessions.manifests.values.single()
        assertEquals(n2, stored.slots.map { it.item })
        assertEquals("N2", stored.jlptLevel)
        assertTrue(stored.slots.all { it.outcome == SlotOutcome.ANSWERED })
        assertTrue(progress.records.all { it.item in n2 })
    }

    @Test
    fun n3AndN2Sessions_liveSideBySide_andEachResumesInItsOwnLevel() {
        val first = viewModel()
        first.answer()
        val n3Session = first.ui().sessionId!!

        study(JlptLevel.N2)
        val second = viewModel()
        val n2Session = second.ui().sessionId!!
        assertNotEquals(n3Session, n2Session) // a new N2 session, the N3 one untouched
        assertEquals(n2, second.ui().cards.map { it.ref })
        second.answer()

        study(JlptLevel.N3)
        val backToN3 = viewModel() // app reopened at N3
        assertEquals(n3Session, backToN3.ui().sessionId)
        assertTrue(backToN3.ui().resumed)
        assertEquals(n3.drop(1), backToN3.ui().cards.map { it.ref })

        study(JlptLevel.N2)
        val backToN2 = viewModel()
        assertEquals(n2Session, backToN2.ui().sessionId)
        assertEquals(n2.drop(1), backToN2.ui().cards.map { it.ref })
        // Keys: N3 keeps the key from before levels, N2 has its own.
        assertEquals("SCHEDULED:ALL", sessions.manifests.getValue(n3Session).scopeKey)
        assertEquals("SCHEDULED:ALL:N2", sessions.manifests.getValue(n2Session).scopeKey)
        assertEquals(2, sessions.manifests.size)
    }

    @Test
    fun resumingASessionById_restoresItsLevel_notTheLevelShownNow() {
        val first = viewModel()
        first.answer()
        val id = first.ui().sessionId!!
        study(JlptLevel.N2)

        val resumed = viewModel(resume = id) // "Tiếp tục" on the card of that session
        assertEquals("N3", resumed.ui().sessionLevel)
        assertEquals(n3.drop(1), resumed.ui().cards.map { it.ref })
        assertEquals(sessions.manifests.getValue(id).slots.drop(1).map { it.requestId }, resumed.ui().cards.map { it.requestId })
        assertEquals(2, resumed.ui().displayNumber) // the same slot numbering
    }

    @Test
    fun aRepeatedAnswer_isRecordedOnce_andDoesNotMoveTheSchedule() {
        val vm = viewModel()
        val card = vm.ui().cards.first()
        vm.answer(ReviewRating.GOOD)
        val after = progress.progress.getValue(card.ref)

        val submit = SubmitReviewUseCase(progress)
        val again = kotlinx.coroutines.runBlocking {
            submit(card.ref, card.requestId, ReviewRating.EASY, com.n3sensei.app.domain.srs.ReviewSettings(), clock.instant(), clock.zone)
        }
        assertEquals(com.n3sensei.app.domain.model.SubmitOutcome.DUPLICATE, again)
        assertEquals(1, progress.records.count { it.requestId == card.requestId })
        assertEquals(after, progress.progress.getValue(card.ref))
    }

    @Test
    fun aResumedSession_schedulesInTheZoneFrozenAtItsStart_acrossADstChange() {
        clock.now = Instant.parse("2026-10-31T12:00:00Z")
        clock.currentZone = ZoneId.of("Asia/Tokyo")
        study(JlptLevel.N2)
        val id = viewModel().ui().sessionId!!
        assertEquals("Asia/Tokyo", sessions.manifests.getValue(id).timeZone)

        // The device moves to New York (DST ends there on 1 Nov); the session is resumed.
        clock.currentZone = ZoneId.of("America/New_York")
        clock.now = Instant.parse("2026-10-31T14:00:00Z")
        val resumed = viewModel(resume = id)
        resumed.answer(ReviewRating.EASY) // new item, Dễ: step 2 = 1 calendar day
        val due = progress.progress.getValue(n2.first()).dueAt
        // 1 day in Tokyo (no DST) = exactly 24 h; in New York it would have been 25 h.
        assertEquals(Instant.parse("2026-11-01T14:00:00Z"), due)
        assertEquals(Instant.parse("2026-10-31T14:00:00Z"), progress.records.single().reviewedAt)
    }
}
