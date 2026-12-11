package com.n3sensei.app.performance

import android.util.Log
import androidx.compose.ui.test.hasClickAction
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
import com.n3sensei.app.app.audio.Media3ListeningAudioPlayer
import com.n3sensei.app.app.navigation.TopLevelDestination
import com.n3sensei.app.domain.listening.AudioRole
import com.n3sensei.app.domain.listening.ListeningAnswer
import com.n3sensei.app.domain.repository.ListeningArchiveSource
import com.n3sensei.app.domain.listening.ListeningAssistance
import com.n3sensei.app.domain.listening.ListeningLessonFilter
import com.n3sensei.app.domain.listening.ListeningMode
import com.n3sensei.app.domain.listening.diagnosis.ListeningDiagnosisService
import com.n3sensei.app.domain.listening.player.PlaybackItem
import com.n3sensei.app.domain.listening.player.PlaybackStatus
import com.n3sensei.app.domain.listening.recommend.ListeningPlanService
import com.n3sensei.app.domain.listening.recommend.PreferencesPlanSettingsStore
import com.n3sensei.app.domain.listening.skill.ListeningSkillTracker
import com.n3sensei.app.feature.listening.ListeningTags
import com.n3sensei.app.feature.listening.PlanTags
import com.n3sensei.app.testing.AppTestState
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.time.Duration
import java.time.Instant
import kotlin.random.Random

/**
 * Measures the Listening module on the device it runs on, with the bundled sample pack (15 lessons,
 * real Opus files) and a seeded history of [HISTORY] answers. It only measures: no threshold is
 * asserted, because an emulator's numbers are not a phone's. Results: logcat tag `N3Perf` and
 * `files/qa/perf.json`.
 */
@RunWith(AndroidJUnit4::class)
class ListeningPerformanceTest {

    @get:Rule
    val compose = createEmptyComposeRule()

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val container get() = AppTestState.appContainer
    private val results = linkedMapOf<String, Any>()

    @Before
    fun setUp() = AppTestState.reset(seedContent = false)

    private fun record(name: String, value: Any) {
        results[name] = value
        Log.i("N3Perf", "$name=$value")
    }

    private inline fun <T> ms(block: () -> T): Pair<T, Double> {
        val t = System.nanoTime()
        val r = block()
        return r to (System.nanoTime() - t) / 1e6
    }

    private fun List<Double>.median() = sorted()[size / 2].let { Math.round(it * 10) / 10.0 }

