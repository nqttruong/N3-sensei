package com.n3sensei.app.data.importing

import com.n3sensei.app.domain.listening.DictationWord
import com.n3sensei.app.domain.listening.ListeningDictation
import com.n3sensei.app.domain.listening.AudioRange
import com.n3sensei.app.domain.listening.AudioRole
import com.n3sensei.app.domain.listening.ChunkRelation
import com.n3sensei.app.domain.listening.ChunkTransfer
import com.n3sensei.app.domain.listening.ClauseRelation
import com.n3sensei.app.domain.listening.DrillOption
import com.n3sensei.app.domain.listening.DrillQuestion
import com.n3sensei.app.domain.listening.ListeningChunkDrill
import com.n3sensei.app.domain.listening.ContentApproval
import com.n3sensei.app.domain.listening.ContentReviewStatus
import com.n3sensei.app.domain.listening.ListeningAudio
import com.n3sensei.app.domain.listening.ListeningChunk
import com.n3sensei.app.domain.listening.ListeningContentHash
import com.n3sensei.app.domain.listening.ListeningImage
import com.n3sensei.app.domain.listening.ListeningLesson
import com.n3sensei.app.domain.listening.ListeningOption
import com.n3sensei.app.domain.listening.ListeningPackInfo
import com.n3sensei.app.domain.listening.ListeningQuestion
import com.n3sensei.app.domain.listening.ListeningPracticeKind
import com.n3sensei.app.domain.listening.ListeningQuestionType
import com.n3sensei.app.domain.listening.ListeningResponseFunction
import com.n3sensei.app.domain.listening.ListeningSkill
import com.n3sensei.app.domain.listening.ListeningSpeaker
import com.n3sensei.app.domain.listening.ListeningUtterance
import com.n3sensei.app.domain.listening.OptionPresentation
import com.n3sensei.app.domain.listening.SpeakerGender
import com.n3sensei.app.domain.listening.validation.ListeningIssue
import com.n3sensei.app.domain.listening.validation.ListeningIssueCode
import com.n3sensei.app.domain.listening.validation.ListeningPackDraft
import com.n3sensei.app.domain.listening.validation.ListeningSeverity
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull

/**
 * pack.json → [ListeningPackDraft], format `n3sensei-listening-pack`, formatVersion 1
 * (docs/listening/listening-pack.schema.json, shared with the Python pipeline in
 * tools/content/listening/).
 *
 * Decoding is strict: an unknown field, a missing required field, a wrong type or an unknown enum
 * value is a SCHEMA_VIOLATION, as `additionalProperties: false` and the enums of the schema. The
 * cross-field rules are [com.n3sensei.app.domain.listening.validation.ListeningPackValidator]'s.
 * The DTO field names below ARE the format: change them only with the schema and a new formatVersion.
 */
object ListeningPackParser {

    const val FORMAT = "n3sensei-listening-pack"
    const val FORMAT_VERSION = 1

    data class Parsed(val draft: ListeningPackDraft?, val issues: List<ListeningIssue>)

    private val json = Json { ignoreUnknownKeys = false; explicitNulls = false }

    fun parse(text: String): Parsed {
        fun fail(code: ListeningIssueCode, path: String, detail: String?) = Parsed(null, listOf(ListeningIssue(code, ListeningSeverity.ERROR, path, detail?.take(300))))
        val root = try {
            json.parseToJsonElement(text)
        } catch (e: SerializationException) {
            return fail(ListeningIssueCode.INVALID_JSON, "", e.message)
        } catch (e: IllegalArgumentException) {
            return fail(ListeningIssueCode.INVALID_JSON, "", e.message)
        }
        if (root !is JsonObject) return fail(ListeningIssueCode.SCHEMA_VIOLATION, "", "root must be an object")
        val format = (root["format"] as? JsonPrimitive)?.takeIf { it.isString }?.content
        val version = (root["formatVersion"] as? JsonPrimitive)?.takeIf { !it.isString }?.intOrNull
        if (format != FORMAT) return fail(ListeningIssueCode.UNSUPPORTED_FORMAT, "format", format)
        if (version != FORMAT_VERSION) return fail(ListeningIssueCode.UNSUPPORTED_FORMAT, "formatVersion", version?.toString())
        val dto = try {
            json.decodeFromJsonElement(PackFileJson.serializer(), root)
        } catch (e: SerializationException) {
            return fail(ListeningIssueCode.SCHEMA_VIOLATION, "", e.message)
        } catch (e: IllegalArgumentException) {
            return fail(ListeningIssueCode.SCHEMA_VIOLATION, "", e.message)
        }
        // A JLPT lesson has a question type and an option presentation; a practice lesson has neither (schema if/then/else).
        dto.lessons.forEachIndexed { i, l ->
            val jlpt = l.questionType != null && l.optionPresentation != null
            val practice = l.practice != null && l.questionType == null && l.optionPresentation == null
            if (!jlpt && !practice) {
                return fail(ListeningIssueCode.SCHEMA_VIOLATION, "lessons[$i]", "a lesson has questionType and optionPresentation, or is a practice lesson without them")
            }
        }
        return Parsed(toDraft(dto), emptyList())
    }

