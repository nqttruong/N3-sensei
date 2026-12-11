package com.n3sensei.app.feature.listening

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.n3sensei.app.R
import com.n3sensei.app.core.designsystem.theme.N3SenseiTheme
import com.n3sensei.app.core.ui.state.UiState
import com.n3sensei.app.domain.listening.diagnosis.DiagnosisComparison
import com.n3sensei.app.domain.listening.diagnosis.DiagnosisConfidence
import com.n3sensei.app.domain.listening.diagnosis.DiagnosisReport
import com.n3sensei.app.domain.listening.diagnosis.DiagnosisStatus
import com.n3sensei.app.domain.listening.diagnosis.DiagnosticExercise
import com.n3sensei.app.domain.listening.diagnosis.EvidenceSummary
import com.n3sensei.app.domain.listening.diagnosis.ExerciseKind
import com.n3sensei.app.domain.listening.diagnosis.ListeningDiagnosisEngine
import com.n3sensei.app.domain.listening.diagnosis.ListeningHypothesis
import com.n3sensei.app.domain.listening.diagnosis.SignalKind
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ListeningDiagnosisScreensTest {

    @get:Rule
    val compose = createComposeRule()

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private fun s(id: Int, vararg args: Any) = context.getString(id, *args)

    private val dictation = DiagnosticExercise(ExerciseKind.DICTATION, "les-1", "x1")
    private val report = DiagnosisReport(
        ListeningDiagnosisEngine.VERSION, "k",
        ListeningHypothesis.entries.map { h ->
            when (h) {
                ListeningHypothesis.SOUND_RECOGNITION -> ListeningDiagnosisEngine.empty(h).copy(
                    status = DiagnosisStatus.HYPOTHESIS, confidence = DiagnosisConfidence.MEDIUM, observations = 6,
                    supporting = listOf(EvidenceSummary(SignalKind.DICTATION_SOUND_ERRORS, 4, 3.2)),
                    contradicting = listOf(EvidenceSummary(SignalKind.DICTATION_CLEAN, 1, 1.0)),
                    supportWeight = 3.2, contradictWeight = 1.0, supportLessons = 4, exercises = listOf(dictation),
                )
                ListeningHypothesis.MAIN_IDEA -> ListeningDiagnosisEngine.empty(h).copy(comparison = DiagnosisComparison(1, 2, 3, 4))
                ListeningHypothesis.GRAMMAR_GAP -> ListeningDiagnosisEngine.empty(h).copy(status = DiagnosisStatus.NOT_INDICATED, observations = 5)
                else -> ListeningDiagnosisEngine.empty(h)
            }
        },
    )

    private fun show(r: DiagnosisReport = report, onExercise: (DiagnosticExercise) -> Unit = {}) = compose.setContent {
        N3SenseiTheme { ListeningDiagnosisContent(UiState.Success(DiagnosisUi(r, mapOf("les-1" to "Bài một"))), {}, onExercise) }
    }

    @Test
    fun aHypothesis_showsItsConfidence_evidenceBothWays_andExercises() {
        var opened: DiagnosticExercise? = null
        show(onExercise = { opened = it })
        val sound = ListeningHypothesis.SOUND_RECOGNITION
        compose.onNodeWithTag(DiagnosisTags.status(sound)).assertIsDisplayed()
        compose.onNodeWithText(s(R.string.diag_status_medium)).assertIsDisplayed()
        compose.onNodeWithText(s(R.string.diag_observations, 6)).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("• " + s(R.string.diag_evidence_line, s(R.string.diag_sig_dictation_sound), 4)).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("• " + s(R.string.diag_evidence_line, s(R.string.diag_sig_dictation_clean), 1)).performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag(DiagnosisTags.exercise(sound, dictation)).performScrollTo().performClick()
        assertEquals(dictation, opened)
        compose.onNodeWithText(s(R.string.diag_ex_dictation, "Bài một")).assertIsDisplayed()
        // Never a percentage.
        compose.onAllNodes(hasText("%", substring = true) and hasAnyAncestor(hasTestTag(DiagnosisTags.SCREEN))).assertCountEquals(0)
    }

    @Test
    fun withoutEnoughData_itSaysSo_andWhatIsNeeded() {
        show()
        val main = ListeningHypothesis.MAIN_IDEA
        compose.onNodeWithTag(DiagnosisTags.card(main)).performScrollTo()
        compose.onNodeWithText(s(R.string.diag_need_main_idea)).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(s(R.string.diag_comparison, s(R.string.diag_cmp_summary), 1, 2, s(R.string.diag_cmp_details), 3, 4)).performScrollTo().assertIsDisplayed()
        // Not indicated: no exercises offered.
        compose.onNodeWithTag(DiagnosisTags.card(ListeningHypothesis.GRAMMAR_GAP)).performScrollTo()
        compose.onNodeWithText(s(R.string.diag_status_not_indicated)).performScrollTo().assertIsDisplayed()
    }

    @Test
    fun aNewLearner_seesNoHypothesis_andEveryCardSaysNotEnoughData() {
        show(DiagnosisReport(ListeningDiagnosisEngine.VERSION, "", ListeningHypothesis.entries.map { ListeningDiagnosisEngine.empty(it) }))
        compose.onNodeWithTag(DiagnosisTags.NONE_ACTIVE).assertIsDisplayed()
        compose.onAllNodesWithTag(DiagnosisTags.status(ListeningHypothesis.VOCABULARY_GAP)).assertCountEquals(1)
        ListeningHypothesis.entries.forEach { h ->
            compose.onNodeWithTag(DiagnosisTags.status(h)).performScrollTo()
            compose.onNode(hasTestTag(DiagnosisTags.status(h)) and hasText(s(R.string.diag_status_insufficient))).assertIsDisplayed()
        }
    }

    @Test
    fun theHomeEntry_opensTheAnalysis() {
        var opened = 0
        compose.setContent { N3SenseiTheme { DiagnosisEntryCard(onOpen = { opened++ }) } }
        compose.onNodeWithTag(DiagnosisTags.HOME_OPEN).performClick()
        assertEquals(1, opened)
    }
}
