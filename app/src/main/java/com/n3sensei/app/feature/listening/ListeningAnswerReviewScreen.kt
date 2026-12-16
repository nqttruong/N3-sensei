package com.n3sensei.app.feature.listening

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.n3sensei.app.R
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.fillMaxWidth
import com.n3sensei.app.core.designsystem.theme.N3Spacing
import com.n3sensei.app.core.designsystem.theme.japanese
import com.n3sensei.app.domain.listening.ListeningAttempt
import com.n3sensei.app.domain.listening.ListeningDifficultyReason
import com.n3sensei.app.domain.listening.player.ListeningAudioPlayer
import com.n3sensei.app.domain.listening.player.PlaybackSpeed
import com.n3sensei.app.domain.listening.player.PlaybackStatus
import com.n3sensei.app.domain.repository.ContentRepository
import com.n3sensei.app.domain.repository.ListeningContentRepository
import com.n3sensei.app.domain.repository.ListeningProgressRepository
import com.n3sensei.app.domain.repository.ListeningSelfReportRepository
import com.n3sensei.app.domain.repository.UserContentRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

sealed interface AnswerReviewScreenUi {
    data object Loading : AnswerReviewScreenUi

    /** The attempt, or its lesson (pack removed), is no longer on the device. */
    data object NotFound : AnswerReviewScreenUi

    /** [nextRequestId]: the session's next answer (by slot), null at the last one or outside a session. */
    data class Ready(val review: AnswerReviewUi, val nextRequestId: String? = null) : AnswerReviewScreenUi
}

/**
 * The review of one stored answer ([requestId]), opened from the session summary. Its own player,
 * released with the ViewModel; no background playback.
 */
class ListeningAnswerReviewViewModel(
    private val requestId: String,
    private val content: ListeningContentRepository,
    private val progress: ListeningProgressRepository,
    createPlayer: () -> ListeningAudioPlayer,
    dictionary: ContentRepository? = null,
    userContent: UserContentRepository? = null,
    selfReports: ListeningSelfReportRepository? = null,
) : ViewModel() {

    private val player = createPlayer()
    private val support = ListeningReviewSupport(viewModelScope, dictionary, userContent, selfReports)
    private val _ui = MutableStateFlow<AnswerReviewScreenUi>(AnswerReviewScreenUi.Loading)
    val ui: StateFlow<AnswerReviewScreenUi> = _ui.asStateFlow()

    private var attempt: ListeningAttempt? = null
    private var audio: ListeningLessonAudio? = null
    private var segment: String? = null
    private var speed = PlaybackSpeed.NORMAL
    private var audioMissing = false
    private var next: String? = null

    init {
        viewModelScope.launch { load() }
        viewModelScope.launch {
            combine(player.state, support.extras) { _, _ -> }.collect {
                if (player.state.value.status == PlaybackStatus.ENDED) segment = null
                publish()
            }
        }
    }

    private suspend fun load() {
        try {
            val a = progress.attempt(requestId)
            val lesson = a?.let { content.lesson(it.lessonId) }
            if (a == null || lesson == null || lesson.questions.isEmpty()) {
                _ui.value = AnswerReviewScreenUi.NotFound
                return
            }
            attempt = a
            // The next answer of the same session: the first answer of the following slot.
            next = a.answer.sessionId?.let { sid ->
                val firsts = progress.attemptsOfSession(sid).filter { it.answer.slotPosition != null }
                    .groupBy { it.answer.slotPosition!! }.mapValues { (_, list) -> list.minBy { it.answer.completedAt } }
                val here = a.answer.slotPosition
                if (here == null) null else firsts.keys.filter { it > here }.minOrNull()?.let { firsts[it]?.requestId }
            }
            audio = ListeningLessonAudio(lesson, content.pack(lesson.packId)).also { audioMissing = it.filesMissing(player) }
            support.load(lesson, requestId)
            publish()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            _ui.value = AnswerReviewScreenUi.NotFound
        }
    }

    /** The whole question again from its start (or continue it after a pause). */
    fun playLesson() {
        if (audioMissing) return
        val queue = audio?.queue?.takeIf { it.isNotEmpty() } ?: return
        val state = player.state.value
        if (segment == null && state.queueSize == queue.size && state.status == PlaybackStatus.READY) {
            player.play()
        } else {
            segment = null
            player.setQueue(queue, playWhenReady = true)
        }
        publish()
    }

    fun pause() = player.pause()

    fun playSegment(id: String) {
        if (audioMissing) return
        // The clip loaded now: pause it, or resume it where it was paused.
        if (player.toggleCurrent(segment, id)) return publish()
        val items = audio?.segment(id)?.takeIf { it.isNotEmpty() } ?: return
        segment = id
        player.setQueue(items, playWhenReady = true)
        publish()
    }

    fun practiceChunks() = playSegment(ListeningLessonAudio.CHUNK_PRACTICE)

    fun setSpeed(value: PlaybackSpeed) {
        speed = value
        player.setSpeed(value)
        publish()
    }

    fun toggleReason(reason: ListeningDifficultyReason) = support.toggleReason(reason)

    fun saveWord(text: String) = support.saveWord(text)

    fun onBackground() = player.pause()

    override fun onCleared() {
        player.release()
        super.onCleared()
    }

    private fun publish() {
        val a = attempt?.answer ?: return
        val au = audio ?: return
        val playback = player.state.value
        _ui.value = AnswerReviewScreenUi.Ready(
            AnswerReviewUi(
                lesson = au.lesson,
                selectedOptionId = a.selectedOptionId,
                correct = a.correct,
                assistance = a.assistance,
                responseTimeMs = a.responseTimeMs,
                playback = playback,
                lessonPlaying = segment == null && playback.isPlaying,
                playingClipId = if (segment == ListeningLessonAudio.CHUNK_PRACTICE) playback.itemId?.takeIf { playback.isPlaying } else segment,
                chunkPracticeOn = segment == ListeningLessonAudio.CHUNK_PRACTICE && playback.isPlaying,
                hasChunkAudio = au.hasChunkAudio,
                speed = speed,
                extras = support.extras.value,
                canReport = true,
                contentChanged = au.lesson.contentHash != a.contentHash,
                playingSegment = segment,
                lessonPaused = segment == null && playback.status == PlaybackStatus.READY && playback.queueSize == au.queue.size && au.queue.isNotEmpty() && playback.positionMs > 0,
                audioMissing = audioMissing,
            ),
            nextRequestId = next,
        )
    }
}

