package com.n3sensei.app.testing

import com.n3sensei.app.domain.model.ThemeMode
import com.n3sensei.app.domain.model.UserPreferences
import com.n3sensei.app.domain.reminder.ReminderScheduler
import com.n3sensei.app.domain.reminder.ReminderSettings
import com.n3sensei.app.domain.repository.UserPreferencesRepository
import com.n3sensei.app.domain.srs.KanjiReviewLessons
import com.n3sensei.app.domain.srs.ReviewSettings
import com.n3sensei.app.domain.widget.WidgetSettings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import com.n3sensei.app.domain.translate.QuickTranslateSettings

/** Preferences kept in memory, for tests that must not touch the app's DataStore. */
class InMemoryPreferencesRepository(initial: UserPreferences = UserPreferences()) : UserPreferencesRepository {
    override val preferences = MutableStateFlow(initial)

    override suspend fun setOnboardingCompleted(completed: Boolean) = preferences.update { it.copy(onboardingCompleted = completed) }
    override suspend fun setThemeMode(mode: ThemeMode) = preferences.update { it.copy(themeMode = mode) }
    override suspend fun setShowFurigana(show: Boolean) = preferences.update { it.copy(showFurigana = show) }
    override suspend fun setReviewSettings(settings: ReviewSettings) = preferences.update { it.copy(reviewSettings = settings) }
    override suspend fun setKanjiReviewLessons(lessons: KanjiReviewLessons) = preferences.update { it.copy(kanjiReviewLessons = lessons) }
    override suspend fun setReminderSettings(settings: ReminderSettings) = preferences.update { it.copy(reminderSettings = settings) }
    override suspend fun setWidgetSettings(settings: WidgetSettings) = preferences.update { it.copy(widgetSettings = settings) }
    override suspend fun setDailyStudyMinutes(minutes: Int) = preferences.update { it.copy(dailyStudyMinutes = minutes) }
    override suspend fun setQuickTranslateSettings(settings: QuickTranslateSettings) = preferences.update { it.copy(quickTranslate = settings) }
    override suspend fun setStudyLevel(level: com.n3sensei.app.domain.model.JlptLevel) = preferences.update { it.copy(studyLevel = level) }
}

class RecordingReminderScheduler : ReminderScheduler {
    val applied = mutableListOf<ReminderSettings>()
    override fun apply(settings: ReminderSettings) {
        applied += settings
    }
}
