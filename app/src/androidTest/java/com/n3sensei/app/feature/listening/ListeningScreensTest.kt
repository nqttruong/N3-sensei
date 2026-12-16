package com.n3sensei.app.feature.listening

import com.n3sensei.app.domain.listening.player.PauseReason
import com.n3sensei.app.domain.listening.player.PlaybackSpeed
import com.n3sensei.app.domain.listening.player.PlaybackState
import com.n3sensei.app.domain.listening.player.PlaybackStatus
import com.n3sensei.app.domain.listening.session.ListeningSessionState
import com.n3sensei.app.domain.listening.session.DifficultyBand
import com.n3sensei.app.domain.listening.session.SessionConditions
import com.n3sensei.app.domain.listening.session.SessionSetup
import com.n3sensei.app.domain.listening.session.SessionPhase
import com.n3sensei.app.domain.listening.session.SlotProgress
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.n3sensei.app.R
import com.n3sensei.app.core.designsystem.theme.N3SenseiTheme
import com.n3sensei.app.core.ui.state.UiState
import com.n3sensei.app.domain.listening.ContentReviewStatus
import com.n3sensei.app.domain.listening.ListeningLessonSummary
import com.n3sensei.app.domain.listening.ListeningQuestionType
import com.n3sensei.app.domain.listening.ListeningResultSummary
import com.n3sensei.app.domain.listening.ListeningTally
import org.junit.Assert.assertEquals
import com.n3sensei.app.testing.scrolledToTag
import com.n3sensei.app.testing.scrolledToText
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The Listening home and lesson list, rendered from fixed states (light and dark). */
@RunWith(AndroidJUnit4::class)
class ListeningScreensTest {

    @get:Rule
    val compose = createComposeRule()

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private fun s(id: Int, vararg args: Any) = context.getString(id, *args)

    private val noResults = ListeningResultSummary(ListeningTally.EMPTY, ListeningTally.EMPTY, ListeningTally.EMPTY, ListeningTally.EMPTY)

    private fun data(
        counts: Map<ListeningQuestionType, Int> = ListeningQuestionType.entries.associateWith { 0 },
        unreviewed: Boolean = false,
        attempts: Int = 0,
        results: ListeningResultSummary = noResults,
    ) = ListeningHomeUiState(counts, unreviewed, attempts, results)

    private fun home(state: UiState<ListeningHomeUiState>, dark: Boolean = false, onLoadFixture: (() -> Unit)? = null, fixture: FixtureLoadState = FixtureLoadState.IDLE, onRetry: () -> Unit = {}, onOpen: (ListeningQuestionType) -> Unit = {}, packs: PackActions? = null, tab: ListeningHomeTab = ListeningHomeTab.OVERVIEW) =
        compose.setContent { N3SenseiTheme(darkTheme = dark) { ListeningHomeContent(state, onOpen, onRetry, fixture = fixture, onLoadFixture = onLoadFixture, packs = packs, initialTab = tab) } }

    private fun packs(import: PackImportState = PackImportState.Idle, bundled: List<String> = emptyList(), onPick: () -> Unit = {}, onBundled: (String) -> Unit = {}, onDismiss: () -> Unit = {}) =
        PackActions(import, bundled, onPick, onBundled, onDismiss)

    @Test
    fun packs_emptyHome_offersFileImport_andBundledPacks() {
        var picks = 0
        val bundled = mutableListOf<String>()
        home(UiState.Success(data()), packs = packs(bundled = listOf("sample-v1.n3lpack"), onPick = { picks++ }, onBundled = { bundled += it }))
        compose.scrolledToTag(ListeningTags.IMPORT_FILE).assertHasClickAction().performClick()
        compose.scrolledToTag(ListeningTags.bundled("sample-v1.n3lpack")).assertTextContains("sample-v1", substring = true).performClick()
        assertEquals(1, picks)
        assertEquals(listOf("sample-v1.n3lpack"), bundled)
    }

