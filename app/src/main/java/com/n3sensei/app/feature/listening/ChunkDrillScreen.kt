package com.n3sensei.app.feature.listening

import androidx.annotation.StringRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.n3sensei.app.R
import com.n3sensei.app.feature.listening.ui.ListeningTheme
import com.n3sensei.app.feature.listening.ui.ListeningPlaybackStatus
import com.n3sensei.app.feature.listening.ui.ListeningIcons
import com.n3sensei.app.feature.listening.ui.ListeningDimens
import com.n3sensei.app.feature.listening.ui.ListeningAudioTags
import com.n3sensei.app.feature.listening.ui.ListeningAudioPermissions
import com.n3sensei.app.feature.listening.ui.ListeningAudioControls
import com.n3sensei.app.feature.listening.ui.ListeningAnswerState
import com.n3sensei.app.feature.listening.ui.ListeningAnswerOption
import com.n3sensei.app.domain.listening.player.PlaybackStatus
import com.n3sensei.app.domain.listening.player.PlaybackState
import com.n3sensei.app.domain.listening.chunk.ChunkDrillState
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.material3.Icon
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.Icons
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.shape.CircleShape
import com.n3sensei.app.core.designsystem.component.Caption
import com.n3sensei.app.core.designsystem.component.InfoBanner
import com.n3sensei.app.core.designsystem.component.N3Card
import com.n3sensei.app.core.designsystem.component.Tag
import com.n3sensei.app.core.designsystem.component.TagTone
import com.n3sensei.app.core.designsystem.theme.N3Spacing
import com.n3sensei.app.core.designsystem.theme.japanese
import com.n3sensei.app.core.ui.state.LoadingContent
import com.n3sensei.app.domain.listening.ChunkRelation
import com.n3sensei.app.domain.listening.ClauseRelation
import com.n3sensei.app.domain.listening.DrillQuestion
import com.n3sensei.app.domain.listening.chunk.ChunkItem
import com.n3sensei.app.domain.listening.chunk.ChunkMap
import com.n3sensei.app.domain.listening.chunk.ChunkStep
import com.n3sensei.app.domain.listening.chunk.DrillProblem
import com.n3sensei.app.domain.listening.chunk.Understanding
import com.n3sensei.app.domain.listening.player.PlaybackSpeed

/** What the drill screen can ask of its view model. */
data class ChunkDrillActions(
    val play: () -> Unit = {},
    val pause: () -> Unit = {},
    val playFree: (String) -> Unit = {},
    val setSpeed: (PlaybackSpeed) -> Unit = {},
    val setShowText: (Boolean) -> Unit = {},
    val setShowMeaning: (Boolean) -> Unit = {},
    val rate: (Understanding) -> Unit = {},
    val answer: (String) -> Unit = {},
    val next: () -> Unit = {},
    val restart: () -> Unit = {},
    val retrySave: () -> Unit = {},
    val back: () -> Unit = {},
)

@Composable
fun ChunkDrillScreen(viewModel: ChunkDrillViewModel, onBack: () -> Unit, modifier: Modifier = Modifier) {
    val ui by viewModel.ui.collectAsStateWithLifecycle()
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { viewModel.onBackground() }
    ChunkDrillContent(
        ui,
        ChunkDrillActions(
            play = viewModel::play, pause = viewModel::pause, playFree = viewModel::playFree, setSpeed = viewModel::setSpeed,
            setShowText = viewModel::setShowText, setShowMeaning = viewModel::setShowMeaning, rate = viewModel::rate,
            answer = viewModel::answer, next = viewModel::next, restart = viewModel::restart, retrySave = viewModel::retrySave, back = onBack,
        ),
        modifier,
    )
}

@Composable
fun ChunkDrillContent(ui: ChunkDrillUi, actions: ChunkDrillActions, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxSize().testTag(ListeningTags.CHUNK_DRILL)) {
        when (ui) {
            ChunkDrillUi.Loading -> com.n3sensei.app.feature.listening.ui.ListeningScreenSkeleton()
            ChunkDrillUi.NotFound -> Message(stringResource(R.string.chunk_drill_not_found), actions.back)
            is ChunkDrillUi.Unusable -> Column(Modifier.padding(N3Spacing.screen), verticalArrangement = Arrangement.spacedBy(N3Spacing.m)) {
                N3Card(modifier = Modifier.testTag(ListeningTags.CONTENT_PROBLEM)) {
                    Text(ui.title, style = MaterialTheme.typography.titleMedium)
                    Text(stringResource(R.string.chunk_drill_unusable_explained))
                    ui.problems.filter { it.blocking }.forEach { Caption("• " + stringResource(problemRes(it))) }
                }
                OutlinedButton(onClick = actions.back) { Text(stringResource(R.string.listening_session_back)) }
            }
            is ChunkDrillUi.Ready -> Ready(ui, actions)
        }
    }
}

