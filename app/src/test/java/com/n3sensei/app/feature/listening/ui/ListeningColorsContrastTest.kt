package com.n3sensei.app.feature.listening.ui

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import com.n3sensei.app.core.designsystem.theme.DarkColors
import com.n3sensei.app.core.designsystem.theme.LightColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * WCAG 2.1 contrast of the Listening tokens in both themes: 4.5:1 for text and the icons drawn
 * with it, 3:1 for outlines, the play button and the progress bar (non-text, 1.4.11).
 * Disabled controls are exempt (WCAG 1.4.3) but must still look different from enabled ones.
 */
class ListeningColorsContrastTest {

    private fun contrast(a: Color, b: Color): Double {
        val l1 = a.luminance().toDouble()
        val l2 = b.luminance().toDouble()
        return (maxOf(l1, l2) + 0.05) / (minOf(l1, l2) + 0.05)
    }

    private fun text(c: ListeningColors) = mapOf(
        "answer" to c.answer,
        "selected" to c.selected,
        "correct" to c.correct,
        "incorrect" to c.incorrect,
        "playButton" to c.playButton,
        "audioPlaying" to c.audioPlaying,
        "info" to c.info,
        "warning" to c.warning,
        "error" to c.error,
    ).mapValues { (_, s) -> s.content to s.container } + mapOf(
        "loading label" to (c.info.content to c.loadingPlaceholder),
    )

    private fun nonText(c: ListeningColors) = mapOf(
        "answer border" to (c.answer.border to c.background),
        "selected border" to (c.selected.border to c.background),
        "correct border" to (c.correct.border to c.background),
        "incorrect border" to (c.incorrect.border to c.background),
        "playing border" to (c.audioPlaying.border to c.background),
        "warning border" to (c.warning.border to c.background),
        "error border" to (c.error.border to c.background),
        "play button" to (c.playButton.container to c.background),
        "progress on track" to (c.progressIndicator to c.progressTrack),
        "loading indicator" to (c.loadingIndicator to c.background),
    )

    private fun check(name: String, scheme: ColorScheme) {
        val c = listeningColorsOf(scheme)
        val failingText = text(c).mapValues { (_, p) -> contrast(p.first, p.second) }.filterValues { it < 4.5 }
        assertTrue("$name text below 4.5:1: ${failingText.mapValues { "%.2f".format(it.value) }}", failingText.isEmpty())
        val failingNonText = nonText(c).mapValues { (_, p) -> contrast(p.first, p.second) }.filterValues { it < 3.0 }
        assertTrue("$name non-text below 3:1: ${failingNonText.mapValues { "%.2f".format(it.value) }}", failingNonText.isEmpty())
    }

    @Test fun lightTheme_meetsWcag() = check("Light", LightColors)

    @Test fun darkTheme_meetsWcag() = check("Dark", DarkColors)

    @Test fun answerStates_areDistinctFromEachOther() {
        for (scheme in listOf(LightColors, DarkColors)) {
            val c = listeningColorsOf(scheme)
            val containers = listOf(c.answer, c.selected, c.correct, c.incorrect).map { it.container }
            assertEquals("answer states share a colour", containers.size, containers.toSet().size)
            assertNotEquals(c.audioDisabled.content, c.playButton.content)
            assertNotEquals(c.audioDisabled.container, c.playButton.container)
        }
    }

    @Test fun tokensComeFromTheAppScheme_notANewPalette() {
        for (scheme in listOf(LightColors, DarkColors)) {
            val c = listeningColorsOf(scheme)
            assertEquals(scheme.primary, c.playButton.container)
            assertEquals(scheme.primary, c.progressIndicator)
            assertEquals(scheme.primaryContainer, c.correct.container)
            assertEquals(scheme.errorContainer, c.incorrect.container)
            assertEquals(scheme.tertiaryContainer, c.selected.container)
            assertEquals(scheme.background, c.background)
        }
    }

    @Test fun everyStateHasAnIconAndALabel() {
        ListeningVisualState.entries.forEach { s ->
            assertTrue(s.labelRes != 0)
            s.icon // builds the vector; throws if a path is malformed
        }
        assertEquals(
            "each state needs its own label",
            ListeningVisualState.entries.size,
            ListeningVisualState.entries.map { it.labelRes }.toSet().size,
        )
    }
}