    @Test
    fun packs_installedPacks_showTheirSourceAndLicense_withTheVoiceCredit() {
        val info = InstalledPackInfo("n3-core", "Nghe N3", 2, 10, "Nội dung: N3 Sensei. Audio: VOICEVOX Nemo", false)
        home(UiState.Success(data(counts = mapOf(ListeningQuestionType.TASK_BASED to 10)).copy(packs = listOf(info))), packs = packs(), tab = ListeningHomeTab.LIBRARY)
        compose.scrolledToTag(ListeningTags.packInfo("n3-core")).assertIsDisplayed()
        compose.onNodeWithText(s(R.string.listening_pack_installed, "Nghe N3", 2, 10)).assertExists()
        compose.onNodeWithText(s(R.string.listening_pack_license, "Nội dung: N3 Sensei. Audio: VOICEVOX Nemo")).assertExists()
    }

    @Test
    fun packs_progress_disablesActions() {
        val running = PackImportState.Running(com.n3sensei.app.domain.repository.ListeningImportProgress(com.n3sensei.app.domain.repository.ListeningImportProgress.Stage.READING, 50, 100))
        home(UiState.Success(data()), packs = packs(import = running))
        compose.scrolledToTag(ListeningTags.IMPORT_PROGRESS).assertIsDisplayed()
        compose.onNodeWithText(s(R.string.listening_import_reading_percent, 50)).assertIsDisplayed()
        compose.onNodeWithTag(ListeningTags.IMPORT_FILE).assertIsNotEnabled()
    }

    @Test
    fun packs_failure_explainsTheProblem_andNothingChanged() {
        var dismissed = 0
        val report = com.n3sensei.app.domain.repository.ListeningImportReport(
            com.n3sensei.app.domain.repository.ListeningImportReport.Outcome.FAILED, "p", 2, 1,
            listOf(
                com.n3sensei.app.domain.listening.validation.ListeningIssue(
                    com.n3sensei.app.domain.listening.validation.ListeningIssueCode.CHECKSUM_MISMATCH,
                    com.n3sensei.app.domain.listening.validation.ListeningSeverity.ERROR, "audio/a.opus",
                ),
            ),
        )
        home(UiState.Success(data(counts = ListeningQuestionType.entries.associateWith { 1 })), packs = packs(import = PackImportState.Finished(report), onDismiss = { dismissed++ }), tab = ListeningHomeTab.LIBRARY)
        compose.scrolledToTag(ListeningTags.IMPORT_RESULT).assertIsDisplayed()
        compose.onNodeWithText(s(R.string.listening_import_failed)).assertIsDisplayed()
        compose.onNodeWithText("• " + s(R.string.listening_issue_checksum) + " (audio/a.opus)").assertIsDisplayed()
        compose.scrolledToText(s(R.string.listening_import_dismiss)).performClick()
        assertEquals(1, dismissed)
    }

    @Test
    fun packs_success_andUpToDate_messages() {
        val ok = com.n3sensei.app.domain.repository.ListeningImportReport(com.n3sensei.app.domain.repository.ListeningImportReport.Outcome.UP_TO_DATE, "pack-a", 3, 3, emptyList())
        home(UiState.Success(data()), packs = packs(import = PackImportState.Finished(ok)))
        compose.scrolledToText(s(R.string.listening_import_up_to_date, "pack-a", 3)).assertIsDisplayed()
    }

