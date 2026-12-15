package com.n3sensei.app.feature.listening

import android.graphics.Bitmap
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.n3sensei.app.R
import com.n3sensei.app.core.designsystem.theme.N3SenseiTheme
import com.n3sensei.app.domain.listening.ListeningQuestionType
import com.n3sensei.app.domain.listening.player.PlaybackSpeed
import com.n3sensei.app.domain.listening.player.PlaybackState
import com.n3sensei.app.domain.listening.player.PlaybackStatus
import com.n3sensei.app.domain.listening.session.ListeningSessionState
import com.n3sensei.app.domain.listening.session.SessionConditions
import com.n3sensei.app.domain.listening.session.SessionPhase
import com.n3sensei.app.domain.listening.session.SlotProgress
import com.n3sensei.app.feature.listening.ui.ListeningUiTags
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The redesigned player of the JLPT session and the play buttons of lines, chunks and options: every
 * player state shown as it is, every control calling the session's own action with real values, hit
 * targets, nothing over the buttons, and no call caused by recomposition.
 */
@RunWith(AndroidJUnit4::class)
class ListeningAudioPlayerUiTest {

    @get:Rule
    val compose = createComposeRule()

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private fun s(id: Int, vararg args: Any) = context.getString(id, *args)

    private val lesson = SessionTestLesson.lesson("a", ListeningQuestionType.TASK_BASED)
    private val practice = ListeningSessionState(SessionConditions.PRACTICE, 0, 1, SessionPhase.PLAYING, SlotProgress(listenCount = 1, transcriptShown = true))
    private fun playback(status: PlaybackStatus, position: Long = 4_000, duration: Long? = 12_000, error: String? = null) =
        PlaybackState(status = status, itemId = "main", queueSize = 1, positionMs = position, durationMs = duration, error = error)

    private val chunk = ListeningSessionViewModel.chunkSegment(0, 0)
    private val spokenLesson = SessionTestLesson.lesson("s", ListeningQuestionType.SUMMARY_COMPREHENSION)

    private var ui by mutableStateOf<ListeningSessionUi>(ListeningSessionUi.Loading)
    private var dark by mutableStateOf(false)
    private val calls = mutableListOf<String>()
    private val actions = SessionActions(
        play = { calls += "play" }, pause = { calls += "pause" }, replay = { calls += "replay" },
        seekTo = { calls += "seek:$it" }, setSpeed = { calls += "speed:${it.factor}" }, playSegment = { calls += "segment:$it" },
        retryAudio = { calls += "retry" },
    )

    private fun show(state: ListeningSessionUi) {
        ui = state
        compose.setContent {
            N3SenseiTheme(darkTheme = dark) {
                Surface(color = MaterialTheme.colorScheme.background) { ListeningSessionContent(ui, actions) }
            }
        }
    }

    private fun active(machine: ListeningSessionState = practice, p: PlaybackState = playback(PlaybackStatus.READY), segment: String? = null) =
        ListeningSessionUi.Active(lesson, machine, p, segment)

    /** The session screen scrolls (a Column): bring the node into view first. */
    private fun node(tag: String): SemanticsNodeInteraction = compose.onNodeWithTag(tag).performScrollTo()

    /** The badge is a group: its label is a child. */
    private fun statusIs(text: String) = node(ListeningUiTags.PLAYBACK_STATUS).assert(hasAnyDescendant(hasText(text)))

