package com.n3sensei.app.feature.listening.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.n3sensei.app.core.designsystem.theme.N3Spacing

/**
 * Icon + label + colour of a [ListeningVisualState], so a state never relies on colour alone.
 * Not interactive. [label] overrides the default text (e.g. "Đúng · 3,2 giây").
 */
@Composable
fun ListeningStateBadge(
    state: ListeningVisualState,
    modifier: Modifier = Modifier,
    label: String? = null,
) {
    val colors = state.colors(ListeningTheme.colors)
    Surface(
        modifier = modifier,
        color = colors.container,
        contentColor = colors.content,
        shape = ListeningTheme.shapes.badge,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = N3Spacing.s, vertical = N3Spacing.xs),
            horizontalArrangement = Arrangement.spacedBy(N3Spacing.xs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // The label carries the meaning; the icon is decorative for TalkBack.
            Icon(state.icon, contentDescription = null, modifier = Modifier.size(ListeningDimens.stateIcon))
            Text(label ?: stringResource(state.labelRes), style = MaterialTheme.typography.labelLarge)
        }
    }
}
