package com.n3sensei.app.feature.listening

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.n3sensei.app.core.ui.state.UiState
import com.n3sensei.app.domain.listening.LessonScope
import com.n3sensei.app.domain.listening.ListeningLessonFilter
import com.n3sensei.app.domain.listening.ListeningLessonSummary
import com.n3sensei.app.domain.listening.ListeningQuestionType
import com.n3sensei.app.domain.listening.session.LessonProblem
import com.n3sensei.app.domain.listening.session.SessionSetup
import com.n3sensei.app.domain.repository.ListeningContentRepository
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn

/**
 * The installed lessons of one question type ([type] is null when the route carried an unknown
 * name, e.g. from a newer app version: the screen then shows "not found").
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ListeningLessonListViewModel(
    private val content: ListeningContentRepository,
    val type: ListeningQuestionType?,
) : ViewModel() {

    private val reload = MutableStateFlow(0)

    // catch sits inside flatMapLatest: an error ends only that load, so retry() starts a new one.
    val state: StateFlow<UiState<List<ListeningLessonSummary>>> = reload
        .flatMapLatest {
            content.observePacks()
                .mapLatest<Any, UiState<List<ListeningLessonSummary>>> {
                    if (type == null) {
                        UiState.NotFound
                    } else {
                        val lessons = content.lessons(ListeningLessonFilter(questionType = type))
                        if (lessons.isEmpty()) UiState.Empty else UiState.Success(lessons)
                    }
                }
                .onStart { emit(UiState.Loading) }
                .catch { emit(UiState.Error(it)) }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), UiState.Loading)

    /** Lessons of this type that cannot be practised, with why: shown without a start button, never in a session. */
    val unavailable: StateFlow<Map<String, List<LessonProblem>>> = reload
        .flatMapLatest { content.observePacks().mapLatest { content.unavailableLessons(LessonScope.JLPT) } }
        .catch { emit(emptyMap()) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())

    /** Packs whose audio is mock tones (test packs): their lessons are labelled. */
    val mockPackIds: StateFlow<Set<String>> = content.observePacks()
        .map { packs -> packs.filter { it.info.mockAudio }.map { it.id }.toSet() }
        .catch { emit(emptySet()) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptySet())

    private val _setup = MutableStateFlow(SessionSetup())

    /** Difficulty, topic, count and conditions of the next session of this type. */
    val setup: StateFlow<SessionSetup> = _setup

    fun updateSetup(setup: SessionSetup) {
        _setup.value = setup
    }

    fun retry() {
        reload.value++
    }
}
