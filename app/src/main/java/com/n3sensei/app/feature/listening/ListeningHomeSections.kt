package com.n3sensei.app.feature.listening

import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import com.n3sensei.app.R
import com.n3sensei.app.core.designsystem.component.Caption
import com.n3sensei.app.core.designsystem.component.GlyphSize
import com.n3sensei.app.core.designsystem.component.GlyphTile
import com.n3sensei.app.core.designsystem.component.InfoBanner
import com.n3sensei.app.core.designsystem.component.N3Card
import com.n3sensei.app.core.designsystem.component.Tag
import com.n3sensei.app.core.designsystem.component.TagTone
import com.n3sensei.app.core.designsystem.theme.N3Spacing
import com.n3sensei.app.core.designsystem.theme.japanese
import com.n3sensei.app.domain.listening.ListeningQuestionType
import com.n3sensei.app.feature.listening.ui.ListeningCategoryCard
import com.n3sensei.app.feature.listening.ui.ListeningDimens
import com.n3sensei.app.feature.listening.ui.ListeningPrimaryButton
import com.n3sensei.app.feature.listening.ui.ListeningProgressBar
import com.n3sensei.app.feature.listening.ui.ListeningSectionHeader
import com.n3sensei.app.feature.listening.ui.ListeningTabBar

/** The three parts of the Listening module (docs/LISTENING_UI_DESIGN_SPEC.md §1). */
enum class ListeningHomeTab(@StringRes val titleRes: Int) {
    OVERVIEW(R.string.listening_tab_overview),
    LIBRARY(R.string.listening_tab_library),
    PROGRESS(R.string.listening_tab_progress),
}

/** Everything the home can do; each one is a real route or a ListeningHomeViewModel event. */
internal class HomeCallbacks(
    val onOpenType: (ListeningQuestionType) -> Unit,
    val fixture: FixtureLoadState,
    val onLoadFixture: (() -> Unit)?,
    val packs: PackActions?,
    val onResumeSession: () -> Unit,
    val onOpenChunk: () -> Unit,
    val onOpenDictation: () -> Unit,
    val onOpenQuick: () -> Unit,
    val onOpenDiagnosis: (() -> Unit)?,
    val planActions: PlanActions,
    val onOpenProfile: (() -> Unit)?,
    val library: LibraryUi? = null,
)

/** The Japanese name glyph of each question type, as on the exam paper headings. */
internal val ListeningQuestionType.glyph: String
    get() = when (this) {
        ListeningQuestionType.TASK_BASED -> "課"
        ListeningQuestionType.POINT_COMPREHENSION -> "ポ"
        ListeningQuestionType.SUMMARY_COMPREHENSION -> "概"
        ListeningQuestionType.EXPRESSION -> "発"
        ListeningQuestionType.QUICK_RESPONSE -> "即"
    }

/**
 * Where the learner is in the Listening home: the selected tab and the scroll position of each tab.
 * Saved with the back stack entry (and across process death), and kept above the loading state, so
 * coming back from a practice, a reload of the data or a rotation shows the same tab at the same place.
 */
@Stable
class ListeningHomeNavState internal constructor(initialTab: ListeningHomeTab, private val lists: List<LazyListState>) {
    var tab by mutableStateOf(initialTab)
    fun listState(tab: ListeningHomeTab): LazyListState = lists[tab.ordinal]

    companion object {
        val Saver: Saver<ListeningHomeNavState, Any> = listSaver(
            save = { s -> listOf(s.tab.ordinal) + s.lists.flatMap { listOf(it.firstVisibleItemIndex, it.firstVisibleItemScrollOffset) } },
            restore = { v ->
                ListeningHomeNavState(
                    ListeningHomeTab.entries[v[0]],
                    ListeningHomeTab.entries.map { t -> LazyListState(v[1 + 2 * t.ordinal], v[2 + 2 * t.ordinal]) },
                )
            },
        )
    }
}

@Composable
fun rememberListeningHomeNavState(initialTab: ListeningHomeTab = ListeningHomeTab.OVERVIEW): ListeningHomeNavState =
    rememberSaveable(saver = ListeningHomeNavState.Saver) { ListeningHomeNavState(initialTab, ListeningHomeTab.entries.map { LazyListState() }) }

