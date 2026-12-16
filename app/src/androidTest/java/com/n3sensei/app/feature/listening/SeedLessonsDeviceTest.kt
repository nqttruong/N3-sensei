package com.n3sensei.app.feature.listening

import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.assertTextEquals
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
import com.n3sensei.app.domain.listening.chunk.ChunkItem
import com.n3sensei.app.domain.listening.chunk.Understanding
import com.n3sensei.app.domain.listening.dictation.DictationPlan
import com.n3sensei.app.domain.listening.dictation.DictationStage
import com.n3sensei.app.domain.listening.dictation.JapaneseText
import com.n3sensei.app.domain.listening.player.PlaybackState
import com.n3sensei.app.domain.listening.player.PlaybackStatus
import com.n3sensei.app.domain.listening.quick.QuickResponseSetup
import com.n3sensei.app.domain.listening.session.SessionSetup
import com.n3sensei.app.testing.AppTestState
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import com.n3sensei.app.testing.scrolledToTag
import com.n3sensei.app.domain.listening.quick.QuickResponseMode
import androidx.compose.ui.test.assertIsDisplayed
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import android.util.Log

/**
 * The 35-lesson bank on a device, offline, with the real Media3 player and the real Opus files installed from the
 * APK on their own: every JLPT lesson plays, pauses, resumes and replays (発話表現 shows its picture); every Chunk
 * Listening drill plays each chunk, each run, the sentence and the new sentence through to the end; every dictation
 * plays and accepts its line written in kana; a quick-response session plays its lines.
 */
@RunWith(AndroidJUnit4::class)
class SeedLessonsDeviceTest {

    @get:Rule
    val compose = createComposeRule()

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val container get() = AppTestState.appContainer
    private val content get() = container.listeningContentRepository
    private val seedPack = "n3-sensei-listening-seed-001"
    private val screen = mutableStateOf<(@Composable () -> Unit)?>(null)
    private var store: ViewModelStore? = null
    private val log = mutableListOf<String>()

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
        log.forEach { Log.i("N3SeedWalk", it) }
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

    private fun waitFor(what: String, timeoutMs: Long = 20_000, condition: () -> Boolean) =
        try { compose.waitUntil(timeoutMs, condition) } catch (e: Throwable) { throw AssertionError("timed out: $what", e) }

    private fun playing(p: PlaybackState?) = p != null && p.status == PlaybackStatus.PLAYING && p.positionMs >= 250

    private fun tag(t: String) = compose.scrolledToTag(t)

    private fun tagExists(t: String) = compose.onAllNodes(hasTestTag(t)).fetchSemanticsNodes().isNotEmpty()

    /** The players belong to the main thread: actions the test takes there too. */
    private fun main(block: () -> Unit) = instrumentation.runOnMainSync(block)

    private fun start() = compose.setContent { screen.value?.invoke() }

