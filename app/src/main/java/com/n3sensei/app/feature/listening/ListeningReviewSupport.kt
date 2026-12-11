package com.n3sensei.app.feature.listening

import com.n3sensei.app.domain.edit.EditableField
import com.n3sensei.app.domain.edit.SaveResult
import com.n3sensei.app.domain.listening.ListeningDifficultyReason
import com.n3sensei.app.domain.listening.ListeningLesson
import com.n3sensei.app.domain.repository.ContentRepository
import com.n3sensei.app.domain.repository.ListeningSelfReportRepository
import com.n3sensei.app.domain.repository.UserContentRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** A key word of the lesson, looked up in the app's existing vocabulary (no new dictionary). */
data class KeyVocabulary(
    val text: String,
    val reading: String?,
    val meaningVi: String?,
    /** Id of the word in the app's vocabulary (a pack word or one of "Từ của tôi"); opens its detail. */
    val vocabularyId: String?,
    /** Not in the app yet, but the lesson gives its reading and meaning: it can be saved to "Từ của tôi". */
    val canSave: Boolean,
    val saving: Boolean = false,
    val saveFailed: Boolean = false,
)

/** A key grammar point, linked to the app's grammar point when one matches. */
data class KeyGrammar(val pattern: String, val meaningVi: String?, val grammarId: String?)

/** What the answer review adds to the lesson: key words and grammar, and the learner's self-report. */
data class ReviewExtras(
    val vocabulary: List<KeyVocabulary> = emptyList(),
    val grammar: List<KeyGrammar> = emptyList(),
    val reasons: Set<ListeningDifficultyReason> = emptySet(),
    /** The reasons shown are stored. */
    val reasonsSaved: Boolean = false,
    val reasonsFailed: Boolean = false,
)

/**
 * The review's lookups and saves, shared by the session (review phase) and the answer review screen:
 * - key words and grammar come from the lesson's tags, matched against the installed content with the
 *   existing [ContentRepository] search; a word the app lacks can go to "Từ của tôi" through
 *   [UserContentRepository.addWord] when the lesson gives its reading and meaning;
 * - the learner's difficulty reasons are stored at once through [ListeningSelfReportRepository].
 */
class ListeningReviewSupport(
    private val scope: CoroutineScope,
    private val content: ContentRepository?,
    private val userContent: UserContentRepository?,
    private val selfReports: ListeningSelfReportRepository?,
) {
    private val _extras = MutableStateFlow(ReviewExtras())
    val extras: StateFlow<ReviewExtras> = _extras.asStateFlow()

    private var requestId: String? = null
    private var job: Job? = null

    /** Loads the extras of [lesson] for the stored attempt [requestId] (null: the answer is not stored yet). */
    fun load(lesson: ListeningLesson, requestId: String?) {
        if (this.requestId == requestId && _extras.value.vocabulary.isNotEmpty()) return
        this.requestId = requestId
        job?.cancel()
        _extras.value = ReviewExtras(vocabulary = lesson.vocabularyTags.map { KeyVocabulary(it, null, null, null, false) }, grammar = lesson.grammarTags.map { KeyGrammar(it, null, null) })
        job = scope.launch {
            val chunks = lesson.utterances.flatMap { it.chunks }
            val vocabulary = lesson.vocabularyTags.map { tag ->
                val known = safely { content?.searchVocabulary(tag, limit = 20)?.firstOrNull { it.expression == tag || it.reading == tag } }
                val chunk = chunks.firstOrNull { it.text == tag }
                KeyVocabulary(
                    text = tag,
                    reading = known?.reading ?: chunk?.reading,
                    meaningVi = known?.meaningVi ?: chunk?.meaningVi,
                    vocabularyId = known?.id,
                    canSave = known == null && userContent != null && !chunk?.reading.isNullOrBlank() && !chunk?.meaningVi.isNullOrBlank(),
                )
            }
            val grammar = lesson.grammarTags.map { tag ->
                val known = safely { content?.searchGrammar(tag, limit = 20)?.firstOrNull { it.pattern == tag } }
                KeyGrammar(tag, known?.meaningVi, known?.id)
            }
            val reasons = requestId?.let { id -> safely { selfReports?.selfReport(id) }?.reasons }.orEmpty()
            _extras.update { it.copy(vocabulary = vocabulary, grammar = grammar, reasons = reasons, reasonsSaved = reasons.isNotEmpty()) }
        }
    }

    /** Toggles a reason and stores the whole choice (the answer must be stored first). */
    fun toggleReason(reason: ListeningDifficultyReason) {
        val id = requestId ?: return
        val repo = selfReports ?: return
        val reasons = _extras.value.reasons.let { if (reason in it) it - reason else it + reason }
        _extras.update { it.copy(reasons = reasons, reasonsSaved = false, reasonsFailed = false) }
        scope.launch {
            val ok = safely { repo.saveSelfReport(id, reasons) } == true
            // A later toggle may have changed the choice meanwhile: only that one's result counts.
            _extras.update { if (it.reasons == reasons) it.copy(reasonsSaved = ok, reasonsFailed = !ok) else it }
        }
    }

    /** Adds a key word to "Từ của tôi" with the reading and meaning the lesson gives. */
    fun saveWord(text: String) {
        val repo = userContent ?: return
        val word = _extras.value.vocabulary.firstOrNull { it.text == text && it.canSave } ?: return
        setWord(text) { it.copy(saving = true, saveFailed = false) }
        scope.launch {
            val result = safely {
                repo.addWord(
                    mapOf(
                        EditableField.WORD_EXPRESSION to word.text,
                        EditableField.WORD_READING to word.reading.orEmpty(),
                        EditableField.WORD_MEANING to word.meaningVi.orEmpty(),
                    ),
                )
            }
            setWord(text) {
                when (result) {
                    is SaveResult.Saved -> it.copy(vocabularyId = result.id, canSave = false, saving = false)
                    is SaveResult.DuplicateWord -> it.copy(vocabularyId = result.existingId, canSave = false, saving = false)
                    else -> it.copy(saving = false, saveFailed = true)
                }
            }
        }
    }

    private fun setWord(text: String, change: (KeyVocabulary) -> KeyVocabulary) =
        _extras.update { e -> e.copy(vocabulary = e.vocabulary.map { if (it.text == text) change(it) else it }) }

    private suspend fun <T> safely(block: suspend () -> T): T? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }
}
