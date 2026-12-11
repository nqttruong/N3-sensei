package com.n3sensei.app.data.repository

import com.n3sensei.app.data.local.dao.ListeningLessonSummaryRow
import com.n3sensei.app.data.local.dao.ListeningPackRow
import com.n3sensei.app.data.local.dao.ListeningPackRows
import com.n3sensei.app.data.local.entity.ListeningAttemptEntity
import com.n3sensei.app.data.local.entity.ListeningAudioEntity
import com.n3sensei.app.data.local.entity.ListeningLessonEntity
import com.n3sensei.app.data.local.entity.ListeningLessonStateEntity
import com.n3sensei.app.data.local.entity.ListeningLessonTagEntity
import com.n3sensei.app.data.local.entity.ListeningOptionEntity
import com.n3sensei.app.data.local.entity.ListeningPackEntity
import com.n3sensei.app.data.local.entity.ListeningQuestionEntity
import com.n3sensei.app.data.local.entity.ListeningSessionEntity
import com.n3sensei.app.data.local.entity.ListeningSessionSlotEntity
import com.n3sensei.app.data.local.entity.ListeningSkillStateEntity
import com.n3sensei.app.data.local.entity.ListeningTagKind
import com.n3sensei.app.data.local.entity.ListeningUtteranceEntity
import com.n3sensei.app.domain.listening.AudioRange
import com.n3sensei.app.domain.listening.ContentApproval
import com.n3sensei.app.domain.listening.ListeningAnswer
import com.n3sensei.app.domain.listening.ListeningAssistance
import com.n3sensei.app.domain.listening.ListeningAttempt
import com.n3sensei.app.domain.listening.ListeningAudio
import com.n3sensei.app.domain.listening.ListeningChunk
import com.n3sensei.app.domain.listening.ListeningContentPack
import com.n3sensei.app.domain.listening.ListeningImage
import com.n3sensei.app.domain.listening.ListeningLesson
import com.n3sensei.app.domain.listening.ListeningLessonState
import com.n3sensei.app.domain.listening.ListeningLessonSummary
import com.n3sensei.app.domain.listening.ListeningOption
import com.n3sensei.app.domain.listening.ListeningPackInfo
import com.n3sensei.app.domain.listening.ListeningQuestion
import com.n3sensei.app.domain.listening.ListeningSession
import com.n3sensei.app.domain.listening.ListeningSessionSlot
import com.n3sensei.app.domain.listening.ListeningSkill
import com.n3sensei.app.domain.listening.ListeningSkillEstimate
import com.n3sensei.app.domain.listening.ListeningSpeaker
import com.n3sensei.app.domain.listening.ListeningUtterance
import com.n3sensei.app.domain.listening.PackStorage
import com.n3sensei.app.domain.listening.SpeakerGender
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import java.time.Instant

// Room entities ↔ Listening domain models. Entities never leave the data layer. Display-only
// structures are stored as JSON with the private DTOs below: their field names are a storage
// format, never rename them without a migration.

internal object ListeningMappers {

    private val json = Json { ignoreUnknownKeys = true; explicitNulls = false }

    @Serializable private data class SpeakerJson(val id: String, val label: String, val gender: String? = null, val voice: String? = null)
    @Serializable private data class ImageJson(val id: String, val path: String, val sha256: String, val altVi: String)
    @Serializable private data class RangeJson(val audioId: String, val startMs: Long, val endMs: Long)
    @Serializable private data class ChunkJson(val text: String, val reading: String? = null, val meaningVi: String? = null, val audio: RangeJson? = null)

    private val optionsSerializer = MapSerializer(String.serializer(), String.serializer())

    // ---- Content: domain → rows ----

