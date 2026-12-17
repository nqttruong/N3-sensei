package com.n3sensei.app.feature.listening

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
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
import com.n3sensei.app.feature.listening.ui.ListeningAction
import com.n3sensei.app.feature.listening.ui.ListeningCoachCard
import com.n3sensei.app.feature.listening.ui.ListeningDimens
import com.n3sensei.app.feature.listening.ui.ListeningEmptyState
import com.n3sensei.app.feature.listening.ui.ListeningPrimaryButton
import com.n3sensei.app.feature.listening.ui.ListeningScreenHeader
import com.n3sensei.app.feature.listening.ui.ListeningScreenSkeleton
import com.n3sensei.app.feature.listening.ui.ListeningSectionHeader
import com.n3sensei.app.feature.listening.ui.ListeningStatRow
import com.n3sensei.app.feature.listening.ui.ListeningStatTile
import com.n3sensei.app.feature.listening.ui.ListeningStateBadge
import com.n3sensei.app.feature.listening.ui.ListeningVisualState
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import com.n3sensei.app.core.designsystem.component.Caption
import com.n3sensei.app.core.designsystem.component.InfoBanner
import com.n3sensei.app.core.designsystem.component.N3Card
import com.n3sensei.app.core.designsystem.component.Tag
import com.n3sensei.app.core.designsystem.component.TagTone
import com.n3sensei.app.core.designsystem.theme.N3Spacing
import com.n3sensei.app.core.ui.state.LoadingContent
import com.n3sensei.app.domain.listening.LessonScope
import com.n3sensei.app.domain.listening.ListeningLesson
import com.n3sensei.app.domain.listening.ListeningLessonFilter
import com.n3sensei.app.domain.listening.ListeningMode
import com.n3sensei.app.domain.listening.ListeningQuestionType
import com.n3sensei.app.domain.listening.ListeningResponseFunction
import com.n3sensei.app.domain.listening.ListeningSlotState
import com.n3sensei.app.domain.listening.quick.QuickResponseMode
import com.n3sensei.app.domain.listening.quick.QuickResponseResult
import com.n3sensei.app.domain.listening.quick.QuickResponseSetup
import com.n3sensei.app.domain.listening.quick.QuickResponseStats
import com.n3sensei.app.domain.listening.quick.QuickTally
import com.n3sensei.app.domain.listening.quick.ReflexVerdict
import com.n3sensei.app.domain.repository.ListeningContentRepository
import com.n3sensei.app.domain.repository.ListeningProgressRepository
import java.util.Locale
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** The quick-response session left open: [answered] of [total] lines done. */
data class OpenQuickSession(val answered: Int, val total: Int, val setup: QuickResponseSetup)

data class QuickResponseHomeData(
    val lines: List<ListeningLesson>,
    val stats: QuickResponseStats,
    val open: OpenQuickSession?,
) {
    /** Installed lines per function (only functions with lines). */
    val byFunction: Map<ListeningResponseFunction, Int>
        get() = ListeningResponseFunction.entries.associateWith { f -> lines.count { f in it.responseFunctions } }.filterValues { it > 0 }

    fun available(function: ListeningResponseFunction?): Int = if (function == null) lines.size else byFunction[function] ?: 0
}

/** Loads what the quick-response screens show: installed lines, every quick answer stored (with its session's mode), the open session. */
object QuickResponseData {
    suspend fun load(content: ListeningContentRepository, progress: ListeningProgressRepository): QuickResponseHomeData {
        // Lines that can be practised (content complete, files on the device): what a session can take.
        val notReady = content.unavailableLessons(LessonScope.JLPT)
        val lines = content.lessons(ListeningLessonFilter(questionType = ListeningQuestionType.QUICK_RESPONSE))
            .filter { it.id !in notReady }.mapNotNull { content.lesson(it.id) }.filter { it.questions.isNotEmpty() }
        val byId = lines.associateBy { it.id }
        val attempts = progress.attemptsOfMode(ListeningMode.QUICK_RESPONSE)
        val modes = attempts.mapNotNull { it.answer.sessionId }.distinct()
            .associateWith { id -> progress.session(id)?.let { QuickResponseMode.fromOptions(it.options) } }
        val results = attempts.mapNotNull { a ->
            val mode = a.answer.sessionId?.let { modes[it] } ?: QuickResponseMode.BEGINNER
            val l = byId[a.lessonId]
            QuickResponseResult.of(a, mode, l?.difficulty, l?.responseFunctions.orEmpty())
        }
        val open = progress.openSession(ListeningMode.QUICK_RESPONSE)?.let { s ->
            val usable = s.slots.filter { it.state != ListeningSlotState.UNAVAILABLE }
            OpenQuickSession(usable.count { it.state == ListeningSlotState.ANSWERED }, usable.size, QuickResponseSetup.fromOptions(s.options))
        }?.takeIf { it.answered < it.total }
        return QuickResponseHomeData(lines, QuickResponseStats.of(results), open)
    }
}