@Composable
private fun Message(text: String, back: () -> Unit) {
    Column(Modifier.padding(N3Spacing.screen), verticalArrangement = Arrangement.spacedBy(N3Spacing.m)) {
        Text(text)
        OutlinedButton(onClick = back) { Text(stringResource(R.string.listening_session_back)) }
    }
}

/**
 * The steps this drill really has, in the engine's order: a drill without joined runs has no "Ghép cụm", one
 * without a new sentence no "Câu mới". Step 3 (slower) is the engine's own optional step. Presentation only:
 * the engine's [ChunkStep] decides where the learner is.
 */
internal fun visibleSteps(m: ChunkDrillState): List<ChunkStep> = buildList {
    add(ChunkStep.CHUNKS)
    if (m.groups.isNotEmpty()) add(ChunkStep.COMBINE)
    add(ChunkStep.SLOW)
    add(ChunkStep.NATURAL)
    if (m.hasTransfer) add(ChunkStep.TRANSFER)
}

@Composable
private fun Ready(ui: ChunkDrillUi.Ready, actions: ChunkDrillActions) {
    val m = ui.machine
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = N3Spacing.screen, vertical = N3Spacing.m),
        verticalArrangement = Arrangement.spacedBy(N3Spacing.m),
    ) {
        val steps = visibleSteps(m)
        if (m.step != ChunkStep.DONE) {
            Text(
                stringResource(R.string.chunk_step_position, steps.indexOf(m.step) + 1, stringResource(stepTitle(m.step)), steps.size),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.semantics { heading() }.testTag(ListeningTags.CHUNK_STEP),
            )
        }
        ChunkStepper(steps, m.step)
        if (m.step != ChunkStep.DONE) Caption(stringResource(stepInstruction(m.step)))

        if (ui.unsaved.isNotEmpty()) {
            N3Card(modifier = Modifier.testTag(ListeningTags.CHUNK_UNSAVED)) {
                Text(stringResource(R.string.chunk_save_failed))
                TextButton(onClick = actions.retrySave) { Text(stringResource(R.string.listening_retry)) }
            }
        }

        when (m.step) {
            ChunkStep.CHUNKS, ChunkStep.COMBINE -> {
                ItemCard(ui, actions)
                SentenceStrip(ui)
            }
            ChunkStep.SLOW -> {
                SlowCard(ui, actions)
                SentenceStrip(ui)
            }
            ChunkStep.NATURAL -> {
                NaturalCard(ui, actions)
                SentenceStrip(ui)
            }
            ChunkStep.TRANSFER -> TransferCard(ui, actions)
            ChunkStep.DONE -> DoneCards(ui, actions)
        }
        if (m.step != ChunkStep.DONE && m.step != ChunkStep.TRANSFER) HelpToggles(ui, actions)
    }
}

