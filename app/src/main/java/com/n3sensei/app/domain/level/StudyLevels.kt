package com.n3sensei.app.domain.level

import com.n3sensei.app.domain.model.JlptLevel
import com.n3sensei.app.domain.model.LevelSummary
import com.n3sensei.app.domain.repository.ContentRepository
import com.n3sensei.app.domain.repository.UserPreferencesRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/**
 * The JLPT level the app shows (Trang chủ selector). Screens follow [selected]: each one switches
 * its queries with `flatMapLatest` on it and shows Loading in between, so nothing of the level
 * before is shown once another one is chosen.
 */
object StudyLevels {
    fun selected(preferences: UserPreferencesRepository): Flow<JlptLevel> =
        preferences.preferences.map { it.studyLevel }.distinctUntilChanged()

    /**
     * Levels the learner can choose, easiest first, with their content. The default level is always
     * offered (it is every existing learner's level), even before its content is installed.
     */
    fun available(content: ContentRepository): Flow<List<LevelSummary>> = content.observeLevels().map { rows ->
        val known = rows.filter { it.jlptLevel != null }.associateBy { it.jlptLevel!! }
        (known.keys + JlptLevel.DEFAULT).sorted().map { known[it] ?: LevelSummary(it.code, 0, 0, 0, 0) }
    }.distinctUntilChanged()
}