    @Test
    fun home_listsTheFiveJlptTypes_theFourModes_andProgress() {
        val opened = mutableListOf<ListeningQuestionType>()
        home(UiState.Success(data(counts = ListeningQuestionType.entries.associateWith { if (it == ListeningQuestionType.EXPRESSION) 0 else 1 })), onOpen = { opened += it })

        listOf("課題理解", "ポイント理解", "概要理解", "発話表現", "即時応答").forEach { compose.scrolledToText(it).assertIsDisplayed() }
        compose.scrolledToText(s(R.string.listening_section_types)).assertIsDisplayed()

        // A type with lessons opens its list; a type without lessons is disabled and says so.
        compose.scrolledToTag(ListeningTags.type(ListeningQuestionType.TASK_BASED)).assertIsEnabled().performClick()
        compose.scrolledToTag(ListeningTags.type(ListeningQuestionType.EXPRESSION)).assertIsNotEnabled()
        compose.onNodeWithTag(ListeningTags.type(ListeningQuestionType.EXPRESSION)).performClick()
        assertEquals(listOf(ListeningQuestionType.TASK_BASED), opened)
        compose.scrolledToText(s(R.string.listening_type_no_lessons)).assertIsDisplayed()

        // The practice modes are visible and are not buttons: nothing installed for Chunk Listening, Dictation and Quick Response, and no plan here.
        ListeningPracticeMode.entries.forEach { mode ->
            compose.scrolledToTag(ListeningTags.mode(mode)).assertIsDisplayed().assertHasNoClickAction()
            compose.onNode(hasText(s(mode.titleRes)) and hasAnyAncestor(hasTestTag(ListeningTags.mode(mode))), useUnmergedTree = true).assertIsDisplayed()
        }
        compose.onNode(hasText(s(R.string.personal_home_no_plan)) and hasAnyAncestor(hasTestTag(ListeningTags.mode(ListeningPracticeMode.PERSONALIZED))), useUnmergedTree = true).assertExists()
        compose.onNode(hasText(s(R.string.quick_home_no_lines)) and hasAnyAncestor(hasTestTag(ListeningTags.mode(ListeningPracticeMode.QUICK_RESPONSE))), useUnmergedTree = true).assertExists()
        compose.onNode(hasText(s(R.string.dictation_home_no_items)) and hasAnyAncestor(hasTestTag(ListeningTags.mode(ListeningPracticeMode.DICTATION))), useUnmergedTree = true).assertExists()
        compose.onNode(hasText(s(R.string.chunk_home_no_drills)) and hasAnyAncestor(hasTestTag(ListeningTags.mode(ListeningPracticeMode.CHUNK))), useUnmergedTree = true).assertExists()
        // The library has its own tab; progress is in the progress tab.
        compose.onNodeWithTag(ListeningTags.homeTab(ListeningHomeTab.LIBRARY)).performClick()
        compose.scrolledToText(s(R.string.listening_library_title)).assertIsDisplayed()
        compose.onNodeWithTag(ListeningTags.homeTab(ListeningHomeTab.PROGRESS)).performClick()

        // Progress: no answer yet, so no figure.
        compose.scrolledToTag(ListeningTags.PROGRESS)
        compose.onNodeWithText(s(R.string.listening_progress_none)).assertIsDisplayed()
        compose.onAllNodes(hasText(s(R.string.listening_progress_attempts, 0))).assertCountEquals(0)
        compose.onAllNodes(hasText(s(R.string.listening_empty_title))).assertCountEquals(0)
    }

    @Test
    fun home_skillProfile_showsBandsAndEvidence_neverAPercentage() {
        val e = com.n3sensei.app.domain.listening.skill.SkillEvidence(
            "r", "i", java.time.Instant.EPOCH, com.n3sensei.app.domain.listening.ListeningMode.EXAM, ListeningQuestionType.TASK_BASED, 3,
            setOf(com.n3sensei.app.domain.listening.ListeningSkill.INFORMATION_RETENTION), emptySet(), 1.0,
        )
        val profile = com.n3sensei.app.domain.listening.skill.SkillTrackingEngine().replay(List(10) { e.copy(requestId = "r$it", itemKey = "i$it", at = java.time.Instant.EPOCH.plusSeconds(it.toLong())) })
        home(UiState.Success(data(attempts = 10).copy(skills = profile)), tab = ListeningHomeTab.PROGRESS)
        compose.scrolledToTag(ListeningTags.SKILLS).assertIsDisplayed()
        val retention = com.n3sensei.app.domain.listening.ListeningSkill.INFORMATION_RETENTION
        val mainIdea = com.n3sensei.app.domain.listening.ListeningSkill.MAIN_IDEA_COMPREHENSION
        compose.scrolledToTag(ListeningTags.skill(retention))
        compose.onNode(hasText(s(R.string.skill_retention)) and hasAnyAncestor(hasTestTag(ListeningTags.skill(retention)))).assertIsDisplayed()
        compose.onNode(hasText(s(R.string.skill_band_strong)) and hasAnyAncestor(hasTestTag(ListeningTags.skillBand(retention))), useUnmergedTree = true).assertIsDisplayed()
        compose.scrolledToText(s(R.string.skill_evidence, s(R.string.skill_evidence_high), 10) + " · " + s(R.string.skill_first_try, 100)).assertIsDisplayed()
        // A skill never practised: not enough data, not "weak".
        compose.scrolledToTag(ListeningTags.skill(mainIdea))
        compose.onNode(hasText(s(R.string.skill_band_insufficient)) and hasAnyAncestor(hasTestTag(ListeningTags.skillBand(mainIdea))), useUnmergedTree = true).assertIsDisplayed()
        compose.onAllNodes(hasText("%", substring = true) and hasAnyAncestor(hasTestTag(ListeningTags.skill(com.n3sensei.app.domain.listening.ListeningSkill.MAIN_IDEA_COMPREHENSION)))).assertCountEquals(0)
    }