sealed interface QuickResponseHomeUi {
    data object Loading : QuickResponseHomeUi

    data class Ready(val data: QuickResponseHomeData, val setup: QuickResponseSetup) : QuickResponseHomeUi
}

/** The setup screen: choose the mode, the length and the situations; see the analysis; resume an open session. */
class QuickResponseHomeViewModel(
    private val content: ListeningContentRepository,
    private val progress: ListeningProgressRepository,
) : ViewModel() {
    private val _ui = MutableStateFlow<QuickResponseHomeUi>(QuickResponseHomeUi.Loading)
    val ui: StateFlow<QuickResponseHomeUi> = _ui.asStateFlow()
    private var setup = QuickResponseSetup()

    init { refresh() }

    /** Reloads (back from a session). */
    fun refresh() {
        viewModelScope.launch { _ui.value = QuickResponseHomeUi.Ready(QuickResponseData.load(content, progress), setup) }
    }

    fun setMode(mode: QuickResponseMode) = update(setup.copy(mode = mode))

    fun setCount(count: Int) = update(setup.copy(count = count))

    fun setFunction(function: ListeningResponseFunction?) = update(setup.copy(function = function))

    private fun update(s: QuickResponseSetup) {
        setup = s
        (_ui.value as? QuickResponseHomeUi.Ready)?.let { _ui.value = it.copy(setup = s) }
    }
}

@Composable
fun QuickResponseHomeScreen(
    viewModel: QuickResponseHomeViewModel,
    onStart: (QuickResponseSetup) -> Unit,
    onResume: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val ui by viewModel.ui.collectAsStateWithLifecycle()
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.refresh() }
    QuickResponseHomeContent(ui, viewModel::setMode, viewModel::setCount, viewModel::setFunction, onStart, onResume, modifier)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun QuickResponseHomeContent(
    ui: QuickResponseHomeUi,
    onMode: (QuickResponseMode) -> Unit,
    onCount: (Int) -> Unit,
    onFunction: (ListeningResponseFunction?) -> Unit,
    onStart: (QuickResponseSetup) -> Unit,
    onResume: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier.fillMaxSize().testTag(ListeningTags.QUICK_HOME)) {
        val ready = ui as? QuickResponseHomeUi.Ready ?: return@Column ListeningScreenSkeleton()
        val data = ready.data
        val setup = ready.setup
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = N3Spacing.screen, vertical = N3Spacing.m),
            verticalArrangement = Arrangement.spacedBy(N3Spacing.m),
        ) {
            ListeningScreenHeader("速", stringResource(R.string.quick_home_heading), subtitle = stringResource(R.string.quick_vs_exam_note))

            data.open?.let { open ->
                ListeningCoachCard(
                    heading = stringResource(R.string.quick_resume_title),
                    title = stringResource(R.string.quick_resume_progress, open.answered, open.total, stringResource(modeRes(open.setup.mode))),
                    reasons = emptyList(),
                    action = ListeningAction(stringResource(R.string.listening_resume_action), onResume),
                    modifier = Modifier.testTag(ListeningTags.QUICK_RESUME),
                )
            }

            if (data.lines.isEmpty()) {
                ListeningEmptyState(stringResource(R.string.quick_no_lines_title), stringResource(R.string.quick_no_lines), glyph = "速")
                return@Column
            }

            ListeningSectionHeader(stringResource(R.string.quick_setup_title))
            N3Card(verticalArrangement = Arrangement.spacedBy(N3Spacing.m)) {
                SetupGroup(stringResource(R.string.quick_mode)) {
                    QuickResponseMode.entries.forEach { m ->
                        FilterChip(
                            selected = setup.mode == m, onClick = { onMode(m) }, label = { Text(stringResource(modeRes(m))) },
                            modifier = Modifier.heightIn(min = ListeningDimens.minTouchTarget).testTag(ListeningTags.quickMode(m)),
                        )
                    }
                }
                Caption(modeExplanation(setup.mode), Modifier.testTag(ListeningTags.QUICK_MODE_NOTE))
                SetupGroup(stringResource(R.string.quick_situations)) {
                    FilterChip(
                        selected = setup.function == null, onClick = { onFunction(null) },
                        label = { Text(stringResource(R.string.quick_function_all, data.lines.size)) },
                        modifier = Modifier.heightIn(min = ListeningDimens.minTouchTarget).testTag(ListeningTags.quickFunction(null)),
                    )
                    data.byFunction.forEach { (f, n) ->
                        FilterChip(
                            selected = setup.function == f, onClick = { onFunction(f) },
                            label = { Text(stringResource(R.string.quick_function_count, stringResource(functionRes(f)), n)) },
                            modifier = Modifier.heightIn(min = ListeningDimens.minTouchTarget).testTag(ListeningTags.quickFunction(f)),
                        )
                    }
                }
                SetupGroup(stringResource(R.string.quick_count)) {
                    QuickResponseSetup.COUNTS.forEach { c ->
                        FilterChip(
                            selected = setup.count == c, onClick = { onCount(c) }, label = { Text(stringResource(R.string.quick_count_value, c)) },
                            modifier = Modifier.heightIn(min = ListeningDimens.minTouchTarget).testTag(ListeningTags.quickCount(c)),
                        )
                    }
                }
                val available = data.available(setup.function)
                if (available < setup.count) {
                    // Fewer lines than asked: said plainly; a line is never repeated to fill the session.
                    ListeningStateBadge(ListeningVisualState.WARNING, Modifier.testTag(ListeningTags.QUICK_SHORT), stringResource(R.string.quick_count_short, available))
                }
                ListeningPrimaryButton(
                    stringResource(R.string.quick_start, minOf(available, setup.count)),
                    onClick = { onStart(setup) },
                    enabled = available > 0,
                    modifier = Modifier.fillMaxWidth().testTag(ListeningTags.QUICK_START),
                )
                if (data.open != null) Caption(stringResource(R.string.quick_start_replaces_open))
            }

            QuickStatsCard(data.stats, Modifier.testTag(ListeningTags.QUICK_STATS))
        }
    }
}

