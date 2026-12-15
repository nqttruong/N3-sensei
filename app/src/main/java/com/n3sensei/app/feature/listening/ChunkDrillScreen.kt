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
            ChunkDrillUi.Loading -> LoadingContent()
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

@Composable
private fun Ready(ui: ChunkDrillUi.Ready, actions: ChunkDrillActions) {
    val m = ui.machine
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = N3Spacing.screen, vertical = N3Spacing.m),
        verticalArrangement = Arrangement.spacedBy(N3Spacing.m),
    ) {
        // Where the learner is.
        Text(
            stringResource(R.string.chunk_step_position, m.stepNumber, stringResource(stepTitle(m.step))),
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.semantics { heading() }.testTag(ListeningTags.CHUNK_STEP),
        )
        LinearProgressIndicator(progress = { (m.step.ordinal.toFloat() / ChunkStep.DONE.ordinal) }, modifier = Modifier.fillMaxWidth())
        if (m.step != ChunkStep.DONE) Caption(stringResource(stepInstruction(m.step)))

        if (ui.unsaved.isNotEmpty()) {
            N3Card(modifier = Modifier.testTag(ListeningTags.CHUNK_UNSAVED)) {
                Text(stringResource(R.string.chunk_save_failed))
                TextButton(onClick = actions.retrySave) { Text(stringResource(R.string.listening_retry)) }
            }
        }

        if (m.step != ChunkStep.DONE) HelpToggles(ui, actions)

        when (m.step) {
            ChunkStep.CHUNKS, ChunkStep.COMBINE -> {
                SentenceStrip(ui)
                ItemCard(ui, actions)
            }
            ChunkStep.SLOW -> {
                SentenceStrip(ui)
                SlowCard(ui, actions)
            }
            ChunkStep.NATURAL -> {
                SentenceStrip(ui)
                NaturalCard(ui, actions)
            }
            ChunkStep.TRANSFER -> TransferCard(ui, actions)
            ChunkStep.DONE -> DoneCards(ui, actions)
        }
    }
}

@Composable
private fun HelpToggles(ui: ChunkDrillUi.Ready, actions: ChunkDrillActions) {
    N3Card {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.chunk_show_text), modifier = Modifier.weight(1f))
            Switch(checked = ui.showText, onCheckedChange = actions.setShowText, modifier = Modifier.testTag(ListeningTags.CHUNK_TEXT_TOGGLE))
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.chunk_show_meaning), modifier = Modifier.weight(1f))
            Switch(checked = ui.showMeaning, onCheckedChange = actions.setShowMeaning, modifier = Modifier.testTag(ListeningTags.CHUNK_MEANING_TOGGLE))
        }
        Caption(stringResource(R.string.chunk_help_note))
    }
}

/** The chunks of the drill's sentence as boxes: the current item framed, the chunk heard now filled. */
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
    FlowRow(horizontalArrangement = Arrangement.spacedBy(N3Spacing.xs), verticalArrangement = Arrangement.spacedBy(N3Spacing.xs)) {
        map.chunks.forEach { c ->
            val heard = m.item(ChunkItem.chunk(c.index)).heard
            val textVisible = ui.showText && (heard || sentenceHeard)
            ChunkBox(
                number = c.index + 1,
                text = c.text.takeIf { textVisible },
                meaning = c.meaningVi.takeIf { ui.showMeaning && (heard || sentenceHeard) },
                framed = inCurrent(c.index),
                playing = highlight == c.index,
                modifier = Modifier.testTag(ListeningTags.chunkBox(c.index)),
            )
        }
    }
}

@Composable
private fun ChunkBox(number: Int, text: String?, meaning: String?, framed: Boolean, playing: Boolean, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    Surface(
        modifier = modifier,
        shape = MaterialTheme.shapes.medium,
        color = if (playing) colors.primaryContainer else colors.surfaceContainerHigh,
        contentColor = if (playing) colors.onPrimaryContainer else colors.onSurface,
        border = if (framed) BorderStroke(2.dp, colors.primary) else null,
    ) {
        Column(Modifier.padding(horizontal = N3Spacing.s, vertical = N3Spacing.xs)) {
            Text(text ?: "$number", style = MaterialTheme.typography.bodyLarge.japanese())
            meaning?.let { Caption(it) }
        }
    }
}



