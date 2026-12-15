package com.n3sensei.app.feature.listening

import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.media.AudioManager
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.espresso.Espresso
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.n3sensei.app.MainActivity
import com.n3sensei.app.R
import com.n3sensei.app.app.navigation.TopLevelDestination
import com.n3sensei.app.domain.listening.ListeningAnswer
import com.n3sensei.app.domain.listening.ListeningAssistance
import com.n3sensei.app.domain.listening.ListeningMode
import com.n3sensei.app.domain.listening.ListeningQuestionType
import com.n3sensei.app.domain.listening.chunk.ChunkListeningRecords
import com.n3sensei.app.domain.listening.dictation.DictationRecords
import com.n3sensei.app.domain.listening.recommend.PracticeKind
import com.n3sensei.app.testing.AppTestState
import com.n3sensei.app.testing.countRows
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import com.n3sensei.app.testing.scrolledToTag
import com.n3sensei.app.testing.scrolledToText
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.time.Instant
import java.time.LocalDate

/**
 * The Listening module in the real app with the bundled sample pack (real Opus files), installed
 * through the screen. Every Listening screen is audited for accessibility on its semantics tree and
 * captured to `files/qa/<theme>-<font scale>/` (pulled by the QA run). The theme and font scale come from
 * the device, so the QA run repeats this class in dark mode and at a large font scale.
 *
 * Audit rules for every node with a click action: it has a label (text or content description), and
 * an enabled one has a touch target of at least 48 × 48 dp.
 */
@RunWith(AndroidJUnit4::class)
class ListeningAppAuditTest {

    @get:Rule
    val compose = createEmptyComposeRule()

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private fun s(id: Int, vararg args: Any) = context.getString(id, *args)
    private val container get() = AppTestState.appContainer
    private val sample = "sample-listening-mock-v1.n3lpack"

    private fun waitFor(timeoutMs: Long = 20_000, condition: () -> Boolean) = compose.waitUntil(timeoutMs, condition)
    private fun tagExists(tag: String) = compose.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty()
    private fun anyTag(vararg tags: String) = tags.any(::tagExists)