    private fun toDraft(dto: PackFileJson): ListeningPackDraft {
        val info = ListeningPackInfo(
            id = dto.pack.id, title = dto.pack.title, jlptLevel = dto.pack.jlptLevel, contentVersion = dto.pack.contentVersion,
            formatVersion = dto.formatVersion, license = dto.pack.license.text, licenseVerified = dto.pack.license.verified,
            aiGenerated = dto.pack.aiGenerated, generatorJson = dto.pack.generator.toString(),
        )
        val lessons = dto.lessons.mapIndexed { index, l ->
            val lesson = ListeningLesson(
                id = l.id, packId = info.id, revision = l.revision,
                questionType = l.questionType ?: ListeningPracticeKind.STORED_TYPE, jlptLevel = l.jlptLevel,
                difficulty = l.difficulty, topic = l.topic, title = l.title, situationVi = l.situationVi,
                optionPresentation = l.optionPresentation ?: ListeningPracticeKind.STORED_PRESENTATION, durationMs = l.durationMs,
                speakers = l.speakers.map { ListeningSpeaker(it.id, it.label, it.gender, it.voice) },
                audio = l.audio.map { ListeningAudio(it.id, it.role, it.path, it.durationMs, it.bytes, it.sha256) },
                images = l.images.map { ListeningImage(it.id, it.path, it.sha256, it.altVi) },
                utterances = l.utterances.mapIndexed { ui, u ->
                    ListeningUtterance(
                        ui, u.speakerId, u.text, u.furigana, u.reading, u.translationVi, u.audio?.toDomain(),
                        u.chunks.mapIndexed { ci, c -> ListeningChunk(ci, c.text, c.reading, c.meaningVi, c.audio?.toDomain()) },
                    )
                },
                questions = l.questions.map { q ->
                    ListeningQuestion(
                        id = q.id, prompt = q.prompt, promptTranslationVi = q.promptTranslationVi, promptAudio = q.promptAudio?.toDomain(),
                        options = q.options.map { o -> ListeningOption(o.id, o.text, o.translationVi, o.audio?.toDomain(), o.imageId, o.feedbackVi) },
                        correctOptionId = q.correctOptionId, explanationVi = q.explanationVi,
                        evidenceUtterances = q.evidenceUtterances, skillTags = q.skillTags.toSet(),
                    )
                },
                chunkDrills = l.chunkDrills.map { it.toDomain() },
                dictations = l.dictations.map { d ->
                    ListeningDictation(d.id, d.utteranceIndex, d.words.map { DictationWord(it.text, it.reading, it.variants, it.homophones) }, d.similarId, d.similarLessonId, d.focusVi)
                },
                grammarTags = l.tags.grammar.toSet(),
                vocabularyTags = l.tags.vocabulary.toSet(),
                skillTags = l.tags.skills.toSet(),
                responseFunctions = l.tags.functions.toSet(),
                reviewStatus = l.review.status,
                approval = l.review.reviewedBy?.let { ContentApproval(it, l.review.approvedAt.orEmpty()) },
                contentHash = "",
                sortOrder = index,
                practice = l.practice,
            )
            lesson.copy(contentHash = ListeningContentHash.of(lesson))
        }
        return ListeningPackDraft(info, lessons)
    }

    private fun RangeJson.toDomain() = AudioRange(audioId, startMs, endMs)

    private fun DrillQuestionJson.toDomain() = DrillQuestion(id, prompt, promptTranslationVi, options.map { DrillOption(it.id, it.text, it.translationVi) }, correctOptionId, explanationVi)

    private fun ChunkDrillJson.toDomain() = ListeningChunkDrill(
        id = id, utteranceIndex = utteranceIndex,
        // A malformed pair is kept as an empty range: the validator reports it.
        groups = groups.map { if (it.size == 2) it[0]..it[1] else IntRange.EMPTY },
        relations = relations.map { ChunkRelation(it.fromChunk, it.toChunk, it.kind, it.explanationVi) },
        check = check?.toDomain(),
        transfer = transfer?.let { ChunkTransfer(it.lessonId, it.utteranceIndex, it.structureVi, it.question.toDomain()) },
    )

    // ---- Format DTOs (docs/listening/listening-pack.schema.json) ----