@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SpeedChips(ui: ChunkDrillUi.Ready, actions: ChunkDrillActions, speeds: List<PlaybackSpeed> = PlaybackSpeed.entries) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(N3Spacing.xs)) {
        speeds.forEach { s ->
            FilterChip(selected = ui.speed == s, onClick = { actions.setSpeed(s) }, label = { Text("${s.factor}x") }, modifier = Modifier.testTag(ListeningTags.speed(s)))
        }
    }
}

@Composable
private fun PlayButton(ui: ChunkDrillUi.Ready, actions: ChunkDrillActions, @StringRes label: Int) {
    val state = segmentPlayState(ui.machine.currentItem.orEmpty(), ui.playingClip, ui.playback)
    val playingThis = state == SegmentPlayState.PLAYING || state == SegmentPlayState.LOADING
    Button(onClick = if (playingThis) actions.pause else actions.play, modifier = Modifier.testTag(ListeningTags.CHUNK_PLAY)) {
        Text(
            stringResource(
                when {
                    playingThis -> R.string.listening_pause
                    state == SegmentPlayState.PAUSED -> R.string.listening_segment_resume
                    ui.current.heard -> R.string.chunk_play_again
                    else -> label
                },
            ),
        )
    }
    // Real position of the clip, "loading", or why it does not play (instead of a silent button).
    PlaybackProgress(ui.playback)
}

@Composable
private fun RateButtons(actions: ChunkDrillActions) {
    Row(horizontalArrangement = Arrangement.spacedBy(N3Spacing.s)) {
        Button(onClick = { actions.rate(Understanding.CLEAR) }, modifier = Modifier.testTag(ListeningTags.CHUNK_RATE_CLEAR)) { Text(stringResource(R.string.chunk_rate_clear)) }
        OutlinedButton(onClick = { actions.rate(Understanding.UNSURE) }, modifier = Modifier.testTag(ListeningTags.CHUNK_RATE_UNSURE)) { Text(stringResource(R.string.chunk_rate_unsure)) }
    }
}