/** One pill per step: done (check), current (filled), to come (outline); words, not colour alone. */
@Composable
private fun ChunkStepper(steps: List<ChunkStep>, current: ChunkStep) {
    val currentIndex = if (current == ChunkStep.DONE) steps.size else steps.indexOf(current)
    val done = stringResource(R.string.chunk_stepper_done)
    val now = stringResource(R.string.chunk_stepper_current)
    val next = stringResource(R.string.chunk_stepper_next)
    Row(Modifier.fillMaxWidth().testTag(ListeningTags.CHUNK_STEPPER), horizontalArrangement = Arrangement.spacedBy(N3Spacing.xs)) {
        steps.forEachIndexed { i, step ->
            val state = when {
                i < currentIndex -> done
                i == currentIndex -> now
                else -> next
            }
            val colors = MaterialTheme.colorScheme
            val (container, content) = when {
                i < currentIndex -> colors.secondaryContainer to colors.onSecondaryContainer
                i == currentIndex -> colors.primary to colors.onPrimary
                else -> colors.surface to colors.onSurfaceVariant
            }
            Column(
                Modifier.weight(1f).semantics(mergeDescendants = true) { stateDescription = state }.testTag(ListeningTags.chunkStepPill(step)),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(N3Spacing.xxs),
            ) {
                Surface(
                    shape = CircleShape, color = container, contentColor = content,
                    border = if (i > currentIndex) BorderStroke(1.dp, colors.outline) else null,
                    modifier = Modifier.size(32.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        if (i < currentIndex) Icon(Icons.Filled.Check, contentDescription = null, modifier = Modifier.size(18.dp))
                        else Text("${i + 1}", style = MaterialTheme.typography.labelLarge)
                    }
                }
                Text(
                    stringResource(stepShort(step)),
                    style = if (i == currentIndex) MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold) else MaterialTheme.typography.labelSmall,
                    color = if (i == currentIndex) colors.onSurface else colors.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

/** "Hiện chữ" / "Nghĩa": off by default (listen first); what they open is recorded as help on the item. */
@Composable
private fun HelpToggles(ui: ChunkDrillUi.Ready, actions: ChunkDrillActions) {
    N3Card {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.heightIn(min = ListeningDimens.minTouchTarget)) {
            val textLabel = stringResource(R.string.chunk_show_text)
            Text(textLabel, modifier = Modifier.weight(1f))
            // The switch carries its label: TalkBack says what it turns on.
            Switch(checked = ui.showText, onCheckedChange = actions.setShowText, modifier = Modifier.testTag(ListeningTags.CHUNK_TEXT_TOGGLE).semantics { contentDescription = textLabel })
        }
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.heightIn(min = ListeningDimens.minTouchTarget)) {
            val meaningLabel = stringResource(R.string.chunk_show_meaning)
            Text(meaningLabel, modifier = Modifier.weight(1f))
            Switch(checked = ui.showMeaning, onCheckedChange = actions.setShowMeaning, modifier = Modifier.testTag(ListeningTags.CHUNK_MEANING_TOGGLE).semantics { contentDescription = meaningLabel })
        }
        Caption(stringResource(R.string.chunk_help_note))
    }
}

/**
 * The whole sentence as numbered chunks: the current item framed, the chunk heard now marked "đang phát",
 * each chunk's own rating ("Hiểu rồi" / "Chưa chắc") once given. Text and meaning only once heard.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SentenceStrip(ui: ChunkDrillUi.Ready) {
    val m = ui.machine
    val map = ui.plan.map ?: return
    val current = m.currentItem
    val inCurrent: (Int) -> Boolean = { i ->
        when (m.step) {
            ChunkStep.CHUNKS -> current == ChunkItem.chunk(i)
            ChunkStep.COMBINE -> m.groups.getOrNull(m.position)?.contains(i) == true
            else -> true
        }
    }
    val sentenceHeard = m.item(ChunkItem.SENTENCE).heard
    val highlight = ui.highlightedChunk.takeIf { ui.playing && ui.playingClip?.removePrefix("free/") != ChunkItem.TRANSFER }
    Column(verticalArrangement = Arrangement.spacedBy(N3Spacing.xs)) {
        Caption(stringResource(R.string.chunk_strip_title))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(N3Spacing.xs), verticalArrangement = Arrangement.spacedBy(N3Spacing.xs)) {
            map.chunks.forEach { c ->
                val item = m.item(ChunkItem.chunk(c.index))
                val visible = item.heard || sentenceHeard
                ChunkBox(
                    number = c.index + 1,
                    text = c.text.takeIf { ui.showText && visible },
                    meaning = c.meaningVi.takeIf { ui.showMeaning && visible },
                    framed = inCurrent(c.index),
                    playing = highlight == c.index,
                    understanding = item.understanding,
                    modifier = Modifier.testTag(ListeningTags.chunkBox(c.index)),
                )
            }
        }
    }
}

@Composable
private fun ChunkBox(
    number: Int,
    text: String?,
    meaning: String?,
    framed: Boolean,
    playing: Boolean,
    modifier: Modifier = Modifier,
    understanding: Understanding? = null,
) {
    val colors = MaterialTheme.colorScheme
    val c = ListeningTheme.colors
    val status = when {
        playing -> stringResource(R.string.listening_visual_playing)
        understanding == Understanding.CLEAR -> stringResource(R.string.chunk_rate_clear)
        understanding == Understanding.UNSURE -> stringResource(R.string.chunk_rate_unsure)
        else -> null
    }
    Surface(
        modifier = modifier.semantics(mergeDescendants = true) { if (status != null) stateDescription = status },
        shape = MaterialTheme.shapes.medium,
        color = if (playing) c.audioPlaying.container else colors.surfaceContainerHigh,
        contentColor = if (playing) c.audioPlaying.content else colors.onSurface,
        border = if (framed) BorderStroke(2.dp, colors.primary) else null,
    ) {
        Row(Modifier.padding(horizontal = N3Spacing.s, vertical = N3Spacing.xs), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(N3Spacing.xs)) {
            when {
                playing -> Icon(ListeningIcons.Playing, contentDescription = null, modifier = Modifier.size(16.dp))
                understanding == Understanding.CLEAR -> Icon(Icons.Filled.Check, contentDescription = null, modifier = Modifier.size(16.dp))
                understanding == Understanding.UNSURE -> Text("?", style = MaterialTheme.typography.labelLarge)
            }
            Column {
                Text(text ?: "$number", style = MaterialTheme.typography.bodyLarge.japanese())
                meaning?.let { Caption(it) }
            }
        }
    }
}

/** Number of a chunk in a filled circle. */
@Composable
private fun NumberBadge(text: String) {
    Surface(shape = CircleShape, color = MaterialTheme.colorScheme.primaryContainer, contentColor = MaterialTheme.colorScheme.onPrimaryContainer, modifier = Modifier.heightIn(min = 32.dp).widthIn(min = 32.dp)) {
        Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = N3Spacing.xs)) { Text(text, style = MaterialTheme.typography.labelLarge) }
    }
}