    @Test
    fun everyJlptLesson_plays_pauses_resumes_andReplays() {
        start()
        val jlpt = lessons().filter { it.practice == null }
        assertEquals(25, jlpt.size)
        for (lesson in jlpt) {
            val vm = show({
                ListeningSessionViewModel(
                    content, container.listeningProgressRepository, container.listeningAudioPlayerFactory, container.clock, SavedStateHandle(),
                    type = null, lessonId = lesson.id, setup = SessionSetup(), resume = false,
                )
            }) { ListeningSessionScreen(it, onExit = {}) }
            fun active() = vm.ui.value as? ListeningSessionUi.Active
            waitFor("${lesson.id} loads") { active() != null }
            assertEquals(lesson.id, emptyList<Any>(), active()!!.problems)
            assertTrue(lesson.id, !tagExists(ListeningTags.CONTENT_PROBLEM))
            if (lesson.questionType == ListeningQuestionType.EXPRESSION) assertTrue("${lesson.id}: picture", tagExists(ListeningTags.SITUATION_IMAGE))

            tag(ListeningTags.PLAY).performClick()
            waitFor("${lesson.id} plays") { playing(active()?.playback) }
            tag(ListeningTags.PLAY).performClick() // pause
            waitFor("${lesson.id} pauses") { active()?.playback?.status == PlaybackStatus.READY }
            val pausedAt = active()!!.playback.positionMs
            tag(ListeningTags.PLAY).performClick() // resume
            waitFor("${lesson.id} resumes") { active()?.playback?.let { it.status == PlaybackStatus.PLAYING && it.positionMs > pausedAt } == true }
            tag(ListeningTags.REPLAY).assertIsEnabled().performClick()
            waitFor("${lesson.id} replays") { playing(active()?.playback) }
            // The bar shows the player's own duration; seeking to its middle moves the real position there.
            val item = active()!!.playback
            val duration = checkNotNull(item.durationMs) { "${lesson.id}: no duration" }
            tag(com.n3sensei.app.feature.listening.ui.ListeningUiTags.TIME_DURATION).assertTextEquals(com.n3sensei.app.feature.listening.ui.formatTime(duration))
            tag(ListeningTags.SEEK).performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.SetProgress) { it(0.5f) }
            waitFor("${lesson.id} seeks") { active()?.playback?.let { it.itemIndex == item.itemIndex && it.positionMs >= duration * 4 / 10 } == true }
            // Speed from the player's menu: the real player gets it.
            tag(com.n3sensei.app.feature.listening.ui.ListeningUiTags.SPEED).performClick()
            compose.onNodeWithTag(ListeningTags.speed(com.n3sensei.app.domain.listening.player.PlaybackSpeed.X0_8)).performClick()
            waitFor("${lesson.id} 0.8x") { active()?.playback?.speed == com.n3sensei.app.domain.listening.player.PlaybackSpeed.X0_8 }
            log += "${lesson.id}: play/pause/resume/replay/seek/speed OK (${active()!!.playback.durationMs} ms)"
        }
    }

    @Test
    fun everyChunkDrill_playsEachChunk_eachRun_theSentence_andTheNewSentence() {
        start()
        val chunkLessons = lessons().filter { it.practice == ListeningPracticeKind.CHUNK_LISTENING }
        assertEquals(5, chunkLessons.size)
        for (lesson in chunkLessons) {
            val drill = lesson.chunkDrills.single()
            val vm = show({
                ChunkDrillViewModel(content, container.listeningProgressRepository, container.listeningAudioPlayerFactory, container.clock, SavedStateHandle(), lesson.id, drill.id)
            }) { ChunkDrillScreen(it, onBack = {}) }
            fun ready() = vm.ui.value as? ChunkDrillUi.Ready
            waitFor("${lesson.id} loads") { ready() != null }
            var played = 0
            var paused = false
            var guard = 0
            while (ready()!!.machine.step != ChunkStep.DONE) {
                check(guard++ < 40) { "${lesson.id}: drill does not finish" }
                val r = ready()!!
                if (r.machine.step == ChunkStep.SLOW) { main { vm.next() }; compose.waitForIdle(); continue }
                if (r.machine.showingFeedback) { main { vm.next() }; compose.waitForIdle(); continue }
                val item = r.machine.currentItem!!
                // The stepper marks the engine's step as the current one.
                compose.onNodeWithTag(ListeningTags.chunkStepPill(r.machine.step)).assert(
                    androidx.compose.ui.test.SemanticsMatcher.expectValue(androidx.compose.ui.semantics.SemanticsProperties.StateDescription, instrumentation.targetContext.getString(com.n3sensei.app.R.string.chunk_stepper_current)),
                )
                if (!r.current.heard) {
                    tag(ListeningTags.CHUNK_PLAY).performClick()
                    waitFor("${lesson.id} $item plays") { ready()?.let { it.playingClip == item && playing(it.playback) } == true }
                    // The clip is the item's own stretch (its timestamps), never the whole file.
                    val map = r.plan.map!!
                    val range = when (ChunkItem.kindOf(item)) {
                        ChunkItem.Kind.CHUNK -> map.chunks[item.substringAfter('/').toInt()].range
                        ChunkItem.Kind.GROUP -> item.substringAfter('/').split('-').map { it.toInt() }.let { (a, b) -> map.rangeOf(a..b) }
                        ChunkItem.Kind.SENTENCE -> map.sentence
                        else -> r.plan.transfer!!.map.sentence
                    }!!
                    val clipMs = ready()!!.playback.durationMs ?: 0
                    assertTrue("${lesson.id} $item: clip $clipMs ms, range ${range.endMs - range.startMs} ms", kotlin.math.abs(clipMs - (range.endMs - range.startMs)) <= 250)
                    if (!paused) {
                        tag(ListeningTags.CHUNK_PLAY).performClick()
                        waitFor("${lesson.id} $item pauses") { ready()?.playback?.status == PlaybackStatus.READY }
                        tag(ListeningTags.CHUNK_PLAY).performClick()
                        waitFor("${lesson.id} $item resumes") { ready()?.playback?.status == PlaybackStatus.PLAYING }
                        paused = true
                    }
                    waitFor("${lesson.id} $item ends", 30_000) { ready()?.playback?.status == PlaybackStatus.ENDED }
                    played++
                    continue
                }
                if (item == ChunkItem.chunk(0)) {
                    // Text and meaning: hidden by default, shown by the switches once heard, hidden again.
                    val chunk = r.plan.map!!.chunks[0]
                    assertTrue(compose.onAllNodes(hasText(chunk.text) and androidx.compose.ui.test.hasAnyAncestor(hasTestTag(ListeningTags.CHUNK_CARD_TEXT))).fetchSemanticsNodes().isEmpty())
                    tag(ListeningTags.CHUNK_TEXT_TOGGLE).performClick()
                    tag(ListeningTags.CHUNK_CARD_TEXT).assert(androidx.compose.ui.test.hasAnyDescendant(hasText(chunk.text)))
                    tag(ListeningTags.CHUNK_TEXT_TOGGLE).performClick()
                    assertTrue(compose.onAllNodes(hasText(chunk.text) and androidx.compose.ui.test.hasAnyAncestor(hasTestTag(ListeningTags.CHUNK_CARD_TEXT))).fetchSemanticsNodes().isEmpty())
                }
                when (r.machine.step) {
                    ChunkStep.CHUNKS, ChunkStep.COMBINE -> main { vm.rate(Understanding.CLEAR) }
                    ChunkStep.NATURAL -> main { vm.answer(drill.check!!.correctOptionId) }
                    ChunkStep.TRANSFER -> main { vm.answer(drill.transfer!!.question.correctOptionId) }
                    else -> error("unexpected ${r.machine.step}")
                }
                compose.waitForIdle()
            }
            val expected = lesson.utterances[drill.utteranceIndex].chunks.size + drill.groups.size + 2
            assertEquals(lesson.id, expected, played)
            // Progress saved: one stored attempt per finished item (chunks, runs, sentence, new sentence).
            waitFor("${lesson.id} saved") { ready()?.unsaved?.isEmpty() == true }
            val stored = runBlocking { container.listeningProgressRepository.attemptsOfMode(ListeningMode.CHUNK).count { it.answer.lessonId == lesson.id } }
            assertEquals("${lesson.id} stored", expected, stored)
            log += "${lesson.id}: $played clips played to the end (chunks, runs, sentence, new sentence) OK"
        }
        val attempts = runBlocking { container.listeningProgressRepository.attemptsOfMode(ListeningMode.CHUNK) }
        assertTrue(attempts.isNotEmpty())
    }

    @Test
    fun everyDictation_plays_andAcceptsItsLineInKana() {
        start()
        val all = lessons()
        val known = all.associateBy { it.id }
        val dictations = all.filter { it.practice == ListeningPracticeKind.DICTATION }
        assertEquals(5, dictations.size)
        for (lesson in dictations) {
            val item = lesson.dictations.single()
            val kana = DictationPlan.of(lesson, item, known).main!!.target.units
                .joinToString("") { u -> u.reading?.let(JapaneseText::clean) ?: u.writings.firstOrNull().orEmpty() }
            val vm = show({
                DictationViewModel(content, container.listeningProgressRepository, container.listeningAudioPlayerFactory, container.clock, SavedStateHandle(), lesson.id, item.id)
            }) { DictationScreen(it, onBack = {}) }
            fun ready() = vm.ui.value as? DictationUi.Ready
            waitFor("${lesson.id} loads") { ready() != null }
            tag(ListeningTags.DICTATION_PLAY).performClick()
            waitFor("${lesson.id} plays") { playing(ready()?.playback) }
            tag(ListeningTags.DICTATION_PLAY).performClick()
            waitFor("${lesson.id} pauses") { ready()?.playback?.status == PlaybackStatus.READY }
            tag(ListeningTags.DICTATION_PLAY).performClick()
            waitFor("${lesson.id} ends", 30_000) { ready()?.playback?.status == PlaybackStatus.ENDED }
            tag(ListeningTags.DICTATION_INPUT).performTextInput(kana)
            tag(ListeningTags.DICTATION_SUBMIT).performClick()
            waitFor("${lesson.id} result") { ready()?.mainResult != null }
            assertTrue("${lesson.id}: $kana", ready()!!.mainResult!!.correct)
            assertEquals(DictationStage.MAIN, ready()!!.machine.stage)
            log += "${lesson.id}: played, paused, resumed; kana answer accepted OK"
        }
    }

    @Test
    fun aQuickResponseSession_playsItsFiveLines() {
        start()
        val vm = show({
            QuickResponseViewModel(
                content, container.listeningProgressRepository, container.listeningAudioPlayerFactory, container.clock, SavedStateHandle(),
                QuickResponseSetup(count = 5), resume = false,
            )
        }) { QuickResponseScreen(it, onNewSession = {}, onBack = {}) }
        fun active() = vm.ui.value as? QuickResponseUi.Active
        waitFor("quick loads") { active() != null }
        val seen = mutableSetOf<String>()
        repeat(5) { i ->
            waitFor("line $i ready", 30_000) { active()?.let { it.problems.isEmpty() && it.lesson.id !in seen } == true }
            val a = active()!!
            assertTrue(a.lesson.id, a.lesson.packId == seedPack || a.lesson.packId == "qa-nemo-voice")
            tag(ListeningTags.QUICK_PLAY).performClick()
            waitFor("${a.lesson.id} plays") { playing(active()?.playback) }
            seen += a.lesson.id
            if (i == 0) {
                // Pause the session from the screen, then resume: the line goes on.
                tag(ListeningTags.QUICK_PAUSE).performClick()
                waitFor("${a.lesson.id} paused") { active()?.learnerPaused == true && active()?.playback?.isPlaying == false }
                tag(ListeningTags.QUICK_RESUME_SESSION).performClick()
                waitFor("${a.lesson.id} resumed") { active()?.learnerPaused == false && playing(active()?.playback) }
            }
            // The reading order follows the real queue: at some point an option is the clip now.
            val steps = sequenceSteps(a.plan)
            if (steps.size > 1) {
                waitFor("${a.lesson.id} option read", 60_000) {
                    val now = active() ?: return@waitFor true
                    now.speakingOptionId != null || now.machine.phase != com.n3sensei.app.domain.listening.session.SessionPhase.PLAYING
                }
            }
            log += "${a.lesson.id}: quick line plays, sequence follows the queue OK"
            // Played to the end (every spoken option heard), then answered from the screen: the next line comes.
            waitFor("${a.lesson.id} options heard", 60_000) { active()?.canChoose == true && active()?.playback?.isPlaying == false && active()?.machine?.phase == com.n3sensei.app.domain.listening.session.SessionPhase.ANSWERING }
            tag(ListeningTags.quickOption(a.lesson.questions.first().correctOptionId)).performClick()
            tag(ListeningTags.QUICK_SUBMIT).performClick()
            waitFor("${a.lesson.id} answered") { active()?.machine?.phase == com.n3sensei.app.domain.listening.session.SessionPhase.REVIEW }
            tag(ListeningTags.QUICK_NEXT).performClick()
            waitFor("${a.lesson.id} next") { vm.ui.value is QuickResponseUi.Completed || active()?.lesson?.id != a.lesson.id }
        }
    }

    @Test
    fun aChallengeLine_countsDownWithTheRealTimer_andStoresTheResponseTime() {
        start()
        val vm = show({
            QuickResponseViewModel(
                content, container.listeningProgressRepository, container.listeningAudioPlayerFactory, container.clock, SavedStateHandle(),
                QuickResponseSetup(QuickResponseMode.CHALLENGE, count = 5), resume = false,
            )
        }) { QuickResponseScreen(it, onNewSession = {}, onBack = {}) }
        fun active() = vm.ui.value as? QuickResponseUi.Active
        waitFor("challenge loads", 30_000) { active()?.problems?.isEmpty() == true }
        val a = active()!!
        tag(ListeningTags.QUICK_PLAY).performClick()
        waitFor("${a.lesson.id} plays") { playing(active()?.playback) }
        // No countdown while the line and options are read; it starts once everything was heard.
        assertTrue(compose.onAllNodes(hasTestTag(ListeningTags.QUICK_COUNTDOWN)).fetchSemanticsNodes().isEmpty())
        waitFor("${a.lesson.id} answering", 60_000) { active()?.machine?.phase == com.n3sensei.app.domain.listening.session.SessionPhase.ANSWERING }
        waitFor("countdown") { compose.onAllNodes(hasTestTag(ListeningTags.QUICK_COUNTDOWN)).fetchSemanticsNodes().isNotEmpty() }
        val first = active()!!.remainingMs!!
        waitFor("time runs") { (active()?.remainingMs ?: first) < first - 300 }
        assertTrue(active()!!.remainingMs!! <= a.timeLimitMs!!)
        // One tap answers.
        tag(ListeningTags.quickOption(a.lesson.questions.first().correctOptionId)).performClick()
        waitFor("answered") { active()?.machine?.phase == com.n3sensei.app.domain.listening.session.SessionPhase.REVIEW }
        tag(ListeningTags.QUICK_TIME).assertIsDisplayed()
        val stored = runBlocking { container.listeningProgressRepository.attemptsOfMode(ListeningMode.QUICK_RESPONSE).last { it.lessonId == a.lesson.id } }
        val time = stored.answer.responseTimeMs
        assertTrue("response time $time", time != null && time in 0..a.timeLimitMs!!)
        log += "${a.lesson.id}: challenge countdown from the real timer, response time $time ms stored OK"
    }
}
