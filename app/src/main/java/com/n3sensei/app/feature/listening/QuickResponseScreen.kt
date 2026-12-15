package com.n3sensei.app.feature.listening

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.n3sensei.app.R
import com.n3sensei.app.core.designsystem.component.CardTone
import com.n3sensei.app.core.designsystem.component.Caption
import com.n3sensei.app.domain.listening.player.PlaybackStatus
import com.n3sensei.app.core.designsystem.component.InfoBanner
import com.n3sensei.app.core.designsystem.component.N3Card
import com.n3sensei.app.core.designsystem.component.Tag
import com.n3sensei.app.core.designsystem.component.TagTone
import com.n3sensei.app.core.designsystem.theme.N3Spacing
import com.n3sensei.app.core.designsystem.theme.japanese
import com.n3sensei.app.core.designsystem.theme.japaneseText
import com.n3sensei.app.core.ui.state.LoadingContent
import com.n3sensei.app.domain.listening.ListeningOption
import com.n3sensei.app.domain.listening.session.SessionPhase
import kotlin.math.ceil

data class QuickResponseActions(
    val play: () -> Unit = {},
    val replay: () -> Unit = {},
    val pauseSession: () -> Unit = {},
    val resumeSession: () -> Unit = {},
    val setSpeed: (com.n3sensei.app.domain.listening.player.PlaybackSpeed) -> Unit = {},
    val select: (String) -> Unit = {},
    val submit: () -> Unit = {},
    val next: () -> Unit = {},
    val retrySave: () -> Unit = {},
    val playSegment: (String) -> Unit = {},
    val pauseAudio: () -> Unit = {},
    val skip: () -> Unit = {},
    val newSession: () -> Unit = {},
    val back: () -> Unit = {},
)

@Composable
fun QuickResponseScreen(viewModel: QuickResponseViewModel, onNewSession: () -> Unit, onBack: () -> Unit, modifier: Modifier = Modifier) {
    val ui by viewModel.ui.collectAsStateWithLifecycle()
    LifecycleEventEffect(Lifecycle.Event.ON_START) { viewModel.onForeground() }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { viewModel.onBackground() }
    QuickResponseContent(
        ui,
        QuickResponseActions(
            play = viewModel::play, replay = viewModel::replay, pauseSession = viewModel::pauseSession, resumeSession = viewModel::resumeSession,
            setSpeed = viewModel::setSpeed, select = viewModel::select, submit = viewModel::submit, next = viewModel::next,
            retrySave = viewModel::retrySave, playSegment = viewModel::playSegment, pauseAudio = viewModel::pause, skip = viewModel::skip,
            newSession = onNewSession, back = onBack,
        ),
        modifier,
    )
}

@Composable
fun QuickResponseContent(ui: QuickResponseUi, actions: QuickResponseActions, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxSize().testTag(ListeningTags.QUICK_SESSION)) {
        when (ui) {
            QuickResponseUi.Loading -> LoadingContent()
            is QuickResponseUi.Failed -> Column(Modifier.padding(N3Spacing.screen), verticalArrangement = Arrangement.spacedBy(N3Spacing.m)) {
                Text(
                    stringResource(
                        when (ui.reason) {
                            QuickResponseUi.Failed.Reason.NO_LESSONS -> R.string.quick_failed_no_lines
                            QuickResponseUi.Failed.Reason.NOT_FOUND -> R.string.quick_failed_not_found
                            QuickResponseUi.Failed.Reason.LOAD_FAILED -> R.string.quick_failed_load
                        },
                    ),
                )
                BackButton(actions.back)
            }
            is QuickResponseUi.Active -> Active(ui, actions)
            is QuickResponseUi.Completed -> Completed(ui, actions)
        }
    }
}

