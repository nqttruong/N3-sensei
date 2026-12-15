package com.n3sensei.app.feature.listening

import android.util.Log
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.n3sensei.app.R
import com.n3sensei.app.domain.listening.LessonScope
import com.n3sensei.app.domain.listening.ListeningLesson
import com.n3sensei.app.domain.listening.ListeningLessonFilter
import com.n3sensei.app.domain.listening.ListeningMode
import com.n3sensei.app.domain.listening.ListeningPracticeKind
import com.n3sensei.app.domain.listening.ListeningQuestionType
import com.n3sensei.app.domain.listening.chunk.ChunkStep
import com.n3sensei.app.domain.listening.chunk.Understanding
import com.n3sensei.app.domain.listening.dictation.DictationPlan
import com.n3sensei.app.domain.listening.dictation.DictationStage
import com.n3sensei.app.domain.listening.dictation.JapaneseText
import com.n3sensei.app.domain.listening.player.PlaybackState
import com.n3sensei.app.domain.listening.player.PlaybackStatus
import com.n3sensei.app.domain.listening.quick.QuickResponseSetup
import com.n3sensei.app.domain.listening.session.SessionPhase
import com.n3sensei.app.domain.listening.session.SessionSetup
import com.n3sensei.app.testing.AppTestState
import com.n3sensei.app.testing.scrolledToTag
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
/**
 * The redesigned practice screen with the real bank (the 25 JLPT lessons of the seed pack: five of each type),
 * the real player and the real session engine, offline: shared layout (exit, position, type, difficulty, player,
 * question, options, check, feedback), the rules of each type, every option of the content, the option states,
 * and the answer stored by the engine.
 */
@RunWith(AndroidJUnit4::class)
class ListeningPracticeTypesDeviceTest {

    @get:Rule
    val compose = createComposeRule()

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private fun s(id: Int, vararg args: Any) = context.getString(id, *args)
    private val container get() = AppTestState.appContainer
    private val content get() = container.listeningContentRepository
    private val seedPack = "n3-sensei-listening-seed-001"
    private val screen = mutableStateOf<(@Composable () -> Unit)?>(null)
    private var store: ViewModelStore? = null

    @Before
    fun setUp() {
        AppTestState.reset(seedContent = false)
        container.bundledListeningPacks.enabled = true
        runBlocking { container.bundledListeningPacks.sync() }
        container.bundledListeningPacks.enabled = false
    }

    @After
    fun tearDown() {
        instrumentation.runOnMainSync { store?.clear() }
    }

    private fun lessons(): List<ListeningLesson> = runBlocking {
        content.lessons(ListeningLessonFilter(packId = seedPack, scope = LessonScope.ALL)).map { content.lesson(it.id)!! }
    }

    private inline fun <reified V : ViewModel> show(crossinline create: () -> V, noinline ui: @Composable (V) -> Unit): V {
        var v: V? = null
        instrumentation.runOnMainSync {
            store?.clear()
            val s = ViewModelStore().also { store = it }
            v = ViewModelProvider.create(s, viewModelFactory { initializer { create() } })[V::class]
            screen.value = { ui(v!!) }
        }
        compose.waitForIdle()
        return v!!
    }

    private fun waitFor(what: String, timeoutMs: Long = 30_000, condition: () -> Boolean) =
        try { compose.waitUntil(timeoutMs, condition) } catch (e: Throwable) { throw AssertionError("timed out: $what", e) }