    private fun state(value: String) = SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, value)
    private fun description(value: String) = SemanticsMatcher.expectValue(SemanticsProperties.ContentDescription, listOf(value))

    @Test
    fun everyPlayerState_isShownAsThePlayerReportsIt() {
        show(active(p = playback(PlaybackStatus.IDLE, 0, null)))
        val play = ListeningTags.PLAY
        node(play).assert(state(s(R.string.listening_state_ready))).assert(description(s(R.string.listening_resume_play)))
        compose.onAllNodesWithTag(ListeningUiTags.PLAYBACK_STATUS).fetchSemanticsNodes().let { assertEquals(0, it.size) }
        node(ListeningUiTags.TIME_DURATION).assertTextEquals("–:––")

        ui = active(p = playback(PlaybackStatus.LOADING, 0, null))
        node(play).assert(state(s(R.string.listening_visual_loading))).assert(description(s(R.string.listening_pause)))
        statusIs(s(R.string.listening_visual_loading))

        // Preparing before the first Play (session not started): play icon and label, a tap plays.
        ui = active(practice.copy(phase = SessionPhase.IDLE), playback(PlaybackStatus.LOADING, 0, null))
        node(play).assert(state(s(R.string.listening_visual_loading))).assert(description(s(R.string.listening_play))).performClick()
        assertEquals(listOf("play"), calls)
        calls.clear()

        ui = active(p = playback(PlaybackStatus.PLAYING))
        node(play).assert(state(s(R.string.listening_visual_playing))).assert(description(s(R.string.listening_pause)))
        statusIs(s(R.string.listening_visual_playing))
        // Real position and duration of the player (4 s of 12 s).
        node(ListeningUiTags.TIME_POSITION).assertTextEquals("0:04")
        node(ListeningUiTags.TIME_DURATION).assertTextEquals("0:12")

        ui = active(p = playback(PlaybackStatus.READY))
        node(play).assert(state(s(R.string.listening_state_paused))).assert(description(s(R.string.listening_resume_play)))
        statusIs(s(R.string.listening_state_paused))

        ui = active(p = playback(PlaybackStatus.ENDED, 12_000))
        node(play).assert(state(s(R.string.listening_state_ended))).assert(description(s(R.string.listening_play_again)))
        statusIs(s(R.string.listening_state_ended))

        // Error: why, retry; no play button that cannot work.
        ui = active(p = playback(PlaybackStatus.ERROR, error = "ERROR_CODE_DECODING_FAILED"))
        statusIs(s(R.string.listening_state_error))
        compose.onAllNodesWithTag(play).fetchSemanticsNodes().let { assertEquals(0, it.size) }
        node(ListeningTags.RETRY_AUDIO).performClick()
        assertEquals(listOf("retry"), calls)
    }

    @Test
    fun theControls_callTheSessionActions_withRealValues() {
        show(active(p = playback(PlaybackStatus.READY)))
        node(ListeningTags.PLAY).performTouchInput { click() }
        ui = active(p = playback(PlaybackStatus.PLAYING))
        node(ListeningTags.PLAY).performTouchInput { click() }
        node(ListeningTags.REPLAY).performTouchInput { click() }
        // Seek to half of the 12 s item: 6 000 ms.
        node(ListeningTags.SEEK).performSemanticsAction(SemanticsActions.SetProgress) { it(0.5f) }
        node(ListeningUiTags.SPEED).performTouchInput { click() }
        compose.onNodeWithTag(ListeningTags.speed(PlaybackSpeed.X0_8)).performClick()
        assertEquals(listOf("play", "pause", "replay", "seek:6000", "speed:0.8"), calls)
    }

    @Test
    fun recomposition_callsNothing() {
        show(active(p = playback(PlaybackStatus.PLAYING, 0)))
        // The player reports its position many times a second: the screen only draws it.
        for (pos in 0L..12_000L step 250) {
            ui = active(p = playback(PlaybackStatus.PLAYING, pos))
            compose.waitForIdle()
        }
        dark = true
        compose.waitForIdle()
        node(ListeningUiTags.TIME_POSITION).assertTextEquals("0:12")
        assertEquals(emptyList<String>(), calls)
    }

    @Test
    fun onlyTheClipLoaded_showsPlaying() {
        val clip = PlaybackState(status = PlaybackStatus.PLAYING, itemId = "u1", queueSize = 1, positionMs = 500, durationMs = 2_500)
        show(active(p = clip, segment = "u1"))
        val playing = s(R.string.listening_segment_playing)
        val ready = s(R.string.listening_state_ready)
        node(ListeningTags.segment("u1")).assert(state(playing))
        node(ListeningTags.segment("u0")).assert(state(ready))
        node(ListeningTags.segment(chunk)).assert(state(ready))
        // The chunk now: only it.
        ui = active(p = clip.copy(itemId = chunk), segment = chunk)
        node(ListeningTags.segment(chunk)).assert(state(playing))
        node(ListeningTags.segment("u1")).assert(state(ready))
        // Paused, loading and failed clips say so.
        ui = active(p = clip.copy(status = PlaybackStatus.READY), segment = "u1")
        node(ListeningTags.segment("u1")).assert(state(s(R.string.listening_state_paused)))
        ui = active(p = clip.copy(status = PlaybackStatus.LOADING), segment = "u1")
        node(ListeningTags.segment("u1")).assert(state(s(R.string.listening_audio_loading)))

        // Spoken options (practice, answering): only the one read out.
        val review = practice.copy(phase = SessionPhase.ANSWERING)
        val option = ListeningSessionViewModel.optionSegment("2")
        ui = ListeningSessionUi.Active(spokenLesson, review, clip.copy(itemId = option), option)
        node(ListeningTags.segment(option)).assert(state(playing))
        node(ListeningTags.segment(ListeningSessionViewModel.optionSegment("3"))).assert(state(ready))
        node(ListeningTags.segment(ListeningSessionViewModel.optionSegment("3"))).performTouchInput { click() }
        assertEquals(listOf("segment:${ListeningSessionViewModel.optionSegment("3")}"), calls)
    }

    @Test
    fun playButtons_areLargeEnough_andNothingCoversThem() {
        show(active(p = playback(PlaybackStatus.READY)))
        node(ListeningTags.PLAY).assertWidthIsAtLeast(64.dp).assertHeightIsAtLeast(64.dp)
        node(ListeningTags.REPLAY).assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
        node(ListeningUiTags.SPEED).assertHeightIsAtLeast(48.dp)
        node(ListeningTags.segment("u0")).assertHeightIsAtLeast(48.dp)
        node(ListeningTags.segment(chunk)).assertHeightIsAtLeast(48.dp)
        // A real touch at the centre and near the edge reaches the button (not a view drawn over it).
        node(ListeningTags.PLAY).performTouchInput { click(center) }
        node(ListeningTags.PLAY).performTouchInput { click(androidx.compose.ui.geometry.Offset(width * 0.85f, height * 0.5f)) }
        node(ListeningTags.segment("u1")).performTouchInput { click(androidx.compose.ui.geometry.Offset(4f, height / 2f)) }
        assertEquals(listOf("play", "play", "segment:u1"), calls)
    }

    @Test
    fun exam_offersNoSeekReplayOrSpeed_untilTheReview() {
        val exam = ListeningSessionState(SessionConditions.EXAM, 0, 1, SessionPhase.PLAYING, SlotProgress(listenCount = 1))
        show(active(exam, playback(PlaybackStatus.PLAYING)))
        node(ListeningTags.PLAY).assertIsEnabled()
        assertTrue(compose.onAllNodesWithTag(ListeningTags.SEEK).fetchSemanticsNodes().isEmpty())
        assertTrue(compose.onAllNodesWithTag(ListeningTags.REPLAY).fetchSemanticsNodes().isEmpty())
        assertTrue(compose.onAllNodesWithTag(ListeningUiTags.SPEED).fetchSemanticsNodes().isEmpty())
        // Answering: the audio is over, play is not offered (pause stays while something plays).
        ui = active(exam.copy(phase = SessionPhase.ANSWERING), playback(PlaybackStatus.ENDED))
        node(ListeningTags.PLAY).assertIsNotEnabled()
    }

    @Test
    fun lightAndDark_screenshots() {
        show(active(p = playback(PlaybackStatus.PLAYING, 4_000, 12_000)))
        node(ListeningTags.PLAYER).performScrollTo()
        save("player-light")
        dark = true
        compose.waitForIdle()
        save("player-dark")
        ui = active(p = PlaybackState(status = PlaybackStatus.PLAYING, itemId = "u1", queueSize = 1, positionMs = 500, durationMs = 2_500), segment = "u1")
        node(ListeningTags.segment("u1")).performScrollTo()
        save("transcript-dark")
    }

    private fun save(name: String) {
        val dir = File(context.getExternalFilesDir(null), "qa/player").apply { mkdirs() }
        File(dir, "$name.png").outputStream().use { compose.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
