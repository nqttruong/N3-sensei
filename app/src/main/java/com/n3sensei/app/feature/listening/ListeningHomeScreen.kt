package com.n3sensei.app.feature.listening

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.TextButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.n3sensei.app.R
import com.n3sensei.app.domain.listening.recommend.PlanItem
import com.n3sensei.app.core.designsystem.component.Caption
import com.n3sensei.app.core.designsystem.component.GlyphSize
import com.n3sensei.app.core.designsystem.component.GlyphTile
import com.n3sensei.app.core.designsystem.component.InfoBanner
import com.n3sensei.app.core.designsystem.component.N3Card
import com.n3sensei.app.core.designsystem.component.SectionHeader
import com.n3sensei.app.core.designsystem.component.Tag
import com.n3sensei.app.core.designsystem.component.TagTone
import com.n3sensei.app.core.designsystem.theme.N3SenseiTheme
import com.n3sensei.app.core.designsystem.theme.N3Spacing
import com.n3sensei.app.core.designsystem.theme.japanese
import com.n3sensei.app.core.ui.state.ErrorContent
import com.n3sensei.app.core.ui.state.UiState
import com.n3sensei.app.core.ui.state.UiStateContent
import com.n3sensei.app.domain.listening.ListeningQuestionType
import com.n3sensei.app.domain.listening.ListeningResultSummary
import com.n3sensei.app.domain.listening.ListeningTally
import com.n3sensei.app.domain.listening.validation.ListeningIssue
import com.n3sensei.app.domain.listening.validation.ListeningIssueCode
import com.n3sensei.app.domain.listening.validation.ListeningSeverity
import com.n3sensei.app.domain.repository.ListeningImportProgress
import com.n3sensei.app.domain.repository.ListeningImportReport

/** Test tags of the Listening screens. */
object ListeningTags {
    const val HOME = "listening_home"
    const val EMPTY = "listening_empty"
    const val FIXTURE_LOAD = "listening_fixture_load"
    const val UNREVIEWED = "listening_unreviewed"
    const val PROGRESS = "listening_progress"
    const val LESSONS = "listening_lessons"
    const val PACKS = "listening_packs"
    fun packInfo(id: String) = "listening_pack_info_$id"
    const val RESUME = "listening_resume"
    const val SESSION = "listening_session"
    const val PLAYER = "listening_player"
    const val PLAY = "listening_play"
    const val REPLAY = "listening_replay"
    const val SEEK = "listening_seek"
    const val ANSWER_NOW = "listening_answer_now"
    const val TRANSCRIPT = "listening_transcript"
    const val SUBMIT = "listening_submit"
    const val NEXT = "listening_next"
    const val RESULT = "listening_result"
    const val COMPLETED = "listening_completed"
    fun speed(speed: com.n3sensei.app.domain.listening.player.PlaybackSpeed) = "listening_speed_${speed.name}"
    fun option(id: String) = "listening_option_$id"
    fun segment(id: String) = "listening_segment_$id"
    fun lesson(id: String) = "listening_lesson_$id"
    fun lessonStart(id: String) = "listening_lesson_start_$id"
    fun lessonUnavailable(id: String) = "listening_lesson_unavailable_$id"
    const val SETUP = "listening_setup"
    const val REVIEW = "listening_review"
    const val REVIEW_CHOSEN = "listening_review_chosen"
    const val REVIEW_CORRECT = "listening_review_correct"
    const val REVIEW_OTHERS = "listening_review_others"
    const val REVIEW_AUDIO = "listening_review_audio"
    const val REPLAY_ALL = "listening_replay_all"
    const val CHUNK_PRACTICE = "listening_chunk_practice"
    const val TRANSLATION_TOGGLE = "listening_translation_toggle"
    const val KEY_POINTS = "listening_key_points"
    const val SELF_REPORT = "listening_self_report"
    const val REASON_SAVED = "listening_reason_saved"
    const val SUMMARY = "listening_summary"
    fun reviewOption(id: String) = "listening_review_option_$id"
    fun utterance(i: Int) = "listening_utterance_$i"
    fun speaker(i: Int) = "listening_speaker_$i"
    fun evidence(i: Int) = "listening_evidence_$i"
    fun translation(i: Int) = "listening_translation_$i"
    fun keyWord(t: String) = "listening_key_word_$t"
    fun keyGrammar(t: String) = "listening_key_grammar_$t"
    fun reason(r: com.n3sensei.app.domain.listening.ListeningDifficultyReason) = "listening_reason_${r.name}"
    fun summaryAnswer(requestId: String) = "listening_summary_answer_$requestId"
    const val START = "listening_start"
    const val SESSION_PROGRESS = "listening_session_progress"
    const val INSTRUCTION = "listening_instruction"
    const val SITUATION = "listening_situation"
    const val SITUATION_IMAGE = "listening_situation_image"
    const val CONTENT_PROBLEM = "listening_content_problem"
    const val AUDIO_ERROR = "listening_audio_error"
    const val RETRY_AUDIO = "listening_retry_audio"
    const val MOCK_AUDIO = "listening_mock_audio"
    const val PLAYBACK_PROGRESS = "listening_playback_progress"
    const val SKIP = "listening_skip"
    const val PART = "listening_part"
    const val QUESTION = "listening_question"
    const val PROMPT = "listening_prompt"
    fun conditions(c: com.n3sensei.app.domain.listening.session.SessionConditions) = "listening_conditions_${c.name}"
    fun difficulty(d: com.n3sensei.app.domain.listening.session.DifficultyBand) = "listening_difficulty_${d.name}"
    fun topic(t: String) = "listening_topic_$t"
    fun count(n: Int?) = "listening_count_${n ?: "all"}"
    const val IMPORT_FILE = "listening_import_file"
    const val IMPORT_PROGRESS = "listening_import_progress"
    const val IMPORT_RESULT = "listening_import_result"
    fun bundled(name: String) = "listening_bundled_$name"
    fun type(type: ListeningQuestionType) = "listening_type_${type.name}"
    fun mode(mode: ListeningPracticeMode) = "listening_mode_${mode.name}"