    fun packRows(info: ListeningPackInfo, lessons: List<ListeningLesson>, storage: PackStorage, rootPath: String, contentSha256: String, installedAt: Instant): ListeningPackRows {
        val pack = ListeningPackEntity(
            id = info.id, title = info.title, jlptLevel = info.jlptLevel, contentVersion = info.contentVersion, formatVersion = info.formatVersion,
            storage = storage, rootPath = rootPath, contentSha256 = contentSha256, licenseText = info.license, licenseVerified = info.licenseVerified,
            aiGenerated = info.aiGenerated, generatorJson = info.generatorJson, installedAt = installedAt.toEpochMilli(),
        )
        return ListeningPackRows(
            pack = pack,
            lessons = lessons.map(::lessonEntity),
            audio = lessons.flatMap { l -> l.audio.mapIndexed { i, a -> ListeningAudioEntity(l.id, a.id, i, a.role, a.path, a.durationMs, a.bytes, a.sha256) } },
            utterances = lessons.flatMap { l ->
                l.utterances.map { u ->
                    ListeningUtteranceEntity(
                        l.id, u.index, u.speakerId, u.text, u.furigana, u.reading, u.translationVi,
                        u.audio?.audioId, u.audio?.startMs, u.audio?.endMs, encodeChunks(u.chunks),
                    )
                }
            },
            questions = lessons.flatMap { l -> l.questions.mapIndexed { i, q -> questionEntity(l.id, i, q) } },
            options = lessons.flatMap { l ->
                l.questions.flatMap { q ->
                    q.options.mapIndexed { i, o ->
                        ListeningOptionEntity(q.id, o.id, i, o.text, o.translationVi, o.audio?.audioId, o.audio?.startMs, o.audio?.endMs, o.imageId, o.feedbackVi)
                    }
                }
            },
            tags = lessons.flatMap { l ->
                l.grammarTags.map { ListeningLessonTagEntity(l.id, ListeningTagKind.GRAMMAR, it) } +
                    l.vocabularyTags.map { ListeningLessonTagEntity(l.id, ListeningTagKind.VOCABULARY, it) } +
                    l.skillTags.map { ListeningLessonTagEntity(l.id, ListeningTagKind.SKILL, it.name) }
            },
        )
    }

    private fun lessonEntity(l: ListeningLesson) = ListeningLessonEntity(
        id = l.id, packId = l.packId, revision = l.revision, questionType = l.questionType, jlptLevel = l.jlptLevel, difficulty = l.difficulty,
        topic = l.topic, title = l.title, situationVi = l.situationVi, optionPresentation = l.optionPresentation, durationMs = l.durationMs,
        speakersJson = json.encodeToString(ListSerializer(SpeakerJson.serializer()), l.speakers.map { SpeakerJson(it.id, it.label, it.gender?.name, it.voice) }),
        imagesJson = json.encodeToString(ListSerializer(ImageJson.serializer()), l.images.map { ImageJson(it.id, it.path, it.sha256, it.altVi) }),
        reviewStatus = l.reviewStatus, reviewedBy = l.approval?.reviewedBy, approvedAt = l.approval?.approvedAt,
        contentHash = l.contentHash, sortOrder = l.sortOrder,
    )

    private fun questionEntity(lessonId: String, sortOrder: Int, q: ListeningQuestion) = ListeningQuestionEntity(
        id = q.id, lessonId = lessonId, sortOrder = sortOrder, prompt = q.prompt, promptTranslationVi = q.promptTranslationVi,
        promptAudioId = q.promptAudio?.audioId, promptStartMs = q.promptAudio?.startMs, promptEndMs = q.promptAudio?.endMs,
        correctOptionId = q.correctOptionId, explanationVi = q.explanationVi,
        evidence = q.evidenceUtterances.joinToString(","),
        skillTags = q.skillTags.map { it.name }.sorted().joinToString(","),
    )

    private fun encodeChunks(chunks: List<ListeningChunk>): String = json.encodeToString(
        ListSerializer(ChunkJson.serializer()),
        chunks.map { c -> ChunkJson(c.text, c.reading, c.meaningVi, c.audio?.let { RangeJson(it.audioId, it.startMs, it.endMs) }) },
    )

    // ---- Content: rows → domain ----

    fun pack(row: ListeningPackRow): ListeningContentPack = with(row.pack) {
        ListeningContentPack(
            info = ListeningPackInfo(id, title, jlptLevel, contentVersion, formatVersion, licenseText, licenseVerified, aiGenerated, generatorJson),
            storage = storage, rootPath = rootPath, contentSha256 = contentSha256, installedAtMillis = installedAt, lessonCount = row.lessonCount,
        )
    }

