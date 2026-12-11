package com.n3sensei.app.domain.model

import com.n3sensei.app.domain.listening.recommend.ListeningPlanSettings
import com.n3sensei.app.domain.translate.QuickTranslateSettings
import com.n3sensei.app.domain.widget.WidgetSettings
import com.n3sensei.app.domain.reminder.ReminderSettings
import com.n3sensei.app.domain.srs.KanjiReviewLessons
import com.n3sensei.app.domain.srs.ReviewSettings

/** Names are persisted; never rename an entry. */
enum class ThemeMode { SYSTEM, LIGHT, DARK }

data class UserPreferences(
    val onboardingCompleted: Boolean = false,
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val showFurigana: Boolean = true,
    val reviewSettings: ReviewSettings = ReviewSettings(),
    /** Kanji lessons review sessions take new kanji from (saved on its own, apart from [reviewSettings]). */
    val kanjiReviewLessons: KanjiReviewLessons = KanjiReviewLessons(),
    val reminderSettings: ReminderSettings = ReminderSettings(),
    val widgetSettings: WidgetSettings = WidgetSettings(),
    /** Time the learner plans to study a day, in minutes: the daily plan never goes over it. */
    val dailyStudyMinutes: Int = DEFAULT_DAILY_STUDY_MINUTES,
    val quickTranslate: QuickTranslateSettings = QuickTranslateSettings(),
    /**
     * JLPT level the app shows (Trang chủ selector): lessons, lists, review and statistics follow
     * it. N3 for every learner who never chose, as the app was before other levels existed.
     */
    val studyLevel: JlptLevel = JlptLevel.DEFAULT,
    /** Listening: length of the daily listening plan and favourite topics (giai đoạn 7.3). */
    val listeningPlan: ListeningPlanSettings = ListeningPlanSettings(),
) {
    companion object {
        const val DEFAULT_DAILY_STUDY_MINUTES = 20
    }
}
