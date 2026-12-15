package com.n3sensei.app.feature.listening

import android.content.pm.ActivityInfo
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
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
import com.n3sensei.app.domain.listening.ListeningMode
import com.n3sensei.app.domain.listening.ListeningPracticeKind
import com.n3sensei.app.domain.listening.dictation.DictationPlan
import com.n3sensei.app.domain.listening.dictation.JapaneseText
import com.n3sensei.app.feature.listening.ui.ListeningUiTags
import com.n3sensei.app.testing.AppTestState
import com.n3sensei.app.testing.scrolledToTag
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The dictation screen in the real app, offline, with a bundled lesson and its real audio: listen, listen
 * again, type Japanese with the soft keyboard open (the check button stays above it), rotate (the text and
 * the listens stay), submit (the checker's result, the transcript), continue, and back to the list; the
 * answer is stored.
 *
 * The soft keyboard must be allowed with a hardware keyboard on the emulator
 * (`settings put secure show_ime_with_hard_keyboard 1`); the QA run sets it and puts it back.
 */
@RunWith(AndroidJUnit4::class)
class DictationAppDeviceTest {

    @get:Rule
    val compose = createEmptyComposeRule()

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private fun s(id: Int, vararg args: Any) = context.getString(id, *args)
    private val container get() = AppTestState.appContainer
    private val seedPack = "n3-sensei-listening-seed-001"

    private fun waitFor(what: String, timeoutMs: Long = 20_000, condition: () -> Boolean) =
        try { compose.waitUntil(timeoutMs, condition) } catch (e: Throwable) { throw AssertionError("timed out: $what; audio card: ${texts(ListeningTags.DICTATION_AUDIO)}", e) }

    private fun texts(tag: String): List<String> = runCatching {
        fun walk(n: androidx.compose.ui.semantics.SemanticsNode): List<String> =
            n.config.getOrElseNullable(androidx.compose.ui.semantics.SemanticsProperties.Text) { null }.orEmpty().map { it.text } +
                n.config.getOrElseNullable(androidx.compose.ui.semantics.SemanticsProperties.ContentDescription) { null }.orEmpty() +
                n.children.flatMap(::walk)
        walk(compose.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode())
    }.getOrDefault(emptyList())

    private fun tagExists(t: String) = compose.onAllNodes(hasTestTag(t)).fetchSemanticsNodes().isNotEmpty()
    private fun has(tag: String, text: String) =
        compose.onAllNodes(hasTestTag(tag) and (hasText(text) or hasAnyDescendant(hasText(text))), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() ||
            compose.onAllNodes(hasTestTag(tag) and (hasText(text) or hasAnyDescendant(hasText(text)))).fetchSemanticsNodes().isNotEmpty()

    private fun shown(t: String): Boolean = tagExists(t) || runCatching {
        compose.onAllNodes(hasScrollToNodeAction()).onFirst().performScrollToNode(hasTestTag(t))
        true
    }.getOrDefault(false) && tagExists(t)

    private fun lessons(): List<ListeningLesson> = runBlocking {
        container.listeningContentRepository.lessons(ListeningLessonFilter(packId = seedPack, scope = LessonScope.ALL))
            .map { container.listeningContentRepository.lesson(it.id)!! }
    }

    @Test
    fun listen_replay_typeWithTheKeyboard_rotate_submit_continue_andBack() {
        AppTestState.reset(seedContent = false, bundledListening = true)
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            waitFor("auto-install", 120_000) { lessons().size == 35 }
            val all = lessons()
            val lesson = all.first { it.practice == ListeningPracticeKind.DICTATION }
            val item = lesson.dictations.single()
            val kana = DictationPlan.of(lesson, item, all.associateBy { it.id }).main!!.target.units
                .joinToString("") { u -> u.reading?.let(JapaneseText::clean) ?: u.writings.firstOrNull().orEmpty() }

            // Learn → Listening → Chép chính tả → the item.
            compose.onNodeWithTag(TopLevelDestination.LEARN.testTag).performClick()
            waitFor("learn") { compose.onAllNodes(hasText(s(R.string.learn_listening_title)) and hasClickAction()).fetchSemanticsNodes().isNotEmpty() }
            compose.onNode(hasText(s(R.string.learn_listening_title)) and hasClickAction()).performScrollTo().performClick()
            waitFor("home") { tagExists(ListeningTags.HOME) }
            waitFor("dictation mode", 60_000) { runCatching { compose.scrolledToTag(ListeningTags.mode(ListeningPracticeMode.DICTATION)) }.isSuccess }
            compose.scrolledToTag(ListeningTags.mode(ListeningPracticeMode.DICTATION)).performClick()
            waitFor("dictation list") { tagExists(ListeningTags.DICTATION_LIST) }
            waitFor("item") { shown(ListeningTags.dictationItem(lesson.id, item.id)) }
            compose.onNodeWithTag(ListeningTags.dictationItem(lesson.id, item.id)).performScrollTo().performClick()
            waitFor("dictation") { tagExists(ListeningTags.DICTATION_INPUT) }

            // Listen (real audio, to the end), then listen again: two listens.
            compose.scrolledToTag(ListeningTags.DICTATION_PLAY).performClick()
            waitFor("1 listen") { has(ListeningTags.DICTATION_LISTENS, s(R.string.dictation_listens, 1)) }
            waitFor("ended", 30_000) { has(ListeningUiTags.PLAYBACK_STATUS, s(R.string.listening_state_ended)) }
            compose.scrolledToTag(ListeningTags.DICTATION_PLAY).performClick()
            waitFor("2 listens") { has(ListeningTags.DICTATION_LISTENS, s(R.string.dictation_listens, 2)) }
            waitFor("ended again", 30_000) { has(ListeningUiTags.PLAYBACK_STATUS, s(R.string.listening_state_ended)) }

            // The keyboard opens on the field; the check button is above it.
            val half = kana.take(kana.length / 2)
            compose.scrolledToTag(ListeningTags.DICTATION_INPUT).performClick()
            waitFor("keyboard", 15_000) { imeBottom(scenario) > 0 }
            compose.onNodeWithTag(ListeningTags.DICTATION_INPUT).performTextInput(half)
            compose.waitForIdle()
            val keyboardTop = windowHeight(scenario) - imeBottom(scenario)
            val submit = compose.onNodeWithTag(ListeningTags.DICTATION_SUBMIT).assertIsDisplayed().fetchSemanticsNode().boundsInWindow
            assertTrue("check button $submit, keyboard from $keyboardTop", submit.bottom <= keyboardTop + 1f)
            val field = compose.onNodeWithTag(ListeningTags.DICTATION_INPUT).fetchSemanticsNode().boundsInWindow
            val bar = compose.onNodeWithTag(ListeningTags.DICTATION_ACTION_BAR).fetchSemanticsNode().boundsInWindow
            assertTrue("field $field hidden by the bar $bar", field.top < bar.top)

            // Rotate and back: the text and the listens stay.
            scenario.onActivity { it.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE }
            waitFor("landscape") { context.resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE && tagExists(ListeningTags.DICTATION_INPUT) }
            waitFor("text after rotation") { has(ListeningTags.DICTATION_INPUT, half) }
            scenario.onActivity { it.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT }
            waitFor("portrait") { context.resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_PORTRAIT && tagExists(ListeningTags.DICTATION_INPUT) }
            waitFor("text after rotating back") { has(ListeningTags.DICTATION_INPUT, half) }
            assertTrue(has(ListeningTags.DICTATION_LISTENS, s(R.string.dictation_listens, 2)))
            scenario.onActivity { it.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED }

            // The rest, then check: the checker's verdict, the scores, the transcript.
            compose.scrolledToTag(ListeningTags.DICTATION_INPUT).performTextInput(kana.drop(half.length))
            waitFor("whole text") { has(ListeningTags.DICTATION_INPUT, kana) }
            compose.onNodeWithTag(ListeningTags.DICTATION_SUBMIT).performClick()
            waitFor("result") { tagExists(ListeningTags.DICTATION_RESULT) }
            compose.onNodeWithTag(ListeningTags.DICTATION_SCORE_LISTENING).assert(hasAnyDescendant(hasText(s(R.string.dictation_score_listening, 100))))
            compose.scrolledToTag(ListeningTags.DICTATION_TRANSCRIPT).assertIsDisplayed()
            waitFor("stored") {
                runBlocking { container.listeningProgressRepository.attemptsOfMode(ListeningMode.DICTATION).any { it.answer.lessonId == lesson.id } }
            }

            // Continue: the similar line (empty field) or the summary; back to the list.
            compose.onNodeWithTag(ListeningTags.DICTATION_NEXT).performClick()
            waitFor("next stage") { tagExists(ListeningTags.DICTATION_SUMMARY) || (tagExists(ListeningTags.DICTATION_INPUT) && !tagExists(ListeningTags.DICTATION_RESULT)) }
            if (tagExists(ListeningTags.DICTATION_INPUT)) {
                compose.onNodeWithTag(ListeningTags.DICTATION_STAGE).assert(hasText(s(R.string.dictation_stage_similar)))
                assertEquals("", compose.onNodeWithTag(ListeningTags.DICTATION_INPUT).fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsProperties.EditableText].text)
            }
            Espresso.closeSoftKeyboard()
            Espresso.pressBack()
            waitFor("list again") { tagExists(ListeningTags.DICTATION_LIST) && !tagExists(ListeningTags.DICTATION) }
        }
    }

    private fun imeBottom(scenario: ActivityScenario<MainActivity>): Int {
        var bottom = 0
        scenario.onActivity { a ->
            val insets = ViewCompat.getRootWindowInsets(a.window.decorView)
            bottom = if (insets?.isVisible(WindowInsetsCompat.Type.ime()) == true) insets.getInsets(WindowInsetsCompat.Type.ime()).bottom else 0
        }
        return bottom
    }

    private fun windowHeight(scenario: ActivityScenario<MainActivity>): Int {
        var h = 0
        scenario.onActivity { h = it.window.decorView.height }
        return h
    }
}