    // Chunk Listening
    const val CHUNK_LIST = "chunk_list"
    const val CHUNK_STATS = "chunk_stats"
    const val CHUNK_DRILL = "chunk_drill"
    const val CHUNK_STEP = "chunk_step"
    const val CHUNK_UNSAVED = "chunk_unsaved"
    const val CHUNK_TEXT_TOGGLE = "chunk_text_toggle"
    const val CHUNK_MEANING_TOGGLE = "chunk_meaning_toggle"
    const val CHUNK_ITEM = "chunk_item"
    const val CHUNK_PLAY = "chunk_play"
    const val CHUNK_RATE_CLEAR = "chunk_rate_clear"
    const val CHUNK_RATE_UNSURE = "chunk_rate_unsure"
    const val CHUNK_NEXT = "chunk_next"
    const val CHUNK_QUESTION = "chunk_question"
    const val CHUNK_FEEDBACK = "chunk_feedback"
    const val CHUNK_STRUCTURE = "chunk_structure"
    const val CHUNK_TRANSCRIPT = "chunk_transcript"
    const val CHUNK_SUMMARY = "chunk_summary"
    const val CHUNK_TRANSFER_RESULT = "chunk_transfer_result"
    const val CHUNK_NOT_COUNTED = "chunk_not_counted"
    const val CHUNK_REVIEW = "chunk_review"
    const val CHUNK_RESTART = "chunk_restart"
    const val CHUNK_DONE = "chunk_done"
    fun chunkDrill(lessonId: String, drillId: String) = "chunk_drill_${lessonId}_$drillId"
    fun chunkBox(index: Int) = "chunk_box_$index"
    fun chunkRelation(from: Int, to: Int) = "chunk_relation_${from}_$to"
    fun chunkOption(id: String) = "chunk_option_$id"
    fun chunkFree(key: String) = "chunk_free_$key"
    const val DICTATION_LIST = "dictation_list"
    const val DICTATION_STATS = "dictation_stats"
    const val DICTATION_HOME_STATS = "dictation_home_stats"
    const val DICTATION = "dictation"
    const val DICTATION_STAGE = "dictation_stage"
    const val DICTATION_UNSAVED = "dictation_unsaved"
    const val DICTATION_PLAY = "dictation_play"
    const val DICTATION_LISTENS = "dictation_listens"
    const val DICTATION_INPUT = "dictation_input"
    const val DICTATION_SUBMIT = "dictation_submit"
    const val DICTATION_RESULT = "dictation_result"
    const val DICTATION_LINE = "dictation_line"
    const val DICTATION_ANSWER = "dictation_answer"
    const val DICTATION_NEXT = "dictation_next"
    const val DICTATION_SUMMARY = "dictation_summary"
    const val DICTATION_RESTART = "dictation_restart"
    const val DICTATION_DONE = "dictation_done"
    fun dictationItem(lessonId: String, itemId: String) = "dictation_item_${lessonId}_$itemId"
    fun dictationConditions(c: com.n3sensei.app.domain.listening.dictation.DictationConditions) = "dictation_conditions_${c.name}"
    fun dictationError(index: Int) = "dictation_error_$index"
    fun dictationLine(stage: com.n3sensei.app.domain.listening.dictation.DictationStage) = "dictation_line_${stage.name}"
    const val SKILLS = "listening_skills"
    const val SKILLS_OPEN = "listening_skills_open"
    fun skill(s: com.n3sensei.app.domain.listening.ListeningSkill) = "listening_skill_${s.name}"
    const val QUICK_HOME = "quick_home"
    const val QUICK_RESUME = "quick_resume"
    const val QUICK_MODE_NOTE = "quick_mode_note"
    const val QUICK_SHORT = "quick_short"
    const val QUICK_START = "quick_start"
    const val QUICK_STATS = "quick_stats"
    const val QUICK_VERDICT = "quick_verdict"
    const val QUICK_FAST_WRONG = "quick_fast_wrong"
    const val QUICK_HOME_STATS = "quick_home_stats"
    const val QUICK_SESSION = "quick_session"
    const val QUICK_PROGRESS = "quick_progress"
    const val QUICK_SKIP = "quick_skip"
    const val QUICK_PAUSED = "quick_paused"
    const val QUICK_RESUME_SESSION = "quick_resume_session"
    const val QUICK_PLAY = "quick_play"
    const val QUICK_PAUSE = "quick_pause"
    const val QUICK_REPLAY = "quick_replay"
    const val QUICK_LISTENS = "quick_listens"
    const val QUICK_COUNTDOWN = "quick_countdown"
    const val QUICK_SUBMIT = "quick_submit"
    const val QUICK_RESULT = "quick_result"
    const val QUICK_TIME = "quick_time"
    const val QUICK_UNSAVED = "quick_unsaved"
    const val QUICK_CONTEXT = "quick_context"
    const val QUICK_TRANSCRIPT = "quick_transcript"
    const val QUICK_NEXT = "quick_next"
    const val QUICK_SUMMARY = "quick_summary"
    const val QUICK_NEW_SESSION = "quick_new_session"
    fun quickMode(m: com.n3sensei.app.domain.listening.quick.QuickResponseMode) = "quick_mode_${m.name}"
    fun quickCount(c: Int) = "quick_count_$c"
    fun quickFunction(f: com.n3sensei.app.domain.listening.ListeningResponseFunction?) = "quick_function_${f?.name ?: "ALL"}"
    fun quickDifficulty(d: Int) = "quick_difficulty_$d"
    fun quickOption(id: String) = "quick_option_$id"
    fun quickReviewOption(id: String) = "quick_review_option_$id"
}