/**
 * The shared Now Playing controls on the item being practised: [ChunkDrillActions.play] counts a listen (or goes
 * on after a pause), pause pauses; no seek (a chunk is a few seconds). [speeds] empty: 1.0x only (step 4).
 */
@Composable
private fun ItemPlayer(ui: ChunkDrillUi.Ready, actions: ChunkDrillActions, speeds: List<PlaybackSpeed>, @StringRes label: Int) {
    val playback = itemPlayback(ui)
    ListeningAudioControls(
        playback = playback,
        speed = ui.speed,
        permissions = ListeningAudioPermissions(canSeek = false, canReplay = false, speeds = speeds),
        onPlay = actions.play,
        onPause = actions.pause,
        onSpeed = actions.setSpeed,
        tags = chunkAudioTags,
        playLabel = stringResource(if (ui.current.heard && playback.status != PlaybackStatus.READY) R.string.chunk_play_again else label),
        seekLockedLabel = stringResource(R.string.chunk_progress_label),
    )
}

/**
 * The player's state as this item's: while its clip is loaded, or once it played to the end (the clip is then
 * unloaded, and the last thing heard was this item). Another item's clip, or nothing yet: idle.
 */
private fun itemPlayback(ui: ChunkDrillUi.Ready): PlaybackState = when {
    ui.playingClip != null && ui.playingClip == ui.machine.currentItem -> ui.playback
    ui.playingClip == null && ui.current.heard && ui.playback.status == PlaybackStatus.ENDED -> ui.playback
    else -> PlaybackState()
}

private val chunkAudioTags = ListeningAudioTags(play = ListeningTags.CHUNK_PLAY, speedItem = { ListeningTags.speed(it) })

@Composable
private fun RateButtons(actions: ChunkDrillActions) {
    Row(horizontalArrangement = Arrangement.spacedBy(N3Spacing.s)) {
        Button(onClick = { actions.rate(Understanding.CLEAR) }, modifier = Modifier.weight(1f).heightIn(min = ListeningDimens.minTouchTarget).testTag(ListeningTags.CHUNK_RATE_CLEAR)) { Text(stringResource(R.string.chunk_rate_clear)) }
        OutlinedButton(onClick = { actions.rate(Understanding.UNSURE) }, modifier = Modifier.weight(1f).heightIn(min = ListeningDimens.minTouchTarget).testTag(ListeningTags.CHUNK_RATE_UNSURE)) { Text(stringResource(R.string.chunk_rate_unsure)) }
    }
}

