package com.n3sensei.app.feature.listening

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewModelScope
import com.n3sensei.app.R
import com.n3sensei.app.core.designsystem.component.Caption
import com.n3sensei.app.core.designsystem.component.InfoBanner
import com.n3sensei.app.core.designsystem.component.N3Card
import com.n3sensei.app.core.designsystem.component.SectionHeader
import com.n3sensei.app.core.designsystem.component.Tag
import com.n3sensei.app.core.designsystem.component.TagTone
import com.n3sensei.app.core.designsystem.theme.N3Spacing
import com.n3sensei.app.core.ui.state.UiState
import com.n3sensei.app.core.ui.state.UiStateContent
import com.n3sensei.app.domain.listening.ListeningAttempt
import com.n3sensei.app.domain.listening.ListeningLesson
import com.n3sensei.app.domain.listening.ListeningMode
import com.n3sensei.app.domain.listening.ListeningQuestionType
import com.n3sensei.app.domain.listening.chunk.ChunkDrillPlan
import com.n3sensei.app.domain.listening.chunk.ChunkItem
import com.n3sensei.app.domain.listening.chunk.ChunkListeningEvidence
import com.n3sensei.app.domain.listening.chunk.ChunkListeningRecords
import com.n3sensei.app.domain.listening.chunk.ChunkListeningStats
import com.n3sensei.app.domain.repository.ListeningContentRepository
import com.n3sensei.app.domain.repository.ListeningProgressRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * One drill in the list. The sentence itself is not shown: the drill starts by listening.
 *
 * @property finishedRuns runs that reached the sentence (step 4).
 * @property newSentenceResult the counted answer to the new sentence (true/false), null when not counted yet.
 */
data class ChunkDrillEntry(
    val lessonId: String,
    val drillId: String,
    val lessonTitle: String,
    /** Null for a practice lesson (not a JLPT question). */
    val questionType: ListeningQuestionType?,
    val difficulty: Int,
    val chunkCount: Int,
    val hasTransfer: Boolean,
    val usable: Boolean,
    val finishedRuns: Int,
    val newSentenceResult: Boolean?,
)

data class ChunkListeningListData(val drills: List<ChunkDrillEntry>, val stats: ChunkListeningStats)

/** Every installed drill with what the learner did on it; reads only. */
class ChunkListeningListViewModel(
    private val content: ListeningContentRepository,
    private val progress: ListeningProgressRepository,
) : ViewModel() {

    private val _state = MutableStateFlow<UiState<ChunkListeningListData>>(UiState.Loading)
    val state: StateFlow<UiState<ChunkListeningListData>> = _state.asStateFlow()

    fun load() {
        viewModelScope.launch {
            _state.value = try {
                build()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                UiState.Error(e)
            }
        }
    }

    private suspend fun build(): UiState<ChunkListeningListData> {
        val lessons = content.chunkDrillLessons()
        if (lessons.isEmpty()) return UiState.Empty
        val known = lessons.associateBy { it.id }.toMutableMap<String, ListeningLesson>()
        lessons.flatMap { l -> l.chunkDrills.mapNotNull { it.transfer?.lessonId } }.distinct().filter { it !in known }
            .forEach { id -> content.lesson(id)?.let { known[id] = it } }
        // Files on the device: a drill whose audio is missing cannot be started.
        val mediaOk = lessons.filter { content.missingMedia(it).isEmpty() }.mapTo(HashSet()) { it.id }
        val attempts = progress.attemptsOfMode(ListeningMode.CHUNK)
        val counted = ChunkListeningEvidence.countable(attempts)
        val byDrill: Map<Pair<String, String>, List<Pair<ListeningAttempt, ChunkListeningRecords.ItemRef>>> = attempts
            .mapNotNull { a -> ChunkListeningRecords.parse(a.questionId)?.let { a to it } }
            .groupBy { (a, ref) -> a.lessonId to ref.drillId }
        val drills = lessons.flatMap { l ->
            l.chunkDrills.map { d ->
                val plan = ChunkDrillPlan.of(l, d, known)
                val done = byDrill[l.id to d.id].orEmpty()
                ChunkDrillEntry(
                    lessonId = l.id, drillId = d.id, lessonTitle = l.title, questionType = l.jlptType, difficulty = l.difficulty,
                    chunkCount = plan.map?.chunks?.size ?: 0, hasTransfer = plan.transfer != null, usable = plan.usable && l.id in mediaOk,
                    finishedRuns = done.count { it.second.kind == ChunkItem.Kind.SENTENCE },
                    newSentenceResult = done.firstOrNull { it.second.kind == ChunkItem.Kind.TRANSFER && it.first.requestId in counted }?.first?.correct,
                )
            }
        }
        return UiState.Success(ChunkListeningListData(drills, ChunkListeningStats.of(attempts)))
    }
}