/** Steps 1 and 2: one chunk or one run of chunks. */
@Composable
private fun ItemCard(ui: ChunkDrillUi.Ready, actions: ChunkDrillActions) {
    val m = ui.machine
    val group = if (m.step == ChunkStep.COMBINE) m.groups.getOrNull(m.position) else null
    N3Card(modifier = Modifier.testTag(ListeningTags.CHUNK_ITEM)) {
        Text(
            if (group == null) stringResource(R.string.chunk_item_chunk, m.position + 1, m.chunkCount)
            else stringResource(R.string.chunk_item_group, group.first + 1, group.last + 1, m.position + 1, m.groups.size),
            style = MaterialTheme.typography.titleSmall,
        )
        PlayButton(ui, actions, if (group == null) R.string.chunk_play_chunk else R.string.chunk_play_group)
        SpeedChips(ui, actions)
        if (ui.current.heard) {
            if (group != null) {
                ui.plan.relations.filter { it.fromChunk in group && it.toChunk in group }.forEach { RelationLine(it) }
            }
            Caption(stringResource(R.string.chunk_rate_question))
            RateButtons(actions)
        } else {
            Caption(stringResource(R.string.chunk_listen_first))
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

/** Step 3: slower, if needed. */
@Composable
private fun SlowCard(ui: ChunkDrillUi.Ready, actions: ChunkDrillActions) {
    N3Card(modifier = Modifier.testTag(ListeningTags.CHUNK_ITEM)) {
        Text(stringResource(if (ui.machine.slowRecommended) R.string.chunk_slow_recommended else R.string.chunk_slow_optional))
        PlayButton(ui, actions, R.string.chunk_play_sentence)
        SpeedChips(ui, actions, PlaybackSpeed.entries.filter { it.factor < 1.0f })
        OutlinedButton(onClick = actions.next, modifier = Modifier.testTag(ListeningTags.CHUNK_NEXT)) {
            Text(stringResource(if (ui.current.heard) R.string.chunk_to_natural else R.string.chunk_skip_slow))
        }
    }
}

/** Step 4: the whole sentence at 1.0x, then its check. */
@Composable
private fun NaturalCard(ui: ChunkDrillUi.Ready, actions: ChunkDrillActions) {
    val m = ui.machine
    val check = ui.plan.check
    N3Card(modifier = Modifier.testTag(ListeningTags.CHUNK_ITEM)) {
        PlayButton(ui, actions, R.string.chunk_play_sentence)
        Caption(stringResource(R.string.chunk_natural_speed))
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
            Button(onClick = actions.next, modifier = Modifier.testTag(ListeningTags.CHUNK_NEXT)) {
                Text(stringResource(if (m.hasTransfer) R.string.chunk_to_transfer else R.string.chunk_to_summary))
            }
        }
    }
}

@Composable
private fun QuestionBlock(q: DrillQuestion, selected: String?, answered: Boolean, actions: ChunkDrillActions) {
    Text(q.prompt, style = MaterialTheme.typography.titleSmall.japanese(), modifier = Modifier.testTag(ListeningTags.CHUNK_QUESTION))
    q.options.forEachIndexed { i, o ->
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth()
                .selectable(selected = selected == o.id, enabled = !answered, role = Role.RadioButton, onClick = { actions.answer(o.id) })
                .testTag(ListeningTags.chunkOption(o.id)),
        ) {
            RadioButton(selected = selected == o.id, onClick = null)
            Column(Modifier.weight(1f)) {
                Text("${i + 1}. ${o.text}", style = MaterialTheme.typography.bodyLarge.japanese())
                if (answered) o.translationVi?.let { Caption(it) }
            }
            if (answered && o.id == q.correctOptionId) Tag(stringResource(R.string.listening_result_correct), tone = TagTone.Accent)
        }
    }
    if (answered) {
        val right = selected == q.correctOptionId
        Text(
            stringResource(if (right) R.string.listening_result_correct else R.string.listening_result_wrong),
            style = MaterialTheme.typography.titleSmall,
            modifier = Modifier.testTag(ListeningTags.CHUNK_FEEDBACK),
        )
        q.promptTranslationVi?.let { Caption(it) }
        Text(q.explanationVi)
    }
}

/** Step 5: the new sentence, heard without its text, then its question. */
@Composable
private fun TransferCard(ui: ChunkDrillUi.Ready, actions: ChunkDrillActions) {
    val t = ui.plan.transfer ?: return
    val item = ui.current
    N3Card(modifier = Modifier.testTag(ListeningTags.CHUNK_ITEM)) {
        Caption(stringResource(R.string.chunk_transfer_hidden))
        PlayButton(ui, actions, R.string.chunk_play_new_sentence)
        SpeedChips(ui, actions)
        if (!item.heard) {
            Caption(stringResource(R.string.chunk_listen_first))
            return@N3Card
        }
        QuestionBlock(t.question, item.selectedOptionId, ui.machine.showingFeedback, actions)
        if (ui.machine.showingFeedback) {
            t.structureVi?.let { Text(stringResource(R.string.chunk_transfer_structure, it), modifier = Modifier.testTag(ListeningTags.CHUNK_STRUCTURE)) }
            TranscriptBlock(t.map, highlighted = ui.highlightedChunk.takeIf { ui.playing && ui.playingClip == ChunkItem.TRANSFER }, showMeaning = true)
            Button(onClick = actions.next, modifier = Modifier.testTag(ListeningTags.CHUNK_NEXT)) { Text(stringResource(R.string.chunk_to_summary)) }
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
            Text(stringResource(R.string.chunk_show_meaning), modifier = Modifier.weight(1f))
            Switch(checked = ui.showMeaning, onCheckedChange = actions.setShowMeaning, modifier = Modifier.testTag(ListeningTags.CHUNK_MEANING_TOGGLE))
        }
        val freeKey = ui.playingClip?.takeIf { it.startsWith("free/") && ui.playing }?.removePrefix("free/")
        TranscriptBlock(
            map, highlighted = ui.highlightedChunk.takeIf { freeKey != null && freeKey != ChunkItem.TRANSFER }, showMeaning = ui.showMeaning,
            onPlayChunk = { actions.playFree(ChunkItem.chunk(it)) },
        )
        Row(horizontalArrangement = Arrangement.spacedBy(N3Spacing.s)) {
            OutlinedButton(onClick = { actions.playFree(ChunkItem.SENTENCE) }, modifier = Modifier.testTag(ListeningTags.chunkFree(ChunkItem.SENTENCE))) {
                Text(stringResource(R.string.chunk_play_sentence))
            }
            if (ui.playing) TextButton(onClick = actions.pause) { Text(stringResource(R.string.listening_pause)) }
        }
        m.groups.forEach { g ->
            TextButton(onClick = { actions.playFree(ChunkItem.group(g)) }, modifier = Modifier.testTag(ListeningTags.chunkFree(ChunkItem.group(g)))) {
                Text(stringResource(R.string.chunk_play_group_n, g.first + 1, g.last + 1))
            }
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
