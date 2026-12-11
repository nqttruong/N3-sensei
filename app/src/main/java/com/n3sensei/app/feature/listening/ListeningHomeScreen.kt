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
}

/** The practice modes listed on the home; none is implemented yet (no player). */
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
) {
    Column(modifier.fillMaxSize().testTag(ListeningTags.HOME)) {
        if (state is UiState.Error) {
            ErrorContent(onRetry = onRetry, message = stringResource(R.string.listening_error))
        } else {
            UiStateContent(state, onRetry = onRetry) { data -> HomeSections(data, onOpenType, fixture, onLoadFixture, packs, onResumeSession) }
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
        if (data.totalLessons == 0) EmptyCard(fixture, onLoadFixture)
        // Content packs: shown first while nothing is installed, otherwise after the progress section.
        if (packs != null && data.totalLessons == 0) PackSection(packs)

        // 1. The five JLPT question types.
        SectionHeader(stringResource(R.string.listening_section_types))
        Caption(stringResource(R.string.listening_section_types_caption))
        N3Card(contentPadding = PaddingValues(vertical = N3Spacing.xs), verticalArrangement = Arrangement.Top) {
            ListeningQuestionType.entries.forEachIndexed { i, type ->
                if (i > 0) HorizontalDivider()
                TypeRow(type, data.lessonsByType[type] ?: 0) { onOpenType(type) }
            }
        }

        // 2–5. Practice modes beyond the question types: listed so the learner sees what is coming, plainly marked as not available.
        SectionHeader(stringResource(R.string.listening_section_modes))
        InfoBanner(stringResource(R.string.listening_modes_not_available_note))
        N3Card(contentPadding = PaddingValues(vertical = N3Spacing.xs), verticalArrangement = Arrangement.Top) {
            ListeningPracticeMode.entries.forEachIndexed { i, mode ->
                if (i > 0) HorizontalDivider()
                ModeRow(mode)
            }
        }

        // 6. Progress, from stored answers only.
        SectionHeader(stringResource(R.string.listening_section_progress))
        N3Card(modifier = Modifier.testTag(ListeningTags.PROGRESS)) { ProgressLines(data.attemptCount, data.results) }

        if (packs != null && data.totalLessons > 0) PackSection(packs)
    }
}

@Composable
private fun PackSection(packs: PackActions) {
    SectionHeader(stringResource(R.string.listening_packs_section))
    N3Card(modifier = Modifier.testTag(ListeningTags.PACKS)) {
        Caption(stringResource(R.string.listening_packs_caption))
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

/** A practice mode that is not implemented: no click action at all, tagged "Chưa có". */
@Composable
private fun ModeRow(mode: ListeningPracticeMode) {
    ListItem(
        headlineContent = { Text(stringResource(mode.titleRes)) },
        supportingContent = { Text(stringResource(mode.descriptionRes)) },
        leadingContent = { GlyphTile(mode.glyph, size = GlyphSize.Small, decorative = true) },
        trailingContent = { Tag(stringResource(R.string.listening_not_available)) },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        modifier = Modifier.testTag(ListeningTags.mode(mode)),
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
