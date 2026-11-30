package com.n3sensei.app.core.ui.content

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.n3sensei.app.R
import com.n3sensei.app.core.designsystem.component.N3Card
import com.n3sensei.app.core.ui.state.StudyLevelUiState
import com.n3sensei.app.domain.model.JlptLevel

object JlptLevelSelectorTags {
    const val SELECTOR = "jlpt_level_selector"
    fun option(level: JlptLevel) = "jlpt_level_${level.code}"
}

/**
 * "Cấp độ đang học": one segment per level with content (JLPT N3 / JLPT N2). Lessons, lists,
 * review and statistics follow the choice; it is saved and restored when the app opens again.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun JlptLevelSelector(state: StudyLevelUiState?, onSelect: (JlptLevel) -> Unit, modifier: Modifier = Modifier) {
    N3Card(modifier = modifier.testTag(JlptLevelSelectorTags.SELECTOR), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.level_selector_title), style = MaterialTheme.typography.labelLarge, modifier = Modifier.semantics { heading() })
        if (state == null) {
            Text(stringResource(R.string.common_loading), style = MaterialTheme.typography.bodyMedium)
            return@N3Card
        }
        val levels = state.levels.mapNotNull { it.jlptLevel }
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            levels.forEachIndexed { index, level ->
                SegmentedButton(
                    selected = level == state.selected,
                    onClick = { onSelect(level) },
                    shape = SegmentedButtonDefaults.itemShape(index, levels.size),
                    modifier = Modifier.testTag(JlptLevelSelectorTags.option(level)),
                    label = { Text(stringResource(R.string.browse_level_tab, level.code)) },
                )
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            val summary = state.selectedSummary
            Text(
                if (summary == null || summary.vocabulary + summary.kanji + summary.grammar == 0) {
                    stringResource(R.string.level_selector_empty, state.selected.code)
                } else {
                    stringResource(R.string.level_selector_counts, summary.vocabulary, summary.kanji, summary.grammar)
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