/**
 * Steps 1 and 2: the chunk card (number, player, Japanese text and meaning once heard and switched on), or
 * the joined run (its chunks, played from their own timestamps, and how they connect).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ItemCard(ui: ChunkDrillUi.Ready, actions: ChunkDrillActions) {
    val m = ui.machine
    val map = ui.plan.map ?: return
    val group = if (m.step == ChunkStep.COMBINE) m.groups.getOrNull(m.position) else null
    val heard = ui.current.heard
    N3Card(modifier = Modifier.testTag(ListeningTags.CHUNK_ITEM)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(N3Spacing.s)) {
            NumberBadge(if (group == null) "${m.position + 1}" else "${group.first + 1}–${group.last + 1}")
            Text(
                if (group == null) stringResource(R.string.chunk_item_chunk, m.position + 1, m.chunkCount)
                else stringResource(R.string.chunk_item_group, group.first + 1, group.last + 1, m.position + 1, m.groups.size),
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.weight(1f),
            )
            ListeningPlaybackStatus(itemPlayback(ui))
        }
        val chunks = if (group == null) listOf(map.chunks[m.position]) else map.chunks.filter { it.index in group }
        // Listening first: the text and the meaning open once this item was heard, if switched on.
        Column(Modifier.testTag(ListeningTags.CHUNK_CARD_TEXT), verticalArrangement = Arrangement.spacedBy(N3Spacing.xxs)) {
            when {
                !heard -> Caption(stringResource(R.string.chunk_listen_first))
                ui.showText -> Text(chunks.joinToString(" ") { it.text }, style = MaterialTheme.typography.titleLarge.japanese())
                else -> Caption(stringResource(R.string.chunk_text_hidden))
            }
            if (heard && ui.showMeaning) chunks.mapNotNull { it.meaningVi }.takeIf { it.isNotEmpty() }?.let { Text(it.joinToString(" · "), style = MaterialTheme.typography.bodyMedium) }
        }
        ItemPlayer(ui, actions, PlaybackSpeed.entries, if (group == null) R.string.chunk_play_chunk else R.string.chunk_play_group)
        if (heard) {
            if (group != null) {
                ui.plan.relations.filter { it.fromChunk in group && it.toChunk in group }.forEach { RelationLine(it) }
            }
            Caption(stringResource(R.string.chunk_rate_question))
            RateButtons(actions)
        }
    }
}

@Composable
private fun RelationLine(r: ChunkRelation) {
    Row(horizontalArrangement = Arrangement.spacedBy(N3Spacing.xs), verticalAlignment = Alignment.Top, modifier = Modifier.testTag(ListeningTags.chunkRelation(r.fromChunk, r.toChunk))) {
        Tag("${r.fromChunk + 1}→${r.toChunk + 1} · ${stringResource(relationRes(r.kind))}", tone = TagTone.Info)
        Text(r.explanationVi, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
    }
}

/** The sentence's text, when "Hiện chữ" is on and it was heard (with its meaning when "Nghĩa" is on). */
@Composable
private fun SentenceText(ui: ChunkDrillUi.Ready) {
    val map = ui.plan.map ?: return
    if (!ui.current.heard) return
    if (ui.showText) Text(map.utterance.text, style = MaterialTheme.typography.titleMedium.japanese(), modifier = Modifier.testTag(ListeningTags.CHUNK_SENTENCE_TEXT))
    if (ui.showMeaning) map.utterance.translationVi?.let { Caption(it) }
}

/** Step 3: slower, if needed. */
@Composable
private fun SlowCard(ui: ChunkDrillUi.Ready, actions: ChunkDrillActions) {
    N3Card(modifier = Modifier.testTag(ListeningTags.CHUNK_ITEM)) {
        Text(stringResource(if (ui.machine.slowRecommended) R.string.chunk_slow_recommended else R.string.chunk_slow_optional))
        ItemPlayer(ui, actions, PlaybackSpeed.entries.filter { it.factor < 1.0f }, R.string.chunk_play_sentence)
        SentenceText(ui)
        OutlinedButton(onClick = actions.next, modifier = Modifier.heightIn(min = ListeningDimens.minTouchTarget).testTag(ListeningTags.CHUNK_NEXT)) {
            Text(stringResource(if (ui.current.heard) R.string.chunk_to_natural else R.string.chunk_skip_slow))
        }
    }
}

/** Step 4: the whole sentence at 1.0x, its text on demand, then its check (or the learner's own rating). */
@Composable
private fun NaturalCard(ui: ChunkDrillUi.Ready, actions: ChunkDrillActions) {
    val m = ui.machine
    val check = ui.plan.check
    N3Card(modifier = Modifier.testTag(ListeningTags.CHUNK_ITEM)) {
        ItemPlayer(ui, actions, emptyList(), R.string.chunk_play_sentence)
        Caption(stringResource(R.string.chunk_natural_speed))
        SentenceText(ui)
        if (!m.naturalHeard) {
            Caption(stringResource(R.string.chunk_listen_first))
            return@N3Card
        }
        if (check == null) {
            Caption(stringResource(R.string.chunk_rate_sentence))
            RateButtons(actions)
        } else {
            QuestionBlock(check, ui.current.selectedOptionId, m.showingFeedback, actions)
        }
        if (m.showingFeedback) {
            ui.plan.relations.forEach { RelationLine(it) }
            Button(onClick = actions.next, modifier = Modifier.fillMaxWidth().heightIn(min = ListeningDimens.minTouchTarget).testTag(ListeningTags.CHUNK_NEXT)) {
                Text(stringResource(if (m.hasTransfer) R.string.chunk_to_transfer else R.string.chunk_to_summary))
            }
        }
    }
}

