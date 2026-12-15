package com.n3sensei.app.feature.listening.ui

import android.graphics.Bitmap
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.n3sensei.app.R
import com.n3sensei.app.core.designsystem.theme.N3SenseiTheme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * The Listening tokens rendered with the app theme in Light and Dark: every state shows its
 * label (not colour alone), every interactive sample is at least 48 dp, and a picture of each
 * theme is saved to files/qa/listening-tokens-{light,dark}.png for review.
 */
@RunWith(AndroidJUnit4::class)
class ListeningTokenGalleryTest {

    @get:Rule val compose = createComposeRule()

    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun gallery_inLightAndDark_labelsEveryState_andMeetsTouchTargets() {
        var dark by mutableStateOf(false)
        compose.setContent {
            N3SenseiTheme(darkTheme = dark) { ListeningTokenGallery(Modifier.fillMaxWidth().testTag(ROOT)) }
        }
        for (theme in listOf("light", "dark")) {
            dark = theme == "dark"
            compose.waitForIdle()
            listOf(
                R.string.listening_visual_selected, R.string.listening_result_correct, R.string.listening_result_wrong,
                R.string.listening_visual_playing, R.string.listening_visual_audio_disabled, R.string.listening_visual_loading,
                R.string.listening_visual_info, R.string.listening_visual_warning, R.string.listening_visual_error,
            ).forEach { compose.onNodeWithText(context.getString(it), useUnmergedTree = true).assertExists() }

            val density = context.resources.displayMetrics.density
            val small = compose.onAllNodes(hasClickAction()).fetchSemanticsNodes().mapNotNull { n ->
                val w = maxOf(n.size.width, n.layoutInfo.width) / density
                val h = maxOf(n.size.height, n.layoutInfo.height) / density
                val tag = n.config.getOrNull(SemanticsProperties.TestTag) ?: "#${n.id}"
                if (w < 47.5f || h < 47.5f) "$tag ${w.toInt()}×${h.toInt()} dp" else null
            }
            assertTrue("$theme: below 48 dp: $small", small.isEmpty())

            val image = compose.onNodeWithTag(ROOT).captureToImage()
            val dir = File(context.getExternalFilesDir(null), "qa").apply { mkdirs() }
            File(dir, "listening-tokens-$theme.png").outputStream().use { image.asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }

    private companion object {
        const val ROOT = "listening_token_gallery"
    }
}
