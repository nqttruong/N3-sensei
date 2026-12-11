package com.n3sensei.app.data.importing

import com.n3sensei.app.domain.listening.AudioRange
import com.n3sensei.app.domain.listening.AudioRole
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
import com.n3sensei.app.domain.listening.ListeningQuestionType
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
                id = l.id, packId = info.id, revision = l.revision, questionType = l.questionType, jlptLevel = l.jlptLevel,
                difficulty = l.difficulty, topic = l.topic, title = l.title, situationVi = l.situationVi,
                optionPresentation = l.optionPresentation, durationMs = l.durationMs,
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
                grammarTags = l.tags.grammar.toSet(),
                vocabularyTags = l.tags.vocabulary.toSet(),
                skillTags = l.tags.skills.toSet(),
                reviewStatus = l.review.status,
                approval = l.review.reviewedBy?.let { ContentApproval(it, l.review.approvedAt.orEmpty()) },
                contentHash = "",
                sortOrder = index,
            )
            lesson.copy(contentHash = ListeningContentHash.of(lesson))
        }
        return ListeningPackDraft(info, lessons)
    }

    private fun RangeJson.toDomain() = AudioRange(audioId, startMs, endMs)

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
        val questionType: ListeningQuestionType,
        val jlptLevel: String,
        val difficulty: Int,
        val topic: String,
        val title: String,
        val situationVi: String? = null,
        val optionPresentation: OptionPresentation,
        val durationMs: Long,
        val speakers: List<SpeakerJson>,
        val audio: List<AudioJson>,
        val images: List<ImageJson> = emptyList(),
        val utterances: List<UtteranceJson>,
        val questions: List<QuestionJson>,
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
    private data class TagsJson(
        val grammar: List<String> = emptyList(),
        val vocabulary: List<String> = emptyList(),
        val skills: List<ListeningSkill>,
    )

    @Serializable
    private data class ReviewJson(val status: ContentReviewStatus, val reviewedBy: String? = null, val approvedAt: String? = null)
}
