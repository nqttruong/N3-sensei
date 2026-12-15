package com.n3sensei.app.feature.listening

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import com.n3sensei.app.R
import com.n3sensei.app.core.designsystem.component.Caption
import com.n3sensei.app.core.designsystem.component.TagTone
import com.n3sensei.app.core.designsystem.theme.N3Spacing
import com.n3sensei.app.core.ui.state.UiState
import com.n3sensei.app.domain.listening.ContentReviewStatus
import com.n3sensei.app.domain.listening.ListeningLessonSummary
import com.n3sensei.app.domain.listening.ListeningQuestionType
import com.n3sensei.app.domain.listening.session.DifficultyBand
import com.n3sensei.app.domain.listening.session.SessionConditions
import com.n3sensei.app.feature.listening.ui.ListeningAction
import com.n3sensei.app.feature.listening.ui.ListeningEmptyState
import com.n3sensei.app.feature.listening.ui.ListeningErrorState
import com.n3sensei.app.feature.listening.ui.ListeningLabel
import com.n3sensei.app.feature.listening.ui.ListeningLessonItem
import com.n3sensei.app.feature.listening.ui.ListeningLoadingSkeleton
import com.n3sensei.app.feature.listening.ui.ListeningStateBadge
import com.n3sensei.app.feature.listening.ui.ListeningVisualState

/** The library's state and events, for the Library tab of the home (null in previews and tests that do not need it). */
class LibraryUi(
    val state: UiState<LibraryData>,
    val filters: LibraryFilters,
    val onFilters: (LibraryFilters) -> Unit,
    val onRetry: () -> Unit,
    /** Opens a session of this one lesson in the given conditions (the existing ListeningSessionRoute). */
    val onStart: (ListeningLessonSummary, SessionConditions) -> Unit,
)

/** The lessons that pass the search and filters; null while the library is not loaded. Computed here: labels are resources. */
@Composable
internal fun rememberLibraryResults(ui: LibraryUi?): List<LibraryLesson>? {
    val data = (ui?.state as? UiState.Success)?.data ?: return null
    val resources = LocalContext.current.resources
    val locale = LocalConfiguration.current.locales[0]
    val texts = remember(data, locale) {
        data.lessons.associate { l ->
            val s = l.summary
            l.summary.id to listOfNotNull(
                s.title, s.questionType.jlptName, resources.getString(listeningTypeLabel(s.questionType)),
                s.topic, topicLabelRes(s.topic)?.let(resources::getString), l.script,
            ).joinToString("\n")
        }
    }
    return remember(data, ui.filters, texts) { LibrarySearch.apply(data.lessons, ui.filters) { texts[it.summary.id].orEmpty() } }
}

/** Header, search, filters, count and lessons of the Library tab. */
internal fun LazyListScope.librarySection(ui: LibraryUi?, results: List<LibraryLesson>?, onOpenType: (ListeningQuestionType) -> Unit) {
    item("lib-header") {
        Column(Modifier.fillMaxWidth().padding(top = N3Spacing.xs)) {
            Text(
                stringResource(R.string.listening_library_title),
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onBackground,
                modifier = Modifier.semantics { heading() },
            )
            Caption(stringResource(R.string.listening_library_caption))
        }
    }
    if (ui == null) return
    val data = (ui.state as? UiState.Success)?.data
    item("lib-search") { SearchField(ui) }
    item("lib-filters") { Filters(ui, data?.topics.orEmpty()) }
    when (val state = ui.state) {
        is UiState.Loading -> item("lib-loading") { ListeningLoadingSkeleton(rows = 3) }
        is UiState.Error -> item("lib-error") {
            ListeningErrorState(stringResource(R.string.listening_library_error), onRetry = ui.onRetry)
        }
        is UiState.Success -> {
            val shown = results.orEmpty()
            item("lib-count") { Count(ui, state.data, shown.size, onOpenType) }
            if (shown.isEmpty()) {
                item("lib-no-match") {
                    ListeningEmptyState(
                        stringResource(R.string.listening_library_no_match_title),
                        stringResource(R.string.listening_library_no_match_text),
                        modifier = Modifier.testTag(ListeningTags.LIBRARY_NO_MATCH),
                        glyph = "聴",
                        action = ListeningAction(stringResource(R.string.listening_library_reset), { ui.onFilters(LibraryFilters()) }),
                    )
                }
            } else {
                items(shown, key = { "lesson-" + it.summary.id }) { LibraryItem(it, ui) }
            }
        }
        else -> item("lib-empty") {
            ListeningEmptyState(
                stringResource(R.string.listening_library_empty_title),
                stringResource(R.string.listening_library_empty_text),
                modifier = Modifier.testTag(ListeningTags.LIBRARY_EMPTY),
                glyph = "聴",
            )
        }
    }
}