/** A labelled row of choice chips in a setup card. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SetupGroup(label: String, chips: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(N3Spacing.xs)) {
        Text(label, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(N3Spacing.xs)) { chips() }
    }
}

/**
 * Accuracy and response time by difficulty, function and mode; the reflex verdict; fast wrong answers.
 * Only from stored answers: before the first answer it says so and shows no figure.
 */
@Composable
fun QuickStatsCard(stats: QuickResponseStats, modifier: Modifier = Modifier, title: Int = R.string.quick_stats_title) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(N3Spacing.s)) {
        ListeningSectionHeader(stringResource(title))
        val total = stats.total
        if (total.answered == 0) {
            N3Card { Caption(stringResource(R.string.quick_stats_none)) }
            return@Column
        }
        ListeningStatRow(
            {
                ListeningStatTile(
                    stringResource(R.string.quick_stat_accuracy), "${percent(total.accuracy ?: 0.0)}%", it,
                    detail = stringResource(R.string.quick_stat_accuracy_detail, total.correct, total.answered) +
                        if (total.timedOut > 0) " · " + stringResource(R.string.quick_tally_timeouts, total.timedOut) else "",
                )
            },
            total.medianCorrectMs?.let { ms -> @Composable { m: Modifier -> ListeningStatTile(stringResource(R.string.quick_stat_median), stringResource(R.string.quick_stat_seconds, seconds(ms)), m) } },
        )
        ListeningStateBadge(ListeningVisualState.INFO, Modifier.testTag(ListeningTags.QUICK_VERDICT), stringResource(verdictRes(stats.verdict)))
        if (total.fastWrong > 0) {
            ListeningStateBadge(ListeningVisualState.WARNING, Modifier.testTag(ListeningTags.QUICK_FAST_WRONG), stringResource(R.string.quick_fast_wrong, total.fastWrong))
        }
        N3Card {
            Caption(stringResource(R.string.quick_time_rule))
            if (stats.byDifficulty.isNotEmpty()) {
                Text(stringResource(R.string.quick_by_difficulty), style = MaterialTheme.typography.labelLarge)
                stats.byDifficulty.forEach { (d, t) ->
                    Text(stringResource(R.string.quick_difficulty_line, d, tallyLine(t)), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.testTag(ListeningTags.quickDifficulty(d)))
                }
            }
            if (stats.byFunction.isNotEmpty()) {
                Text(stringResource(R.string.quick_by_function), style = MaterialTheme.typography.labelLarge)
                stats.byFunction.forEach { (f, t) ->
                    Text(stringResource(R.string.quick_function_line, stringResource(functionRes(f)), t.correct, t.answered), style = MaterialTheme.typography.bodySmall)
                }
            }
            if (stats.byMode.size > 1) {
                Text(stringResource(R.string.quick_by_mode), style = MaterialTheme.typography.labelLarge)
                stats.byMode.forEach { (m, t) -> Text(stringResource(R.string.quick_difficulty_mode_line, stringResource(modeRes(m)), tallyLine(t)), style = MaterialTheme.typography.bodySmall) }
            }
        }
    }
}

