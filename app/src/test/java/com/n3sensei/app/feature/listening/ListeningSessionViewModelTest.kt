package com.n3sensei.app.feature.listening

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewmodel.CreationExtras
import com.n3sensei.app.domain.listening.ListeningAnswer
import com.n3sensei.app.domain.listening.ListeningAttempt
import com.n3sensei.app.domain.listening.ListeningContentPack
import com.n3sensei.app.domain.listening.ListeningLesson
import com.n3sensei.app.domain.listening.ListeningLessonFilter
import com.n3sensei.app.domain.listening.ListeningLessonState
import com.n3sensei.app.domain.listening.ListeningLessonSummary
import com.n3sensei.app.domain.listening.ListeningMode
import com.n3sensei.app.domain.listening.ListeningQuestionType
import com.n3sensei.app.domain.listening.ListeningResultSummary
import com.n3sensei.app.domain.listening.ListeningSession
import com.n3sensei.app.domain.listening.ListeningSessionStatus
import com.n3sensei.app.domain.listening.ListeningSkillEstimate
import com.n3sensei.app.domain.listening.ListeningSkillProfile
import com.n3sensei.app.domain.listening.ListeningSlotState
import com.n3sensei.app.domain.listening.ListeningTally
import com.n3sensei.app.domain.listening.ListeningTestData
import com.n3sensei.app.domain.listening.PackStorage
import com.n3sensei.app.domain.listening.RecordListeningAttemptResult
import com.n3sensei.app.domain.listening.player.ListeningAudioPlayer
import com.n3sensei.app.domain.listening.player.PlaybackItem
import com.n3sensei.app.domain.listening.player.PlaybackSpeed
import com.n3sensei.app.domain.listening.player.PlaybackState
import com.n3sensei.app.domain.listening.player.PlaybackStatus
import com.n3sensei.app.domain.listening.session.SessionConditions
import com.n3sensei.app.domain.listening.session.SessionPhase
import com.n3sensei.app.domain.repository.ListeningContentRepository
import com.n3sensei.app.domain.repository.ListeningProgressRepository
import com.n3sensei.app.testing.MainDispatcherRule
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

/** The session screen's ViewModel with a fake player: playback wiring, lifecycle, storage and restore after process death. */
class ListeningSessionViewModelTest {

    @get:Rule
    val main = MainDispatcherRule()

    private val lessons = listOf(
        ListeningTestData.lesson("a", ListeningQuestionType.TASK_BASED, 0),
        ListeningTestData.lesson("b", ListeningQuestionType.TASK_BASED, 1),
    )
    private val content = FakeContent(lessons)
    private val progress = FakeProgress()
    private val players = mutableListOf<FakePlayer>()
    private var now = 0L
    private var ids = 0
    private val clock = Clock.fixed(Instant.parse("2026-12-11T00:00:00Z"), ZoneOffset.UTC)
    private val store = ViewModelStore()