/** The practice modes listed on the home; PERSONALIZED is today's recommended plan. */
enum class ListeningPracticeMode(val glyph: String, @StringRes val titleRes: Int, @StringRes val descriptionRes: Int) {
    CHUNK("句", R.string.listening_mode_chunk, R.string.listening_mode_chunk_description),
    DICTATION("書", R.string.listening_mode_dictation, R.string.listening_mode_dictation_description),
    QUICK_RESPONSE("速", R.string.listening_mode_quick_response, R.string.listening_mode_quick_response_description),
    PERSONALIZED("個", R.string.listening_mode_personalized, R.string.listening_mode_personalized_description),
}

@StringRes
fun listeningTypeLabel(type: ListeningQuestionType): Int = when (type) {
    ListeningQuestionType.TASK_BASED -> R.string.listening_type_task_based
    ListeningQuestionType.POINT_COMPREHENSION -> R.string.listening_type_point
    ListeningQuestionType.SUMMARY_COMPREHENSION -> R.string.listening_type_summary
    ListeningQuestionType.EXPRESSION -> R.string.listening_type_expression
    ListeningQuestionType.QUICK_RESPONSE -> R.string.listening_type_quick_response
}

@Composable
fun ListeningHomeScreen(
    viewModel: ListeningHomeViewModel,
    onOpenType: (ListeningQuestionType) -> Unit,
    modifier: Modifier = Modifier,
    onResumeSession: () -> Unit = {},
    onOpenChunk: () -> Unit = {},
    onOpenDictation: () -> Unit = {},
    onOpenQuick: () -> Unit = {},
    onOpenDiagnosis: (() -> Unit)? = null,
    onOpenPlanItem: (PlanItem) -> Unit = {},
    onOpenProfile: (() -> Unit)? = null,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val fixture by viewModel.fixture.collectAsStateWithLifecycle()
    val import by viewModel.import.collectAsStateWithLifecycle()
    val bundled by viewModel.bundled.collectAsStateWithLifecycle()
    // System file picker (Storage Access Framework): read access to the one picked file, no permission.
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let { viewModel.importFile(it.toString()) } }
    ListeningHomeContent(
        state = state,
        onOpenType = onOpenType,
        onRetry = viewModel::retry,
        modifier = modifier,
        fixture = fixture,
        onLoadFixture = if (viewModel.canLoadFixture) viewModel::loadFixture else null,
        onResumeSession = onResumeSession,
        onOpenChunk = onOpenChunk,
        onOpenDictation = onOpenDictation,
        onOpenQuick = onOpenQuick,
        onOpenDiagnosis = onOpenDiagnosis,
        planActions = PlanActions(viewModel::setPlanMinutes, viewModel::togglePlanTopic, viewModel::renewPlan, onOpenPlanItem),
        onOpenProfile = onOpenProfile,
        packs = if (viewModel.canImport) {
            PackActions(
                import = import,
                bundled = bundled,
                onPickFile = { picker.launch(arrayOf("application/zip", "application/octet-stream", "application/x-zip-compressed")) },
                onInstallBundled = viewModel::installBundled,
                onDismiss = viewModel::dismissImportResult,
            )
        } else {
            null
        },
    )
}

