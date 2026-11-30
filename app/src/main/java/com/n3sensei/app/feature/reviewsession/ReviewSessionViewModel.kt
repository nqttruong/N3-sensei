package com.n3sensei.app.feature.reviewsession

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.n3sensei.app.core.ui.state.UiState
import com.n3sensei.app.domain.forecast.ReviewSessionRepository
import com.n3sensei.app.domain.model.ItemRef
import com.n3sensei.app.domain.model.ItemType
import com.n3sensei.app.domain.model.JlptLevel
import com.n3sensei.app.domain.model.LearningProgress
import com.n3sensei.app.domain.model.ReviewRating
import com.n3sensei.app.domain.model.SubmitOutcome
import com.n3sensei.app.domain.practice.PracticeItem
import com.n3sensei.app.domain.practice.PracticeResult
import com.n3sensei.app.domain.repository.ContentRepository
import com.n3sensei.app.domain.repository.ProgressRepository
import com.n3sensei.app.domain.repository.UserPreferencesRepository
import com.n3sensei.app.domain.session.NewSession
import com.n3sensei.app.domain.session.NewSessionSlot
import com.n3sensei.app.domain.session.SessionManifest
import com.n3sensei.app.domain.session.SessionSlot
import com.n3sensei.app.domain.session.SessionStatus
import com.n3sensei.app.domain.session.AnswerOrigin
import com.n3sensei.app.domain.session.SlotOutcome
import com.n3sensei.app.domain.session.SlotReason
import com.n3sensei.app.domain.session.key
import com.n3sensei.app.domain.srs.ReviewInterval
import com.n3sensei.app.domain.srs.ReviewLadder
import com.n3sensei.app.domain.srs.ReviewMode
import com.n3sensei.app.domain.srs.ReviewQueuePlanner
import com.n3sensei.app.domain.srs.ReviewScope
import com.n3sensei.app.domain.srs.ReviewSettings
import com.n3sensei.app.domain.srs.ReviewTime
import com.n3sensei.app.domain.srs.SpacedRepetitionScheduler
import com.n3sensei.app.domain.srs.SubmitReviewUseCase
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.util.UUID

/** One card of the session. [requestId] is fixed per card, so a retry cannot double-record. */
data class SessionCard(
    val ref: ItemRef,
    val item: PracticeItem,
    val progress: LearningProgress?,
    val requestId: String,
    /** Interval each answer would give, for the button labels. */
    val hints: Map<ReviewRating, ReviewInterval>,
    /** Why this card is in the session, shown above the card. */
    val reason: CardReason,
    /** Frozen queue position (0-based) when the session has a stored queue; null otherwise. */
    val position: Int? = null,
)

/** Why a card is in today's session. */
sealed interface CardReason {
    /** Never answered; part of today's new-item limit. */
    data object New : CardReason

    /**
     * Its stored due time has passed.
     *
     * @param step 1-based ladder step, of [steps].
     * @param overdue due before local midnight today.
     */
    data class Due(val dueAt: Instant, val step: Int, val steps: Int, val lapses: Int, val overdue: Boolean) : CardReason

    /** Asked again because its last answer was "Quên" (it may not be due yet). */
    data class Forgotten(val lapses: Int) : CardReason

    companion object {
        fun of(progress: LearningProgress?, steps: Int, startOfToday: Instant): CardReason {
            val due = progress?.dueAt ?: return New
            return Due(due, minOf(progress.stepIndex, steps - 1) + 1, steps, progress.lapseCount, due.isBefore(startOfToday))
        }
    }
}