@Composable
fun ListeningAnswerReviewScreen(
    viewModel: ListeningAnswerReviewViewModel,
    onBack: () -> Unit,
    onOpenVocabulary: (String) -> Unit,
    onOpenGrammar: (String) -> Unit,
    modifier: Modifier = Modifier,
    onOpenAnswer: (requestId: String) -> Unit = {},
) {
    val ui by viewModel.ui.collectAsStateWithLifecycle()
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { viewModel.onBackground() }
    ListeningAnswerReviewContent(
        ui,
        ReviewActions(
            playLesson = viewModel::playLesson, pause = viewModel::pause, playSegment = viewModel::playSegment,
            practiceChunks = viewModel::practiceChunks, setSpeed = viewModel::setSpeed, toggleReason = viewModel::toggleReason,
            saveWord = viewModel::saveWord, openVocabulary = onOpenVocabulary, openGrammar = onOpenGrammar,
        ),
        onBack,
        modifier,
        onOpenAnswer,
    )
}

@Composable
fun ListeningAnswerReviewContent(
    ui: AnswerReviewScreenUi,
    actions: ReviewActions,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    onOpenAnswer: (String) -> Unit = {},
) {
    when (ui) {
        AnswerReviewScreenUi.Loading -> Column(modifier.fillMaxSize(), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
            CircularProgressIndicator()
        }
        AnswerReviewScreenUi.NotFound -> Column(modifier.fillMaxSize().padding(N3Spacing.screen), verticalArrangement = Arrangement.spacedBy(N3Spacing.m)) {
            Text(stringResource(R.string.listening_review_not_found), style = MaterialTheme.typography.bodyLarge)
            OutlinedButton(onClick = onBack) { Text(stringResource(R.string.listening_session_back)) }
        }
        is AnswerReviewScreenUi.Ready -> Column(modifier.fillMaxSize()) {
            Column(
                Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = N3Spacing.screen, vertical = N3Spacing.m),
                verticalArrangement = Arrangement.spacedBy(N3Spacing.m),
            ) {
                val l = ui.review.lesson
                Text(l.questionType.jlptName + " · " + l.title, style = MaterialTheme.typography.titleMedium.japanese(), modifier = Modifier.semantics { heading() }.testTag(ListeningTags.REVIEW + "_title"))
                AnswerReview(ui.review, actions)
            }
            // 10. The next answer of the session, or back to the summary at the last one.
            androidx.compose.material3.Surface(tonalElevation = 3.dp, shadowElevation = 3.dp, modifier = Modifier.fillMaxWidth().testTag(ListeningTags.REVIEW_ACTION_BAR)) {
                val next = ui.nextRequestId
                androidx.compose.material3.Button(
                    onClick = { if (next != null) onOpenAnswer(next) else onBack() },
                    modifier = Modifier.fillMaxWidth().padding(horizontal = N3Spacing.screen, vertical = N3Spacing.s)
                        .heightIn(min = com.n3sensei.app.feature.listening.ui.ListeningDimens.minTouchTarget).testTag(ListeningTags.REVIEW_NEXT),
                ) { Text(stringResource(if (next != null) R.string.listening_review_next else R.string.listening_review_back_summary)) }
            }
        }
    }
}