/** "7/9 đúng (78%) · câu đúng: trung vị 2,4 giây · 1 hết giờ". */
@Composable
internal fun tallyLine(t: QuickTally): String {
    val parts = mutableListOf(stringResource(R.string.quick_tally_correct, t.correct, t.answered, percent(t.accuracy ?: 0.0)))
    t.medianCorrectMs?.let { parts += stringResource(R.string.quick_tally_median, seconds(it)) }
    if (t.timedOut > 0) parts += stringResource(R.string.quick_tally_timeouts, t.timedOut)
    return parts.joinToString(" · ")
}

internal fun seconds(ms: Long): String = String.format(Locale.forLanguageTag("vi"), "%.1f", ms / 1000.0)

@Composable
private fun modeExplanation(mode: QuickResponseMode): String = when (mode) {
    QuickResponseMode.BEGINNER -> stringResource(R.string.quick_mode_beginner_note)
    QuickResponseMode.STANDARD -> stringResource(R.string.quick_mode_standard_note, mode.rules.maxListens ?: 0)
    QuickResponseMode.CHALLENGE -> stringResource(
        R.string.quick_mode_challenge_note,
        seconds(mode.timeLimitMs(1)!!), seconds(mode.timeLimitMs(5)!!),
    )
}

@StringRes
internal fun modeRes(mode: QuickResponseMode): Int = when (mode) {
    QuickResponseMode.BEGINNER -> R.string.quick_mode_beginner
    QuickResponseMode.STANDARD -> R.string.quick_mode_standard
    QuickResponseMode.CHALLENGE -> R.string.quick_mode_challenge
}

@StringRes
internal fun functionRes(f: ListeningResponseFunction): Int = when (f) {
    ListeningResponseFunction.REQUEST -> R.string.quick_function_request
    ListeningResponseFunction.PERMISSION -> R.string.quick_function_permission
    ListeningResponseFunction.REFUSAL -> R.string.quick_function_refusal
    ListeningResponseFunction.AGREEMENT -> R.string.quick_function_agreement
    ListeningResponseFunction.SUGGESTION -> R.string.quick_function_suggestion
    ListeningResponseFunction.CLARIFICATION -> R.string.quick_function_clarification
    ListeningResponseFunction.HONORIFIC -> R.string.quick_function_honorific
    ListeningResponseFunction.WORK -> R.string.quick_function_work
    ListeningResponseFunction.DAILY_LIFE -> R.string.quick_function_daily_life
}

@StringRes
internal fun verdictRes(v: ReflexVerdict): Int = when (v) {
    ReflexVerdict.NOT_ENOUGH_DATA -> R.string.quick_verdict_not_enough
    ReflexVerdict.ACCURACY_FIRST -> R.string.quick_verdict_accuracy_first
    ReflexVerdict.ACCURATE_BUT_SLOW -> R.string.quick_verdict_accurate_slow
    ReflexVerdict.GOOD_REFLEX -> R.string.quick_verdict_good
    ReflexVerdict.BUILDING -> R.string.quick_verdict_building
}

@Composable
internal fun FunctionTags(functions: Set<ListeningResponseFunction>) {
    if (functions.isEmpty()) return
    FlowRowTags(functions.map { stringResource(functionRes(it)) })
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FlowRowTags(labels: List<String>) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(N3Spacing.xs)) { labels.forEach { Tag(it, tone = TagTone.Info) } }
}

@Composable
internal fun BackButton(onBack: () -> Unit) {
    OutlinedButton(onClick = onBack) { Text(stringResource(R.string.listening_session_back)) }
}
