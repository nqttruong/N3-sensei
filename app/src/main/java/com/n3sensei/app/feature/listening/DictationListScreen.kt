package com.n3sensei.app.feature.listening

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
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
import com.n3sensei.app.feature.listening.ui.ListeningLabel
import com.n3sensei.app.feature.listening.ui.ListeningLessonItem
import com.n3sensei.app.feature.listening.ui.ListeningScreenHeader
import com.n3sensei.app.feature.listening.ui.ListeningScreenSkeleton
import com.n3sensei.app.feature.listening.ui.ListeningSectionHeader
import com.n3sensei.app.feature.listening.ui.ListeningStatRow
import com.n3sensei.app.feature.listening.ui.ListeningStatTile
import com.n3sensei.app.core.designsystem.component.Caption
import com.n3sensei.app.core.designsystem.component.InfoBanner
import com.n3sensei.app.core.designsystem.component.N3Card
import com.n3sensei.app.core.designsystem.component.SectionHeader
import com.n3sensei.app.core.designsystem.component.Tag
import com.n3sensei.app.core.designsystem.component.TagTone
import com.n3sensei.app.core.designsystem.theme.N3Spacing
import com.n3sensei.app.core.ui.state.UiState
import com.n3sensei.app.core.ui.state.UiStateContent
import com.n3sensei.app.domain.listening.ListeningLesson
import com.n3sensei.app.domain.listening.ListeningMode
import com.n3sensei.app.domain.listening.ListeningQuestionType
import com.n3sensei.app.domain.listening.dictation.DictationPlan
import com.n3sensei.app.domain.listening.dictation.DictationRecords
import com.n3sensei.app.domain.listening.dictation.DictationStats
import com.n3sensei.app.domain.repository.ListeningContentRepository
import com.n3sensei.app.domain.repository.ListeningProgressRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * One dictation item in the list. The line itself is not shown: the item starts by listening.
 *
 * @property firstListening listening accuracy of the first attempt, null if never done.
 */
data class DictationEntry(
    val lessonId: String,
    val itemId: String,
    val lessonTitle: String,
    /** Null for a practice lesson (not a JLPT question). */
    val questionType: ListeningQuestionType?,
    val difficulty: Int,
    val hasSimilar: Boolean,
    val usable: Boolean,
    val attempts: Int,
    val firstListening: Double?,
)

data class DictationListData(val items: List<DictationEntry>, val stats: DictationStats)

/** Every installed dictation item with what the learner did on it; reads only. */
class DictationListViewModel(
    private val content: ListeningContentRepository,
    private val progress: ListeningProgressRepository,
) : ViewModel() {

    private val _state = MutableStateFlow<UiState<DictationListData>>(UiState.Loading)
    val state: StateFlow<UiState<DictationListData>> = _state.asStateFlow()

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

    private suspend fun build(): UiState<DictationListData> {
        val lessons = content.dictationLessons()
        if (lessons.isEmpty()) return UiState.Empty
        val known = lessons.associateBy { it.id }.toMutableMap<String, ListeningLesson>()
        lessons.flatMap { l -> l.dictations.mapNotNull { it.similarLessonId } }.distinct().filter { it !in known }
            .forEach { id -> content.lesson(id)?.let { known[id] = it } }
        // Files on the device: an item whose audio is missing cannot be started.
        val mediaOk = lessons.filter { content.missingMedia(it).isEmpty() }.mapTo(HashSet()) { it.id }
        val attempts = progress.attemptsOfMode(ListeningMode.DICTATION)
        val records = progress.dictationRecords().associateBy { it.requestId }
        val byItem = attempts.groupBy { it.lessonId to DictationRecords.itemOf(it.questionId) }
        val items = lessons.flatMap { l ->
            l.dictations.map { d ->
                val plan = DictationPlan.of(l, d, known)
                val done = byItem[l.id to d.id].orEmpty()
                DictationEntry(
                    lessonId = l.id, itemId = d.id, lessonTitle = l.title, questionType = l.jlptType, difficulty = l.difficulty,
                    hasSimilar = plan.similar != null, usable = plan.usable && l.id in mediaOk, attempts = done.size,
                    firstListening = done.firstOrNull { it.attemptNumber == 1 }?.let { records[it.requestId]?.listeningAccuracy },
                )
            }
        }
        return UiState.Success(DictationListData(items, DictationStats.of(attempts, records.values.toList())))
    }
}