    private fun tagExists(t: String) = compose.onAllNodes(hasTestTag(t)).fetchSemanticsNodes().isNotEmpty()
    private fun textExists(t: String) = compose.onAllNodes(hasText(t, substring = true)).fetchSemanticsNodes().isNotEmpty()
    private fun state(value: String) = SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, value)

    @Test
    fun fiveTypes_realLessons_layoutRulesOptionsAndFeedback() {
        compose.setContent { screen.value?.invoke() }
        val jlpt = lessons().filter { it.practice == null }
        assertEquals(ListeningQuestionType.entries.toSet(), jlpt.map { it.questionType }.toSet())
        var exits = 0
        for (lesson in jlpt) {
            val type = lesson.questionType
            val q = lesson.questions.first()
            val vm = show({
                ListeningSessionViewModel(
                    content, container.listeningProgressRepository, container.listeningAudioPlayerFactory, container.clock, SavedStateHandle(),
                    type = null, lessonId = lesson.id, setup = SessionSetup(), resume = false,
                )
            }) { ListeningSessionScreen(it, onExit = { exits++ }) }
            fun active() = vm.ui.value as? ListeningSessionUi.Active
            waitFor("${lesson.id} loads") { active() != null }
            val id = lesson.id

            // Shared layout: exit, position, type, difficulty, player.
            compose.onNodeWithTag(ListeningTags.EXIT).assertIsDisplayed()
            compose.onNodeWithTag(ListeningTags.SESSION_POSITION).assertTextEquals(s(R.string.listening_session_position, 1, 1))
            compose.scrolledToTag(ListeningTags.DIFFICULTY).assert(androidx.compose.ui.test.hasAnyDescendant(hasText(s(R.string.listening_ui_difficulty, lesson.difficulty, 5))))
            assertTrue(id, textExists(type.jlptName))
            compose.scrolledToTag(ListeningTags.PLAYER).assertExists()

            // Before answering, per type.
            when (type) {
                ListeningQuestionType.TASK_BASED, ListeningQuestionType.POINT_COMPREHENSION -> {
                    // Printed options readable from the start, not selectable yet; the question text in practice.
                    q.options.forEach { o -> compose.scrolledToTag(ListeningTags.option(o.id)).assertIsNotEnabled() }
                    q.prompt?.let { compose.scrolledToTag(ListeningTags.PROMPT).assertTextEquals(it) }
                }
                ListeningQuestionType.SUMMARY_COMPREHENSION -> {
                    // Nothing that gives the point away: no question text, no option text, no transcript.
                    assertTrue(id, !tagExists(ListeningTags.PROMPT))
                    q.options.forEach { o -> assertTrue("$id ${o.id}", !textExists(o.text)) }
                    lesson.utterances.forEach { u -> assertTrue("$id u${u.index}", !textExists(u.text)) }
                }
                ListeningQuestionType.EXPRESSION -> {
                    // The picture, uncropped, and full screen on demand.
                    compose.scrolledToTag(ListeningTags.SITUATION_IMAGE).assertIsDisplayed()
                    compose.scrolledToTag(ListeningTags.SITUATION_EXPAND).performClick()
                    waitFor("$id viewer") { tagExists(ListeningTags.SITUATION_VIEWER) }
                    compose.onNode(hasContentDescription(s(R.string.listening_situation_close))).performClick()
                    waitFor("$id viewer closes") { !tagExists(ListeningTags.SITUATION_VIEWER) }
                }
                ListeningQuestionType.QUICK_RESPONSE -> assertTrue(id, !textExists(q.options.first().text))
            }

            // Listen (real audio), then answer now (practice).
            compose.scrolledToTag(ListeningTags.PLAY).performClick()
            waitFor("$id plays") { active()?.playback?.status == com.n3sensei.app.domain.listening.player.PlaybackStatus.PLAYING }
            compose.scrolledToTag(ListeningTags.ANSWER_NOW).performClick()
            waitFor("$id answering") { active()?.machine?.phase == SessionPhase.ANSWERING }

            // Every option of the content (3 or 4), selectable now; a spoken option's listen button is apart from it.
            assertEquals(id, q.options.size, compose.onAllNodes(hasTestTagPrefix("listening_option_")).fetchSemanticsNodes().size)
            if (!active()!!.spec.optionsPrinted) {
                q.options.filter { it.audio != null }.forEach { o ->
                    val listen = ListeningTags.segment(ListeningSessionViewModel.optionSegment(o.id))
                    compose.scrolledToTag(listen).assertExists()
                    assertTrue("$id ${o.id}: listen button outside the option", compose.onAllNodes(hasTestTag(listen) and hasAnyAncestor(hasTestTag(ListeningTags.option(o.id)))).fetchSemanticsNodes().isEmpty())
                }
                // Hearing an option does not select it.
                val first = q.options.first { it.audio != null }
                compose.scrolledToTag(ListeningTags.segment(ListeningSessionViewModel.optionSegment(first.id))).performClick()
                assertEquals(id, null, active()!!.machine.progress.selectedOptionId)
            }
            // Check needs a choice.
            compose.scrolledToTag(ListeningTags.SUBMIT).assertIsNotEnabled()
            val chosen = q.options[1]
            compose.scrolledToTag(ListeningTags.option(chosen.id)).performClick()
            compose.scrolledToTag(ListeningTags.option(chosen.id)).assertIsSelected().assert(state(s(R.string.listening_visual_selected)))
            compose.scrolledToTag(ListeningTags.SUBMIT).performClick()
            waitFor("$id stored and reviewed") { active()?.machine?.phase == SessionPhase.REVIEW }

            // Feedback: result, and the option states in words (not colour alone), the engine's own verdict.
            val right = chosen.id == q.correctOptionId
            assertEquals(id, right, active()!!.machine.progress.correct)
            compose.scrolledToTag(ListeningTags.RESULT).assertExists()
            compose.scrolledToTag(ListeningTags.option(chosen.id)).assert(state(s(if (right) R.string.listening_result_correct else R.string.listening_result_wrong)))
            if (!right) compose.scrolledToTag(ListeningTags.option(q.correctOptionId)).assert(state(s(R.string.listening_correct_answer)))
            compose.scrolledToTag(ListeningTags.NEXT).assertIsDisplayed()

            compose.onNodeWithTag(ListeningTags.EXIT).performClick()
            Log.i("N3PracticeTypes", "$id ($type): ${q.options.size} options, chose ${chosen.id}, correct=$right")
        }
        assertEquals(jlpt.size, exits)
        // One stored answer per lesson (the engine's own storage).
        val stored = runBlocking { jlpt.sumOf { container.listeningProgressRepository.attemptsOfLesson(it.id).size } }
        assertEquals(jlpt.size, stored)
    }

    private fun hasTestTagPrefix(prefix: String) = SemanticsMatcher("testTag starts with $prefix") {
        it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith(prefix) == true
    }
}
