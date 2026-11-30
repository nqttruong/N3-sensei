package com.n3sensei.app.feature.lessons

import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.ExperimentalCoroutinesApi
import com.n3sensei.app.domain.model.JlptLevel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.n3sensei.app.core.ui.state.STOP_TIMEOUT_MILLIS
import com.n3sensei.app.core.ui.state.UiState
import com.n3sensei.app.domain.course.CourseBuilder
import com.n3sensei.app.domain.course.CourseLesson
import com.n3sensei.app.domain.repository.ContentRepository
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn

/** Học → Bài học: the course lessons of the level shown (24 kanji, 30 words, 7 grammar points each). */
@OptIn(ExperimentalCoroutinesApi::class)
class LessonListViewModel(
    contentRepository: ContentRepository,
    /** Level chosen on Trang chủ; null: the N3 course. */
    studyLevel: Flow<JlptLevel>? = null,
) : ViewModel() {
    /** The level of the lessons listed (title "Bài học N2"). */
    val level: StateFlow<JlptLevel> = (studyLevel ?: flowOf(JlptLevel.DEFAULT))
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), JlptLevel.DEFAULT)

    val lessons: StateFlow<UiState<List<CourseLesson>>> = (studyLevel ?: flowOf(JlptLevel.DEFAULT))
        .flatMapLatest { level ->
            CourseBuilder(contentRepository).observe(level.code)
                .map<List<CourseLesson>, UiState<List<CourseLesson>>> { if (it.isEmpty()) UiState.Empty else UiState.Success(it) }
                .onStart { emit(UiState.Loading) }
        }
        .catch { emit(UiState.Error(it)) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), UiState.Loading)
}