/** Search text kept on screen as typed; the library filters on each change. */
@Composable
private fun SearchField(ui: LibraryUi) {
    var text by rememberSaveable { mutableStateOf(ui.filters.query) }
    // A reset (or a restored state) changes the query from outside.
    LaunchedEffect(ui.filters.query) { if (ui.filters.query != text) text = ui.filters.query }
    val focus = LocalFocusManager.current
    OutlinedTextField(
        value = text,
        onValueChange = {
            text = it
            ui.onFilters(ui.filters.copy(query = it))
        },
        modifier = Modifier.fillMaxWidth().testTag(ListeningTags.LIBRARY_SEARCH),
        label = { Text(stringResource(R.string.listening_library_search)) },
        placeholder = { Text(stringResource(R.string.listening_library_search_hint)) },
        leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
        trailingIcon = if (text.isNotEmpty()) {
            {
                IconButton(
                    onClick = {
                        text = ""
                        ui.onFilters(ui.filters.copy(query = ""))
                    },
                    modifier = Modifier.testTag(ListeningTags.LIBRARY_CLEAR),
                ) { Icon(Icons.Filled.Clear, contentDescription = stringResource(R.string.listening_library_clear)) }
            }
        } else {
            null
        },
        singleLine = true,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
    )
}

/** One row of chips per filter, scrolling sideways (each row stays one line, also at a large font). */
@Composable
private fun Filters(ui: LibraryUi, topics: List<String>) {
    val f = ui.filters
    val all = stringResource(R.string.listening_setup_all)
    Column(verticalArrangement = Arrangement.spacedBy(N3Spacing.xs)) {
        ChipRow(stringResource(R.string.listening_library_filter_type)) {
            Chip(all, f.type == null, ListeningTags.libraryType(null)) { ui.onFilters(f.copy(type = null)) }
            ListeningQuestionType.entries.forEach { t ->
                Chip(t.jlptName, f.type == t, ListeningTags.libraryType(t)) { ui.onFilters(f.copy(type = t)) }
            }
        }
        ChipRow(stringResource(R.string.listening_library_filter_difficulty)) {
            DifficultyBand.entries.forEach { d ->
                Chip(stringResource(difficultyRes(d)), f.difficulty == d, ListeningTags.libraryDifficulty(d)) { ui.onFilters(f.copy(difficulty = d)) }
            }
        }
        if (topics.size > 1) {
            ChipRow(stringResource(R.string.listening_library_filter_topic)) {
                Chip(all, f.topic == null, ListeningTags.libraryTopic(null)) { ui.onFilters(f.copy(topic = null)) }
                topics.forEach { t -> Chip(topicLabel(t), f.topic == t, ListeningTags.libraryTopic(t)) { ui.onFilters(f.copy(topic = t)) } }
            }
        }
        ChipRow(stringResource(R.string.listening_library_filter_status)) {
            Chip(all, f.status == null, ListeningTags.libraryStatus(null)) { ui.onFilters(f.copy(status = null)) }
            LibraryStatus.entries.forEach { s ->
                Chip(stringResource(s.labelRes), f.status == s, ListeningTags.libraryStatus(s)) { ui.onFilters(f.copy(status = s)) }
            }
        }
    }
}

