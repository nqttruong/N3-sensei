package com.n3sensei.app.core.ui.state

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.n3sensei.app.domain.level.StudyLevels
import com.n3sensei.app.domain.model.JlptLevel
import com.n3sensei.app.domain.model.LevelSummary
import com.n3sensei.app.domain.repository.ContentRepository
import com.n3sensei.app.domain.repository.UserPreferencesRepository
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** The level selector: the level shown and the levels with content to choose from. */
data class StudyLevelUiState(val selected: JlptLevel, val levels: List<LevelSummary>) {
    val selectedSummary: LevelSummary? get() = levels.firstOrNull { it.jlptLevel == selected }
}

/** Shared by Trang chủ and Học: both write the same DataStore value, so they never disagree. */
class StudyLevelViewModel(
    private val preferences: UserPreferencesRepository,
    content: ContentRepository,
) : ViewModel() {
    val state: StateFlow<StudyLevelUiState?> =
        combine(StudyLevels.selected(preferences), StudyLevels.available(content)) { selected, levels -> StudyLevelUiState(selected, levels) }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), null)

    fun select(level: JlptLevel) {
        if (state.value?.selected == level) return
        viewModelScope.launch { preferences.setStudyLevel(level) }
    }
}
