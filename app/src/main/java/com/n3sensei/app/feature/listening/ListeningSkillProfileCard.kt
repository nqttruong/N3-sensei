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
