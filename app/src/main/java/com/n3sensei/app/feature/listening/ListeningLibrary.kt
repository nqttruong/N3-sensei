package com.n3sensei.app.feature.listening

import androidx.annotation.StringRes
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.n3sensei.app.R
import com.n3sensei.app.core.ui.state.UiState
import com.n3sensei.app.domain.listening.LessonScope
import com.n3sensei.app.domain.listening.ListeningAttempt
import com.n3sensei.app.domain.listening.ListeningLessonFilter
import com.n3sensei.app.domain.listening.ListeningLessonSummary
import com.n3sensei.app.domain.listening.ListeningMode
import com.n3sensei.app.domain.listening.ListeningQuestionType
import com.n3sensei.app.domain.listening.ListeningSlotState
import com.n3sensei.app.domain.listening.session.DifficultyBand
import com.n3sensei.app.domain.repository.ListeningContentRepository
import com.n3sensei.app.domain.repository.ListeningProgressRepository
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import java.text.Normalizer

/** Where the learner is with a lesson, from the answers stored for it (JLPT sessions only). */
enum class LibraryStatus(@StringRes val labelRes: Int) {
    /** No answer to any of its questions yet, and not in the session left open. */
    NEW(R.string.listening_library_status_new),

    /** In the session left open, or some of its questions answered. */
    IN_PROGRESS(R.string.listening_library_status_in_progress),

    /** Every current question answered at least once. */
    DONE(R.string.listening_library_status_done),
}

/** A lesson of the library: one that passed the readiness check, with the learner's status and the text it can be found by. */
data class LibraryLesson(
    val summary: ListeningLessonSummary,
    val status: LibraryStatus,
    /** Script lines and their readings (Japanese), for search only: never shown in the list. */
    val script: String = "",
    val mockAudio: Boolean = false,
)

/** The practicable JLPT lessons, and how many installed ones are left out because they cannot be practised. */
data class LibraryData(val lessons: List<LibraryLesson>, val notReady: Int = 0) {
    val topics: List<String> get() = lessons.map { it.summary.topic }.distinct().sorted()
}

/** Search text and filters of the library. The default value shows every lesson. */
data class LibraryFilters(
    val query: String = "",
    val type: ListeningQuestionType? = null,
    val difficulty: DifficultyBand = DifficultyBand.ALL,
    val topic: String? = null,
    val status: LibraryStatus? = null,
) {
    val active: Boolean get() = this != LibraryFilters()
}

/** Search and filters, applied to the lessons already loaded (35 at most per pack: no query needed). */
object LibrarySearch {

    /**
     * Folds what a learner may type differently: width and case (NFKC), Vietnamese tone marks and đ
     * ("cong viec" finds "Công việc"), katakana as hiragana. Japanese voicing marks are kept (が is not か).
     */
    fun normalize(text: String): String {
        val decomposed = Normalizer.normalize(Normalizer.normalize(text, Normalizer.Form.NFKC).lowercase(), Normalizer.Form.NFD)
        val sb = StringBuilder(decomposed.length)
        for (c in decomposed) {
            when {
                c in '̀'..'ͯ' -> Unit // Latin combining marks (Vietnamese tones and vowel marks)
                c == 'đ' -> sb.append('d')
                c in 'ァ'..'ヶ' -> sb.append(c - 0x60) // katakana → hiragana
                else -> sb.append(c)
            }
        }
        return Normalizer.normalize(sb, Normalizer.Form.NFC).replace(Regex("\\s+"), " ").trim()
    }

    /** Every word of [query] occurs in [text] (both normalized). An empty query matches. */
    fun matches(query: String, text: String): Boolean {
        val words = normalize(query).split(' ').filter { it.isNotEmpty() }
        if (words.isEmpty()) return true
        val haystack = normalize(text)
        return words.all { it in haystack }
    }

    /** The lessons that pass every filter, in the given order. [searchText]: what a lesson is found by (title, labels, script). */
    fun apply(lessons: List<LibraryLesson>, filters: LibraryFilters, searchText: (LibraryLesson) -> String): List<LibraryLesson> =
        lessons.filter { l ->
            val s = l.summary
            (filters.type == null || s.questionType == filters.type) &&
                s.difficulty in filters.difficulty.min..filters.difficulty.max &&
                (filters.topic == null || s.topic == filters.topic) &&
                (filters.status == null || l.status == filters.status) &&
                matches(filters.query, searchText(l))
        }

    /** A title such as "課題理解 01 · Công việc": the Japanese part and the Vietnamese part, as written (either may be absent). */
    fun splitTitle(title: String): Pair<String?, String?> {
        val parts = title.split(" · ").map { it.trim() }.filter { it.isNotEmpty() }
        val japanese = parts.filter(::hasJapanese).joinToString(" · ").ifEmpty { null }
        val other = parts.filterNot(::hasJapanese).joinToString(" · ").ifEmpty { null }
        return japanese to other
    }

