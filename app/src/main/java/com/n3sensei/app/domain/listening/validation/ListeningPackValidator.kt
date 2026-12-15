package com.n3sensei.app.domain.listening.validation

import com.n3sensei.app.domain.listening.DrillQuestion
import com.n3sensei.app.domain.listening.AudioRange
import com.n3sensei.app.domain.listening.ContentReviewStatus
import com.n3sensei.app.domain.listening.ListeningLesson
import com.n3sensei.app.domain.listening.ListeningPackInfo
import com.n3sensei.app.domain.listening.ListeningPracticeKind
import com.n3sensei.app.domain.listening.ListeningQuestionType
import com.n3sensei.app.domain.listening.OptionPresentation

/** A parsed listening pack, before validation (lessons carry their computed content hash). */
data class ListeningPackDraft(val info: ListeningPackInfo, val lessons: List<ListeningLesson>)

enum class ListeningSeverity { ERROR, WARNING }

enum class ListeningIssueCode {
    // Structure (parser)
    INVALID_JSON,
    SCHEMA_VIOLATION,
    UNSUPPORTED_FORMAT,

    // Pack
    UNSUPPORTED_LEVEL,
    INVALID_ID,
    EMPTY_TEXT,
    NO_LESSON,
    DUPLICATE_ID,
    ID_OF_ANOTHER_PACK,

    // Lesson
    LEVEL_MISMATCH,
    DIFFICULTY_OUT_OF_RANGE,
    WRONG_OPTION_PRESENTATION,
    NO_UTTERANCE,
    NO_QUESTION,

    /** A practice lesson with a JLPT question, or without the drill / dictation item it is made of. */
    BAD_PRACTICE_LESSON,
    NO_MAIN_AUDIO,
    BAD_MEDIA_FILE,
    DURATION_MISMATCH,
    UNKNOWN_SPEAKER,
    UNKNOWN_AUDIO,
    AUDIO_RANGE_OUT_OF_BOUNDS,
    UNKNOWN_IMAGE,
    NO_SKILL_TAG,
    INVALID_TAG,

    // Question
    WRONG_OPTION_COUNT,
    DUPLICATE_OPTION_ID,
    ANSWER_NOT_AN_OPTION,
    SPOKEN_OPTION_WITHOUT_AUDIO,
    EVIDENCE_OUT_OF_RANGE,

    // Chunk Listening drill
    DRILL_UTTERANCE_OUT_OF_RANGE,
    DRILL_TOO_FEW_CHUNKS,
    DRILL_CHUNK_WITHOUT_AUDIO,
    DRILL_BAD_GROUP,
    DRILL_BAD_RELATION,
    DRILL_UNKNOWN_TRANSFER,
    DRILL_TRANSFER_SAME_SENTENCE,
    DICTATION_UTTERANCE_OUT_OF_RANGE,
    DICTATION_WITHOUT_AUDIO,
    DICTATION_WORD_NOT_FOUND,
    DICTATION_BAD_WORD,
    DICTATION_BAD_READING,
    DICTATION_UNKNOWN_SIMILAR,
    DICTATION_SIMILAR_SAME_LINE,

    /** `tags.functions` on a lesson that is not QUICK_RESPONSE. */
    RESPONSE_FUNCTIONS_ON_OTHER_TYPE,

    // Review (D6)
    NOT_APPROVED,
    MISSING_APPROVAL,

    // Against the installed version
    REVISION_NOT_INCREMENTED,
    LESSON_REMOVED,

    // Archive (.n3lpack: zip + manifest.json, docs/listening/listening-archive.schema.json)
    NOT_A_ZIP,
    UNSAFE_PATH,
    UNEXPECTED_FILE,
    DUPLICATE_ENTRY,
    TOO_MANY_FILES,
    TOO_LARGE,
    MISSING_MANIFEST,
    INVALID_MANIFEST,
    UNSUPPORTED_ARCHIVE_VERSION,
    TEST_PACK_REFUSED,
    MANIFEST_PACK_MISMATCH,
    MISSING_FILE,
    UNLISTED_FILE,
    SIZE_MISMATCH,
    CHECKSUM_MISMATCH,
    AUDIO_NOT_IN_ARCHIVE,
    INCOMPATIBLE_AUDIO,
    INCOMPATIBLE_IMAGE,
    STORAGE_ERROR,
}