    @Serializable
    private data class PackFileJson(
        @SerialName("\$schema") val schema: String? = null,
        val format: String,
        val formatVersion: Int,
        val pack: PackJson,
        val lessons: List<LessonJson>,
    )

    @Serializable
    private data class PackJson(
        val id: String,
        val title: String,
        val description: String? = null,
        val jlptLevel: String,
        val contentVersion: Int,
        val license: LicenseJson,
        val aiGenerated: Boolean,
        val generator: JsonObject = JsonObject(emptyMap()),
    )

    @Serializable
    private data class LicenseJson(val text: String, val verified: Boolean)

    @Serializable
    private data class LessonJson(
        val id: String,
        val revision: Int,
        val questionType: ListeningQuestionType? = null,
        val practice: ListeningPracticeKind? = null,
        val jlptLevel: String,
        val difficulty: Int,
        val topic: String,
        val title: String,
        val situationVi: String? = null,
        val optionPresentation: OptionPresentation? = null,
        val durationMs: Long,
        val speakers: List<SpeakerJson>,
        val audio: List<AudioJson>,
        val images: List<ImageJson> = emptyList(),
        val utterances: List<UtteranceJson>,
        val questions: List<QuestionJson>,
        val chunkDrills: List<ChunkDrillJson> = emptyList(),
        val dictations: List<DictationJson> = emptyList(),
        val tags: TagsJson,
        val review: ReviewJson,
    )

    @Serializable
    private data class SpeakerJson(val id: String, val label: String, val gender: SpeakerGender? = null, val voice: String? = null)

    @Serializable
    private data class AudioJson(val id: String, val role: AudioRole, val path: String, val durationMs: Long, val bytes: Long, val sha256: String)

    @Serializable
    private data class ImageJson(val id: String, val path: String, val sha256: String, val altVi: String)

    @Serializable
    private data class RangeJson(val audioId: String, val startMs: Long, val endMs: Long)

    @Serializable
    private data class ChunkJson(val text: String, val reading: String? = null, val meaningVi: String? = null, val audio: RangeJson? = null)

    @Serializable
    private data class UtteranceJson(
        val speakerId: String? = null,
        val text: String,
        val furigana: String? = null,
        val reading: String? = null,
        val translationVi: String? = null,
        val audio: RangeJson? = null,
        val chunks: List<ChunkJson> = emptyList(),
    )

    @Serializable
    private data class OptionJson(
        val id: String,
        val text: String,
        val translationVi: String? = null,
        val audio: RangeJson? = null,
        val imageId: String? = null,
        val feedbackVi: String? = null,
    )

    @Serializable
    private data class QuestionJson(
        val id: String,
        val prompt: String? = null,
        val promptTranslationVi: String? = null,
        val promptAudio: RangeJson? = null,
        val options: List<OptionJson>,
        val correctOptionId: String,
        val explanationVi: String,
        val evidenceUtterances: List<Int> = emptyList(),
        val skillTags: List<ListeningSkill> = emptyList(),
    )

    @Serializable
    private data class DrillOptionJson(val id: String, val text: String, val translationVi: String? = null)

    @Serializable
    private data class DrillQuestionJson(
        val id: String,
        val prompt: String,
        val promptTranslationVi: String? = null,
        val options: List<DrillOptionJson>,
        val correctOptionId: String,
        val explanationVi: String,
    )

    @Serializable
    private data class RelationJson(val fromChunk: Int, val toChunk: Int, val kind: ClauseRelation, val explanationVi: String)

    @Serializable
    private data class TransferJson(val lessonId: String? = null, val utteranceIndex: Int, val structureVi: String? = null, val question: DrillQuestionJson)

    @Serializable
    private data class ChunkDrillJson(
        val id: String,
        val utteranceIndex: Int,
        val groups: List<List<Int>> = emptyList(),
        val relations: List<RelationJson> = emptyList(),
        val check: DrillQuestionJson? = null,
        val transfer: TransferJson? = null,
    )

    @Serializable
    private data class DictationWordJson(val text: String, val reading: String? = null, val variants: List<String> = emptyList(), val homophones: List<String> = emptyList())

    @Serializable
    private data class DictationJson(
        val id: String,
        val utteranceIndex: Int,
        val words: List<DictationWordJson> = emptyList(),
        val similarId: String? = null,
        val similarLessonId: String? = null,
        val focusVi: String? = null,
    )

    @Serializable
    private data class TagsJson(
        val grammar: List<String> = emptyList(),
        val vocabulary: List<String> = emptyList(),
        val skills: List<ListeningSkill>,
        val functions: List<ListeningResponseFunction> = emptyList(),
    )

    @Serializable
    private data class ReviewJson(val status: ContentReviewStatus, val reviewedBy: String? = null, val approvedAt: String? = null)
}