    fun summary(r: ListeningLessonSummaryRow) = ListeningLessonSummary(
        r.id, r.packId, r.revision, r.questionType, r.difficulty, r.topic, r.title, r.durationMs, r.questionCount, r.reviewStatus, r.contentHash,
    )

    private fun range(audioId: String?, start: Long?, end: Long?): AudioRange? =
        if (audioId != null && start != null && end != null) AudioRange(audioId, start, end) else null

    fun lesson(
        l: ListeningLessonEntity,
        audio: List<ListeningAudioEntity>,
        utterances: List<ListeningUtteranceEntity>,
        questions: List<ListeningQuestionEntity>,
        options: List<ListeningOptionEntity>,
        tags: List<ListeningLessonTagEntity>,
    ): ListeningLesson {
        val optionsByQuestion = options.groupBy { it.questionId }
        fun tagsOf(kind: ListeningTagKind) = tags.filter { it.kind == kind }.map { it.tag }
        return ListeningLesson(
            id = l.id, packId = l.packId, revision = l.revision, questionType = l.questionType, jlptLevel = l.jlptLevel,
            difficulty = l.difficulty, topic = l.topic, title = l.title, situationVi = l.situationVi,
            optionPresentation = l.optionPresentation, durationMs = l.durationMs,
            speakers = json.decodeFromString(ListSerializer(SpeakerJson.serializer()), l.speakersJson).map { s ->
                ListeningSpeaker(s.id, s.label, s.gender?.let { g -> SpeakerGender.entries.firstOrNull { it.name == g } }, s.voice)
            },
            audio = audio.sortedBy { it.sortOrder }.map { ListeningAudio(it.audioId, it.role, it.path, it.durationMs, it.bytes, it.sha256) },
            images = json.decodeFromString(ListSerializer(ImageJson.serializer()), l.imagesJson).map { ListeningImage(it.id, it.path, it.sha256, it.altVi) },
            utterances = utterances.sortedBy { it.idx }.map { u ->
                ListeningUtterance(
                    u.idx, u.speakerId, u.text, u.furigana, u.reading, u.translationVi, range(u.audioId, u.startMs, u.endMs),
                    json.decodeFromString(ListSerializer(ChunkJson.serializer()), u.chunksJson).mapIndexed { i, c ->
                        ListeningChunk(i, c.text, c.reading, c.meaningVi, c.audio?.let { AudioRange(it.audioId, it.startMs, it.endMs) })
                    },
                )
            },
            questions = questions.sortedBy { it.sortOrder }.map { q ->
                ListeningQuestion(
                    id = q.id, prompt = q.prompt, promptTranslationVi = q.promptTranslationVi,
                    promptAudio = range(q.promptAudioId, q.promptStartMs, q.promptEndMs),
                    options = optionsByQuestion[q.id].orEmpty().sortedBy { it.sortOrder }.map { o ->
                        ListeningOption(o.optionId, o.text, o.translationVi, range(o.audioId, o.startMs, o.endMs), o.imageId, o.feedbackVi)
                    },
                    correctOptionId = q.correctOptionId, explanationVi = q.explanationVi,
                    evidenceUtterances = q.evidence.split(',').filter { it.isNotEmpty() }.map { it.toInt() },
                    skillTags = skills(q.skillTags.split(',')),
                )
            },
            grammarTags = tagsOf(ListeningTagKind.GRAMMAR).toSet(),
            vocabularyTags = tagsOf(ListeningTagKind.VOCABULARY).toSet(),
            skillTags = skills(tagsOf(ListeningTagKind.SKILL)),
            reviewStatus = l.reviewStatus,
            approval = l.reviewedBy?.let { ContentApproval(it, l.approvedAt.orEmpty()) },
            contentHash = l.contentHash, sortOrder = l.sortOrder,
        )
    }

    /** Unknown names (an entry removed in a later app) are skipped, never a crash. */
    private fun skills(names: List<String>): Set<ListeningSkill> = names.mapNotNull { n -> ListeningSkill.entries.firstOrNull { it.name == n } }.toSet()

    // ---- Learner data ----