    private val variant: String by lazy {
        val c = context.resources.configuration
        val dark = (c.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        (if (dark) "dark" else "light") + "-" + c.fontScale
    }

    @Before
    fun setUp() = AppTestState.reset(seedContent = false)

    private fun openListening() {
        compose.onNodeWithTag(TopLevelDestination.LEARN.testTag).performClick()
        waitFor { compose.onAllNodes(hasText(s(R.string.learn_listening_title)) and hasClickAction()).fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(hasText(s(R.string.learn_listening_title)) and hasClickAction()).performScrollTo().performClick()
        waitFor { tagExists(ListeningTags.HOME) }
    }

    private fun installSampleFromTheScreen() {
        waitFor { tagExists(ListeningTags.bundled(sample)) }
        compose.scrolledToTag(ListeningTags.bundled(sample)).performClick()
        waitFor(60_000) { container.database.countRows("listening_lessons") == 15 && tagExists(PlanTags.CARD) }
    }

    private fun label(n: SemanticsNode): String = listOfNotNull(
        n.config.getOrNull(SemanticsProperties.Text)?.joinToString(" ") { it.text },
        n.config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString(" "),
        n.config.getOrNull(SemanticsProperties.EditableText)?.text,
        n.config.getOrNull(SemanticsProperties.StateDescription),
    ).joinToString(" ").trim()

    private val problems = mutableListOf<String>()

    /** Checks the screen on display and saves a picture of it. */
    private fun audit(screen: String) {
        compose.waitForIdle()
        val density = context.resources.displayMetrics.density
        compose.onAllNodes(hasClickAction()).fetchSemanticsNodes().forEach { n ->
            val name = label(n)
            val tag = n.config.getOrNull(SemanticsProperties.TestTag) ?: "#${n.id}"
            if (name.isEmpty()) problems += "$screen: $tag has a click action but no label"
            val enabled = !n.config.contains(SemanticsProperties.Disabled)
            // The touch target: the layout node's size (Material's minimum interactive size makes it 48 dp even
            // when the drawn chip or button is smaller), not the drawn bounds of the semantics node.
            val w = maxOf(n.size.width, n.layoutInfo.width) / density
            val h = maxOf(n.size.height, n.layoutInfo.height) / density
            if (enabled && (w < 47.5f || h < 47.5f)) problems += "$screen: $tag ('${name.take(30)}') is ${w.toInt()}×${h.toInt()} dp"
        }
        val image = compose.onAllNodes(isRoot()).fetchSemanticsNodes().indices.first().let { compose.onAllNodes(isRoot())[it].captureToImage() }
        val dir = File(context.getExternalFilesDir(null), "qa/$variant").apply { mkdirs() }
        File(dir, "$screen.png").outputStream().use { image.asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun back(untilTag: String) {
        Espresso.pressBack()
        waitFor { tagExists(untilTag) }
    }

    @Test
    fun everyListeningScreen_passesTheAudit_andThePlanOpensAPractice() {
        ActivityScenario.launch(MainActivity::class.java).use {
            openListening()
            waitFor { tagExists(ListeningTags.EMPTY) }
            audit("01-home-empty")

            // Content import through the screen: the bundled sample (15 lessons, real Opus files).
            installSampleFromTheScreen()
            audit("02-home-with-plan")

            compose.scrolledToTag(ListeningTags.type(ListeningQuestionType.TASK_BASED)).performClick()
            waitFor { tagExists(ListeningTags.LESSONS) }
            audit("03-lesson-list")
            compose.scrolledToTag(ListeningTags.START).performClick()
            waitFor { tagExists(ListeningTags.SESSION) }
            audit("04-session")
            back(ListeningTags.LESSONS)
            back(ListeningTags.HOME)

            compose.scrolledToTag(ListeningTags.mode(ListeningPracticeMode.CHUNK)).performClick()
            waitFor { tagExists(ListeningTags.CHUNK_LIST) }
            audit("05-chunk-list")
            back(ListeningTags.HOME)
            compose.scrolledToTag(ListeningTags.mode(ListeningPracticeMode.DICTATION)).performClick()
            waitFor { tagExists(ListeningTags.DICTATION_LIST) }
            audit("06-dictation-list")
            back(ListeningTags.HOME)
            compose.scrolledToTag(ListeningTags.mode(ListeningPracticeMode.QUICK_RESPONSE)).performClick()
            waitFor { tagExists(ListeningTags.QUICK_HOME) }
            audit("07-quick-home")
            back(ListeningTags.HOME)

            // Skill profile and diagnosis live in the progress tab.
            compose.onNodeWithTag(ListeningTags.homeTab(ListeningHomeTab.PROGRESS)).performClick()
            audit("11-home-progress")
            compose.scrolledToTag(ListeningTags.SKILLS_OPEN).performClick()
            waitFor { tagExists(ProfileTags.SCREEN) && !tagExists(ListeningTags.HOME) }
            audit("08-skill-profile")
            back(ListeningTags.HOME)
            compose.scrolledToTag(DiagnosisTags.HOME_OPEN).performClick()
            waitFor { tagExists(DiagnosisTags.SCREEN) }
            audit("09-diagnosis")
            back(ListeningTags.HOME)

            compose.onNodeWithTag(ListeningTags.homeTab(ListeningHomeTab.LIBRARY)).performClick()
            audit("12-home-library")
            // The plan's start button opens the first practice in its own screen.
            compose.onNodeWithTag(ListeningTags.homeTab(ListeningHomeTab.OVERVIEW)).performClick()
            compose.scrolledToTag(PlanTags.START).performClick()
            waitFor { anyTag(ListeningTags.SESSION, ListeningTags.CHUNK_DRILL, ListeningTags.DICTATION, ListeningTags.QUICK_SESSION) }
            audit("10-plan-item")
        }
        assertTrue(problems.joinToString("\n"), problems.isEmpty())
    }

    @Test
    fun anAnswerToAPlanItem_marksItDoneOnTheHome() {
        ActivityScenario.launch(MainActivity::class.java).use {
            openListening()
            installSampleFromTheScreen()
            val plan = runBlocking { container.listeningProgressRepository.storedPlan(LocalDate.now()) }!!
            val index = plan.items.indexOfFirst { !it.done && it.item.kind != PracticeKind.QUICK_SESSION }
            assertTrue("a plan item other than a quick session: ${plan.items}", index >= 0)
            val item = plan.items[index].item
            // What the practice screen records when it is finished: one answer for that content.
            runBlocking {
                val lesson = container.listeningContentRepository.lesson(item.lessonId!!)!!
                val q = lesson.questions.first()
                val now = Instant.now()
                val (mode, questionId) = when (item.kind) {
                    PracticeKind.CHUNK_DRILL -> ListeningMode.CHUNK to ChunkListeningRecords.questionId(item.itemId!!, "sentence")
                    PracticeKind.DICTATION -> ListeningMode.DICTATION to DictationRecords.questionId(item.itemId!!)
                    else -> ListeningMode.EXAM to q.id
                }
                container.listeningProgressRepository.recordAttempt(
                    ListeningAnswer(
                        "qa-plan-1", null, null, lesson.id, questionId, null, lesson.revision, lesson.contentHash, lesson.questionType, mode,
                        q.correctOptionId, null, true, 1.0, ListeningAssistance.NONE, 3_000, now.minusSeconds(30), now,
                    ),
                )
            }
            // The home reloads on the new answer and the plan keeps the item, now done.
            waitFor { tagExists(PlanTags.done(index)) }
            assertEquals(item, runBlocking { container.listeningProgressRepository.storedPlan(LocalDate.now()) }!!.items[index].item)
        }
    }

    @Test
    fun sessionAudio_stopsWhenTheAppGoesToTheBackground() {
        val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            openListening()
            installSampleFromTheScreen()
            compose.scrolledToTag(ListeningTags.type(ListeningQuestionType.TASK_BASED)).performClick()
            waitFor { tagExists(ListeningTags.LESSONS) }
            compose.scrolledToTag(ListeningTags.conditions(com.n3sensei.app.domain.listening.session.SessionConditions.PRACTICE)).performClick()
            compose.scrolledToTag(ListeningTags.START).performClick()
            waitFor { tagExists(ListeningTags.PLAY) }
            compose.scrolledToTag(ListeningTags.PLAY).performClick()
            val end = System.currentTimeMillis() + 8_000
            while (!audio.isMusicActive && System.currentTimeMillis() < end) Thread.sleep(100)
            assumeTrue("this device does not report active playback (emulator without audio output)", audio.isMusicActive)

            scenario.moveToState(Lifecycle.State.CREATED) // ON_STOP, as when the user leaves the app
            val stopEnd = System.currentTimeMillis() + 5_000
            while (audio.isMusicActive && System.currentTimeMillis() < stopEnd) Thread.sleep(100)
            assertTrue("audio still playing in the background", !audio.isMusicActive)
            scenario.moveToState(Lifecycle.State.RESUMED)
            waitFor { tagExists(ListeningTags.PLAY) }
            Thread.sleep(1_000)
            assertTrue("audio restarted by itself on return", !audio.isMusicActive)
        }
    }
}