    private fun hasJapanese(s: String) = s.any { it in '぀'..'ヿ' || it in '一'..'鿿' }
}

/** The status of a lesson from its JLPT-session answers ([attempts] of this lesson) and the session left open. */
internal fun libraryStatus(questionIds: Set<String>, attempts: List<ListeningAttempt>, inOpenSession: Boolean): LibraryStatus {
    val answered = attempts.mapNotNull { it.questionId }.toSet()
    return when {
        questionIds.isNotEmpty() && answered.containsAll(questionIds) -> LibraryStatus.DONE
        inOpenSession || answered.isNotEmpty() -> LibraryStatus.IN_PROGRESS
        else -> LibraryStatus.NEW
    }
}

/**
 * The Listening library: every installed JLPT lesson that passes the readiness check
 * ([ListeningContentRepository.unavailableLessons]), with the learner's status. The search text and
 * filters are kept in [saved] (restored after the app is stopped). Content is only read.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ListeningLibraryViewModel(
    private val content: ListeningContentRepository,
    private val progress: ListeningProgressRepository,
    private val saved: SavedStateHandle? = null,
) : ViewModel() {

    private val reload = MutableStateFlow(0)

    val state: StateFlow<UiState<LibraryData>> = reload
        .flatMapLatest {
            combine(content.observePacks(), progress.observeAttemptCount()) { packs, _ -> packs }
                .mapLatest<_, UiState<LibraryData>> { packs ->
                    val mock = packs.filter { it.info.mockAudio }.map { it.id }.toSet()
                    val summaries = content.lessons(ListeningLessonFilter(scope = LessonScope.JLPT))
                    val unavailable = content.unavailableLessons(LessonScope.JLPT)
                    val attempts = progress.attemptsOfMode(ListeningMode.EXAM).groupBy { it.lessonId }
                    val open = progress.openSession(ListeningMode.EXAM)?.slots.orEmpty()
                        .filter { it.state == ListeningSlotState.PENDING }.map { it.lessonId }.toSet()
                    val lessons = summaries.filter { it.id !in unavailable }.mapNotNull { s ->
                        val full = content.lesson(s.id) ?: return@mapNotNull null
                        LibraryLesson(
                            summary = s,
                            status = libraryStatus(full.questions.map { it.id }.toSet(), attempts[s.id].orEmpty(), s.id in open),
                            script = full.utterances.joinToString("\n") { listOfNotNull(it.text, it.reading).joinToString(" ") },
                            mockAudio = s.packId in mock,
                        )
                    }.sortedWith(compareBy({ it.summary.questionType.ordinal }, { it.summary.title }))
                    if (lessons.isEmpty()) UiState.Empty else UiState.Success(LibraryData(lessons, notReady = summaries.count { it.id in unavailable }))
                }
                .onStart { emit(UiState.Loading) }
                .catch { emit(UiState.Error(it)) }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), UiState.Loading)

    private val _filters = MutableStateFlow(saved?.let(::restore) ?: LibraryFilters())
    val filters: StateFlow<LibraryFilters> = _filters

    fun updateFilters(filters: LibraryFilters) {
        _filters.value = filters
        saved?.let { s ->
            s[KEY_QUERY] = filters.query
            s[KEY_TYPE] = filters.type?.name
            s[KEY_DIFFICULTY] = filters.difficulty.name
            s[KEY_TOPIC] = filters.topic
            s[KEY_STATUS] = filters.status?.name
        }
    }

    fun resetFilters() = updateFilters(LibraryFilters())

    fun retry() {
        reload.value++
    }

    private fun restore(s: SavedStateHandle): LibraryFilters? {
        if (!s.contains(KEY_DIFFICULTY)) return null
        return LibraryFilters(
            query = s.get<String>(KEY_QUERY).orEmpty(),
            type = ListeningQuestionType.entries.firstOrNull { it.name == s.get<String>(KEY_TYPE) },
            difficulty = DifficultyBand.entries.firstOrNull { it.name == s.get<String>(KEY_DIFFICULTY) } ?: DifficultyBand.ALL,
            topic = s.get<String>(KEY_TOPIC),
            status = LibraryStatus.entries.firstOrNull { it.name == s.get<String>(KEY_STATUS) },
        )
    }

    private companion object {
        const val KEY_QUERY = "library_query"
        const val KEY_TYPE = "library_type"
        const val KEY_DIFFICULTY = "library_difficulty"
        const val KEY_TOPIC = "library_topic"
        const val KEY_STATUS = "library_status"
    }
}