@Composable
private fun Active(ui: QuickResponseUi.Active, actions: QuickResponseActions) {
    val m = ui.machine
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = N3Spacing.screen, vertical = N3Spacing.m),
        verticalArrangement = Arrangement.spacedBy(N3Spacing.m),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(N3Spacing.s)) {
            Text(
                stringResource(R.string.quick_progress, m.slotIndex + 1, m.slotCount),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.semantics { heading() }.testTag(ListeningTags.QUICK_PROGRESS),
            )
            Tag(stringResource(modeRes(ui.mode)), tone = if (ui.mode.timed) TagTone.Accent else TagTone.Neutral)
        }
        LinearProgressIndicator(progress = { (m.slotIndex + if (m.answered) 1f else 0f) / m.slotCount.coerceAtLeast(1) }, modifier = Modifier.fillMaxWidth())
        if (ui.missing > 0 && m.slotIndex == 0) Caption(stringResource(R.string.quick_session_short, m.slotCount, ui.missing))

        if (ui.unusable) {
            N3Card(modifier = Modifier.testTag(ListeningTags.CONTENT_PROBLEM)) {
                Text(stringResource(R.string.quick_unusable))
                ui.problems.forEach { Caption("• " + stringResource(problemRes(it))) }
                if (ui.playback.status == PlaybackStatus.ERROR) AudioErrorText(ui.playback)
                OutlinedButton(onClick = actions.skip, modifier = Modifier.testTag(ListeningTags.QUICK_SKIP)) { Text(stringResource(R.string.quick_skip)) }
            }
            return@Column
        }

        if (ui.learnerPaused) {
            N3Card(tone = CardTone.Default, modifier = Modifier.testTag(ListeningTags.QUICK_PAUSED)) {
                Text(stringResource(R.string.quick_paused), style = MaterialTheme.typography.titleSmall)
                Caption(stringResource(if (ui.timeLimitMs != null) R.string.quick_paused_challenge else R.string.quick_paused_note))
                Button(onClick = actions.resumeSession, modifier = Modifier.testTag(ListeningTags.QUICK_RESUME_SESSION)) { Text(stringResource(R.string.quick_resume_session)) }
            }
            return@Column
        }

        if (!m.answered) {
            ListenCard(ui, actions)
            AnswerCard(ui, actions)
        } else {
            ReviewBlock(ui, actions)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ListenCard(ui: QuickResponseUi.Active, actions: QuickResponseActions) {
    val m = ui.machine
    N3Card {
        Row(horizontalArrangement = Arrangement.spacedBy(N3Spacing.s)) {
            when (m.phase) {
                SessionPhase.IDLE -> ListeningPlayButton(stringResource(R.string.quick_play), playing = false, onClick = actions.play, modifier = Modifier.testTag(ListeningTags.QUICK_PLAY))
                SessionPhase.PLAYING ->
                    if (ui.playback.isPlaying) ListeningPlayButton(stringResource(R.string.quick_pause), playing = true, onClick = actions.pauseSession, outlined = true, modifier = Modifier.testTag(ListeningTags.QUICK_PAUSE))
                    else ListeningPlayButton(
                        stringResource(R.string.quick_continue), playing = false, loading = ui.playback.status == com.n3sensei.app.domain.listening.player.PlaybackStatus.LOADING,
                        onClick = actions.play, modifier = Modifier.testTag(ListeningTags.QUICK_PLAY),
                    )
                SessionPhase.ANSWERING -> {
                    if (m.canReplay) OutlinedButton(onClick = actions.replay, modifier = Modifier.testTag(ListeningTags.QUICK_REPLAY)) { Text(stringResource(R.string.quick_replay)) }
                    OutlinedButton(onClick = actions.pauseSession, modifier = Modifier.testTag(ListeningTags.QUICK_PAUSE)) { Text(stringResource(R.string.quick_pause)) }
                }
                else -> Unit
            }
        }
        // The real position in the line and the options read out (not while answering: no clip loaded then).
        if (m.phase == SessionPhase.PLAYING) PlaybackProgress(ui.playback)
        val max = m.rules.maxListens
        Text(
            if (max == null) stringResource(R.string.quick_listens, m.progress.listenCount) else stringResource(R.string.quick_listens_left, m.progress.listenCount, max),
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.testTag(ListeningTags.QUICK_LISTENS),
        )
        val speeds = m.rules.speeds.sortedBy { it.factor }
        if (speeds.size > 1) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(N3Spacing.xs)) {
                speeds.forEach { s -> FilterChip(selected = m.speed == s, onClick = { actions.setSpeed(s) }, label = { Text("${s.factor}x") }, modifier = Modifier.testTag(ListeningTags.speed(s))) }
            }
        }
        val status = when {
            m.phase == SessionPhase.PLAYING && ui.speakingOptionId != null -> stringResource(R.string.quick_status_option, ui.speakingOptionId!!)
            m.phase == SessionPhase.PLAYING -> stringResource(R.string.quick_status_line)
            m.phase == SessionPhase.ANSWERING && ui.timeLimitMs != null -> null
            m.phase == SessionPhase.ANSWERING && ui.mode.timed -> stringResource(R.string.quick_status_choose_timed)
            m.phase == SessionPhase.ANSWERING -> stringResource(R.string.quick_status_choose_untimed)
            else -> null
        }
        status?.let { Caption(it, Modifier.semantics { liveRegion = LiveRegionMode.Polite }) }
        val limit = ui.timeLimitMs
        val left = ui.remainingMs
        if (limit != null && left != null) {
            val secondsLeft = ceil(left / 1000.0).toInt()
            Text(
                stringResource(R.string.quick_time_left, secondsLeft),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.testTag(ListeningTags.QUICK_COUNTDOWN),
            )
            LinearProgressIndicator(progress = { left.toFloat() / limit }, modifier = Modifier.fillMaxWidth())
        } else if (limit != null && m.phase != SessionPhase.ANSWERING) {
            Caption(stringResource(R.string.quick_limit_note, seconds(limit)))
        }
    }
}

