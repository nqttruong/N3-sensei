package com.n3sensei.app.feature.listening

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.n3sensei.app.R
import com.n3sensei.app.core.designsystem.theme.N3SenseiTheme
import com.n3sensei.app.core.ui.state.UiState
import com.n3sensei.app.domain.listening.ListeningQuestionType
import com.n3sensei.app.domain.listening.ListeningResultSummary
import com.n3sensei.app.domain.listening.ListeningTally
import com.n3sensei.app.domain.listening.player.PlaybackState
import com.n3sensei.app.domain.listening.player.PlaybackStatus
import com.n3sensei.app.domain.listening.session.LessonProblem
import com.n3sensei.app.domain.listening.session.ListeningPlaybackPlan
import com.n3sensei.app.domain.listening.session.ListeningSessionState
import com.n3sensei.app.domain.listening.session.SessionConditions
import com.n3sensei.app.domain.listening.session.SessionPhase
import com.n3sensei.app.domain.listening.session.SlotProgress
import com.n3sensei.app.domain.listening.skill.EmaSkillModel
import com.n3sensei.app.domain.listening.skill.SkillProfile
import com.n3sensei.app.feature.listening.ui.ListeningUiTags
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDate
import java.time.ZoneOffset

/**
 * UI QA of the loading, empty and error states of the Listening redesign (spec §4.12), in both themes:
 * each state is rendered from its real UI state, checked for its message or action, and captured to
 * `files/qa-states/`. States the real-app walk cannot reach on purpose (a load failure, a missing audio
 * file, a decoder error) are covered here.
 */
@RunWith(AndroidJUnit4::class)
class ListeningStatesQaScreenshotTest {

    @get:Rule
    val compose = createComposeRule()

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private fun s(id: Int, vararg args: Any) = context.getString(id, *args)

    private var dark by mutableStateOf(false)
    private var screen by mutableStateOf<@Composable () -> Unit>({})

    private val noResults = ListeningResultSummary(ListeningTally.EMPTY, ListeningTally.EMPTY, ListeningTally.EMPTY, ListeningTally.EMPTY)
    private val emptyHome = ListeningHomeUiState(ListeningQuestionType.entries.associateWith { 0 }, false, 0, noResults, installedLessons = 0)
    private val lesson = SessionTestLesson.lesson("a", ListeningQuestionType.TASK_BASED)

    private fun active(problems: List<LessonProblem> = emptyList(), playback: PlaybackState = PlaybackState(status = PlaybackStatus.READY)) = ListeningSessionUi.Active(
        lesson, ListeningSessionState(SessionConditions.PRACTICE, 0, 3, if (problems.isEmpty()) SessionPhase.PLAYING else SessionPhase.IDLE, SlotProgress(listenCount = 1)),
        playback, null, plan = ListeningPlaybackPlan.of(lesson), problems = problems, imageUri = null,
    )

    private fun capture(name: String, check: () -> Unit) {
        listOf(false, true).forEach { d ->
            dark = d
            compose.waitForIdle()
            check()
            val dir = java.io.File(context.getExternalFilesDir(null), "qa-states").apply { mkdirs() }
            java.io.File(dir, "$name-${if (d) "dark" else "light"}.png").outputStream().use {
                compose.onRoot().captureToImage().asAndroidBitmap().compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
            }
        }
    }

    private fun exists(tag: String) = compose.onNode(hasTestTag(tag), useUnmergedTree = true).assertExists()
    private fun text(t: String) = compose.onNode(hasText(t, substring = true), useUnmergedTree = true).assertExists()

    @Test
    fun loadingEmptyAndErrorStates_inBothThemes() {
        compose.setContent { N3SenseiTheme(darkTheme = dark) { Surface(color = MaterialTheme.colorScheme.background) { screen() } } }

        // Loading: the shape of the content, not a spinner on an empty screen.
        screen = { ListeningHomeContent(UiState.Loading, {}, {}) }
        capture("01-home-loading") { exists(ListeningUiTags.SKELETON) }
        screen = { ListeningSessionContent(ListeningSessionUi.Loading, SessionActions()) }
        capture("02-session-loading") { exists(ListeningUiTags.SKELETON) }
        screen = { ListeningHistoryContent(UiState.Loading, {}, {}, {}) }
        capture("03-history-loading") { exists(ListeningUiTags.SKELETON) }

        // No lesson, load failure, not found.
        screen = { ListeningHomeContent(UiState.Success(emptyHome), {}, {}) }
        capture("04-home-no-lessons") { exists(ListeningTags.EMPTY) }
        screen = { ListeningHomeContent(UiState.Error(RuntimeException("io")), {}, {}) }
        capture("05-home-error") { text(s(R.string.listening_error)) }
        screen = { ListeningSessionContent(ListeningSessionUi.Failed(ListeningSessionUi.Failed.Reason.NO_LESSONS), SessionActions()) }
        capture("06-session-no-lessons") { text(s(R.string.listening_session_no_lessons)) }
        screen = { ListeningSessionContent(ListeningSessionUi.Failed(ListeningSessionUi.Failed.Reason.NOT_FOUND), SessionActions()) }
        capture("07-session-not-found") { text(s(R.string.listening_session_not_found)) }

        // Missing audio file: the lesson says why and can be skipped; a decoder error offers to retry.
        screen = { ListeningSessionContent(active(listOf(LessonProblem.AUDIO_FILE_MISSING)), SessionActions(skip = {})) }
        capture("08-session-audio-file-missing") { exists(ListeningTags.CONTENT_PROBLEM) }
        screen = {
            ListeningSessionContent(
                active(playback = PlaybackState(status = PlaybackStatus.ERROR, itemId = "main", queueSize = 1, error = "ERROR_CODE_DECODING_FAILED")),
                SessionActions(retryAudio = {}),
            )
        }
        capture("09-session-audio-error") { exists(ListeningTags.RETRY_AUDIO) }

        // Not enough data: no number made up.
        val today = LocalDate.of(2026, 12, 16)
        screen = {
            ListeningHomeContent(
                UiState.Success(emptyHome.copy(lessonsByType = ListeningQuestionType.entries.associateWith { 2 }, installedLessons = 10, skills = SkillProfile(EmaSkillModel.VERSION, emptyMap(), emptyList(), 0))),
                {}, {}, initialTab = ListeningHomeTab.PROGRESS,
                progress = ProgressUi(UiState.Success(ListeningProgressStats.of(emptyList(), ProgressPeriod.WEEK, today, ZoneOffset.UTC)), ProgressPeriod.WEEK, {}, {}),
                onOpenHistory = {},
            )
        }
        capture("10-progress-not-enough-data") { exists(ListeningTags.PROGRESS_EMPTY) }
        screen = { ListeningHistoryContent(UiState.Success(emptyList()), {}, {}, {}) }
        capture("11-history-empty") { exists(ListeningTags.HISTORY_EMPTY) }
        screen = { ListeningSessionSummaryContent(UiState.NotFound, {}, {}, {}) }
        capture("12-summary-not-found") { text(s(R.string.listening_summary_not_found)) }
        screen = { ListeningAnswerReviewContent(AnswerReviewScreenUi.NotFound, ReviewActions(), {}) }
        capture("13-review-not-found") { text(s(R.string.listening_review_not_found)) }
    }
}