    @Test
    fun home_progressShowsOnlyRealTallies() {
        home(UiState.Success(data(attempts = 5, results = noResults.copy(firstTry = ListeningTally(3, 2), afterHelp = ListeningTally(2, 2)))), tab = ListeningHomeTab.PROGRESS)
        compose.scrolledToTag(ListeningTags.PROGRESS)
        compose.onNodeWithText(s(R.string.listening_progress_attempts, 5)).assertIsDisplayed()
        compose.onNodeWithText(s(R.string.listening_progress_first_try, 2, 3)).assertIsDisplayed()
        compose.onNodeWithText(s(R.string.listening_progress_after_help, 2, 2)).assertIsDisplayed()
        // No retry was made: no retry line.
        compose.onAllNodes(hasText(s(R.string.listening_progress_retry, 0, 0))).assertCountEquals(0)
    }

    @Test
    fun home_withoutLessons_showsTheEmptyState_andNoFixtureActionInRelease() {
        home(UiState.Success(data()))
        compose.onNodeWithTag(ListeningTags.EMPTY).assertIsDisplayed()
        compose.onNodeWithText(s(R.string.listening_empty_title)).assertIsDisplayed()
        compose.onNodeWithText(s(R.string.listening_empty_message)).assertIsDisplayed()
        compose.onAllNodes(hasText(s(R.string.listening_fixture_load))).assertCountEquals(0)
        ListeningQuestionType.entries.forEach { compose.scrolledToTag(ListeningTags.type(it)).assertIsNotEnabled() }
    }

    @Test
    fun home_debugFixtureAction_isLabelled_andReportsFailure() {
        var loads = 0
        home(UiState.Success(data()), onLoadFixture = { loads++ }, fixture = FixtureLoadState.FAILED)
        compose.onNodeWithTag(ListeningTags.FIXTURE_LOAD).assertHasClickAction().assertTextContains(s(R.string.listening_fixture_load)).performClick()
        assertEquals(1, loads)
        compose.onNodeWithText(s(R.string.listening_fixture_failed)).assertIsDisplayed()
    }

    @Test
    fun home_flagsUnreviewedContent() {
        home(UiState.Success(data(counts = mapOf(ListeningQuestionType.TASK_BASED to 1), unreviewed = true)))
        compose.onNodeWithTag(ListeningTags.UNREVIEWED).assertIsDisplayed()
        compose.onNodeWithText(s(R.string.listening_unreviewed_banner)).assertIsDisplayed()
    }

    @Test
    fun home_error_saysSo_andRetries() {
        var retries = 0
        home(UiState.Error(IllegalStateException()), onRetry = { retries++ })
        compose.onNodeWithText(s(R.string.listening_error)).assertIsDisplayed()
        compose.onNodeWithText(s(R.string.common_retry)).performClick()
        assertEquals(1, retries)
        compose.onAllNodes(hasText("課題理解")).assertCountEquals(0)
    }

    @Test
    fun home_rendersInDarkMode() {
        home(UiState.Success(data(counts = mapOf(ListeningQuestionType.QUICK_RESPONSE to 2), unreviewed = true)), dark = true)
        compose.scrolledToText("即時応答").assertIsDisplayed()
        compose.scrolledToText(s(R.string.listening_type_lessons, 2)).assertIsDisplayed()
        compose.scrolledToTag(ListeningTags.mode(ListeningPracticeMode.PERSONALIZED)).assertIsDisplayed()
    }

    @Test
    fun home_neverMentionsTheRemovedFeatures() {
        home(UiState.Success(data(counts = ListeningQuestionType.entries.associateWith { 1 }, attempts = 1)))
        listOf("Thi thử JLPT", "Sổ lỗi sai", "Phân tích JLPT").forEach { compose.onAllNodesWithText(it, substring = true).assertCountEquals(0) }
    }

    // ---- Lesson list ----