@Composable
private fun ChipRow(label: String, chips: @Composable () -> Unit) {
    Column {
        Caption(label)
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(N3Spacing.xs)) { chips() }
    }
}

@Composable
private fun Chip(text: String, selected: Boolean, tag: String, onClick: () -> Unit) {
    FilterChip(selected = selected, onClick = onClick, label = { Text(text) }, modifier = Modifier.testTag(tag))
}

@Composable
private fun Count(ui: LibraryUi, data: LibraryData, shown: Int, onOpenType: (ListeningQuestionType) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(N3Spacing.xs)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (ui.filters.active) {
                    stringResource(R.string.listening_library_count_filtered, shown, data.lessons.size)
                } else {
                    stringResource(R.string.listening_library_count, data.lessons.size)
                },
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.weight(1f).testTag(ListeningTags.LIBRARY_COUNT),
            )
            TextButton(onClick = { ui.onFilters(LibraryFilters()) }, enabled = ui.filters.active, modifier = Modifier.testTag(ListeningTags.LIBRARY_RESET)) {
                Text(stringResource(R.string.listening_library_reset))
            }
        }
        if (data.notReady > 0) Caption(stringResource(R.string.listening_library_not_ready, data.notReady), Modifier.testTag(ListeningTags.LIBRARY_NOT_READY))
        // A session of several lessons of one type (difficulty, topic, count, exam conditions): the existing setup screen.
        ui.filters.type?.let { t ->
            OutlinedButton(onClick = { onOpenType(t) }, modifier = Modifier.testTag(ListeningTags.LIBRARY_TYPE_SESSION)) {
                Text(stringResource(R.string.listening_library_type_session, t.jlptName))
            }
        }
    }
}

@Composable
private fun LibraryItem(l: LibraryLesson, ui: LibraryUi) {
    val s = l.summary
    val (japanese, other) = LibrarySearch.splitTitle(s.title)
    val typeName = stringResource(listeningTypeLabel(s.questionType))
    ListeningLessonItem(
        title = japanese ?: other ?: s.title,
        japaneseTitle = japanese != null,
        subtitle = other.takeIf { japanese != null },
        modifier = Modifier.testTag(ListeningTags.libraryLesson(s.id)),
        labels = buildList {
            add(ListeningLabel(if (s.questionType.jlptName in s.title) typeName else "${s.questionType.jlptName} · $typeName", TagTone.Accent))
            // The topic, unless the title already says it (e.g. "課題理解 01 · Công việc").
            val topic = topicLabel(s.topic)
            if (other == null || LibrarySearch.normalize(topic) !in LibrarySearch.normalize(other)) add(ListeningLabel(topic))
            if (s.reviewStatus != ContentReviewStatus.APPROVED) add(ListeningLabel(stringResource(R.string.listening_lesson_unreviewed)))
            if (l.mockAudio) add(ListeningLabel(stringResource(R.string.listening_library_mock)))
        },
        difficulty = s.difficulty,
        // Duration as stated by the pack and checked against the audio file at install; not shown when unknown.
        meta = listOfNotNull(
            s.durationMs.takeIf { it > 0 }?.let(::formatDuration),
            stringResource(R.string.listening_library_questions, s.questionCount),
        ).joinToString(" · "),
        status = {
            ListeningStateBadge(
                when (l.status) {
                    LibraryStatus.NEW -> ListeningVisualState.INFO
                    LibraryStatus.IN_PROGRESS -> ListeningVisualState.LOADING
                    LibraryStatus.DONE -> ListeningVisualState.CORRECT
                },
                label = stringResource(l.status.labelRes),
                modifier = Modifier.testTag(ListeningTags.libraryLessonStatus(s.id)),
            )
        },
        actions = listOf(
            ListeningAction(stringResource(R.string.listening_start_practice), { ui.onStart(s, SessionConditions.PRACTICE) }, testTag = ListeningTags.libraryStart(s.id)),
            ListeningAction(stringResource(R.string.listening_start_exam), { ui.onStart(s, SessionConditions.EXAM) }, testTag = ListeningTags.libraryExam(s.id)),
        ),
    )
}