/** The content pack controls of the home (null in previews and tests that do not need them). */
data class PackActions(
    val import: PackImportState,
    val bundled: List<String>,
    val onPickFile: () -> Unit,
    val onInstallBundled: (String) -> Unit,
    val onDismiss: () -> Unit,
)

/**
 * @param onLoadFixture debug builds only (null in release): the clearly labelled action that installs
 *   the development fixture while no lesson is installed.
 */
@Composable
fun ListeningHomeContent(
    state: UiState<ListeningHomeUiState>,
    onOpenType: (ListeningQuestionType) -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
    fixture: FixtureLoadState = FixtureLoadState.IDLE,
    onLoadFixture: (() -> Unit)? = null,
    packs: PackActions? = null,
    onResumeSession: () -> Unit = {},
    onOpenChunk: () -> Unit = {},
    onOpenDictation: () -> Unit = {},
    onOpenQuick: () -> Unit = {},
    onOpenDiagnosis: (() -> Unit)? = null,
    planActions: PlanActions = PlanActions(),
    onOpenProfile: (() -> Unit)? = null,
) {
    Column(modifier.fillMaxSize().testTag(ListeningTags.HOME)) {
        if (state is UiState.Error) {
            ErrorContent(onRetry = onRetry, message = stringResource(R.string.listening_error))
        } else {
            UiStateContent(state, onRetry = onRetry) { data -> HomeSections(data, onOpenType, fixture, onLoadFixture, packs, onResumeSession, onOpenChunk, onOpenDictation, onOpenQuick, onOpenDiagnosis, planActions, onOpenProfile) }
        }
    }
}