/** A check question with the shared answer options (states in words and icons); the answer is final. */
@Composable
private fun QuestionBlock(q: DrillQuestion, selected: String?, answered: Boolean, actions: ChunkDrillActions) {
    Text(q.prompt, style = MaterialTheme.typography.titleMedium.japanese(), modifier = Modifier.testTag(ListeningTags.CHUNK_QUESTION))
    Column(verticalArrangement = Arrangement.spacedBy(N3Spacing.s)) {
        q.options.forEachIndexed { i, o ->
            val state = when {
                answered && o.id == q.correctOptionId -> if (selected == o.id) ListeningAnswerState.CORRECT else ListeningAnswerState.CORRECT_NOT_CHOSEN
                answered && selected == o.id -> ListeningAnswerState.INCORRECT
                else -> ListeningAnswerState.NEUTRAL
            }
            ListeningAnswerOption(
                number = i + 1, text = o.text, state = state, onClick = { actions.answer(o.id) },
                enabled = !answered, tag = ListeningTags.chunkOption(o.id),
            )
            if (answered) o.translationVi?.let { Caption(it, Modifier.padding(start = N3Spacing.l)) }
        }
    }
    if (answered) {
        val right = selected == q.correctOptionId
        Text(
            stringResource(if (right) R.string.listening_result_correct else R.string.listening_result_wrong),
            style = MaterialTheme.typography.titleMedium,
            color = if (right) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
            modifier = Modifier.testTag(ListeningTags.CHUNK_FEEDBACK),
        )
        q.promptTranslationVi?.let { Caption(it) }
        Text(q.explanationVi)
    }
}

/** Step 5: the bank's new sentence with the same structure, heard without its text, then its question. */
@Composable
private fun TransferCard(ui: ChunkDrillUi.Ready, actions: ChunkDrillActions) {
    val t = ui.plan.transfer ?: return
    val item = ui.current
    N3Card(modifier = Modifier.testTag(ListeningTags.CHUNK_ITEM)) {
        Caption(stringResource(R.string.chunk_transfer_hidden))
        ItemPlayer(ui, actions, PlaybackSpeed.entries, R.string.chunk_play_new_sentence)
        if (!item.heard) {
            Caption(stringResource(R.string.chunk_listen_first))
            return@N3Card
        }
        QuestionBlock(t.question, item.selectedOptionId, ui.machine.showingFeedback, actions)
        if (ui.machine.showingFeedback) {
            t.structureVi?.let { Text(stringResource(R.string.chunk_transfer_structure, it), modifier = Modifier.testTag(ListeningTags.CHUNK_STRUCTURE)) }
            TranscriptBlock(t.map, highlighted = ui.highlightedChunk.takeIf { ui.playing && ui.playingClip == ChunkItem.TRANSFER }, showMeaning = true)
            Button(onClick = actions.next, modifier = Modifier.fillMaxWidth().heightIn(min = ListeningDimens.minTouchTarget).testTag(ListeningTags.CHUNK_NEXT)) { Text(stringResource(R.string.chunk_to_summary)) }
        }
    }
}