data class ReviewSessionUiState(
    val cards: List<SessionCard>,
    val index: Int = 0,
    val isAnswerRevealed: Boolean = false,
    /** True while an answer is being written; further taps are ignored. */
    val isSubmitting: Boolean = false,
    val saveFailed: Boolean = false,
    val ratings: List<ReviewRating> = emptyList(),
    /** Due or new items that no longer exist in the content. */
    val skippedMissing: Int = 0,
    /** Cards not saved because their type reached today's new-item limit meanwhile (another session). */
    val skippedLimit: Int = 0,
    val result: PracticeResult? = null,
    /** Stored session, when its queue could be saved (resumable after the app is closed). */
    val sessionId: String? = null,
    /** Slots of the whole session and those already settled before this screen opened. */
    val sessionTotal: Int = cards.size,
    val settledBefore: Int = 0,
    /** This screen continues a session started earlier (on this device). */
    val resumed: Boolean = false,
    /** Answers given on JLPT AI Review Web in this session (never asked again here). */
    val answeredOnWeb: Int = 0,
    /** Cards answered on Web while this screen was open: their local answer was not recorded. */
    val answeredElsewhereNow: Int = 0,
    /** Slots another device answered differently; the local answers are kept. */
    val conflicts: Int = 0,
    /** JLPT level of the session's queue, frozen at its start; null: a session from before levels. */
    val sessionLevel: String? = null,
) {
    val current: SessionCard? get() = cards.getOrNull(index)

    /** 1-based number of the current card in the whole session (N of [sessionTotal]). */
    val displayNumber: Int get() = (settledBefore + index + 1).coerceAtMost(sessionTotal)
}

/** Shown instead of cards when a stored session cannot be continued here. */
data class SessionClosedNotice(val completedOnWeb: Boolean, val answeredOnWeb: Int, val total: Int)

/**
 * Scheduled review session over [scope]: one type or all three, due and new items, due only, or
 * the items last forgotten. The queue is built once at the start, within today's limits (due items
 * first, then each type's new items), and stored with its positions and request IDs before the
 * first card (Room v19), so reopening the screen continues the same session at its first pending
 * slot. Every answer is saved immediately through [SubmitReviewUseCase], on the item's own schedule,
 * with the ladder and zone frozen at the session's start.
 */