    private val lessons = listOf(
        ListeningLessonSummary("a", "p", 1, ListeningQuestionType.TASK_BASED, 2, "office", "Chuẩn bị tài liệu họp", 32_000, 1, ContentReviewStatus.DRAFT, "h1"),
        ListeningLessonSummary("b", "p", 1, ListeningQuestionType.TASK_BASED, 4, "shop", "Mua quà", 65_000, 2, ContentReviewStatus.APPROVED, "h2"),
    )

    @Test
    fun lessonList_setup_filtersByDifficultyAndTopic_andStartsOneSession() {
        val started = mutableListOf<Pair<String?, SessionSetup>>()
        var setup by mutableStateOf(SessionSetup())
        compose.setContent {
            N3SenseiTheme {
                ListeningLessonListContent(ListeningQuestionType.TASK_BASED, UiState.Success(lessons), {}, setup = setup, onSetup = { setup = it }, onStart = { id, st, _ -> started += id to st })
            }
        }
        compose.onNodeWithText("課題理解").assertIsDisplayed()
        compose.scrolledToText("Chuẩn bị tài liệu họp").assertIsDisplayed()
        compose.onNodeWithText(s(R.string.listening_lesson_meta, 2, "0:32", 1), substring = true).assertExists()
        // Only the draft carries the "not reviewed" tag.
        compose.onAllNodesWithText(s(R.string.listening_lesson_unreviewed)).assertCountEquals(1)
        compose.scrolledToTag(ListeningTags.SETUP_SUMMARY).assertTextEquals(s(R.string.listening_setup_summary, 2))

        compose.scrolledToTag(ListeningTags.difficulty(DifficultyBand.HARD)).performClick()
        compose.onNodeWithText("Chuẩn bị tài liệu họp").assertDoesNotExist()
        compose.scrolledToTag(ListeningTags.SETUP_SUMMARY).assertTextEquals(s(R.string.listening_setup_summary, 1))
        // The only hard lesson is about shopping: the office topic cannot be chosen with it.
        compose.scrolledToTag(ListeningTags.topic("office")).assertIsNotEnabled()
        compose.scrolledToTag(ListeningTags.topic("shop")).performClick()
        compose.scrolledToTag(ListeningTags.conditions(SessionConditions.EXAM)).performClick()
        compose.scrolledToTag(ListeningTags.START).performClick()
        // A second tap (the setup's or a lesson's) while the session opens starts nothing more.
        compose.onNode(hasText(s(R.string.listening_start_practice)) and hasAnyAncestor(hasTestTag(ListeningTags.lesson("b")))).performScrollTo().assertIsNotEnabled()

        assertEquals(listOf<Pair<String?, SessionSetup>>(null to SessionSetup(DifficultyBand.HARD, "shop", null, SessionConditions.EXAM)), started)
    }

    // ---- Session ----

    private val lesson = SessionTestLesson.lesson("a", ListeningQuestionType.TASK_BASED)

    private fun active(machine: ListeningSessionState, playback: PlaybackState = PlaybackState(status = PlaybackStatus.READY, itemId = "main", durationMs = 20_000), segment: String? = null) =
        ListeningSessionUi.Active(lesson, machine, playback, segment)

    @Test
    fun session_practice_offersSpeedsSeekTranscriptAndAnswerNow() {
        val calls = mutableListOf<String>()
        val m = ListeningSessionState(SessionConditions.PRACTICE, 0, 3, SessionPhase.PLAYING, SlotProgress(listenCount = 1))
        compose.setContent {
            N3SenseiTheme {
                ListeningSessionContent(
                    active(m),
                    SessionActions(setSpeed = { calls += "speed:${it.factor}" }, answerNow = { calls += "now" }, showTranscript = { calls += "transcript" }, play = { calls += "play" }),
                )
            }
        }
        compose.onNodeWithText(s(R.string.listening_session_position, 1, 3)).assertIsDisplayed()
        compose.onNodeWithTag(ListeningTags.SEEK).assertIsEnabled()
        compose.onNodeWithTag(ListeningTags.REPLAY).assertIsEnabled()
        // Speed: the menu of the player (1.0x now), then 0.75x.
        compose.onNodeWithTag(com.n3sensei.app.feature.listening.ui.ListeningUiTags.SPEED).assertTextContains("1.0x").performClick()
        compose.onNodeWithTag(ListeningTags.speed(PlaybackSpeed.X0_75)).performClick()
        compose.onNodeWithTag(ListeningTags.ANSWER_NOW).performClick()
        compose.scrolledToTag(ListeningTags.TRANSCRIPT).performClick()
        compose.onNodeWithTag(ListeningTags.PLAY).performClick()
        assertEquals(listOf("speed:0.75", "now", "transcript", "play"), calls)
    }