/**
 * The tabs and, below them, one lazy list for the selected tab (no nested scrolling). The app's
 * own top bar ("Luyện nghe", Up) stays above; the app's bottom navigation is not touched: the tabs
 * are one destination (ListeningHomeRoute), not three.
 */
@Composable
internal fun HomeTabs(data: ListeningHomeUiState, callbacks: HomeCallbacks, nav: ListeningHomeNavState) {
    val tab = nav.tab
    val libraryResults = if (tab == ListeningHomeTab.LIBRARY) rememberLibraryResults(callbacks.library) else null
    Column(Modifier.fillMaxSize()) {
        ListeningTabBar(
            tabs = ListeningHomeTab.entries.map { stringResource(it.titleRes) },
            selectedIndex = tab.ordinal,
            onSelect = { nav.tab = ListeningHomeTab.entries[it] },
            tabTags = ListeningHomeTab.entries.map { ListeningTags.homeTab(it) },
        )
        // One list state per tab: switching tabs keeps where each tab was scrolled to.
        LazyColumn(
            state = nav.listState(tab),
            modifier = Modifier.fillMaxSize().testTag(ListeningTags.HOME_LIST),
            contentPadding = PaddingValues(horizontal = N3Spacing.screen, vertical = N3Spacing.m),
            verticalArrangement = Arrangement.spacedBy(ListeningDimens.itemGap),
        ) {
            when (tab) {
                ListeningHomeTab.OVERVIEW -> overview(data, callbacks)
                ListeningHomeTab.LIBRARY -> library(data, callbacks, libraryResults)
                ListeningHomeTab.PROGRESS -> progress(data, callbacks)
            }
        }
    }
}

/** The first type that has lessons to practise, for the "start" invitation; null when none. */
private fun ListeningHomeUiState.firstReadyType(): ListeningQuestionType? = ListeningQuestionType.entries.firstOrNull { (lessonsByType[it] ?: 0) > 0 }

private fun LazyListScope.overview(data: ListeningHomeUiState, c: HomeCallbacks) {
    if (data.hasUnreviewedContent) {
        item("unreviewed") { InfoBanner(stringResource(R.string.listening_unreviewed_banner), Modifier.testTag(ListeningTags.UNREVIEWED)) }
    }
    item("header") { Header() }
    val plan = data.plan?.takeIf { data.totalLessons > 0 }
    // Today's goal: the plan's own progress (items done of planned), never an invented target.
    if (plan != null && plan.plan.items.isNotEmpty()) item("goal") { DailyGoal(plan) }
    if (plan != null) {
        item("coach") {
            DailyPlanCard(
                plan, c.planActions,
                newLearner = data.attemptCount == 0,
                showTotal = plan.plan.items.isEmpty(),
                onStartBasic = data.firstReadyType()?.let { t -> { c.onOpenType(t) } },
            )
        }
    }
    data.openSession?.let { open -> item("resume") { ResumeCard(open, c.onResumeSession) } }
    if (!data.hasInstalledLessons) {
        item("empty") { EmptyCard(c.fixture, c.onLoadFixture) }
        if (c.packs != null) item("packs") { PackSection(c.packs, data.packs) }
    }
    item("skills-header") { ListeningSectionHeader(stringResource(R.string.listening_home_skills)) }
    item("skills") { SkillGrid(data, c) }
    item("types-header") {
        Column {
            ListeningSectionHeader(stringResource(R.string.listening_section_types))
            Caption(stringResource(R.string.listening_section_types_caption))
        }
    }
    item("types") { TypeList(data, c.onOpenType) }
}

private fun LazyListScope.library(data: ListeningHomeUiState, c: HomeCallbacks, results: List<LibraryLesson>?) {
    librarySection(c.library, results, c.onOpenType)
    if (c.packs != null) item("packs") { PackSection(c.packs, data.packs) }
}