class ReviewSessionViewModel(
    private val contentRepository: ContentRepository,
    private val progressRepository: ProgressRepository,
    private val preferencesRepository: UserPreferencesRepository,
    private val submitReview: SubmitReviewUseCase,
    private val sessions: ReviewSessionRepository,
    private val clock: Clock,
    private val newRequestId: () -> String = { UUID.randomUUID().toString() },
    val scope: ReviewScope = ReviewScope.ALL,
    /** Continue this stored session instead of the scope's latest one. */
    private val resumeSessionId: String? = null,
    /** Best-effort pull of Web answers before a synced session is shown (no-op offline). */
    private val refreshRemote: suspend (sessionId: String) -> Unit = {},
) : ViewModel() {

    private val _state = MutableStateFlow<UiState<ReviewSessionUiState>>(UiState.Loading)
    val state: StateFlow<UiState<ReviewSessionUiState>> = _state.asStateFlow()

    private var settings = ReviewSettings()
    /** [scope] with its level resolved (the route's, or the level shown in the app). */
    private var activeScope = scope

    /**
     * Key the session is stored under. An N3 session keeps the key it had before levels existed
     * (`SCHEDULED:ALL`), so sessions already in progress are continued; other levels add theirs.
     */
    private val storedScopeKey: String
        get() = (if (activeScope.level == JlptLevel.DEFAULT) activeScope.copy(level = null) else activeScope).key
    private var sessionId: String? = null
    private var startedAt = clock.instant()
    /** Zone of the stored session (answers use the zone frozen at its start). */
    private var sessionZone: ZoneId = clock.zone

    private val _closed = MutableStateFlow<SessionClosedNotice?>(null)
    /** Non-null when the requested stored session was completed (e.g. on Web) and has nothing left. */
    val closed: StateFlow<SessionClosedNotice?> = _closed.asStateFlow()

    init {
        load()
    }

    fun load() {
        viewModelScope.launch {
            _state.value = UiState.Loading
            _state.value = try {
                buildSession()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                UiState.Error(e)
            }
        }
    }

    private suspend fun buildSession(): UiState<ReviewSessionUiState> {
        val prefs = preferencesRepository.preferences.first()
        settings = prefs.reviewSettings
        // No level in the route (e.g. started from Trang chủ): the level shown in the app.
        activeScope = scope.copy(level = scope.level ?: prefs.studyLevel)
        val now = clock.instant()
        val zone = clock.zone
        startedAt = now
        sessionZone = zone
        // A stored session of this scope (or the one asked for) is continued, never rebuilt.
        val stored = recordSafelyOrNull {
            resumeSessionId?.let { id -> sessions.prepareResume(id) } ?: sessions.findResumable(storedScopeKey)
        }
        if (stored != null) return restore(stored, now)
        val overview = progressRepository
            .observeReviewOverview(now, ReviewTime.startOfDay(now, zone), ReviewTime.startOfNextDay(now, zone))
            .first()
        val limits = settings.limits
        val reviews = ReviewQueuePlanner.remainingReviews(limits, overview.today)
        val type = scope.type
        // Due (or last forgotten) items: one type's own queue, or all types in their usual
        // order (oldest due first), within today's review allowance.
        val asked = when {
            reviews == 0 -> emptyList()
            scope.mode == ReviewMode.FORGOTTEN && type == null -> progressRepository.getForgottenItems(reviews, activeScope.level)
            scope.mode == ReviewMode.FORGOTTEN -> progressRepository.getForgottenItemsOfType(type!!, reviews, activeScope.level)
            type == null -> progressRepository.getDueItems(now, reviews, activeScope.level)
            else -> progressRepository.getDueItemsOfType(now, type, reviews, activeScope.level)
        }
        // New items: each type up to its own allowance left today, in its own course order;
        // one type's allowance never moves to another.
        val newItems = if (scope.mode != ReviewMode.SCHEDULED) {
            emptyList()
        } else {
            ItemType.entries.filter(scope::includes).flatMap { t ->
                val left = ReviewQueuePlanner.remainingNew(limits, overview.today, t)
                if (left == 0) emptyList() else progressRepository.getNewItemsOfType(t, left, activeScope.level)
            }
        }
        val queue = ReviewQueuePlanner.plan(asked, newItems, limits, overview.today)

        val scheduler = SpacedRepetitionScheduler(settings.ladder)
        var missing = 0
        val built = queue.mapNotNull { ref ->
            val item = contentRepository.getPracticeItem(ref) ?: run { missing++; return@mapNotNull null }
            val progress = progressRepository.getProgress(ref)
            SessionCard(
                ref, item, progress, newRequestId(),
                hints = ReviewRating.entries.associateWith { scheduler.preview(progress, it) },
                reason = if (scope.mode == ReviewMode.FORGOTTEN) {
                    CardReason.Forgotten(progress?.lapseCount ?: 0)
                } else {
                    CardReason.of(progress, settings.ladder.size, ReviewTime.startOfDay(now, zone))
                },
            )
        }
        if (built.isEmpty()) return UiState.Empty
        // The queue, its positions and request IDs are stored before the first card is shown, so
        // the session survives the app being closed. If Room cannot store it, the review still
        // works but is not resumable (history row only, as before).
        val id = newRequestId()
        val newSession = NewSession(
            id = id, scopeKey = storedScopeKey, startedAt = now, ladder = settings.ladder.encode(), timeZone = zone.id,
            slots = built.map { NewSessionSlot(it.ref, it.reason.toSlotReason(), it.requestId) },
            slotIds = built.map { newRequestId() },
            jlptLevel = activeScope.level?.code,
        )
        var queued = false
        sessionId = if (recordSafely { queued = sessions.startWithQueue(newSession) }) id else null
        val cards = if (queued) built.mapIndexed { i, card -> card.copy(position = i) } else built
        return UiState.Success(
            ReviewSessionUiState(cards, skippedMissing = missing, sessionId = sessionId.takeIf { queued }, sessionLevel = activeScope.level?.code),
        )
    }

    /** Cards of the stored session's pending slots, in their frozen order, with their own request IDs. */
    private suspend fun restore(stored: SessionManifest, now: Instant): UiState<ReviewSessionUiState> {
        recordSafely { refreshRemote(stored.id) }
        var session = recordSafelyOrNull { sessions.manifest(stored.id) } ?: stored
        sessionId = session.id
        startedAt = now
        // The session keeps the level it was built for, whatever level the app shows now.
        activeScope = scope.copy(level = session.jlptLevel?.let(JlptLevel::fromCode))
        sessionZone = runCatching { ZoneId.of(session.timeZone) }.getOrDefault(clock.zone)
        ReviewLadder.decodeOrNull(session.ladder)?.let { settings = settings.copy(ladder = it) }
        if (session.status == SessionStatus.PAUSED) {
            recordSafely { sessions.resume(session.id, now) }
        }
        val scheduler = SpacedRepetitionScheduler(settings.ladder)
        val cards = mutableListOf<SessionCard>()
        var missing = 0
        for (slot in session.pending) {
            val item = contentRepository.getPracticeItem(slot.item)
            if (item == null) {
                // Removed content keeps its position, marked unavailable, and is not asked.
                missing++
                recordSafely { sessions.settleSlot(session.id, slot.position, SlotOutcome.UNAVAILABLE, now) }
                continue
            }
            val progress = progressRepository.getProgress(slot.item)
            cards += SessionCard(
                slot.item, item, progress, slot.requestId,
                hints = ReviewRating.entries.associateWith { scheduler.preview(progress, it) },
                reason = slot.cardReason(progress, settings.ladder.size, ReviewTime.startOfDay(now, sessionZone)),
                position = slot.position,
            )
        }
        if (missing > 0) session = recordSafelyOrNull { sessions.manifest(session.id) } ?: session
        if (cards.isEmpty()) {
            _closed.value = SessionClosedNotice(session.completedOnWeb || session.remoteStatus == "completed", session.answeredOnWeb, session.total)
            return UiState.Empty
        }
        return UiState.Success(
            ReviewSessionUiState(
                cards, skippedMissing = missing, sessionId = session.id, sessionTotal = session.total,
                settledBefore = session.total - cards.size, resumed = true,
                answeredOnWeb = session.answeredOnWeb, conflicts = session.conflicts, sessionLevel = session.jlptLevel,
            ),
        )
    }

    fun revealAnswer() = _state.update { s ->
        if (s is UiState.Success && s.data.result == null) UiState.Success(s.data.copy(isAnswerRevealed = true)) else s
    }

    fun rate(rating: ReviewRating) {
        val ui = (_state.value as? UiState.Success)?.data ?: return
        val card = ui.current ?: return
        if (!ui.isAnswerRevealed || ui.isSubmitting || ui.result != null) return
        _state.value = UiState.Success(ui.copy(isSubmitting = true, saveFailed = false))

        viewModelScope.launch {
            try {
                // APPLIED or DUPLICATE: either way this answer is stored exactly once.
                // NEW_LIMIT_REACHED: another session introduced this type's last new item of
                // today in the meantime; nothing was saved, the card is left for another day.
                val now = clock.instant()
                val outcome = submitReview(card.ref, card.requestId, rating, settings, now, sessionZone)
                val updated = settleSlot(card, outcome, now)
                // DUPLICATE on a slot Web answered meanwhile: the Web answer stands, this one was not recorded.
                val elsewhere = outcome == SubmitOutcome.DUPLICATE && card.position != null &&
                    updated?.slots?.getOrNull(card.position)?.answerOrigin == AnswerOrigin.WEB
                advance(rating.takeIf { outcome != SubmitOutcome.NEW_LIMIT_REACHED && !elsewhere }, elsewhere)
                recordSessionProgress(updated)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { s -> if (s is UiState.Success) UiState.Success(s.data.copy(isSubmitting = false, saveFailed = true)) else s }
            }
        }
    }

    /** Stored slot: ANSWERED (the record exists) or SKIPPED_LIMIT; null without a stored queue. */
    private suspend fun settleSlot(card: SessionCard, outcome: SubmitOutcome, now: Instant): SessionManifest? {
        val id = sessionId ?: return null
        val position = card.position ?: return null
        val slotOutcome = if (outcome == SubmitOutcome.NEW_LIMIT_REACHED) SlotOutcome.SKIPPED_LIMIT else SlotOutcome.ANSWERED
        return recordSafelyOrNull { sessions.settleSlot(id, position, slotOutcome, now) }
    }

    private suspend fun recordSessionProgress(stored: SessionManifest?) {
        val id = sessionId ?: return
        if (stored != null) return // counters and completion follow the stored slots
        val ui = (_state.value as? UiState.Success)?.data ?: return
        val now = clock.instant()
        recordSafely {
            sessions.updateAnswered(id, ui.index, now)
            if (ui.result != null) sessions.finish(id, now)
        }
    }

    /** Leaves the session for later; its queue stays stored (Review screen: "Tiếp tục"). */
    fun pauseSession() {
        val id = (_state.value as? UiState.Success)?.data?.sessionId ?: return
        viewModelScope.launch { recordSafely { sessions.pause(id, clock.instant()) } }
    }

    private suspend fun <T> recordSafelyOrNull(block: suspend () -> T?): T? =
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }

    /** Session history is secondary: a failure here must not block the review itself. */
    private suspend fun recordSafely(block: suspend () -> Unit): Boolean =
        try {
            block()
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            false
        }

    /** Next card; [rating] null when the card was not saved (its type's new-item limit was reached). */
    private fun advance(rating: ReviewRating?, answeredElsewhere: Boolean = false) = _state.update { s ->
        if (s !is UiState.Success) return@update s
        val ui = s.data
        val ratings = ui.ratings + listOfNotNull(rating)
        val skipped = ui.skippedLimit + if (rating == null && !answeredElsewhere) 1 else 0
        val elsewhere = ui.answeredElsewhereNow + if (answeredElsewhere) 1 else 0
        val next = ui.index + 1
        val result = if (next >= ui.cards.size) {
            PracticeResult(
                total = ui.cards.size - skipped - elsewhere,
                again = ratings.count { it == ReviewRating.AGAIN },
                hard = ratings.count { it == ReviewRating.HARD },
                good = ratings.count { it == ReviewRating.GOOD },
                easy = ratings.count { it == ReviewRating.EASY },
                durationSeconds = Duration.between(startedAt, clock.instant()).seconds.coerceAtLeast(0),
            )
        } else {
            null
        }
        UiState.Success(ui.copy(index = next, isAnswerRevealed = false, isSubmitting = false, ratings = ratings, result = result, skippedLimit = skipped, answeredElsewhereNow = elsewhere))
    }
}

private fun CardReason.toSlotReason(): SlotReason = when (this) {
    CardReason.New -> SlotReason.NEW
    is CardReason.Due -> SlotReason.DUE
    is CardReason.Forgotten -> SlotReason.FORGOTTEN
}

/** Reason shown for a stored slot: why it entered the queue, with the item's current schedule. */
private fun SessionSlot.cardReason(progress: LearningProgress?, steps: Int, startOfToday: Instant): CardReason = when (reason) {
    SlotReason.FORGOTTEN -> CardReason.Forgotten(progress?.lapseCount ?: 0)
    SlotReason.NEW -> if (progress == null) CardReason.New else CardReason.of(progress, steps, startOfToday)
    SlotReason.DUE -> CardReason.of(progress, steps, startOfToday)
}