@Composable
private fun HomeSections(
    data: ListeningHomeUiState,
    onOpenType: (ListeningQuestionType) -> Unit,
    fixture: FixtureLoadState,
    onLoadFixture: (() -> Unit)?,
    packs: PackActions?,
    onResumeSession: () -> Unit,
    onOpenChunk: () -> Unit,
    onOpenDictation: () -> Unit,
    onOpenQuick: () -> Unit,
    onOpenDiagnosis: (() -> Unit)?,
    planActions: PlanActions,
    onOpenProfile: (() -> Unit)?,
) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = N3Spacing.screen, vertical = N3Spacing.m),
        verticalArrangement = Arrangement.spacedBy(N3Spacing.m),
    ) {
        if (data.hasUnreviewedContent) {
            InfoBanner(stringResource(R.string.listening_unreviewed_banner), Modifier.testTag(ListeningTags.UNREVIEWED))
        }
        data.openSession?.let { open ->
            N3Card(modifier = Modifier.testTag(ListeningTags.RESUME)) {
                Text(stringResource(R.string.listening_resume_title), style = MaterialTheme.typography.titleMedium)
                Caption(
                    stringResource(
                        if (open.examConditions) R.string.listening_resume_progress_exam else R.string.listening_resume_progress_practice,
                        open.answered, open.total,
                    ),
                )
                androidx.compose.material3.Button(onClick = onResumeSession) { Text(stringResource(R.string.listening_resume_action)) }
            }
        }
        // Today's plan, computed on the device.
        if (data.totalLessons > 0) data.plan?.let { DailyPlanCard(it, planActions) }
        if (!data.hasInstalledLessons) EmptyCard(fixture, onLoadFixture)
        // Content packs: shown first while nothing is installed, otherwise after the progress section.
        if (packs != null && !data.hasInstalledLessons) PackSection(packs, data.packs)

        // 1. The five JLPT question types.
        SectionHeader(stringResource(R.string.listening_section_types))
        Caption(stringResource(R.string.listening_section_types_caption))
        N3Card(contentPadding = PaddingValues(vertical = N3Spacing.xs), verticalArrangement = Arrangement.Top) {
            ListeningQuestionType.entries.forEachIndexed { i, type ->
                if (i > 0) HorizontalDivider()
                TypeRow(type, data.lessonsByType[type] ?: 0) { onOpenType(type) }
            }
        }

        // 2–5. Practice modes beyond the question types; each is usable once the installed packs have content for it.
        SectionHeader(stringResource(R.string.listening_section_modes))
        InfoBanner(stringResource(R.string.listening_modes_not_available_note))
        N3Card(contentPadding = PaddingValues(vertical = N3Spacing.xs), verticalArrangement = Arrangement.Top) {
            ListeningPracticeMode.entries.forEachIndexed { i, mode ->
                if (i > 0) HorizontalDivider()
                when (mode) {
                    ListeningPracticeMode.CHUNK -> ChunkModeRow(data.chunk, onOpenChunk)
                    ListeningPracticeMode.DICTATION -> DictationModeRow(data.dictation, onOpenDictation)
                    ListeningPracticeMode.QUICK_RESPONSE -> QuickModeRow(data.quick, onOpenQuick)
                    ListeningPracticeMode.PERSONALIZED -> PersonalizedModeRow(data.plan, planActions.onOpen)
                }
            }
        }

        // 6. Progress, from stored answers only.
        SectionHeader(stringResource(R.string.listening_section_progress))
        N3Card(modifier = Modifier.testTag(ListeningTags.PROGRESS)) { ProgressLines(data.attemptCount, data.results) }
        data.skills?.let { SkillProfileCard(it, onOpen = onOpenProfile) }
        onOpenDiagnosis?.let { DiagnosisEntryCard(it) }

        if (packs != null && data.hasInstalledLessons) PackSection(packs, data.packs)
    }
}