data class ListeningIssue(val code: ListeningIssueCode, val severity: ListeningSeverity, val path: String, val detail: String? = null)

/**
 * What the validator knows about installed content.
 *
 * @property lessonOwners pack id of every installed lesson id (all packs).
 * @property sameIdLessons revision and content hash of the lessons installed by the pack being replaced.
 */
data class InstalledListeningContent(
    val lessonOwners: Map<String, String> = emptyMap(),
    val questionOwners: Map<String, String> = emptyMap(),
    val sameIdLessons: Map<String, Pair<Int, String>> = emptyMap(),
)

data class ListeningValidationPolicy(
    /** Release builds: every lesson must be APPROVED by a named reviewer (D6). */
    val requireApproved: Boolean = true,
    /** v1 accepts N3 only (D5). */
    val supportedLevels: Set<String> = setOf("N3"),
)

/**
 * Cross-field rules of a listening pack (docs/listening/listening-pack.schema.json checks the
 * shape; this checks what JSON Schema cannot): ids, question-type rules (option count, printed vs
 * spoken), audio ranges inside their files, references (speakers, audio, images, evidence), review
 * status, and conflicts with installed packs. Pure: no I/O.
 */
object ListeningPackValidator {

    val ID = Regex("^[a-z0-9][a-z0-9-]{1,79}$")
    private val SHORT_ID = Regex("^[a-z0-9][a-z0-9-]{0,79}$")
    private val OPTION_ID = Regex("^[a-z0-9]{1,8}$")
    private val AUDIO_PATH = Regex("^audio/[a-z0-9][a-z0-9._-]{0,119}\\.(opus|ogg|m4a|mp3)$")
    private val IMAGE_PATH = Regex("^images/[a-z0-9][a-z0-9._-]{0,119}\\.(webp|png|jpg)$")
    private val SHA256 = Regex("^[0-9a-f]{64}$")