    private fun vm(
        saved: SavedStateHandle = SavedStateHandle(),
        conditions: SessionConditions = SessionConditions.PRACTICE,
        lessonId: String? = null,
        resume: Boolean = false,
        key: String = "vm${players.size}",
    ): ListeningSessionViewModel = ViewModelProvider.create(
        store,
        object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: kotlin.reflect.KClass<T>, extras: CreationExtras): T =
                ListeningSessionViewModel(
                    content, progress, { FakePlayer().also { players += it } }, clock, saved,
                    type = ListeningQuestionType.TASK_BASED.takeIf { lessonId == null }, lessonId = lessonId,
                    setup = com.n3sensei.app.domain.listening.session.SessionSetup(conditions = conditions), resume = resume, now = { now }, newId = { "id${ids++}" },
                ) as T
        },
    )[key, ListeningSessionViewModel::class]

    private val ListeningSessionViewModel.active get() = ui.value as ListeningSessionUi.Active
    private val player get() = players.last()

    private fun listenToTheEnd(vm: ListeningSessionViewModel) {
        vm.play()
        player.finish()
    }

    @Test
    fun plansASession_playsTheLessonFile_andStoresTheAnswerWithItsConditions() {
        val vm = vm()
        val session = progress.sessions.values.single()
        assertEquals(listOf("a", "b"), session.slots.map { it.lessonId })
        assertEquals("PRACTICE", session.options["conditions"])
        assertEquals(SessionPhase.IDLE, vm.active.machine.phase)
        // 課題理解: question, dialogue, question again (clips of the lesson file, with pauses between).
        val clips = player.queue.filterNot { it.isSilence }
        assertEquals(listOf("q", "d", "q"), clips.map { it.id.take(1) })
        assertTrue(clips.all { it.uri == "file:/packs/p/audio/a.opus" })
        assertEquals(6_500L to 9_000L, clips.first().startMs to clips.first().endMs)
        assertFalse("loaded paused", player.playWhenReady)

        vm.setSpeed(PlaybackSpeed.X0_8)
        assertEquals(PlaybackSpeed.X0_8, player.speed)
        vm.play()
        assertTrue(player.state.value.isPlaying)
        player.finish()
        assertEquals(SessionPhase.ANSWERING, vm.active.machine.phase)
        now += 4_000
        vm.select("1")
        vm.submit()
        assertEquals(SessionPhase.REVIEW, vm.active.machine.phase)
        val answer = progress.answers.single()
        assertEquals(session.slots[0].requestId, answer.requestId)
        assertEquals(true, answer.correct)
        assertEquals(4_000L, answer.responseTimeMs)
        assertEquals(0.8f, answer.assistance.playbackSpeed)
        assertEquals(1, answer.assistance.listenCount)

        vm.next()
        assertEquals(1, vm.active.machine.slotIndex)
        assertTrue(player.queue.filterNot { it.isSilence }.all { it.uri == "file:/packs/p/audio/b.opus" })
        listenToTheEnd(vm)
        vm.select("2")
        vm.submit()
        vm.next()
        assertEquals(ListeningSessionUi.Completed(answered = 2, correct = 1, conditions = SessionConditions.PRACTICE, sessionId = session.id), vm.ui.value)
        assertEquals(ListeningSessionStatus.COMPLETED, progress.sessions.values.single().status)
    }

    @Test
    fun backgroundTime_isNotResponseTime_andPausesTheAudio() {
        val vm = vm()
        vm.play()
        vm.onBackground()
        assertFalse("no background playback", player.state.value.isPlaying)
        vm.onForeground()
        vm.play()
        player.finish()
        now += 2_000
        vm.onBackground()
        now += 15 * 60_000
        vm.onForeground()
        now += 1_000
        vm.select("3")
        vm.submit()
        assertEquals(3_000L, progress.answers.single().responseTimeMs)
        assertEquals(1, progress.answers.single().assistance.listenCount)
    }

    @Test
    fun segments_playAClipOfTheLessonFile() {
        val vm = vm()
        vm.play()
        vm.showTranscript()
        vm.playSegment(ListeningSessionViewModel.chunkSegment(0, 0))
        val clip = player.queue.single()
        assertEquals("file:/packs/p/audio/a.opus", clip.uri)
        assertEquals(0L, clip.startMs)
        assertEquals(800L, clip.endMs)
        assertEquals("c0-0", vm.active.playingSegment)
        // Back to the whole lesson.
        vm.play()
        assertTrue(player.queue.none { it.id.startsWith("c") })
        assertNull(vm.active.playingSegment)
    }

    @Test
    fun examConditions_ignoreSeekReplayAndSlowSpeed() {
        val vm = vm(conditions = SessionConditions.EXAM)
        vm.setSpeed(PlaybackSpeed.X0_75)
        assertEquals(PlaybackSpeed.NORMAL, player.speed)
        vm.play()
        vm.seekTo(5_000)
        vm.replay()
        assertTrue(player.seeks.isEmpty())
        assertEquals(1, vm.active.machine.progress.listenCount)
        vm.select("1")
        assertNull("no answer before the end in exam conditions", vm.active.machine.progress.selectedOptionId)
        player.finish()
        vm.select("1")
        vm.submit()
        assertTrue(progress.answers.single().assistance.examConditions)
    }

    @Test
    fun clearingTheViewModel_releasesThePlayer() {
        vm()
        assertFalse(player.released)
        store.clear()
        assertTrue(player.released)
    }

    @Test
    fun processDeath_whileAnswering_restoresTheSlotProgress() {
        val saved = SavedStateHandle()
        val first = vm(saved)
        first.setSpeed(PlaybackSpeed.X0_75)
        listenToTheEnd(first)
        now += 2_500
        first.select("2")
        first.onBackground()

        // New process: same saved state and database, new ViewModel and player.
        now = 0
        val second = vm(saved, key = "after-death")
        assertEquals(1, progress.sessions.size)
        val m = second.active.machine
        assertEquals(SessionPhase.ANSWERING, m.phase)
        assertEquals("2", m.progress.selectedOptionId)
        assertEquals(0.75f, m.progress.slowestSpeed)
        assertEquals(PlaybackSpeed.X0_75, player.speed)
        second.onForeground()
        now += 500
        second.submit()
        val answer = progress.answers.single()
        assertEquals(3_000L, answer.responseTimeMs)
        assertEquals(1, answer.assistance.listenCount)
    }

    @Test
    fun processDeath_whilePlaying_continuesFromTheSavedPosition() {
        val saved = SavedStateHandle()
        val first = vm(saved)
        first.play()
        player.moveTo(7_400)
        first.onBackground()

        val second = vm(saved, key = "after-death")
        assertEquals(SessionPhase.PLAYING, second.active.machine.phase)
        assertEquals(7_400L, player.startPositionMs)
        assertFalse(player.playWhenReady)
        second.play()
        assertEquals(1, second.active.machine.progress.listenCount)
    }

    @Test
    fun processDeath_afterSubmitBeforeTheSave_storesTheAnswerOnce() {
        val saved = SavedStateHandle()
        val first = vm(saved)
        listenToTheEnd(first)
        first.select("1")
        progress.failNext = true
        first.submit()
        assertTrue(first.active.machine.progress.saveFailed)

        val second = vm(saved, key = "after-death")
        assertEquals(SessionPhase.REVIEW, second.active.machine.phase)
        assertEquals(1, progress.answers.size)
        // A retry with the same request id is a duplicate, never a second answer.
        val third = vm(saved, key = "again")
        assertEquals(SessionPhase.REVIEW, third.active.machine.phase)
        assertEquals(1, progress.answers.size)
    }

    @Test
    fun resume_opensTheLeftSession_atItsFirstPendingSlot() {
        val first = vm()
        listenToTheEnd(first)
        first.select("1")
        first.submit()
        store.clear() // left the screen

        val resumed = vm(resume = true, key = "resumed")
        assertEquals(1, resumed.active.machine.slotIndex)
        assertEquals("b", resumed.active.lesson.id)
        assertEquals(SessionPhase.IDLE, resumed.active.machine.phase)
    }

    @Test
    fun resume_withNothingOpen_andNoLessons_showFailures() {
        assertEquals(ListeningSessionUi.Failed(ListeningSessionUi.Failed.Reason.NOT_FOUND), vm(resume = true).ui.value)
        assertEquals(ListeningSessionUi.Failed(ListeningSessionUi.Failed.Reason.NO_LESSONS), vm(lessonId = "missing", key = "x").ui.value)
    }

    @Test
    fun changedLesson_marksItsSlotUnavailable_andSkipsIt() {
        val first = vm()
        store.clear()
        content.hashes["a"] = "changed"
        val resumed = vm(resume = true, key = "resumed")
        assertEquals("b", resumed.active.lesson.id)
        assertEquals(1, resumed.active.machine.slotCount)
        assertEquals(ListeningSlotState.UNAVAILABLE, progress.sessions.values.single().slots[0].state)
    }

    // ---- Fakes ----

    private class FakePlayer : ListeningAudioPlayer {
        private val _state = MutableStateFlow(PlaybackState())
        override val state: StateFlow<PlaybackState> = _state
        var queue: List<PlaybackItem> = emptyList()
        var playWhenReady = false
        var startPositionMs = 0L
        var speed = PlaybackSpeed.NORMAL
            private set
        val seeks = mutableListOf<Long>()
        var released = false

        override fun setQueue(items: List<PlaybackItem>, playWhenReady: Boolean, startPositionMs: Long, startIndex: Int) {
            queue = items
            this.playWhenReady = playWhenReady
            this.startPositionMs = startPositionMs
            _state.value = PlaybackState(
                status = if (playWhenReady) PlaybackStatus.PLAYING else PlaybackStatus.READY, itemId = items.firstOrNull()?.id, itemIndex = 0,
                queueSize = items.size, positionMs = startPositionMs, durationMs = 20_000, speed = speed,
            )
        }
        override fun play() { _state.value = _state.value.copy(status = PlaybackStatus.PLAYING, positionMs = if (_state.value.status == PlaybackStatus.ENDED) 0 else _state.value.positionMs) }
        override fun pause() { if (_state.value.status == PlaybackStatus.PLAYING) _state.value = _state.value.copy(status = PlaybackStatus.READY) }
        override fun replay() { _state.value = _state.value.copy(status = PlaybackStatus.PLAYING, positionMs = 0) }
        override fun seekTo(positionMs: Long) { seeks += positionMs }
        override fun setSpeed(speed: PlaybackSpeed) { this.speed = speed }
        override fun stop() { _state.value = PlaybackState() }
        override fun release() { released = true }

        fun moveTo(positionMs: Long) { _state.value = _state.value.copy(positionMs = positionMs) }
        fun finish() { _state.value = _state.value.copy(status = PlaybackStatus.ENDED, positionMs = 20_000) }
    }

    private class FakeContent(private val lessons: List<ListeningLesson>) : ListeningContentRepository {
        val hashes = lessons.associate { it.id to it.contentHash }.toMutableMap()
        private val pack = ListeningContentPack(ListeningTestData.info, PackStorage.FILE, "/packs/p", "x", 0, lessons.size)
        override fun observePacks(): Flow<List<ListeningContentPack>> = flowOf(listOf(pack))
        override suspend fun pack(packId: String): ListeningContentPack? = pack.takeIf { it.id == packId }
        override suspend fun lessons(filter: ListeningLessonFilter): List<ListeningLessonSummary> =
            lessons.filter { filter.scope.includes(it.practice) && (filter.questionType == null || it.questionType == filter.questionType) }.map {
                ListeningLessonSummary(it.id, it.packId, it.revision, it.questionType, it.difficulty, it.topic, it.title, it.durationMs, 1, it.reviewStatus, it.contentHash, it.practice)
            }
        override suspend fun lesson(lessonId: String): ListeningLesson? = lessons.firstOrNull { it.id == lessonId }
        override suspend fun contentHashes(lessonIds: Collection<String>): Map<String, String> = hashes.filterKeys { it in lessonIds }
        override suspend fun deletePack(packId: String) = Unit
    }

    /** In memory, with the Room repository's rules: idempotent by request id, one answer per slot. */
    private class FakeProgress : ListeningProgressRepository {
        val sessions = linkedMapOf<String, ListeningSession>()
        val answers = mutableListOf<ListeningAnswer>()
        var failNext = false

        override suspend fun recordAttempt(answer: ListeningAnswer): RecordListeningAttemptResult {
            if (failNext) {
                failNext = false
                error("disk full")
            }
            answers.firstOrNull { it.requestId == answer.requestId }?.let { return RecordListeningAttemptResult.Duplicate(ListeningAttempt(it, 1)) }
            val s = answer.sessionId?.let { sessions[it] }
            if (s != null) {
                val slot = s.slots.first { it.position == answer.slotPosition }
                if (slot.state != ListeningSlotState.PENDING) return RecordListeningAttemptResult.SlotNotPending
                sessions[s.id] = s.copy(slots = s.slots.map { if (it.position == slot.position) it.copy(state = ListeningSlotState.ANSWERED) else it })
            }
            answers += answer
            return RecordListeningAttemptResult.Recorded(ListeningAttempt(answer, 1))
        }
        override suspend fun attempt(requestId: String): ListeningAttempt? = null
        override suspend fun attemptsOfLesson(lessonId: String): List<ListeningAttempt> = emptyList()
        override suspend fun attemptsOfSession(sessionId: String): List<ListeningAttempt> = answers.filter { it.sessionId == sessionId }.map { ListeningAttempt(it, 1) }
        override suspend fun attemptsBetween(from: Instant?, to: Instant?): List<ListeningAttempt> = emptyList()
        override fun observeAttemptCount(): Flow<Int> = flowOf(answers.size)
        override suspend fun resultSummary(lessonId: String?, questionType: ListeningQuestionType?) =
            ListeningResultSummary(ListeningTally.EMPTY, ListeningTally.EMPTY, ListeningTally.EMPTY, ListeningTally.EMPTY)
        override suspend fun createSession(session: ListeningSession) {
            sessions.replaceAll { _, s -> if (s.status == ListeningSessionStatus.ACTIVE) s.copy(status = ListeningSessionStatus.ABANDONED) else s }
            sessions[session.id] = session
        }
        override suspend fun openSession(mode: ListeningMode): ListeningSession? = sessions.values.lastOrNull { (it.status == ListeningSessionStatus.ACTIVE || it.status == ListeningSessionStatus.PAUSED) && it.mode == mode }
        override suspend fun session(sessionId: String): ListeningSession? = sessions[sessionId]
        override suspend fun setSessionStatus(sessionId: String, status: ListeningSessionStatus, now: Instant) {
            sessions[sessionId] = sessions.getValue(sessionId).copy(status = status, completedAt = now)
        }
        override suspend fun markUnavailableSlots(sessionId: String, currentHashes: Map<String, String>): Int {
            val s = sessions.getValue(sessionId)
            var n = 0
            val slots = s.slots.map {
                if (it.state == ListeningSlotState.PENDING && currentHashes[it.lessonId] != it.contentHash) { n++; it.copy(state = ListeningSlotState.UNAVAILABLE) } else it
            }
            sessions[sessionId] = s.copy(slots = slots)
            return n
        }
        override suspend fun lessonState(lessonId: String, mode: ListeningMode): ListeningLessonState? = null
        override suspend fun saveLessonState(state: ListeningLessonState) = Unit
        override suspend fun dueLessonStates(now: Instant, limit: Int): List<ListeningLessonState> = emptyList()
        override suspend fun skillProfile() = ListeningSkillProfile(emptyMap())
        override suspend fun saveSkillEstimates(estimates: Collection<ListeningSkillEstimate>) = Unit
    }
}
