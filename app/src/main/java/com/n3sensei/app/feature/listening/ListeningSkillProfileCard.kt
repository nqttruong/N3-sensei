package com.n3sensei.app.feature.listening

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import com.n3sensei.app.R
import com.n3sensei.app.core.designsystem.component.Caption
import com.n3sensei.app.core.designsystem.component.N3Card
import com.n3sensei.app.core.designsystem.theme.N3Spacing
import com.n3sensei.app.domain.listening.ListeningSkill
import com.n3sensei.app.domain.listening.skill.EvidenceLevel
import com.n3sensei.app.domain.listening.skill.MasteryBand
import com.n3sensei.app.domain.listening.skill.SkillProfile
import com.n3sensei.app.domain.listening.skill.SkillState

/**
 * The eight listening skills as bands with their evidence strength. The mastery score is not calibrated,
 * so no percentage is shown; a skill without enough evidence says so instead of looking weak.
 */
@Composable
fun SkillProfileCard(profile: SkillProfile, modifier: Modifier = Modifier, onOpen: (() -> Unit)? = null) {
    N3Card(modifier = modifier.testTag(ListeningTags.SKILLS)) {
        Text(stringResource(R.string.skill_profile_title), style = MaterialTheme.typography.titleSmall)
        Caption(stringResource(R.string.skill_profile_note))
        ListeningSkill.entries.forEach { SkillLine(profile.state(it)) }
        onOpen?.let {
            androidx.compose.material3.OutlinedButton(onClick = it, modifier = Modifier.testTag(ListeningTags.SKILLS_OPEN)) { Text(stringResource(R.string.profile_open)) }
        }
    }
}

@Composable
private fun SkillLine(s: SkillState) {
    Column(Modifier.fillMaxWidth().testTag(ListeningTags.skill(s.skill)), verticalArrangement = Arrangement.spacedBy(N3Spacing.xxs)) {
        Text(stringResource(skillRes(s.skill)) + " — " + stringResource(bandRes(s.band)), style = MaterialTheme.typography.bodyMedium)
        val parts = mutableListOf<String>()
        if (s.observations > 0) {
            parts += stringResource(R.string.skill_evidence, stringResource(evidenceRes(s.confidence)), s.observations)
            s.firstAttemptAccuracy?.let { parts += stringResource(R.string.skill_first_try, percent(it)) }
            s.assistedPerformance?.let { parts += stringResource(R.string.skill_assisted, s.assistedObservations) }
        }
        if (parts.isNotEmpty()) Caption(parts.joinToString(" · "))
    }
}

@StringRes
internal fun skillRes(s: ListeningSkill): Int = when (s) {
    ListeningSkill.VOCABULARY_RECOGNITION -> R.string.skill_vocabulary
    ListeningSkill.GRAMMAR_RECOGNITION -> R.string.skill_grammar
    ListeningSkill.LONG_SENTENCE_COMPREHENSION -> R.string.skill_long_sentence
    ListeningSkill.PROCESSING_SPEED -> R.string.skill_speed
    ListeningSkill.INFORMATION_RETENTION -> R.string.skill_retention
    ListeningSkill.MAIN_IDEA_COMPREHENSION -> R.string.skill_main_idea
    ListeningSkill.CONVERSATIONAL_RESPONSE -> R.string.skill_conversational
    ListeningSkill.REDUCED_SPEECH_RECOGNITION -> R.string.skill_reduced_speech
}

@StringRes
internal fun bandRes(b: MasteryBand): Int = when (b) {
    MasteryBand.INSUFFICIENT_DATA -> R.string.skill_band_insufficient
    MasteryBand.EMERGING -> R.string.skill_band_emerging
    MasteryBand.DEVELOPING -> R.string.skill_band_developing
    MasteryBand.SOLID -> R.string.skill_band_solid
    MasteryBand.STRONG -> R.string.skill_band_strong
}

@StringRes
internal fun evidenceRes(e: EvidenceLevel): Int = when (e) {
    EvidenceLevel.NONE -> R.string.skill_evidence_none
    EvidenceLevel.LOW -> R.string.skill_evidence_low
    EvidenceLevel.MEDIUM -> R.string.skill_evidence_medium
    EvidenceLevel.HIGH -> R.string.skill_evidence_high
}
