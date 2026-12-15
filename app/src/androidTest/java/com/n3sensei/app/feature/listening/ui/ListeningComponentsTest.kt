package com.n3sensei.app.feature.listening.ui

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.n3sensei.app.R
import com.n3sensei.app.core.designsystem.theme.N3SenseiTheme
import com.n3sensei.app.domain.listening.player.PlaybackSpeed
import com.n3sensei.app.domain.listening.player.PlaybackState
import com.n3sensei.app.domain.listening.player.PlaybackStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** The shared Listening components: callbacks, states, rules, touch targets, large font, Light/Dark. */
@RunWith(AndroidJUnit4::class)
class ListeningComponentsTest {

    @get:Rule val compose = createComposeRule()

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val events = mutableListOf<String>()

    private fun str(id: Int, vararg args: Any) = context.getString(id, *args)

    @Composable
    private fun Gallery(
        playback: PlaybackState = ListeningPreviewData.playing,
        permissions: ListeningAudioPermissions = ListeningPreviewData.practice,
    ) {
        Box(Modifier.verticalScroll(rememberScrollState())) {
            ListeningComponentGallery(playback = playback, permissions = permissions, onEvent = { events += it })
        }
    }

    /** Every enabled clickable node is ≥ 48 dp and has a label for TalkBack. */
    private fun auditTouchTargets(where: String) {
        val density = context.resources.displayMetrics.density
        val problems = compose.onAllNodes(hasClickAction()).fetchSemanticsNodes().mapNotNull { n ->
            if (n.config.contains(SemanticsProperties.Disabled)) return@mapNotNull null
            val w = maxOf(n.size.width, n.layoutInfo.width) / density
            val h = maxOf(n.size.height, n.layoutInfo.height) / density
            val tag = n.config.getOrNull(SemanticsProperties.TestTag) ?: "#${n.id}"
            val label = listOfNotNull(
                n.config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString(),
                n.config.getOrNull(SemanticsProperties.Text)?.joinToString(),
            ).joinToString().ifBlank {
                // Merged children (a card with texts inside).
                n.children.flatMap { c -> c.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } }.joinToString()
            }
            when {
                w < 47.5f || h < 47.5f -> "$tag is ${w.toInt()}×${h.toInt()} dp"
                label.isBlank() && n.children.isEmpty() -> "$tag has no label"
                else -> null
            }
        }
        assertTrue("$where: $problems", problems.isEmpty())
    }

    private fun save(name: String) {
        val dir = File(context.getExternalFilesDir(null), "qa/components").apply { mkdirs() }
        File(dir, "$name.png").outputStream().use { compose.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test
    fun gallery_lightAndDark_meetsTouchTargets_andIsSaved() {
        var dark by mutableStateOf(false)
        compose.setContent { N3SenseiTheme(darkTheme = dark) { Gallery() } }
        for (theme in listOf("light", "dark")) {
            dark = theme == "dark"
            compose.waitForIdle()
            auditTouchTargets(theme)
            compose.onNodeWithTag(ListeningUiTags.TAB_BAR).performScrollTo()
            save("$theme-1-player")
            compose.onNodeWithText("Ngày sửa đường ống nước").performScrollTo()
            save("$theme-2-cards")
            compose.onNodeWithTag(ListeningUiTags.SKELETON).performScrollTo()
            save("$theme-3-states")
        }
    }

    @Test
    fun largeFont_onSmallScreen_keepsTargetsAndRenders() {
        compose.setContent {
            val d = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(d.density, fontScale = 2f)) {
                N3SenseiTheme { Box(Modifier.width(320.dp)) { Gallery() } }
            }
        }
        auditTouchTargets("fontScale 2.0, 320 dp")
        compose.onNodeWithTag(ListeningUiTags.PLAY_PAUSE).assertExists()
        compose.onNodeWithText("Ngày sửa đường ống nước").performScrollTo()
        save("large-font")
    }

    @Test
    fun audioControls_practice_reportEveryAction() {
        compose.setContent { N3SenseiTheme { Gallery() } }
        compose.onNodeWithTag(ListeningUiTags.PLAY_PAUSE).assert(hasContentDescription(str(R.string.listening_pause))).performClick()
        compose.onNodeWithTag(ListeningUiTags.REPLAY).performClick()
        compose.onNodeWithTag(ListeningUiTags.SPEED).performClick()
        compose.onNodeWithTag(ListeningUiTags.speed(0.75f)).performClick()
        compose.onNodeWithTag(ListeningUiTags.SEEK).assertExists()
        compose.onNodeWithTag(ListeningUiTags.SEEK).performSemanticsSetProgress(0.5f)
        assertEquals(listOf("pause", "replay", "speed0.75", "seek32500"), events)
    }

    @Test
    fun audioControls_examRules_hideSeekReplayAndSpeed_andStopWhenNoListenLeft() {
        var permissions by mutableStateOf(ListeningPreviewData.exam)
        compose.setContent { N3SenseiTheme { Gallery(playback = ListeningPreviewData.paused, permissions = permissions) } }
        compose.onNodeWithTag(ListeningUiTags.REPLAY).assertDoesNotExist()
        compose.onNodeWithTag(ListeningUiTags.SPEED).assertDoesNotExist()
        compose.onNodeWithTag(ListeningUiTags.SEEK).assertDoesNotExist()
        compose.onNodeWithContentDescription(str(R.string.listening_ui_seek_locked)).assertExists()
        compose.onNodeWithTag(ListeningUiTags.PLAY_PAUSE).assertIsEnabled().performClick()
        assertEquals(listOf("play"), events)

        permissions = ListeningPreviewData.noListensLeft
        compose.onNodeWithTag(ListeningUiTags.PLAY_PAUSE).assertIsNotEnabled().performClick()
        assertEquals(listOf("play"), events)
    }

    @Test
    fun playButton_keepsItsPlace_inEveryPlaybackState() {
        var playback by mutableStateOf(ListeningPreviewData.paused)
        var permissions by mutableStateOf(ListeningPreviewData.practice)
        compose.setContent { N3SenseiTheme { Gallery(playback = playback, permissions = permissions) } }
        fun bounds(): Rect = compose.onNodeWithTag(ListeningUiTags.PLAY_PAUSE).fetchSemanticsNode().boundsInRoot
        val first = bounds()
        for (p in listOf(ListeningPreviewData.playing, ListeningPreviewData.loading, ListeningPreviewData.paused.copy(status = PlaybackStatus.ENDED))) {
            playback = p
            compose.waitForIdle()
            assertEquals("${p.status}", first, bounds())
        }
        permissions = ListeningPreviewData.exam
        compose.waitForIdle()
        assertEquals("exam rules", first, bounds())
    }

    @Test
    fun audioError_showsWhy_andRetryOnlyWhenRetryHelps() {
        var playback by mutableStateOf(ListeningPreviewData.error)
        compose.setContent { N3SenseiTheme { Gallery(playback = playback) } }
        compose.onNodeWithTag(ListeningUiTags.AUDIO_ERROR).assertExists()
        compose.onNode(audioRetry()).performClick()
        assertEquals(listOf("retry"), events)

        playback = PlaybackState(status = PlaybackStatus.ERROR, error = "FILE_MISSING")
        compose.onNodeWithText(str(R.string.listening_audio_file_missing), substring = true).assertExists()
        compose.onNode(audioRetry()).assertDoesNotExist()
    }

    @Test
    fun answerOptions_sayTheirState_andLockedOnesTakeNoTap() {
        compose.setContent { N3SenseiTheme { Gallery() } }
        compose.onNodeWithTag(ListeningUiTags.option(1)).assert(hasState(str(R.string.listening_visual_selected)))
        compose.onNodeWithTag(ListeningUiTags.option(3)).assert(hasState(str(R.string.listening_correct_answer)))
        compose.onNodeWithTag(ListeningUiTags.option(4)).assert(hasState(str(R.string.listening_result_wrong)))
        compose.onNodeWithText(str(R.string.listening_option_number, 2)).assertExists() // spoken option
        compose.onNodeWithTag(ListeningUiTags.option(2)).performScrollTo().performClick()
        compose.onNodeWithTag(ListeningUiTags.option(4)).performScrollTo().assertIsNotEnabled().performClick()
        assertEquals(listOf("option2"), events)
    }

    @Test
    fun cardsAndStates_followTheirInputs() {
        compose.setContent { N3SenseiTheme { Gallery() } }
        // Locked category: no tap, says why.
        compose.onNodeWithText("Phản xạ").performScrollTo().performClick()
        compose.onNodeWithText("Chưa có bài luyện được").assertExists()
        // Unusable lesson: its reason, and none of the actions.
        compose.onNodeWithText("Thiếu file âm thanh").performScrollTo().assertExists()
        assertEquals(1, compose.onAllNodes(hasText("Luyện tập")).fetchSemanticsNodes().size)
        // Difficulty is read as text.
        compose.onNodeWithContentDescription(str(R.string.listening_ui_difficulty, 3, 5)).assertExists()
        // Loading button ignores taps; normal one reports.
        compose.onNodeWithText("Đang mở").performScrollTo().performClick()
        compose.onNodeWithText("Bắt đầu (5 câu)").performScrollTo().performClick()
        compose.onNodeWithText("Thử lại").performScrollTo().performClick()
        compose.onNodeWithText("Nhập gói").performScrollTo().performClick()
        compose.onNodeWithText("Hiểu nhiệm vụ").performScrollTo().performClick()
        compose.onNodeWithTag(ListeningUiTags.tab(2)).performScrollTo().performClick()
        assertEquals(listOf("primary", "retryList", "import", "cat1", "tab2"), events)
        compose.onNodeWithContentDescription(str(R.string.listening_visual_loading)).assertExists() // skeleton
    }

    /** The retry of the audio error (the error state further down has its own "Thử lại"). */
    private fun audioRetry() = hasText(str(R.string.listening_retry)) and hasAnyAncestor(hasTestTag(ListeningUiTags.AUDIO_ERROR))

    private fun hasContentDescription(text: String) =
        SemanticsMatcher("contentDescription = $text") { it.config.getOrNull(SemanticsProperties.ContentDescription)?.contains(text) == true }

    private fun hasState(text: String) =
        SemanticsMatcher("stateDescription = $text") { it.config.getOrNull(SemanticsProperties.StateDescription) == text }

    private fun hasText(text: String) =
        SemanticsMatcher("text = $text") { n -> n.config.getOrNull(SemanticsProperties.Text)?.any { it.text == text } == true }

    private fun androidx.compose.ui.test.SemanticsNodeInteraction.performSemanticsSetProgress(value: Float) {
        val node = fetchSemanticsNode()
        val action = node.config[SemanticsActions.SetProgress].action!!
        compose.runOnIdle { action(value) }
    }
}
