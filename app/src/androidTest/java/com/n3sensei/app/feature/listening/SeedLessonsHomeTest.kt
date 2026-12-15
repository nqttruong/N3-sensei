package com.n3sensei.app.feature.listening

import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ActivityScenario
import androidx.test.espresso.Espresso
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.n3sensei.app.MainActivity
import com.n3sensei.app.R
import com.n3sensei.app.app.navigation.TopLevelDestination
import com.n3sensei.app.domain.listening.LessonScope
import com.n3sensei.app.domain.listening.ListeningLesson
import com.n3sensei.app.domain.listening.ListeningLessonFilter
import com.n3sensei.app.domain.listening.ListeningPracticeKind
import com.n3sensei.app.domain.listening.ListeningQuestionType
import com.n3sensei.app.testing.AppTestState
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import com.n3sensei.app.testing.scrolledToTag
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The real app after a fresh install, offline: the 35-lesson bank shipped in the APK is installed on its own at start
 * (no import by hand), and the Listening home and every list offer each of its lessons with a start button; none is
 * shown as unavailable.
 */
@RunWith(AndroidJUnit4::class)
class SeedLessonsHomeTest {

    @get:Rule
    val compose = createEmptyComposeRule()

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val container get() = AppTestState.appContainer
    private val seedPack = "n3-sensei-listening-seed-001"

    private fun waitFor(what: String, timeoutMs: Long = 20_000, condition: () -> Boolean) =
        try { compose.waitUntil(timeoutMs, condition) } catch (e: Throwable) { throw AssertionError("timed out: $what", e) }

    private fun tag(t: String) = compose.onNodeWithTag(t).performScrollTo()

    /** A card of a lazy list exists only once it is scrolled to. */
    private fun shown(t: String): Boolean = tagExists(t) || runCatching {
        compose.onAllNodes(hasScrollToNodeAction()).onFirst().performScrollToNode(hasTestTag(t))
        true
    }.getOrDefault(false) && tagExists(t)

    private fun tagExists(t: String) = compose.onAllNodes(hasTestTag(t)).fetchSemanticsNodes().isNotEmpty()

    private fun lessons(): List<ListeningLesson> = runBlocking {
        container.listeningContentRepository.lessons(ListeningLessonFilter(packId = seedPack, scope = LessonScope.ALL))
            .map { container.listeningContentRepository.lesson(it.id)!! }
    }

    @Test
    fun theHomeAndEveryList_offerEverySeedLesson_withAStartButton_andNoneUnavailable() {
        AppTestState.reset(seedContent = false, bundledListening = true)
        val s = { id: Int -> context.getString(id) }
        ActivityScenario.launch(MainActivity::class.java).use {
            // Installed by the app at start: nothing imported by hand.
            waitFor("auto-install", 120_000) { lessons().size == 35 }
            val seed = lessons()
            assertEquals(35, seed.size)
            compose.onNodeWithTag(TopLevelDestination.LEARN.testTag).performClick()
            waitFor("learn") { compose.onAllNodes(hasText(s(R.string.learn_listening_title)) and hasClickAction()).fetchSemanticsNodes().isNotEmpty() }
            compose.onNode(hasText(s(R.string.learn_listening_title)) and hasClickAction()).performScrollTo().performClick()
            waitFor("home") { tagExists(ListeningTags.HOME) }
            ListeningQuestionType.entries.forEach { t ->
                waitFor("type $t", 60_000) { shown(ListeningTags.type(t)) }
                compose.scrolledToTag(ListeningTags.type(t)).performClick()
                waitFor("list $t") { tagExists(ListeningTags.LESSONS) }
                seed.filter { it.practice == null && it.questionType == t }.forEach { l ->
                    waitFor("${l.id} card") { shown(ListeningTags.lessonStart(l.id)) }
                    assertTrue(l.id, !tagExists(ListeningTags.lessonUnavailable(l.id)))
                }
                Espresso.pressBack()
                waitFor("home again") { tagExists(ListeningTags.HOME) }
            }
            compose.scrolledToTag(ListeningTags.mode(ListeningPracticeMode.CHUNK)).performClick()
            waitFor("chunk list") { tagExists(ListeningTags.CHUNK_LIST) }
            seed.filter { it.practice == ListeningPracticeKind.CHUNK_LISTENING }.forEach { l ->
                waitFor("${l.id} drill") { shown(ListeningTags.chunkDrill(l.id, "c1")) }
                tag(ListeningTags.chunkDrill(l.id, "c1")).assertIsEnabled()
            }
            Espresso.pressBack()
            waitFor("home again") { tagExists(ListeningTags.HOME) }
            compose.scrolledToTag(ListeningTags.mode(ListeningPracticeMode.DICTATION)).performClick()
            waitFor("dictation list") { tagExists(ListeningTags.DICTATION_LIST) }
            seed.filter { it.practice == ListeningPracticeKind.DICTATION }.forEach { l ->
                waitFor("${l.id} item") { shown(ListeningTags.dictationItem(l.id, "d1")) }
                tag(ListeningTags.dictationItem(l.id, "d1")).assertIsEnabled()
            }
            Espresso.pressBack()
            waitFor("home again") { tagExists(ListeningTags.HOME) }
            compose.scrolledToTag(ListeningTags.mode(ListeningPracticeMode.QUICK_RESPONSE)).performClick()
            waitFor("quick home") { tagExists(ListeningTags.QUICK_START) }
            tag(ListeningTags.QUICK_START).assertIsEnabled()
        }
    }
}
