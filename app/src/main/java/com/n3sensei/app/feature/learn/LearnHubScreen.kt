package com.n3sensei.app.feature.learn

import com.n3sensei.app.domain.model.JlptLevel
import com.n3sensei.app.core.ui.state.StudyLevelViewModel
import com.n3sensei.app.core.ui.content.JlptLevelSelector
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.padding
import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ListItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.tooling.preview.Preview
import com.n3sensei.app.R
import com.n3sensei.app.core.designsystem.component.GlyphSize
import com.n3sensei.app.core.designsystem.component.GlyphTile
import com.n3sensei.app.core.designsystem.theme.N3SenseiTheme

@Composable
fun LearnHubScreen(
    onOpenLessons: () -> Unit,
    onOpenVocabulary: () -> Unit,
    onOpenKanji: () -> Unit,
    onOpenGrammar: () -> Unit,
    onOpenMyWords: () -> Unit,
    onOpenExams: () -> Unit,
    onOpenErrors: () -> Unit,
    modifier: Modifier = Modifier,
    onOpenJlpt: () -> Unit = {},
    onOpenContrast: () -> Unit = {},
    /** "Cấp độ đang học" (same choice as Trang chủ); null leaves the selector out and every section open. */
    studyLevelViewModel: StudyLevelViewModel? = null,
) {
    val levelState = studyLevelViewModel?.state?.collectAsStateWithLifecycle()?.value
    val examLevels = studyLevelViewModel?.examLevels?.collectAsStateWithLifecycle()?.value
    val level = levelState?.selected
    Column(modifier = modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        if (studyLevelViewModel != null) {
            JlptLevelSelector(levelState, onSelect = studyLevelViewModel::select, modifier = Modifier.padding(16.dp))
        }
        LearnSectionItem("課", R.string.lessons_title, R.string.learn_lessons_description, onOpenLessons)
        HorizontalDivider()
        LearnSectionItem("語", R.string.vocabulary_title, R.string.learn_vocabulary_description, onOpenVocabulary)
        HorizontalDivider()
        LearnSectionItem("漢", R.string.kanji_title, R.string.learn_kanji_description, onOpenKanji)
        HorizontalDivider()
        LearnSectionItem("文", R.string.grammar_title, R.string.learn_grammar_description, onOpenGrammar)
        HorizontalDivider()
        LearnSectionItem("私", R.string.learn_my_words, R.string.learn_my_words_description, onOpenMyWords)
        HorizontalDivider()
        // Sets of other levels only: the section says this level has none. Without any set, the
        // list opens and explains it is empty.
        LearnSectionItem("試", R.string.learn_exam, R.string.learn_exam_description, onOpenExams,
            unavailableLevel = level?.takeIf { !examLevels.isNullOrEmpty() && it.code !in examLevels })
        HorizontalDivider()
        LearnSectionItem("誤", R.string.mistakes_title, R.string.learn_errors_description, onOpenErrors)
        HorizontalDivider()
        LearnSectionItem("析", R.string.jlpt_dashboard_title, R.string.jlpt_dashboard_entry_description, onOpenJlpt)
        HorizontalDivider()
        // Contrast Lab content is N3 only.
        LearnSectionItem("比", R.string.learn_contrast_title, R.string.learn_contrast_description, onOpenContrast,
            unavailableLevel = level?.takeIf { it != JlptLevel.N3 })
    }
}

@Composable
private fun LearnSectionItem(
    glyph: String,
    @StringRes titleRes: Int,
    @StringRes descriptionRes: Int,
    onClick: () -> Unit,
    /** Level with no content for this section: shown disabled, saying so. */
    unavailableLevel: JlptLevel? = null,
) {
    val enabled = unavailableLevel == null
    ListItem(
        headlineContent = { Text(stringResource(titleRes)) },
        supportingContent = {
            Text(if (enabled) stringResource(descriptionRes) else stringResource(R.string.level_feature_unavailable, unavailableLevel!!.code))
        },
        leadingContent = {
            // Decorative glyph; the headline already names the section.
            GlyphTile(glyph, size = GlyphSize.Small, decorative = true)
        },
        modifier = Modifier.alpha(if (enabled) 1f else 0.5f).clickable(enabled = enabled, role = Role.Button, onClick = onClick),
    )
}

@Preview(showBackground = true)
@Composable
private fun LearnHubScreenPreview() {
    N3SenseiTheme { LearnHubScreen(onOpenLessons = {}, onOpenVocabulary = {}, onOpenKanji = {}, onOpenGrammar = {}, onOpenMyWords = {}, onOpenExams = {}, onOpenErrors = {}) }
}