    @Test
    fun session_exam_hidesHelpUntilTheAnswerIsStored() {
        val m = ListeningSessionState(SessionConditions.EXAM, 0, 1, SessionPhase.ANSWERING, SlotProgress(listenCount = 1, selectedOptionId = "2"))
        var ui by mutableStateOf<ListeningSessionUi>(active(m))
        compose.setContent { N3SenseiTheme { ListeningSessionContent(ui, SessionActions()) } }
        compose.onNodeWithText(s(R.string.listening_exam_rules)).assertIsDisplayed()
        // Exam: no seek (a read-only bar that says so), no replay, no speed.
        compose.onNodeWithTag(ListeningTags.SEEK).assertDoesNotExist()
        compose.onNodeWithContentDescription(s(R.string.listening_ui_seek_locked)).assertExists()
        compose.onNodeWithTag(ListeningTags.REPLAY).assertDoesNotExist()
        compose.onNodeWithTag(com.n3sensei.app.feature.listening.ui.ListeningUiTags.SPEED).assertDoesNotExist()
        compose.onNodeWithTag(ListeningTags.speed(PlaybackSpeed.X0_75)).assertDoesNotExist()
        compose.onNodeWithTag(ListeningTags.TRANSCRIPT).assertDoesNotExist()
        compose.onNodeWithTag(ListeningTags.option("2")).assertIsSelected()
        compose.scrolledToTag(ListeningTags.SUBMIT).assertIsEnabled()

        // Review: result, explanation, transcript with line playback, speeds back.
        ui = active(m.copy(phase = SessionPhase.REVIEW, progress = m.progress.copy(correct = false)))
        compose.scrolledToTag(ListeningTags.RESULT).assertIsDisplayed()
        // The result heading, and the chosen option says it too (in words, not colour alone).
        compose.onNode(hasText(s(R.string.listening_result_wrong)) and hasAnyAncestor(hasTestTag(ListeningTags.RESULT))).assertIsDisplayed()
        compose.onNodeWithTag(ListeningTags.option("2")).assert(androidx.compose.ui.test.SemanticsMatcher.expectValue(androidx.compose.ui.semantics.SemanticsProperties.StateDescription, s(R.string.listening_result_wrong)))
        compose.onNodeWithText(lesson.questions.first().explanationVi).performScrollTo().assertIsDisplayed()
        compose.scrolledToTag(ListeningTags.REPLAY_ALL).assertIsEnabled()
        compose.scrolledToTag(ListeningTags.speed(PlaybackSpeed.X0_75)).assertIsEnabled()
        compose.scrolledToTag(ListeningTags.segment("u1")).assertIsDisplayed()
        compose.onNodeWithText(s(R.string.listening_finish)).assertExists()
    }

    @Test
    fun session_lineButton_pausesAndResumes_mockAudioIsSaid_andAMissingFileReplacesPlay() {
        val m = ListeningSessionState(SessionConditions.PRACTICE, 0, 1, SessionPhase.PLAYING, SlotProgress(listenCount = 1, transcriptShown = true))
        val playing = PlaybackState(status = PlaybackStatus.PLAYING, itemId = "u1", queueSize = 1, positionMs = 1_000, durationMs = 2_500)
        var ui by mutableStateOf<ListeningSessionUi>(active(m, playing, segment = "u1"))
        val calls = mutableListOf<String>()
        compose.setContent { N3SenseiTheme { ListeningSessionContent(ui, SessionActions(playSegment = { calls += it })) } }
        // Playing: the line's own button pauses it; the bar shows the clip's real time.
        compose.scrolledToTag(ListeningTags.segment("u1")).assertTextContains(s(R.string.listening_pause)).performClick()
        assertEquals(listOf("u1"), calls)
        compose.onNodeWithTag(com.n3sensei.app.feature.listening.ui.ListeningUiTags.TIME_POSITION).assertTextEquals("0:01")
        compose.onNodeWithTag(com.n3sensei.app.feature.listening.ui.ListeningUiTags.TIME_DURATION).assertTextEquals("0:03")
        // Paused: "Nghe tiếp".
        ui = active(m, playing.copy(status = PlaybackStatus.READY), segment = "u1")
        compose.scrolledToTag(ListeningTags.segment("u1")).assertTextContains(s(R.string.listening_segment_resume))
        // Another line is still ready to start.
        compose.onNodeWithTag(ListeningTags.segment("u0")).assertTextContains(s(R.string.listening_play_line))
        // Mock tones are said, on the player.
        ui = (active(m) as ListeningSessionUi.Active).copy(mockAudio = true)
        compose.scrolledToTag(ListeningTags.MOCK_AUDIO).assertIsDisplayed()
        // A missing file: the reason and Skip, no player.
        ui = (active(m) as ListeningSessionUi.Active).copy(problems = listOf(com.n3sensei.app.domain.listening.session.LessonProblem.AUDIO_FILE_MISSING))
        compose.onNodeWithText(s(R.string.listening_problem_file_missing), substring = true).assertIsDisplayed()
        compose.onNodeWithTag(ListeningTags.SKIP).assertIsDisplayed()
        compose.onNodeWithTag(ListeningTags.PLAY).assertDoesNotExist()
    }