    private fun save() {
        val dir = File(context.getExternalFilesDir(null), "qa").apply { mkdirs() }
        File(dir, "perf.json").writeText(results.entries.joinToString(",\n", "{\n", "\n}\n") { (k, v) -> "  \"$k\": ${if (v is String) "\"$v\"" else v}" })
    }

    @Test
    fun measureImportQueriesRecommendationAudioAndScreen() = runBlocking {
        val content = container.listeningContentRepository
        val progress = container.listeningProgressRepository
        val installer = container.listeningArchiveInstaller
        val name = "sample-listening-mock-v1.n3lpack"

        // Import: first install, then three reinstalls of the same version.
        val (report, first) = ms { installer.install(ListeningArchiveSource.Bundled(name)) }
        assertEquals(15, report.lessonCount)
        record("import_first_ms", Math.round(first))
        record("import_reinstall_median_ms", List(3) { ms { installer.install(ListeningArchiveSource.Bundled(name), allowSameOrOlderVersion = true) }.second }.median())
        val pack = content.pack(content.lessons().first().packId)!!
        val audioFiles = File(pack.rootPath).walkTopDown().filter { it.isFile && it.extension == "opus" }.toList()
        record("audio_files", audioFiles.size)
        record("audio_bytes", audioFiles.sumOf { it.length() })
        val lessons = content.lessons().map { content.lesson(it.id)!! }
        val audioMs = lessons.sumOf { l -> l.audio.sumOf { it.durationMs } }
        record("audio_seconds", audioMs / 1000)
        record("audio_kbps", Math.round(audioFiles.sumOf { it.length() } * 8.0 / audioMs))

        // History: HISTORY answers spread over 60 days.
        val rnd = Random(7)
        val start = Instant.now().minus(Duration.ofDays(60))
        val (_, seeding) = ms {
            repeat(HISTORY) { i ->
                val l = lessons[rnd.nextInt(lessons.size)]
                val q = l.questions[rnd.nextInt(l.questions.size)]
                val correct = rnd.nextDouble() < 0.6
                val at = start.plusSeconds(i * (60L * 24 * 3600 / HISTORY))
                progress.recordAttempt(
                    ListeningAnswer(
                        "perf-$i", null, null, l.id, q.id, null, l.revision, l.contentHash, l.questionType, ListeningMode.EXAM,
                        if (correct) q.correctOptionId else q.options.first { it.id != q.correctOptionId }.id, null, correct, if (correct) 1.0 else 0.0,
                        ListeningAssistance.NONE, 4_000, at.minusSeconds(40), at,
                    ),
                )
            }
        }
        record("history_answers", HISTORY)
        record("record_attempt_mean_ms", Math.round(seeding / HISTORY * 100) / 100.0)

        // Queries.
        record("query_lessons_median_ms", List(5) { ms { content.lessons(ListeningLessonFilter()) }.second }.median())
        record("query_lesson_detail_median_ms", List(5) { ms { content.lesson(lessons[it].id) }.second }.median())
        record("query_all_attempts_median_ms", List(5) { ms { progress.attemptsBetween(null, null) }.second }.median())
        record("query_result_summary_median_ms", List(5) { ms { progress.resultSummary() }.second }.median())

        // Skill profile, diagnosis and plan, as the home builds them.
        val tracker = ListeningSkillTracker(content, progress)
        val diagnosis = ListeningDiagnosisService(content, progress, container.listeningSelfReportRepository)
        val planner = ListeningPlanService(content, progress, tracker, diagnosis, PreferencesPlanSettingsStore(container.userPreferencesRepository))
        record("skill_profile_first_ms", Math.round(ms { tracker.profile() }.second))
        record("skill_profile_cached_median_ms", List(5) { ms { tracker.profile() }.second }.median())
        record("diagnosis_first_ms", Math.round(ms { diagnosis.report() }.second))
        record("diagnosis_cached_median_ms", List(5) { ms { diagnosis.report() }.second }.median())
        record("plan_new_median_ms", List(5) { ms { planner.today(renew = true) }.second }.median())
        record("plan_stored_median_ms", List(5) { ms { planner.today() }.second }.median())

        // Audio: from setting the queue to READY, and from play() to the position moving.
        val audio = lessons.first().audio.first { it.role == AudioRole.MAIN }
        val uri = File(pack.rootPath, audio.path).toURI().toString()
        val ready = mutableListOf<Double>()
        val started = mutableListOf<Double>()
        repeat(3) {
            lateinit var player: Media3ListeningAudioPlayer
            instrumentation.runOnMainSync { player = Media3ListeningAudioPlayer(context) }
            var t = System.nanoTime()
            instrumentation.runOnMainSync { player.setQueue(listOf(PlaybackItem("main", uri))) }
            while (player.state.value.status != PlaybackStatus.READY) Thread.sleep(5)
            ready += (System.nanoTime() - t) / 1e6
            t = System.nanoTime()
            instrumentation.runOnMainSync { player.play() }
            while (!(player.state.value.status == PlaybackStatus.PLAYING && player.state.value.positionMs > 0)) Thread.sleep(5)
            started += (System.nanoTime() - t) / 1e6
            instrumentation.runOnMainSync { player.release() }
        }
        record("audio_ready_median_ms", ready.median())
        record("audio_start_median_ms", started.median())
        save()
    }

    @Test
    fun measureOpeningTheListeningScreen() {
        runBlocking { container.listeningArchiveInstaller.install(ListeningArchiveSource.Bundled("sample-listening-mock-v1.n3lpack")) }
        ActivityScenario.launch(MainActivity::class.java).use {
            compose.onNodeWithTag(TopLevelDestination.LEARN.testTag).performClick()
            val entry = hasText(context.getString(R.string.learn_listening_title)) and hasClickAction()
            compose.waitUntil(15_000) { compose.onAllNodes(entry).fetchSemanticsNodes().isNotEmpty() }
            val times = mutableListOf<Double>()
            repeat(4) {
                compose.onNode(entry).performScrollTo()
                val t = System.nanoTime()
                compose.onNode(entry).performClick()
                // Open = the home with its plan card (the slowest part of the screen) on display.
                compose.waitUntil(30_000) { compose.onAllNodes(hasTestTag(PlanTags.CARD)).fetchSemanticsNodes().isNotEmpty() }
                times += (System.nanoTime() - t) / 1e6
                Espresso.pressBack()
                compose.waitUntil(15_000) { compose.onAllNodes(hasTestTag(ListeningTags.HOME)).fetchSemanticsNodes().isEmpty() }
            }
            record("open_listening_first_ms", Math.round(times.first()))
            record("open_listening_again_median_ms", times.drop(1).median())
        }
        val dir = File(context.getExternalFilesDir(null), "qa").apply { mkdirs() }
        File(dir, "perf-screen.json").writeText(results.entries.joinToString(",\n", "{\n", "\n}\n") { (k, v) -> "  \"$k\": $v" })
    }

    private companion object {
        const val HISTORY = 2_000
    }
}