@Composable
fun ChunkListeningListScreen(viewModel: ChunkListeningListViewModel, onOpen: (lessonId: String, drillId: String) -> Unit, modifier: Modifier = Modifier) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val owner = LocalLifecycleOwner.current
    // Reloaded when coming back from a drill, so the figures include it.
    LaunchedEffect(owner) { owner.repeatOnLifecycle(Lifecycle.State.RESUMED) { viewModel.load() } }
    ChunkListeningListContent(state, onOpen, viewModel::load, modifier)
}

@Composable
fun ChunkListeningListContent(
    state: UiState<ChunkListeningListData>,
    onOpen: (lessonId: String, drillId: String) -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier.fillMaxSize().testTag(ListeningTags.CHUNK_LIST)) {
        if (state is UiState.Loading) com.n3sensei.app.feature.listening.ui.ListeningScreenSkeleton() else UiStateContent(state, emptyMessage = stringResource(R.string.chunk_list_empty), onRetry = onRetry) { data ->
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = N3Spacing.screen, vertical = N3Spacing.m),
                verticalArrangement = Arrangement.spacedBy(N3Spacing.m),
            ) {
                InfoBanner(stringResource(R.string.chunk_list_intro))
                ChunkStatsCard(data.stats)
                SectionHeader(stringResource(R.string.chunk_list_drills))
                data.drills.forEach { d -> DrillCard(d) { onOpen(d.lessonId, d.drillId) } }
            }
        }
    }
}

@Composable
internal fun ChunkStatsCard(stats: ChunkListeningStats, modifier: Modifier = Modifier) {
    N3Card(modifier = modifier.testTag(ListeningTags.CHUNK_STATS)) {
        Text(stringResource(R.string.chunk_stats_title), style = MaterialTheme.typography.titleMedium)
        if (stats.drillsPractised == 0) {
            Caption(stringResource(R.string.chunk_stats_none))
            return@N3Card
        }
        Text(stringResource(R.string.chunk_stats_drills, stats.drillsPractised))
        Text(stringResource(R.string.chunk_stats_new_sentences, stats.newSentences.correct, stats.newSentences.answered))
        Caption(stringResource(R.string.chunk_stats_new_sentences_note))
        if (stats.newSentencesNotCounted > 0) Caption(stringResource(R.string.chunk_stats_not_counted, stats.newSentencesNotCounted))
        Text(stringResource(R.string.chunk_stats_chunks, stats.chunks.correct, stats.chunks.answered))
        Text(stringResource(R.string.chunk_stats_groups, stats.groups.correct, stats.groups.answered))
        Caption(stringResource(R.string.chunk_stats_self_rated_note))
        stats.averageListens?.let { Text(stringResource(R.string.chunk_stats_listens, "%.1f".format(it))) }
        Text(stringResource(R.string.chunk_stats_slowed, stats.slowedItems))
    }
}

@Composable
private fun DrillCard(d: ChunkDrillEntry, onClick: () -> Unit) {
    N3Card(
        modifier = Modifier.testTag(ListeningTags.chunkDrill(d.lessonId, d.drillId))
            .clickable(enabled = d.usable, role = Role.Button, onClick = onClick),
    ) {
        Text(d.lessonTitle, style = MaterialTheme.typography.titleMedium)
        Caption(stringResource(R.string.chunk_drill_meta, stringResource(d.questionType?.let(::listeningTypeLabel) ?: R.string.listening_practice_lesson), d.chunkCount, d.difficulty))
        androidx.compose.foundation.layout.Row(horizontalArrangement = Arrangement.spacedBy(N3Spacing.xs)) {
            when {
                !d.usable -> Tag(stringResource(R.string.chunk_drill_unusable))
                d.finishedRuns > 0 -> Tag(stringResource(R.string.chunk_drill_done, d.finishedRuns), tone = TagTone.Accent)
                else -> Tag(stringResource(R.string.chunk_drill_new), tone = TagTone.Info)
            }
            if (!d.hasTransfer && d.usable) Tag(stringResource(R.string.chunk_drill_no_transfer))
            d.newSentenceResult?.let { Tag(stringResource(if (it) R.string.chunk_drill_transfer_right else R.string.chunk_drill_transfer_wrong)) }
        }
    }
}