private fun LazyListScope.progress(data: ListeningHomeUiState, c: HomeCallbacks) {
    item("progress-header") { ListeningSectionHeader(stringResource(R.string.listening_section_progress)) }
    item("progress") { N3Card(modifier = Modifier.testTag(ListeningTags.PROGRESS)) { ProgressLines(data.attemptCount, data.results) } }
    data.skills?.let { s -> item("skills") { SkillProfileCard(s, onOpen = c.onOpenProfile) } }
    c.onOpenDiagnosis?.let { open -> item("diagnosis") { DiagnosisEntryCard(open) } }
}

@Composable
private fun Header() {
    Column(Modifier.fillMaxWidth().testTag(ListeningTags.HOME_HEADER).padding(top = N3Spacing.xs)) {
        Text(
            stringResource(R.string.listening_home_heading),
            style = MaterialTheme.typography.headlineSmall.japanese(),
            color = MaterialTheme.colorScheme.onBackground,
            modifier = Modifier.semantics { heading() },
        )
        Caption(stringResource(R.string.listening_home_subheading))
    }
}

@Composable
private fun DailyGoal(ui: PlanUi) {
    val plan = ui.plan
    val done = plan.items.count { it.done }
    N3Card(modifier = Modifier.testTag(ListeningTags.DAILY_GOAL)) {
        Text(stringResource(R.string.listening_home_goal_title), style = MaterialTheme.typography.titleSmall)
        val text = stringResource(R.string.listening_home_goal_progress, done, plan.items.size, plan.plannedMinutes)
        ListeningProgressBar(done.toFloat() / plan.items.size, contentDescription = text)
        Caption(text)
    }
}

@Composable
private fun ResumeCard(open: OpenSessionInfo, onResume: () -> Unit) {
    N3Card(modifier = Modifier.testTag(ListeningTags.RESUME)) {
        Text(stringResource(R.string.listening_resume_title), style = MaterialTheme.typography.titleMedium)
        val progress = stringResource(
            if (open.examConditions) R.string.listening_resume_progress_exam else R.string.listening_resume_progress_practice,
            open.answered, open.total,
        )
        if (open.total > 0) ListeningProgressBar(open.answered.toFloat() / open.total, contentDescription = progress)
        Caption(progress)
        ListeningPrimaryButton(stringResource(R.string.listening_resume_action), onResume)
    }
}

/** Chunk, Quick Response, Dictation and today's plan. "Hiểu câu dài" is what Chunk Listening trains, so it has no tile of its own. */
private fun modeItems() = listOf(ListeningPracticeMode.CHUNK, ListeningPracticeMode.QUICK_RESPONSE, ListeningPracticeMode.DICTATION, ListeningPracticeMode.PERSONALIZED)

/** Two columns; one at a large font or on a narrow screen so nothing is cut. */
@Composable
private fun SkillGrid(data: ListeningHomeUiState, c: HomeCallbacks) {
    val oneColumn = LocalDensity.current.fontScale >= 1.3f || LocalConfiguration.current.screenWidthDp < 360
    val modes = modeItems()
    Column(verticalArrangement = Arrangement.spacedBy(ListeningDimens.itemGap)) {
        if (oneColumn) {
            modes.forEach { ModeCard(it, data, c, tile = false) }
        } else {
            modes.chunked(2).forEach { pair ->
                Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(ListeningDimens.itemGap)) {
                    pair.forEach { ModeCard(it, data, c, tile = true, modifier = Modifier.weight(1f).fillMaxHeight()) }
                }
            }
        }
    }
}