    @Test
    fun session_showsInterruptionsErrorsSavingFailuresAndCompletion() {
        val m = ListeningSessionState(SessionConditions.PRACTICE, 0, 1, SessionPhase.PLAYING, SlotProgress(listenCount = 1))
        var ui by mutableStateOf<ListeningSessionUi>(active(m, PlaybackState(status = PlaybackStatus.READY, itemId = "main", interruption = PauseReason.AUDIO_BECOMING_NOISY)))
        val calls = mutableListOf<String>()
        compose.setContent { N3SenseiTheme { ListeningSessionContent(ui, SessionActions(retryAudio = { calls += "audio" }, retrySave = { calls += "save" }, exit = { calls += "exit" })) } }
        compose.onNodeWithText(s(R.string.listening_paused_noisy)).assertIsDisplayed()

        ui = active(m, PlaybackState(status = PlaybackStatus.ERROR, itemId = "main", error = "ERROR_CODE_IO_FILE_NOT_FOUND"))
        // Why (the file is missing), retry or skip: no Play button that cannot work.
        compose.onNodeWithText(s(R.string.listening_audio_file_missing)).assertIsDisplayed()
        compose.onNodeWithTag(ListeningTags.PLAY).assertDoesNotExist()
        compose.onNodeWithTag(ListeningTags.RETRY_AUDIO).performClick()

        ui = active(m.copy(phase = SessionPhase.SUBMITTED, progress = m.progress.copy(selectedOptionId = "1", correct = true, saveFailed = true)))
        compose.scrolledToText(s(R.string.listening_save_failed)).assertIsDisplayed()
        compose.scrolledToText(s(R.string.listening_retry)).performClick()

        ui = ListeningSessionUi.Loading
        compose.onNodeWithTag(ListeningTags.SESSION).assertIsDisplayed()
        ui = ListeningSessionUi.Failed(ListeningSessionUi.Failed.Reason.NO_LESSONS)
        compose.onNodeWithText(s(R.string.listening_session_no_lessons)).assertIsDisplayed()
        ui = ListeningSessionUi.Completed(answered = 3, correct = 2, conditions = SessionConditions.EXAM)
        compose.onNodeWithText(s(R.string.listening_session_score, 2, 3)).assertIsDisplayed()
        compose.onNodeWithText(s(R.string.listening_session_back)).performClick()
        assertEquals(listOf("audio", "save", "exit"), calls)
    }

    @Test
    fun lessonList_emptyUnknownAndError() {
        var state: UiState<List<ListeningLessonSummary>> by mutableStateOf(UiState.Empty)
        var retries = 0
        compose.setContent { N3SenseiTheme(darkTheme = true) { ListeningLessonListContent(ListeningQuestionType.EXPRESSION, state, { retries++ }) } }
        compose.onNodeWithText(s(R.string.listening_type_empty)).assertIsDisplayed()
        state = UiState.NotFound
        compose.onNodeWithText(s(R.string.listening_type_unknown)).assertIsDisplayed()
        state = UiState.Error(IllegalStateException())
        compose.onNodeWithText(s(R.string.listening_error)).assertIsDisplayed()
        compose.onNodeWithText(s(R.string.common_retry)).performClick()
        assertEquals(1, retries)
    }
}