/** A sentence with its chunks (after the drill or after answering the new sentence). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TranscriptBlock(map: ChunkMap, highlighted: Int?, showMeaning: Boolean, onPlayChunk: ((Int) -> Unit)? = null) {
    Text(map.utterance.text, style = MaterialTheme.typography.bodyLarge.japanese(), modifier = Modifier.testTag(ListeningTags.CHUNK_TRANSCRIPT))
    if (showMeaning) map.utterance.translationVi?.let { Caption(it) }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(N3Spacing.xs), verticalArrangement = Arrangement.spacedBy(N3Spacing.xs)) {
        map.chunks.forEach { c ->
            ChunkBox(
                number = c.index + 1, text = c.text, meaning = c.meaningVi.takeIf { showMeaning }, framed = false, playing = highlighted == c.index,
                modifier = if (onPlayChunk != null) Modifier.selectable(selected = false, role = Role.Button, onClick = { onPlayChunk(c.index) }) else Modifier,
            )
        }
    }
}

/** After step 5: what this run recorded, and the sentence to replay freely. */
@Composable
private fun DoneCards(ui: ChunkDrillUi.Ready, actions: ChunkDrillActions) {
    val m = ui.machine
    val plan = ui.plan
    val map = plan.map ?: return
    val chunkItems = (0 until m.chunkCount).map { m.item(ChunkItem.chunk(it)) }
    val groupItems = m.groups.map { m.item(ChunkItem.group(it)) }
    val all = m.items.values
    N3Card(modifier = Modifier.testTag(ListeningTags.CHUNK_SUMMARY)) {
        Text(stringResource(R.string.chunk_summary_title), style = MaterialTheme.typography.titleMedium)
        Text(stringResource(R.string.chunk_summary_chunks, chunkItems.count { it.understanding == Understanding.CLEAR }, chunkItems.size))
        if (groupItems.isNotEmpty()) Text(stringResource(R.string.chunk_summary_groups, groupItems.count { it.understanding == Understanding.CLEAR }, groupItems.size))
        val sentence = m.item(ChunkItem.SENTENCE)
        Text(
            when {
                sentence.correct != null -> stringResource(if (sentence.correct) R.string.chunk_summary_check_right else R.string.chunk_summary_check_wrong)
                sentence.understanding != null -> stringResource(if (sentence.understanding == Understanding.CLEAR) R.string.chunk_summary_sentence_clear else R.string.chunk_summary_sentence_unsure)
                else -> ""
            },
        )
        if (plan.transfer == null) {
            Caption(stringResource(R.string.chunk_drill_no_transfer))
        } else {
            val tr = m.item(ChunkItem.TRANSFER)
            tr.correct?.let { Text(stringResource(if (it) R.string.chunk_summary_transfer_right else R.string.chunk_summary_transfer_wrong), modifier = Modifier.testTag(ListeningTags.CHUNK_TRANSFER_RESULT)) }
            when (ui.transferCounted) {
                true -> Caption(stringResource(R.string.chunk_summary_counted))
                false -> Caption(stringResource(R.string.chunk_summary_not_counted), Modifier.testTag(ListeningTags.CHUNK_NOT_COUNTED))
                null -> Unit
            }
        }
        Text(stringResource(R.string.chunk_summary_listens, all.sumOf { it.listens }))
        val slowest = all.minOfOrNull { it.slowestSpeed } ?: 1.0f
        Text(stringResource(R.string.chunk_summary_speed, "${slowest}x"))
        Caption(stringResource(R.string.chunk_stats_self_rated_note))
    }
    N3Card(modifier = Modifier.testTag(ListeningTags.CHUNK_REVIEW)) {
        Text(stringResource(R.string.chunk_review_title), style = MaterialTheme.typography.titleMedium)
        Row(verticalAlignment = Alignment.CenterVertically) {
            val meaningLabel = stringResource(R.string.chunk_show_meaning)
            Text(meaningLabel, modifier = Modifier.weight(1f))
            Switch(checked = ui.showMeaning, onCheckedChange = actions.setShowMeaning, modifier = Modifier.testTag(ListeningTags.CHUNK_MEANING_TOGGLE).semantics { contentDescription = meaningLabel })
        }
        val freeKey = ui.playingClip?.takeIf { it.startsWith("free/") && ui.playing }?.removePrefix("free/")
        TranscriptBlock(
            map, highlighted = ui.highlightedChunk.takeIf { freeKey != null && freeKey != ChunkItem.TRANSFER }, showMeaning = ui.showMeaning,
            onPlayChunk = { actions.playFree(ChunkItem.chunk(it)) },
        )
        Row(horizontalArrangement = Arrangement.spacedBy(N3Spacing.s)) {
            val sentencePlaying = ui.playing && freeKey == ChunkItem.SENTENCE
            ListeningPlayButton(
                stringResource(if (sentencePlaying) R.string.listening_pause else R.string.chunk_play_sentence), playing = sentencePlaying,
                onClick = { actions.playFree(ChunkItem.SENTENCE) }, outlined = true, modifier = Modifier.testTag(ListeningTags.chunkFree(ChunkItem.SENTENCE)),
            )
            if (ui.playing && !sentencePlaying) TextButton(onClick = actions.pause, modifier = Modifier.heightIn(min = ListeningDimens.minTouchTarget)) { Text(stringResource(R.string.listening_pause)) }
        }
        m.groups.forEach { g ->
            val key = ChunkItem.group(g)
            SegmentButton(
                segmentPlayState("free/$key", ui.playingClip, ui.playback), R.string.chunk_play_group_n_short,
                onClick = { actions.playFree(key) }, modifier = Modifier.testTag(ListeningTags.chunkFree(key)).semantics { contentDescription = "${g.first + 1}–${g.last + 1}" },
            )
        }
        if (plan.relations.isNotEmpty()) {
            Text(stringResource(R.string.chunk_relations_title), style = MaterialTheme.typography.titleSmall)
            plan.relations.forEach { RelationLine(it) }
        }
        if (map.partial) Caption(stringResource(R.string.chunk_partial_note))
    }
    Row(horizontalArrangement = Arrangement.spacedBy(N3Spacing.s)) {
        OutlinedButton(onClick = actions.restart, modifier = Modifier.testTag(ListeningTags.CHUNK_RESTART)) { Text(stringResource(R.string.chunk_restart)) }
        Button(onClick = actions.back, modifier = Modifier.testTag(ListeningTags.CHUNK_DONE)) { Text(stringResource(R.string.listening_summary_done)) }
    }
    Caption(stringResource(R.string.chunk_restart_note))
}