    fun validate(
        draft: ListeningPackDraft,
        policy: ListeningValidationPolicy = ListeningValidationPolicy(),
        installed: InstalledListeningContent = InstalledListeningContent(),
    ): List<ListeningIssue> {
        val out = mutableListOf<ListeningIssue>()
        fun error(code: ListeningIssueCode, path: String, detail: String? = null) { out += ListeningIssue(code, ListeningSeverity.ERROR, path, detail) }
        fun warn(code: ListeningIssueCode, path: String, detail: String? = null) { out += ListeningIssue(code, ListeningSeverity.WARNING, path, detail) }
        fun text(value: String?, path: String) { if (value != null && value.isBlank()) error(ListeningIssueCode.EMPTY_TEXT, path) }

        val info = draft.info
        if (!ID.matches(info.id)) error(ListeningIssueCode.INVALID_ID, "pack.id", info.id)
        if (info.jlptLevel !in policy.supportedLevels) error(ListeningIssueCode.UNSUPPORTED_LEVEL, "pack.jlptLevel", info.jlptLevel)
        text(info.title, "pack.title")
        text(info.license, "pack.license.text")
        if (draft.lessons.isEmpty()) error(ListeningIssueCode.NO_LESSON, "lessons")

        val lessonIds = mutableSetOf<String>()
        val questionIds = mutableSetOf<String>()
        draft.lessons.forEachIndexed { li, lesson ->
            val lp = "lessons[$li]"
            if (!ID.matches(lesson.id)) error(ListeningIssueCode.INVALID_ID, "$lp.id", lesson.id)
            if (!lessonIds.add(lesson.id)) error(ListeningIssueCode.DUPLICATE_ID, "$lp.id", lesson.id)
            installed.lessonOwners[lesson.id]?.takeIf { it != info.id }?.let { error(ListeningIssueCode.ID_OF_ANOTHER_PACK, "$lp.id", "${lesson.id} ∈ $it") }
            if (lesson.jlptLevel != info.jlptLevel) error(ListeningIssueCode.LEVEL_MISMATCH, "$lp.jlptLevel", lesson.jlptLevel)
            if (lesson.difficulty !in 1..5) error(ListeningIssueCode.DIFFICULTY_OUT_OF_RANGE, "$lp.difficulty", lesson.difficulty.toString())
            if (lesson.practice == null && lesson.optionPresentation != lesson.questionType.optionPresentation) {
                error(ListeningIssueCode.WRONG_OPTION_PRESENTATION, "$lp.optionPresentation", "${lesson.questionType} → ${lesson.questionType.optionPresentation}")
            }
            text(lesson.topic, "$lp.topic"); text(lesson.title, "$lp.title"); text(lesson.situationVi, "$lp.situationVi")
            if (lesson.revision < 1) error(ListeningIssueCode.SCHEMA_VIOLATION, "$lp.revision", "revision ≥ 1")

            // Audio and images
            val audioById = lesson.audio.associateBy { it.id }
            if (audioById.size != lesson.audio.size) error(ListeningIssueCode.DUPLICATE_ID, "$lp.audio")
            lesson.audio.forEachIndexed { ai, a ->
                val ap = "$lp.audio[$ai]"
                if (!OPTION_ID.matches(a.id) && !ID.matches(a.id)) error(ListeningIssueCode.INVALID_ID, "$ap.id", a.id)
                if (!AUDIO_PATH.matches(a.path) || ".." in a.path) error(ListeningIssueCode.BAD_MEDIA_FILE, "$ap.path", a.path)
                if (!SHA256.matches(a.sha256)) error(ListeningIssueCode.BAD_MEDIA_FILE, "$ap.sha256")
                if (a.durationMs <= 0 || a.bytes <= 0) error(ListeningIssueCode.BAD_MEDIA_FILE, ap, "durationMs/bytes > 0")
            }
            val main = lesson.mainAudio
            if (main == null) {
                error(ListeningIssueCode.NO_MAIN_AUDIO, "$lp.audio")
            } else if (lesson.durationMs != main.durationMs) {
                warn(ListeningIssueCode.DURATION_MISMATCH, "$lp.durationMs", "${lesson.durationMs} ≠ ${main.durationMs}")
            }
            val imageIds = lesson.images.map { it.id }.toSet()
            lesson.images.forEachIndexed { ii, img ->
                if (!IMAGE_PATH.matches(img.path) || ".." in img.path) error(ListeningIssueCode.BAD_MEDIA_FILE, "$lp.images[$ii].path", img.path)
                if (!SHA256.matches(img.sha256)) error(ListeningIssueCode.BAD_MEDIA_FILE, "$lp.images[$ii].sha256")
                text(img.altVi, "$lp.images[$ii].altVi")
            }
            fun range(r: AudioRange?, path: String) {
                if (r == null) return
                val audio = audioById[r.audioId]
                if (audio == null) error(ListeningIssueCode.UNKNOWN_AUDIO, path, r.audioId)
                else if (r.startMs < 0 || r.endMs <= r.startMs || r.endMs > audio.durationMs) {
                    error(ListeningIssueCode.AUDIO_RANGE_OUT_OF_BOUNDS, path, "${r.startMs}..${r.endMs} / ${audio.durationMs}")
                }
            }

            // Script
            val speakerIds = lesson.speakers.map { it.id }.toSet()
            if (speakerIds.size != lesson.speakers.size) error(ListeningIssueCode.DUPLICATE_ID, "$lp.speakers")
            if (lesson.utterances.isEmpty()) error(ListeningIssueCode.NO_UTTERANCE, "$lp.utterances")
            lesson.utterances.forEachIndexed { ui, u ->
                val up = "$lp.utterances[$ui]"
                if (u.speakerId != null && u.speakerId !in speakerIds) error(ListeningIssueCode.UNKNOWN_SPEAKER, "$up.speakerId", u.speakerId)
                text(u.text, "$up.text"); text(u.reading, "$up.reading"); text(u.translationVi, "$up.translationVi")
                range(u.audio, "$up.audio")
                u.chunks.forEachIndexed { ci, c ->
                    text(c.text, "$up.chunks[$ci].text")
                    range(c.audio, "$up.chunks[$ci].audio")
                }
            }

            // Questions
            when (lesson.practice) {
                null -> if (lesson.questions.isEmpty()) error(ListeningIssueCode.NO_QUESTION, "$lp.questions")
                ListeningPracticeKind.CHUNK_LISTENING -> if (lesson.questions.isNotEmpty() || lesson.chunkDrills.isEmpty()) error(ListeningIssueCode.BAD_PRACTICE_LESSON, "$lp.practice", "CHUNK_LISTENING: drills, no question")
                ListeningPracticeKind.DICTATION -> if (lesson.questions.isNotEmpty() || lesson.dictations.isEmpty()) error(ListeningIssueCode.BAD_PRACTICE_LESSON, "$lp.practice", "DICTATION: dictation items, no question")
            }
            lesson.questions.forEachIndexed { qi, q ->
                val qp = "$lp.questions[$qi]"
                if (!ID.matches(q.id)) error(ListeningIssueCode.INVALID_ID, "$qp.id", q.id)
                if (!questionIds.add(q.id)) error(ListeningIssueCode.DUPLICATE_ID, "$qp.id", q.id)
                installed.questionOwners[q.id]?.takeIf { it != info.id }?.let { error(ListeningIssueCode.ID_OF_ANOTHER_PACK, "$qp.id", "${q.id} ∈ $it") }
                text(q.prompt, "$qp.prompt"); text(q.explanationVi, "$qp.explanationVi")
                range(q.promptAudio, "$qp.promptAudio")
                if (q.options.size != lesson.questionType.optionCount) {
                    error(ListeningIssueCode.WRONG_OPTION_COUNT, "$qp.options", "${lesson.questionType}: ${lesson.questionType.optionCount}, got ${q.options.size}")
                }
                val optionIds = q.options.map { it.id }
                if (optionIds.toSet().size != optionIds.size) error(ListeningIssueCode.DUPLICATE_OPTION_ID, "$qp.options")
                if (q.correctOptionId !in optionIds) error(ListeningIssueCode.ANSWER_NOT_AN_OPTION, "$qp.correctOptionId", q.correctOptionId)
                q.options.forEachIndexed { oi, o ->
                    val op = "$qp.options[$oi]"
                    if (!OPTION_ID.matches(o.id)) error(ListeningIssueCode.INVALID_ID, "$op.id", o.id)
                    text(o.text, "$op.text")
                    range(o.audio, "$op.audio")
                    if (lesson.optionPresentation == OptionPresentation.SPOKEN && o.audio == null) {
                        error(ListeningIssueCode.SPOKEN_OPTION_WITHOUT_AUDIO, "$op.audio")
                    }
                    if (o.imageId != null && o.imageId !in imageIds) error(ListeningIssueCode.UNKNOWN_IMAGE, "$op.imageId", o.imageId)
                }
                q.evidenceUtterances.forEach { e ->
                    if (e !in lesson.utterances.indices) error(ListeningIssueCode.EVIDENCE_OUT_OF_RANGE, "$qp.evidenceUtterances", e.toString())
                }
            }

            // Chunk Listening drills
            val drillIds = mutableSetOf<String>()
            lesson.chunkDrills.forEachIndexed { di, d ->
                val dp = "$lp.chunkDrills[$di]"
                if (!SHORT_ID.matches(d.id)) error(ListeningIssueCode.INVALID_ID, "$dp.id", d.id)
                if (!drillIds.add(d.id)) error(ListeningIssueCode.DUPLICATE_ID, "$dp.id", d.id)
                val u = lesson.utterances.getOrNull(d.utteranceIndex)
                if (u == null) {
                    error(ListeningIssueCode.DRILL_UTTERANCE_OUT_OF_RANGE, "$dp.utteranceIndex", d.utteranceIndex.toString())
                } else {
                    if (u.chunks.size < 2) error(ListeningIssueCode.DRILL_TOO_FEW_CHUNKS, "$dp.utteranceIndex", "${u.chunks.size}")
                    if (u.audio == null || u.chunks.any { it.audio == null }) error(ListeningIssueCode.DRILL_CHUNK_WITHOUT_AUDIO, "$dp.utteranceIndex")
                    d.groups.forEachIndexed { gi, g ->
                        if (g.isEmpty() || g.first < 0 || g.last >= u.chunks.size || g.last <= g.first) error(ListeningIssueCode.DRILL_BAD_GROUP, "$dp.groups[$gi]")
                    }
                    d.relations.forEachIndexed { ri, r ->
                        if (r.fromChunk !in u.chunks.indices || r.toChunk !in u.chunks.indices || r.fromChunk == r.toChunk) error(ListeningIssueCode.DRILL_BAD_RELATION, "$dp.relations[$ri]")
                        text(r.explanationVi, "$dp.relations[$ri].explanationVi")
                    }
                }
                fun drillQuestion(q: DrillQuestion, qp: String) {
                    text(q.prompt, "$qp.prompt"); text(q.explanationVi, "$qp.explanationVi")
                    val ids = q.options.map { it.id }
                    if (ids.toSet().size != ids.size) error(ListeningIssueCode.DUPLICATE_OPTION_ID, "$qp.options")
                    if (q.correctOptionId !in ids) error(ListeningIssueCode.ANSWER_NOT_AN_OPTION, "$qp.correctOptionId", q.correctOptionId)
                    q.options.forEachIndexed { oi, o -> if (!OPTION_ID.matches(o.id)) error(ListeningIssueCode.INVALID_ID, "$qp.options[$oi].id", o.id); text(o.text, "$qp.options[$oi].text") }
                }
                d.check?.let { drillQuestion(it, "$dp.check") }
                d.transfer?.let { t ->
                    val target = if (t.lessonId == null) lesson else draft.lessons.firstOrNull { it.id == t.lessonId }
                    val tu = target?.utterances?.getOrNull(t.utteranceIndex)
                    when {
                        tu == null -> error(ListeningIssueCode.DRILL_UNKNOWN_TRANSFER, "$dp.transfer", "${t.lessonId ?: lesson.id}#${t.utteranceIndex}")
                        tu.audio == null -> error(ListeningIssueCode.DRILL_UNKNOWN_TRANSFER, "$dp.transfer.utteranceIndex", "no audio")
                        target.id == lesson.id && t.utteranceIndex == d.utteranceIndex || tu.text == u?.text ->
                            error(ListeningIssueCode.DRILL_TRANSFER_SAME_SENTENCE, "$dp.transfer")
                    }
                    text(t.structureVi, "$dp.transfer.structureVi")
                    drillQuestion(t.question, "$dp.transfer.question")
                }
            }

            // Dictation items
            val dictationIds = mutableSetOf<String>()
            lesson.dictations.forEachIndexed { di, d ->
                val dp = "$lp.dictations[$di]"
                if (!SHORT_ID.matches(d.id)) error(ListeningIssueCode.INVALID_ID, "$dp.id", d.id)
                if (!dictationIds.add(d.id)) error(ListeningIssueCode.DUPLICATE_ID, "$dp.id", d.id)
                val u = lesson.utterances.getOrNull(d.utteranceIndex)
                if (u == null) {
                    error(ListeningIssueCode.DICTATION_UTTERANCE_OUT_OF_RANGE, "$dp.utteranceIndex", d.utteranceIndex.toString())
                } else {
                    if (u.audio == null) error(ListeningIssueCode.DICTATION_WITHOUT_AUDIO, "$dp.utteranceIndex")
                    // Words: in order in the line, not overlapping.
                    var cursor = 0
                    d.words.forEachIndexed { wi, w ->
                        val wp = "$dp.words[$wi]"
                        val at = if (w.text.isBlank()) -1 else u.text.indexOf(w.text, cursor)
                        if (at < 0) error(ListeningIssueCode.DICTATION_WORD_NOT_FOUND, "$wp.text", w.text) else cursor = at + w.text.length
                        val reading = w.reading
                        if (reading != null && (reading.isBlank() || !reading.all { c -> c in '\u3041'..'\u3096' || c in '\u30A1'..'\u30FA' || c == 'ー' })) {
                            error(ListeningIssueCode.DICTATION_BAD_READING, "$wp.reading", reading)
                        }
                        val writings = listOfNotNull(w.text, reading) + w.variants
                        if (w.variants.any { it.isBlank() } || w.homophones.any { it.isBlank() || it in writings } || writings.size != writings.toSet().size) {
                            error(ListeningIssueCode.DICTATION_BAD_WORD, wp, w.text)
                        }
                    }
                }
                text(d.focusVi, "$dp.focusVi")
                d.similarId?.let { sid ->
                    val target = if (d.similarLessonId == null) lesson else draft.lessons.firstOrNull { it.id == d.similarLessonId }
                    val other = target?.dictations?.firstOrNull { it.id == sid }
                    when {
                        target == null || other == null -> error(ListeningIssueCode.DICTATION_UNKNOWN_SIMILAR, "$dp.similarId", "${d.similarLessonId ?: lesson.id}/$sid")
                        target.id == lesson.id && other.utteranceIndex == d.utteranceIndex || target.utterances.getOrNull(other.utteranceIndex)?.text == u?.text ->
                            error(ListeningIssueCode.DICTATION_SIMILAR_SAME_LINE, "$dp.similarId", sid)
                    }
                }
            }

            // Tags
            if (lesson.skillTags.isEmpty()) error(ListeningIssueCode.NO_SKILL_TAG, "$lp.tags.skills")
            if (lesson.responseFunctions.isNotEmpty() && lesson.questionType != ListeningQuestionType.QUICK_RESPONSE) {
                error(ListeningIssueCode.RESPONSE_FUNCTIONS_ON_OTHER_TYPE, "$lp.tags.functions", lesson.questionType.name)
            }
            (lesson.grammarTags.map { "grammar" to it } + lesson.vocabularyTags.map { "vocabulary" to it }).forEach { (kind, tag) ->
                if (tag.isBlank() || tag.length > 80 || '\u001F' in tag) error(ListeningIssueCode.INVALID_TAG, "$lp.tags.$kind", tag)
            }

            // Review (D6)
            if (policy.requireApproved) {
                if (lesson.reviewStatus != ContentReviewStatus.APPROVED) error(ListeningIssueCode.NOT_APPROVED, "$lp.review.status", lesson.reviewStatus.name)
                else if (lesson.approval == null || lesson.approval.reviewedBy.isBlank()) error(ListeningIssueCode.MISSING_APPROVAL, "$lp.review")
            } else if (lesson.reviewStatus == ContentReviewStatus.APPROVED && lesson.approval == null) {
                error(ListeningIssueCode.MISSING_APPROVAL, "$lp.review")
            }

            // Against the version being replaced
            installed.sameIdLessons[lesson.id]?.let { (revision, hash) ->
                if (hash != lesson.contentHash && lesson.revision <= revision) {
                    warn(ListeningIssueCode.REVISION_NOT_INCREMENTED, "$lp.revision", "${lesson.id}: $revision → ${lesson.revision}")
                }
            }
        }
        (installed.sameIdLessons.keys - lessonIds).sorted().forEach { warn(ListeningIssueCode.LESSON_REMOVED, "lessons", it) }
        return out
    }
}