@Composable
fun DictationListScreen(viewModel: DictationListViewModel, onOpen: (lessonId: String, itemId: String) -> Unit, modifier: Modifier = Modifier) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val owner = LocalLifecycleOwner.current
    // Reloaded when coming back from an item, so the figures include it.
    LaunchedEffect(owner) { owner.repeatOnLifecycle(Lifecycle.State.RESUMED) { viewModel.load() } }
    DictationListContent(state, onOpen, viewModel::load, modifier)
}

@Composable
fun DictationListContent(
    state: UiState<DictationListData>,
    onOpen: (lessonId: String, itemId: String) -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier.fillMaxSize().testTag(ListeningTags.DICTATION_LIST)) {
        if (state is UiState.Loading) {
            ListeningScreenSkeleton()
            return@Column
        }
        UiStateContent(state, emptyMessage = stringResource(R.string.dictation_list_empty), onRetry = onRetry) { data ->
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = N3Spacing.screen, vertical = N3Spacing.m),
                verticalArrangement = Arrangement.spacedBy(N3Spacing.m),
            ) {
                ListeningScreenHeader("書", stringResource(R.string.dictation_list_heading), subtitle = stringResource(R.string.dictation_list_intro))
                DictationStatsCard(data.stats)
                ListeningSectionHeader(stringResource(R.string.listening_list_count, stringResource(R.string.dictation_list_items), data.items.size))
                data.items.forEach { d -> ItemCard(d) { onOpen(d.lessonId, d.itemId) } }
            }
        }
    }
}

/** First-attempt figures only (a line rewritten after seeing it measures memory); nothing before the first line. */
@Composable
internal fun DictationStatsCard(stats: DictationStats, modifier: Modifier = Modifier) {
    Column(modifier.testTag(ListeningTags.DICTATION_STATS), verticalArrangement = Arrangement.spacedBy(N3Spacing.s)) {
        ListeningSectionHeader(stringResource(R.string.dictation_stats_title))
        if (stats.attempts == 0) {
            N3Card { Caption(stringResource(R.string.dictation_stats_none)) }
            return@Column
        }
        ListeningStatRow(
            {
                ListeningStatTile(
                    stringResource(R.string.dictation_stat_lines), stats.linesPractised.toString(), it,
                    detail = stringResource(R.string.dictation_stat_attempts, stats.attempts),
                )
            },
            stats.averageListening?.let { v -> @Composable { m: Modifier -> ListeningStatTile(stringResource(R.string.dictation_stat_listening), "${percent(v)}%", m) } },
        )
        stats.averageAccuracy?.let { v ->
            ListeningStatRow({ ListeningStatTile(stringResource(R.string.dictation_stat_accuracy), "${percent(v)}%", it) })
        }
        N3Card {
            val top = stats.errorsByType.entries.sortedByDescending { it.value }.take(3)
            if (top.isNotEmpty()) {
                val labels = top.map { (type, n) -> "${stringResource(typeRes(type))} ($n)" }
                Text(stringResource(R.string.dictation_stats_errors, labels.joinToString(" · ")), style = MaterialTheme.typography.bodyMedium)
            }
            Caption(stringResource(R.string.dictation_stats_note))
        }
    }
}

@Composable
private fun ItemCard(d: DictationEntry, onClick: () -> Unit) {
    val labels = buildList {
        if (d.usable) {
            add(
                if (d.attempts > 0) ListeningLabel(stringResource(R.string.dictation_item_done, d.attempts), TagTone.Accent)
                else ListeningLabel(stringResource(R.string.dictation_item_new), TagTone.Info),
            )
            if (d.hasSimilar) add(ListeningLabel(stringResource(R.string.dictation_item_similar)))
        }
        d.firstListening?.let { add(ListeningLabel(stringResource(R.string.dictation_item_first, percent(it)))) }
    }
    ListeningLessonItem(
        title = d.lessonTitle,
        modifier = Modifier.testTag(ListeningTags.dictationItem(d.lessonId, d.itemId)),
        meta = stringResource(d.questionType?.let(::listeningTypeLabel) ?: R.string.listening_practice_lesson),
        difficulty = d.difficulty,
        labels = labels,
        unavailableReason = if (d.usable) null else stringResource(R.string.dictation_item_unusable),
        onClick = onClick,
        actionHint = stringResource(if (d.attempts > 0) R.string.listening_item_again else R.string.listening_item_start),
    )
}