private fun stepTitle(step: ChunkStep) = when (step) {
    ChunkStep.CHUNKS -> R.string.chunk_step_chunks
    ChunkStep.COMBINE -> R.string.chunk_step_combine
    ChunkStep.SLOW -> R.string.chunk_step_slow
    ChunkStep.NATURAL -> R.string.chunk_step_natural
    ChunkStep.TRANSFER -> R.string.chunk_step_transfer
    ChunkStep.DONE -> R.string.chunk_step_done
}

private fun stepShort(step: ChunkStep) = when (step) {
    ChunkStep.CHUNKS -> R.string.chunk_stepper_chunks
    ChunkStep.COMBINE -> R.string.chunk_stepper_combine
    ChunkStep.SLOW -> R.string.chunk_stepper_slow
    ChunkStep.NATURAL -> R.string.chunk_stepper_natural
    ChunkStep.TRANSFER -> R.string.chunk_stepper_transfer
    ChunkStep.DONE -> R.string.chunk_step_done
}

private fun stepInstruction(step: ChunkStep) = when (step) {
    ChunkStep.CHUNKS -> R.string.chunk_step_chunks_hint
    ChunkStep.COMBINE -> R.string.chunk_step_combine_hint
    ChunkStep.SLOW -> R.string.chunk_step_slow_hint
    ChunkStep.NATURAL -> R.string.chunk_step_natural_hint
    ChunkStep.TRANSFER -> R.string.chunk_step_transfer_hint
    ChunkStep.DONE -> R.string.chunk_step_done
}

internal fun relationRes(kind: ClauseRelation) = when (kind) {
    ClauseRelation.TOPIC -> R.string.chunk_relation_topic
    ClauseRelation.MODIFIER -> R.string.chunk_relation_modifier
    ClauseRelation.REASON -> R.string.chunk_relation_reason
    ClauseRelation.CONDITION -> R.string.chunk_relation_condition
    ClauseRelation.CONTRAST -> R.string.chunk_relation_contrast
    ClauseRelation.SEQUENCE -> R.string.chunk_relation_sequence
    ClauseRelation.PURPOSE -> R.string.chunk_relation_purpose
    ClauseRelation.RESULT -> R.string.chunk_relation_result
    ClauseRelation.QUOTE -> R.string.chunk_relation_quote
    ClauseRelation.SETTING -> R.string.chunk_relation_setting
    ClauseRelation.OTHER -> R.string.chunk_relation_other
}

private fun problemRes(p: DrillProblem) = when (p) {
    DrillProblem.NO_UTTERANCE -> R.string.chunk_problem_no_utterance
    DrillProblem.AUDIO_FILE_MISSING -> R.string.listening_audio_file_missing
    DrillProblem.TOO_FEW_CHUNKS -> R.string.chunk_problem_few_chunks
    DrillProblem.NO_SENTENCE_AUDIO -> R.string.chunk_problem_no_audio
    DrillProblem.CHUNK_WITHOUT_AUDIO -> R.string.chunk_problem_chunk_audio
    DrillProblem.CHUNK_OUTSIDE_SENTENCE -> R.string.chunk_problem_chunk_outside
    DrillProblem.CHUNKS_OUT_OF_ORDER -> R.string.chunk_problem_order
    DrillProblem.CHUNK_TEXT_NOT_IN_SENTENCE -> R.string.chunk_problem_text
    else -> R.string.chunk_problem_other
}