@Composable
private fun PackSection(packs: PackActions, installed: List<InstalledPackInfo> = emptyList()) {
    SectionHeader(stringResource(R.string.listening_packs_section))
    N3Card(modifier = Modifier.testTag(ListeningTags.PACKS)) {
        Caption(stringResource(R.string.listening_packs_caption))
        // Installed packs with their source and license: the place where voice credits (e.g. "VOICEVOX Nemo") are shown.
        installed.forEach { p ->
            Column(Modifier.testTag(ListeningTags.packInfo(p.id)), verticalArrangement = Arrangement.spacedBy(N3Spacing.xs)) {
                Text(stringResource(R.string.listening_pack_installed, p.title, p.contentVersion, p.lessonCount), style = MaterialTheme.typography.titleSmall)
                Text(stringResource(R.string.listening_pack_license, p.license), style = MaterialTheme.typography.bodySmall)
                if (p.mockAudio) Text(stringResource(R.string.listening_mock_audio), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
        }
        val running = packs.import is PackImportState.Running
        OutlinedButton(onClick = packs.onPickFile, enabled = !running, modifier = Modifier.testTag(ListeningTags.IMPORT_FILE)) {
            Text(stringResource(R.string.listening_packs_import_file))
        }
        packs.bundled.forEach { name ->
            OutlinedButton(onClick = { packs.onInstallBundled(name) }, enabled = !running, modifier = Modifier.testTag(ListeningTags.bundled(name))) {
                Text(stringResource(R.string.listening_packs_install_bundled, name.removeSuffix(".n3lpack")))
            }
        }
        when (val st = packs.import) {
            PackImportState.Idle -> Unit
            is PackImportState.Running -> ImportProgress(st.progress)
            is PackImportState.Finished -> ImportResult(st.report, packs.onDismiss)
        }
    }
}

@Composable
private fun ImportProgress(progress: ListeningImportProgress) {
    Column(Modifier.testTag(ListeningTags.IMPORT_PROGRESS), verticalArrangement = Arrangement.spacedBy(N3Spacing.xs)) {
        val fraction = progress.fraction
        val label = when (progress.stage) {
            ListeningImportProgress.Stage.READING ->
                if (fraction != null) stringResource(R.string.listening_import_reading_percent, (fraction * 100).toInt()) else stringResource(R.string.listening_import_reading)
            ListeningImportProgress.Stage.VERIFYING -> stringResource(R.string.listening_import_verifying)
            ListeningImportProgress.Stage.SAVING -> stringResource(R.string.listening_import_saving)
        }
        Text(label, style = MaterialTheme.typography.bodyMedium)
        if (progress.stage == ListeningImportProgress.Stage.READING && fraction != null) {
            LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth())
        } else {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        }
    }
}

@Composable
private fun ImportResult(report: ListeningImportReport, onDismiss: () -> Unit) {
    Column(Modifier.testTag(ListeningTags.IMPORT_RESULT), verticalArrangement = Arrangement.spacedBy(N3Spacing.xs)) {
        val id = report.packId.orEmpty()
        val v = report.contentVersion ?: 0
        val (text, isError) = when (report.outcome) {
            ListeningImportReport.Outcome.IMPORTED -> stringResource(R.string.listening_import_done, id, v, report.lessonCount) to false
            ListeningImportReport.Outcome.UP_TO_DATE -> stringResource(R.string.listening_import_up_to_date, id, v) to false
            ListeningImportReport.Outcome.REPAIRED -> stringResource(R.string.listening_import_repaired, id, v) to false
            ListeningImportReport.Outcome.OLDER_VERSION -> stringResource(R.string.listening_import_older, id, report.previousVersion ?: 0, v) to true
            ListeningImportReport.Outcome.FAILED -> stringResource(R.string.listening_import_failed) to true
        }
        Text(text, style = MaterialTheme.typography.bodyMedium, color = if (isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
        if (report.outcome == ListeningImportReport.Outcome.FAILED) {
            val errors = report.issues.filter { it.severity == ListeningSeverity.ERROR }
            errors.take(MAX_SHOWN_ISSUES).forEach { Text("• " + issueText(it), style = MaterialTheme.typography.bodySmall) }
            if (errors.size > MAX_SHOWN_ISSUES) Caption(stringResource(R.string.listening_import_more_issues, errors.size - MAX_SHOWN_ISSUES))
            if (errors.isEmpty() && report.databaseError != null) Text("• " + stringResource(R.string.listening_issue_storage), style = MaterialTheme.typography.bodySmall)
        }
        TextButton(onClick = onDismiss) { Text(stringResource(R.string.listening_import_dismiss)) }
    }
}

private const val MAX_SHOWN_ISSUES = 5

@Composable
private fun issueText(issue: ListeningIssue): String {
    val res = when (issue.code) {
        ListeningIssueCode.NOT_A_ZIP -> R.string.listening_issue_not_zip
        ListeningIssueCode.UNSAFE_PATH -> R.string.listening_issue_unsafe_path
        ListeningIssueCode.UNEXPECTED_FILE, ListeningIssueCode.UNLISTED_FILE, ListeningIssueCode.DUPLICATE_ENTRY -> R.string.listening_issue_unexpected_file
        ListeningIssueCode.TOO_MANY_FILES, ListeningIssueCode.TOO_LARGE -> R.string.listening_issue_too_large
        ListeningIssueCode.MISSING_MANIFEST, ListeningIssueCode.INVALID_MANIFEST, ListeningIssueCode.MANIFEST_PACK_MISMATCH -> R.string.listening_issue_manifest
        ListeningIssueCode.UNSUPPORTED_ARCHIVE_VERSION, ListeningIssueCode.UNSUPPORTED_FORMAT -> R.string.listening_issue_version
        ListeningIssueCode.TEST_PACK_REFUSED -> R.string.listening_issue_test_pack
        ListeningIssueCode.MISSING_FILE, ListeningIssueCode.AUDIO_NOT_IN_ARCHIVE -> R.string.listening_issue_missing_file
        ListeningIssueCode.SIZE_MISMATCH, ListeningIssueCode.CHECKSUM_MISMATCH -> R.string.listening_issue_checksum
        ListeningIssueCode.INCOMPATIBLE_AUDIO -> R.string.listening_issue_audio
        ListeningIssueCode.INCOMPATIBLE_IMAGE -> R.string.listening_issue_image
        ListeningIssueCode.STORAGE_ERROR -> R.string.listening_issue_storage
        ListeningIssueCode.NOT_APPROVED, ListeningIssueCode.MISSING_APPROVAL -> R.string.listening_issue_not_approved
        ListeningIssueCode.ID_OF_ANOTHER_PACK -> R.string.listening_issue_other_pack
        else -> R.string.listening_issue_invalid_content
    }
    val where = issue.path.takeIf { it.isNotBlank() }?.let { " ($it)" }.orEmpty()
    return stringResource(res) + where
}

@Composable
private fun EmptyCard(fixture: FixtureLoadState, onLoadFixture: (() -> Unit)?) {
    N3Card(modifier = Modifier.testTag(ListeningTags.EMPTY)) {
        Text(stringResource(R.string.listening_empty_title), style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
        Text(stringResource(R.string.listening_empty_message), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (onLoadFixture != null) {
            OutlinedButton(onClick = onLoadFixture, enabled = fixture != FixtureLoadState.LOADING, modifier = Modifier.testTag(ListeningTags.FIXTURE_LOAD)) {
                Text(stringResource(if (fixture == FixtureLoadState.LOADING) R.string.listening_fixture_loading else R.string.listening_fixture_load))
            }
            if (fixture == FixtureLoadState.FAILED) {
                Text(stringResource(R.string.listening_fixture_failed), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
        }
    }
}

/** A question type: opens its lesson list when it has lessons, otherwise says it has none (disabled). */
@Composable
private fun TypeRow(type: ListeningQuestionType, count: Int, onClick: () -> Unit) {
    val enabled = count > 0
    ListItem(
        headlineContent = { Text(type.jlptName, style = MaterialTheme.typography.titleMedium.japanese()) },
        supportingContent = { Text(stringResource(listeningTypeLabel(type))) },
        trailingContent = {
            Tag(
                if (enabled) stringResource(R.string.listening_type_lessons, count) else stringResource(R.string.listening_type_no_lessons),
                tone = if (enabled) TagTone.Accent else TagTone.Neutral,
            )
        },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        modifier = Modifier
            .testTag(ListeningTags.type(type))
            .alpha(if (enabled) 1f else 0.6f)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
    )
}

/** Chunk Listening: opens the drills when some are installed; the figures come from stored attempts. */
@Composable
private fun ChunkModeRow(info: ChunkHomeInfo, onOpen: () -> Unit) {
    val mode = ListeningPracticeMode.CHUNK
    val enabled = info.drillCount > 0
    ListItem(
        headlineContent = { Text(stringResource(mode.titleRes)) },
        supportingContent = {
            Column {
                Text(stringResource(mode.descriptionRes))
                if (info.stats.drillsPractised > 0) {
                    Text(
                        stringResource(R.string.chunk_home_progress, info.stats.drillsPractised, info.stats.newSentences.correct, info.stats.newSentences.answered),
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.testTag(ListeningTags.CHUNK_STATS),
                    )
                }
            }
        },
        leadingContent = { GlyphTile(mode.glyph, size = GlyphSize.Small, decorative = true) },
        trailingContent = { Tag(if (enabled) stringResource(R.string.chunk_home_drills, info.drillCount) else stringResource(R.string.chunk_home_no_drills)) },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        // Without drills it is not a button at all (like the modes not implemented).
        modifier = Modifier.testTag(ListeningTags.mode(mode)).then(if (enabled) Modifier.clickable(role = Role.Button, onClick = onOpen) else Modifier),
    )
}

/** Dictation: opens the items when some are installed; the figures come from stored first attempts. */
@Composable
private fun DictationModeRow(info: DictationHomeInfo, onOpen: () -> Unit) {
    val mode = ListeningPracticeMode.DICTATION
    val enabled = info.itemCount > 0
    ListItem(
        headlineContent = { Text(stringResource(mode.titleRes)) },
        supportingContent = {
            Column {
                Text(stringResource(mode.descriptionRes))
                info.stats.averageListening?.let { avg ->
                    Text(
                        stringResource(R.string.dictation_home_progress, info.stats.linesPractised, percent(avg)),
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.testTag(ListeningTags.DICTATION_HOME_STATS),
                    )
                }
            }
        },
        leadingContent = { GlyphTile(mode.glyph, size = GlyphSize.Small, decorative = true) },
        trailingContent = { Tag(if (enabled) stringResource(R.string.dictation_home_items, info.itemCount) else stringResource(R.string.dictation_home_no_items)) },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        modifier = Modifier.testTag(ListeningTags.mode(mode)).then(if (enabled) Modifier.clickable(role = Role.Button, onClick = onOpen) else Modifier),
    )
}

/** Quick Response Training: opens the setup when 即時応答 lines are installed; figures from stored quick answers. */
@Composable
private fun QuickModeRow(info: QuickResponseHomeInfo, onOpen: () -> Unit) {
    val mode = ListeningPracticeMode.QUICK_RESPONSE
    val enabled = info.lineCount > 0
    ListItem(
        headlineContent = { Text(stringResource(mode.titleRes)) },
        supportingContent = {
            Column {
                Text(stringResource(mode.descriptionRes))
                info.tally.accuracy?.let { acc ->
                    Text(
                        stringResource(R.string.quick_home_progress, info.tally.answered, percent(acc)),
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.testTag(ListeningTags.QUICK_HOME_STATS),
                    )
                }
            }
        },
        leadingContent = { GlyphTile(mode.glyph, size = GlyphSize.Small, decorative = true) },
        trailingContent = { Tag(if (enabled) stringResource(R.string.quick_home_lines, info.lineCount) else stringResource(R.string.quick_home_no_lines)) },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        modifier = Modifier.testTag(ListeningTags.mode(mode)).then(if (enabled) Modifier.clickable(role = Role.Button, onClick = onOpen) else Modifier),
    )
}

/** Personalized practice is today's plan: opens its next item; not a button without a plan or once it is done. */
@Composable
private fun PersonalizedModeRow(plan: PlanUi?, onOpen: (PlanItem) -> Unit) {
    val mode = ListeningPracticeMode.PERSONALIZED
    val next = plan?.plan?.next
    val left = plan?.plan?.items?.count { !it.done } ?: 0
    ListItem(
        headlineContent = { Text(stringResource(mode.titleRes)) },
        supportingContent = { Text(stringResource(mode.descriptionRes)) },
        leadingContent = { GlyphTile(mode.glyph, size = GlyphSize.Small, decorative = true) },
        trailingContent = {
            Tag(
                when {
                    plan == null || plan.plan.items.isEmpty() -> stringResource(R.string.personal_home_no_plan)
                    next == null -> stringResource(R.string.personal_home_done)
                    else -> stringResource(R.string.personal_home_left, left)
                },
            )
        },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        modifier = Modifier.testTag(ListeningTags.mode(mode)).then(if (next != null) Modifier.clickable(role = Role.Button) { onOpen(next) } else Modifier),
    )
}

@Composable
private fun ProgressLines(attempts: Int, results: ListeningResultSummary) {
    if (attempts == 0) {
        Caption(stringResource(R.string.listening_progress_none))
        return
    }
    Text(stringResource(R.string.listening_progress_attempts, attempts), style = MaterialTheme.typography.bodyLarge)
    fun line(tally: ListeningTally, @StringRes res: Int) = tally.takeIf { it.answered > 0 }?.let { res to it }
    listOfNotNull(
        line(results.firstTry, R.string.listening_progress_first_try),
        line(results.afterHelp, R.string.listening_progress_after_help),
        line(results.retry, R.string.listening_progress_retry),
    ).forEach { (res, tally) -> Text(stringResource(res, tally.correct, tally.answered), style = MaterialTheme.typography.bodyMedium) }
}

private val previewData = ListeningHomeUiState(
    lessonsByType = ListeningQuestionType.entries.associateWith { if (it == ListeningQuestionType.EXPRESSION) 0 else 2 },
    hasUnreviewedContent = true,
    attemptCount = 0,
    results = ListeningResultSummary(ListeningTally.EMPTY, ListeningTally.EMPTY, ListeningTally.EMPTY, ListeningTally.EMPTY),
)

@Preview(showBackground = true)
@Composable
private fun ListeningHomePreview() = N3SenseiTheme { ListeningHomeContent(UiState.Success(previewData), {}, {}) }

@Preview(showBackground = true)
@Composable
private fun ListeningHomeEmptyPreview() = N3SenseiTheme {
    ListeningHomeContent(UiState.Success(previewData.copy(lessonsByType = ListeningQuestionType.entries.associateWith { 0 }, hasUnreviewedContent = false)), {}, {}, onLoadFixture = {})
}
