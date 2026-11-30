package com.n3sensei.app.core.ui.state

import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import com.n3sensei.app.domain.exam.ExamSetSummary
import com.n3sensei.app.domain.repository.ExamRepository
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
    /** For [examLevels]; null: unknown (exam sections stay open). */
    exams: ExamRepository? = null,
) : ViewModel() {
    /** Levels that have at least one exam set; null until known or without [exams]. */
    val examLevels: StateFlow<Set<String>?> = (exams?.observeExamSets()?.map<List<ExamSetSummary>, Set<String>?> { sets -> sets.mapTo(HashSet()) { it.jlptLevel } }
        ?.catch { emit(null) } ?: flowOf(null))
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), null)

    val state: StateFlow<StudyLevelUiState?> =
        combine(StudyLevels.selected(preferences), StudyLevels.available(content)) { selected, levels -> StudyLevelUiState(selected, levels) }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), null)

    fun select(level: JlptLevel) {
        if (state.value?.selected == level) return
        viewModelScope.launch { preferences.setStudyLevel(level) }
    }
}