/** A practice mode; opens its route only when there is something to practise (same rule as before). */
@Composable
private fun ModeCard(mode: ListeningPracticeMode, data: ListeningHomeUiState, c: HomeCallbacks, tile: Boolean, modifier: Modifier = Modifier) {
    val title = stringResource(mode.titleRes)
    val description = stringResource(if (mode == ListeningPracticeMode.CHUNK && tile) R.string.listening_grid_chunk else mode.descriptionRes)
    val tagged = modifier.testTag(ListeningTags.mode(mode))
    when (mode) {
        ListeningPracticeMode.CHUNK -> {
            val info = data.chunk
            ListeningCategoryCard(
                mode.glyph, title, description, c.onOpenChunk, tagged,
                countLabel = stringResource(R.string.chunk_home_drills, info.drillCount),
                stat = info.stats.takeIf { it.drillsPractised > 0 }?.let { st ->
                    { Caption(stringResource(R.string.chunk_home_progress, st.drillsPractised, st.newSentences.correct, st.newSentences.answered), Modifier.testTag(ListeningTags.CHUNK_STATS)) }
                },
                enabled = info.drillCount > 0,
                disabledReason = stringResource(R.string.chunk_home_no_drills),
                tile = tile,
            )
        }
        ListeningPracticeMode.DICTATION -> {
            val info = data.dictation
            ListeningCategoryCard(
                mode.glyph, title, description, c.onOpenDictation, tagged,
                countLabel = stringResource(R.string.dictation_home_items, info.itemCount),
                stat = info.stats.averageListening?.let { avg ->
                    { Caption(stringResource(R.string.dictation_home_progress, info.stats.linesPractised, percent(avg)), Modifier.testTag(ListeningTags.DICTATION_HOME_STATS)) }
                },
                enabled = info.itemCount > 0,
                disabledReason = stringResource(R.string.dictation_home_no_items),
                tile = tile,
            )
        }
        ListeningPracticeMode.QUICK_RESPONSE -> {
            val info = data.quick
            ListeningCategoryCard(
                mode.glyph, title, description, c.onOpenQuick, tagged,
                countLabel = stringResource(R.string.quick_home_lines, info.lineCount),
                stat = info.tally.accuracy?.let { acc ->
                    { Caption(stringResource(R.string.quick_home_progress, info.tally.answered, percent(acc)), Modifier.testTag(ListeningTags.QUICK_HOME_STATS)) }
                },
                enabled = info.lineCount > 0,
                disabledReason = stringResource(R.string.quick_home_no_lines),
                tile = tile,
            )
        }
        ListeningPracticeMode.PERSONALIZED -> {
            // Today's plan: opens its next item; nothing to open without a plan or once it is done.
            val plan = data.plan?.plan
            val next = plan?.next
            val left = plan?.items?.count { !it.done } ?: 0
            ListeningCategoryCard(
                mode.glyph, title, description, { next?.let(c.planActions.onOpen) }, tagged,
                countLabel = stringResource(R.string.personal_home_left, left),
                enabled = next != null,
                disabledReason = stringResource(if (plan == null || plan.items.isEmpty()) R.string.personal_home_no_plan else R.string.personal_home_done),
                tile = tile,
            )
        }
    }
}

/** The five JLPT N3 types with the number of lessons that can be practised now (incomplete ones are not counted). */
@Composable
private fun TypeList(data: ListeningHomeUiState, onOpenType: (ListeningQuestionType) -> Unit) {
    N3Card(contentPadding = PaddingValues(vertical = N3Spacing.xs), verticalArrangement = Arrangement.Top) {
        ListeningQuestionType.entries.forEachIndexed { i, type ->
            if (i > 0) HorizontalDivider()
            TypeRow(type, data.lessonsByType[type] ?: 0) { onOpenType(type) }
        }
    }
}

/** A question type: opens its lesson list when it has lessons, otherwise says it has none (disabled). */
@Composable
private fun TypeRow(type: ListeningQuestionType, count: Int, onClick: () -> Unit) {
    val enabled = count > 0
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = ListeningDimens.minTouchTarget)
            .testTag(ListeningTags.type(type))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = N3Spacing.l, vertical = N3Spacing.s),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(N3Spacing.m),
    ) {
        GlyphTile(type.glyph, size = GlyphSize.Small, decorative = true)
        Column(Modifier.weight(1f)) {
            Text(type.jlptName, style = MaterialTheme.typography.titleMedium.japanese())
            Text(stringResource(listeningTypeLabel(type)), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Tag(
            if (enabled) stringResource(R.string.listening_type_lessons, count) else stringResource(R.string.listening_type_no_lessons),
            tone = if (enabled) TagTone.Accent else TagTone.Neutral,
        )
    }
}