    fun attemptEntity(a: ListeningAnswer, attemptNumber: Int = 0) = ListeningAttemptEntity(
        requestId = a.requestId, sessionId = a.sessionId, slotPosition = a.slotPosition, lessonId = a.lessonId, questionId = a.questionId,
        utteranceIndex = a.utteranceIndex, lessonRevision = a.lessonRevision, contentHash = a.contentHash, questionType = a.questionType,
        mode = a.mode, attemptNumber = attemptNumber, selectedOptionId = a.selectedOptionId, typedText = a.typedText, correct = a.correct,
        score = a.score, listenCount = a.assistance.listenCount, playbackSpeed = a.assistance.playbackSpeed, responseTimeMs = a.responseTimeMs,
        transcriptShown = a.assistance.transcriptShown, hintsUsed = a.assistance.hintsUsed,
        startedAt = a.startedAt.toEpochMilli(), completedAt = a.completedAt.toEpochMilli(), activeMs = a.activeMs,
    )

    fun attempt(e: ListeningAttemptEntity) = ListeningAttempt(
        answer = ListeningAnswer(
            requestId = e.requestId, sessionId = e.sessionId, slotPosition = e.slotPosition, lessonId = e.lessonId, questionId = e.questionId,
            utteranceIndex = e.utteranceIndex, lessonRevision = e.lessonRevision, contentHash = e.contentHash, questionType = e.questionType,
            mode = e.mode, selectedOptionId = e.selectedOptionId, typedText = e.typedText, correct = e.correct, score = e.score,
            assistance = ListeningAssistance(e.listenCount, e.playbackSpeed, e.transcriptShown, e.hintsUsed),
            responseTimeMs = e.responseTimeMs, startedAt = Instant.ofEpochMilli(e.startedAt), completedAt = Instant.ofEpochMilli(e.completedAt),
            activeMs = e.activeMs,
        ),
        attemptNumber = e.attemptNumber,
    )

    fun sessionEntity(s: ListeningSession) = ListeningSessionEntity(
        id = s.id, mode = s.mode, questionType = s.questionType, status = s.status, startedAt = s.startedAt.toEpochMilli(),
        lastActivityAt = s.lastActivityAt.toEpochMilli(), completedAt = s.completedAt?.toEpochMilli(),
        optionsJson = json.encodeToString(optionsSerializer, s.options),
    )

    fun slotEntities(s: ListeningSession) = s.slots.map {
        ListeningSessionSlotEntity(s.id, it.position, it.lessonId, it.questionId, it.utteranceIndex, it.requestId, it.contentHash, it.state)
    }

    fun session(e: ListeningSessionEntity, slots: List<ListeningSessionSlotEntity>) = ListeningSession(
        id = e.id, mode = e.mode, questionType = e.questionType, status = e.status, startedAt = Instant.ofEpochMilli(e.startedAt),
        lastActivityAt = Instant.ofEpochMilli(e.lastActivityAt), completedAt = e.completedAt?.let(Instant::ofEpochMilli),
        options = json.decodeFromString(optionsSerializer, e.optionsJson),
        slots = slots.sortedBy { it.position }.map { ListeningSessionSlot(it.position, it.lessonId, it.questionId, it.utteranceIndex, it.requestId, it.contentHash, it.state) },
    )

    fun lessonStateEntity(s: ListeningLessonState) = ListeningLessonStateEntity(
        s.lessonId, s.mode, s.stepIndex, s.dueAt?.toEpochMilli(), s.lastScore, s.attempts, s.lapses, s.updatedAt.toEpochMilli(),
    )

    fun lessonState(e: ListeningLessonStateEntity) = ListeningLessonState(
        e.lessonId, e.mode, e.stepIndex, e.dueAt?.let(Instant::ofEpochMilli), e.lastScore, e.attempts, e.lapses, Instant.ofEpochMilli(e.updatedAt),
    )

    fun skillStateEntity(s: ListeningSkillEstimate, now: Instant) = ListeningSkillStateEntity(
        s.skill, s.rating, s.attempts, s.correct, (s.updatedAt ?: now).toEpochMilli(),
    )

    fun skillEstimate(e: ListeningSkillStateEntity) = ListeningSkillEstimate(e.skill, e.rating, e.attempts, e.correct, Instant.ofEpochMilli(e.updatedAt))
}