@Composable
private fun AnswerCard(ui: QuickResponseUi.Active, actions: QuickResponseActions) {
    val m = ui.machine
    val q = ui.lesson.questions.first()
    N3Card {
        Text(stringResource(R.string.quick_choose), style = MaterialTheme.typography.titleSmall)
        q.options.forEach { o ->
            val selected = m.progress.selectedOptionId == o.id
            val speaking = ui.speakingOptionId == o.id
            val label = if (ui.mode.showsOptionText) "${o.id}. ${o.text}" else stringResource(R.string.quick_option_number, o.id)
            val content: @Composable () -> Unit = {
                Text(if (ui.mode.showsOptionText) japaneseText(label) else androidx.compose.ui.text.AnnotatedString(label), style = MaterialTheme.typography.bodyLarge.let { if (ui.mode.showsOptionText) it.japanese() else it })
            }
            val tag = Modifier.fillMaxWidth().testTag(ListeningTags.quickOption(o.id)).semantics {
                stateDescription = listOfNotNull(if (selected) "selected" else null, if (speaking) "speaking" else null).joinToString()
            }
            if (selected || speaking) Button(onClick = { actions.select(o.id) }, enabled = ui.canChoose, modifier = tag) { content() }
            else OutlinedButton(onClick = { actions.select(o.id) }, enabled = ui.canChoose, modifier = tag) { content() }
        }
        if (!ui.canChoose && m.phase == SessionPhase.IDLE) Caption(stringResource(R.string.quick_listen_first))
        if (!ui.mode.oneTap) {
            Button(onClick = actions.submit, enabled = ui.canChoose && m.progress.selectedOptionId != null, modifier = Modifier.testTag(ListeningTags.QUICK_SUBMIT)) {
                Text(stringResource(R.string.quick_submit))
            }
        }
    }
}

// ---- After the answer ----

@Composable
private fun ReviewBlock(ui: QuickResponseUi.Active, actions: QuickResponseActions) {
    val m = ui.machine
    val p = m.progress
    val q = ui.lesson.questions.first()
    val correctOption = q.options.first { it.id == q.correctOptionId }
    N3Card(modifier = Modifier.testTag(ListeningTags.QUICK_RESULT).semantics { liveRegion = LiveRegionMode.Polite }) {
        Text(
            stringResource(
                when {
                    p.timedOut -> R.string.quick_result_timeout
                    p.correct == true -> R.string.quick_result_correct
                    else -> R.string.quick_result_wrong
                },
            ),
            style = MaterialTheme.typography.titleMedium,
        )
        if (ui.mode.timed && !p.timedOut) {
            Text(stringResource(R.string.quick_response_time, seconds(p.answeringActiveMs)), modifier = Modifier.testTag(ListeningTags.QUICK_TIME))
            if (p.correct != true) Caption(stringResource(R.string.quick_time_not_counted))
        }
        if (p.timedOut) Caption(stringResource(R.string.quick_timeout_note))
        Text(stringResource(R.string.quick_correct_answer, correctOption.id), style = MaterialTheme.typography.labelLarge)
        Text(japaneseText(correctOption.text), style = MaterialTheme.typography.bodyLarge.japanese())
        correctOption.translationVi?.let { Caption(it) }
    }
    if (m.phase == SessionPhase.SUBMITTED && p.saveFailed) {
        N3Card(modifier = Modifier.testTag(ListeningTags.QUICK_UNSAVED)) {
            Text(stringResource(R.string.quick_save_failed))
            TextButton(onClick = actions.retrySave) { Text(stringResource(R.string.listening_retry)) }
        }
    }

    N3Card(modifier = Modifier.testTag(ListeningTags.QUICK_CONTEXT)) {
        Text(stringResource(R.string.quick_context), style = MaterialTheme.typography.titleSmall)
        FunctionTags(ui.lesson.responseFunctions)
        ui.lesson.utterances.forEachIndexed { i, u ->
            Text(japaneseText(u.text), style = MaterialTheme.typography.bodyLarge.japanese(), modifier = Modifier.testTag(ListeningTags.QUICK_TRANSCRIPT))
            u.translationVi?.let { Caption(it) }
            if (u.audio != null) {
                val id = ListeningLessonAudio.utteranceSegment(i)
                SegmentButton(segmentPlayState(id, ui.playingSegment, ui.playback), R.string.quick_play_line, onClick = { actions.playSegment(id) }, modifier = Modifier.testTag(ListeningTags.segment(id)))
            }
        }
        q.explanationVi?.let { Text(it) }
    }

    N3Card {
        Text(stringResource(R.string.quick_options_title), style = MaterialTheme.typography.titleSmall)
        q.options.forEach { o ->
            val id = ListeningLessonAudio.optionSegment(o.id)
            OptionReview(o, correct = o.id == q.correctOptionId, chosen = o.id == p.selectedOptionId, segmentPlayState(id, ui.playingSegment, ui.playback), actions)
        }
        PlaybackProgress(ui.playback)
    }

    if (m.phase == SessionPhase.REVIEW) {
        Button(onClick = actions.next, modifier = Modifier.testTag(ListeningTags.QUICK_NEXT)) {
            Text(stringResource(if (m.slotIndex + 1 >= m.slotCount) R.string.quick_to_summary else R.string.quick_next))
        }
    }
}

@Composable
private fun OptionReview(o: ListeningOption, correct: Boolean, chosen: Boolean, playState: SegmentPlayState, actions: QuickResponseActions) {
    Column(Modifier.fillMaxWidth().testTag(ListeningTags.quickReviewOption(o.id)), verticalArrangement = Arrangement.spacedBy(N3Spacing.xxs)) {
        Row(horizontalArrangement = Arrangement.spacedBy(N3Spacing.xs)) {
            Text(o.id, style = MaterialTheme.typography.labelLarge)
            if (correct) Tag(stringResource(R.string.quick_tag_correct), tone = TagTone.Accent)
            if (chosen) Tag(stringResource(R.string.quick_tag_chosen), tone = TagTone.Info)
        }
        Text(japaneseText(o.text), style = MaterialTheme.typography.bodyLarge.japanese())
        o.translationVi?.let { Caption(it) }
        o.feedbackVi?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        if (o.audio != null) {
            val id = ListeningLessonAudio.optionSegment(o.id)
            SegmentButton(playState, R.string.quick_play_option, onClick = { actions.playSegment(id) }, modifier = Modifier.testTag(ListeningTags.segment(id)))
        }
    }
}

// ---- Summary ----

@Composable
private fun Completed(ui: QuickResponseUi.Completed, actions: QuickResponseActions) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = N3Spacing.screen, vertical = N3Spacing.m),
        verticalArrangement = Arrangement.spacedBy(N3Spacing.m),
    ) {
        Text(stringResource(R.string.quick_summary_title), style = MaterialTheme.typography.titleLarge, modifier = Modifier.semantics { heading() })
        Tag(stringResource(modeRes(ui.setup.mode)))
        if (!ui.setup.mode.timed) InfoBanner(stringResource(R.string.quick_summary_untimed))
        QuickStatsCard(ui.stats, Modifier.testTag(ListeningTags.QUICK_SUMMARY), title = R.string.quick_summary_stats)
        if (ui.skipped > 0) Caption(stringResource(R.string.quick_summary_skipped, ui.skipped))
        Button(onClick = actions.newSession, modifier = Modifier.testTag(ListeningTags.QUICK_NEW_SESSION)) { Text(stringResource(R.string.quick_new_session)) }
        BackButton(actions.back)
    }
}
