package com.n3sensei.app.data.repository

import com.n3sensei.app.data.local.entity.ListeningDictationResultEntity
import com.n3sensei.app.domain.listening.dictation.DictationEvidence
import com.n3sensei.app.domain.listening.dictation.DictationErrorType
import com.n3sensei.app.domain.listening.dictation.DictationError
import com.n3sensei.app.domain.listening.dictation.DictationRecord
import com.n3sensei.app.domain.listening.DictationWord
import com.n3sensei.app.domain.listening.ListeningDictation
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
import com.n3sensei.app.data.local.entity.ListeningSkillHistoryEntity
import com.n3sensei.app.data.local.entity.ListeningSkillProfileEntity
import com.n3sensei.app.data.local.entity.ListeningSkillStateEntity
import com.n3sensei.app.data.local.entity.ListeningDailyPlanEntity
import com.n3sensei.app.data.local.entity.ListeningDiagnosisEntity
import com.n3sensei.app.domain.listening.ListeningQuestionType
import com.n3sensei.app.domain.listening.quick.QuickResponseMode
import com.n3sensei.app.domain.listening.recommend.ContentGap
import com.n3sensei.app.domain.listening.recommend.DailyListeningPlan
import com.n3sensei.app.domain.listening.recommend.GapKind
import com.n3sensei.app.domain.listening.recommend.PlanBlock
import com.n3sensei.app.domain.listening.recommend.PlanItem
import com.n3sensei.app.domain.listening.recommend.PracticeItem
import com.n3sensei.app.domain.listening.recommend.PracticeKind
import com.n3sensei.app.domain.listening.recommend.Reason
import com.n3sensei.app.domain.listening.recommend.ReasonCode
import java.time.LocalDate
import com.n3sensei.app.domain.listening.diagnosis.DiagnosisComparison
import com.n3sensei.app.domain.listening.diagnosis.DiagnosisConfidence
import com.n3sensei.app.domain.listening.diagnosis.DiagnosisReport
import com.n3sensei.app.domain.listening.diagnosis.DiagnosisStatus
import com.n3sensei.app.domain.listening.diagnosis.DiagnosticExercise
import com.n3sensei.app.domain.listening.diagnosis.EvidenceSummary
import com.n3sensei.app.domain.listening.diagnosis.ExerciseKind
import com.n3sensei.app.domain.listening.diagnosis.ListeningDiagnosis
import com.n3sensei.app.domain.listening.diagnosis.ListeningHypothesis
import com.n3sensei.app.domain.listening.diagnosis.SignalKind
import com.n3sensei.app.domain.listening.skill.SkillPoint
import com.n3sensei.app.domain.listening.skill.SkillProfile
import com.n3sensei.app.domain.listening.skill.SkillState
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
import com.n3sensei.app.domain.listening.ListeningResponseFunction
import com.n3sensei.app.domain.listening.ListeningSkill
import com.n3sensei.app.domain.listening.ListeningSkillEstimate
import com.n3sensei.app.domain.listening.ListeningSpeaker
import com.n3sensei.app.domain.listening.ListeningUtterance
import com.n3sensei.app.domain.listening.PackStorage
import com.n3sensei.app.domain.listening.ChunkRelation
import com.n3sensei.app.domain.listening.ChunkTransfer
import com.n3sensei.app.domain.listening.ClauseRelation
import com.n3sensei.app.domain.listening.DrillOption
import com.n3sensei.app.domain.listening.DrillQuestion
import com.n3sensei.app.domain.listening.ListeningChunkDrill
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

    @Serializable private data class DrillOptionJson(val id: String, val text: String, val translationVi: String? = null)
    @Serializable private data class DrillQuestionJson(val id: String, val prompt: String, val promptTranslationVi: String? = null, val options: List<DrillOptionJson>, val correctOptionId: String, val explanationVi: String)
    @Serializable private data class RelationJson(val fromChunk: Int, val toChunk: Int, val kind: String, val explanationVi: String)
    @Serializable private data class TransferJson(val lessonId: String? = null, val utteranceIndex: Int, val structureVi: String? = null, val question: DrillQuestionJson)
    @Serializable private data class ChunkDrillJson(
        val id: String,
        val utteranceIndex: Int,
        val groups: List<List<Int>> = emptyList(),
        val relations: List<RelationJson> = emptyList(),
        val check: DrillQuestionJson? = null,
        val transfer: TransferJson? = null,
    )

    private val drillsSerializer = ListSerializer(ChunkDrillJson.serializer())

    @Serializable private data class DictationWordJson(val text: String, val reading: String? = null, val variants: List<String> = emptyList(), val homophones: List<String> = emptyList())
    @Serializable private data class DictationJson(
        val id: String,
        val utteranceIndex: Int,
        val words: List<DictationWordJson> = emptyList(),
        val similarId: String? = null,
        val similarLessonId: String? = null,
        val focusVi: String? = null,
    )
    private val dictationsSerializer = ListSerializer(DictationJson.serializer())

    internal fun encodeDictations(items: List<ListeningDictation>): String = json.encodeToString(
        dictationsSerializer,
        items.map { d -> DictationJson(d.id, d.utteranceIndex, d.words.map { DictationWordJson(it.text, it.reading, it.variants, it.homophones) }, d.similarId, d.similarLessonId, d.focusVi) },
    )

    internal fun decodeDictations(text: String): List<ListeningDictation> = json.decodeFromString(dictationsSerializer, text).map { d ->
        ListeningDictation(d.id, d.utteranceIndex, d.words.map { DictationWord(it.text, it.reading, it.variants, it.homophones) }, d.similarId, d.similarLessonId, d.focusVi)
    }

    @Serializable private data class DictationErrorJson(
        val type: String, val evidence: String, val expected: String, val answer: String,
        val expectedStart: Int, val expectedEnd: Int, val answerStart: Int, val answerEnd: Int, val note: String? = null,
    )
    private val errorsSerializer = ListSerializer(DictationErrorJson.serializer())

    fun dictationEntity(r: DictationRecord) = ListeningDictationResultEntity(
        r.requestId, r.lessonId, r.itemId, r.expectedLength, r.accuracy, r.listeningAccuracy,
        json.encodeToString(errorsSerializer, r.errors.map { DictationErrorJson(it.type.name, it.evidence.name, it.expected, it.answer, it.expectedStart, it.expectedEnd, it.answerStart, it.answerEnd, it.note) }),
    )

    /** Unknown type / evidence names (from a later app) read as UNKNOWN / NO_EVIDENCE, never a crash. */
    fun dictationRecord(e: ListeningDictationResultEntity) = DictationRecord(
        e.requestId, e.lessonId, e.itemId, e.expectedLength, e.accuracy, e.listeningAccuracy,
        json.decodeFromString(errorsSerializer, e.errorsJson).map { x ->
            DictationError(
                DictationErrorType.entries.firstOrNull { it.name == x.type } ?: DictationErrorType.UNKNOWN,
                DictationEvidence.entries.firstOrNull { it.name == x.evidence } ?: DictationEvidence.NO_EVIDENCE,
                x.expected, x.answer, x.expectedStart, x.expectedEnd, x.answerStart, x.answerEnd, x.note,
            )
        },
    )

    private fun DrillQuestion.toJson() = DrillQuestionJson(id, prompt, promptTranslationVi, options.map { DrillOptionJson(it.id, it.text, it.translationVi) }, correctOptionId, explanationVi)
    private fun DrillQuestionJson.toDomain() = DrillQuestion(id, prompt, promptTranslationVi, options.map { DrillOption(it.id, it.text, it.translationVi) }, correctOptionId, explanationVi)

    internal fun encodeDrills(drills: List<ListeningChunkDrill>): String = json.encodeToString(
        drillsSerializer,
        drills.map { d ->
            ChunkDrillJson(
                d.id, d.utteranceIndex, d.groups.map { listOf(it.first, it.last) },
                d.relations.map { RelationJson(it.fromChunk, it.toChunk, it.kind.name, it.explanationVi) },
                d.check?.toJson(), d.transfer?.let { TransferJson(it.lessonId, it.utteranceIndex, it.structureVi, it.question.toJson()) },
            )
        },
    )

    /** Unknown relation names (an entry removed in a later app) read as OTHER, never a crash. */
    internal fun decodeDrills(text: String): List<ListeningChunkDrill> = json.decodeFromString(drillsSerializer, text).map { d ->
        ListeningChunkDrill(
            d.id, d.utteranceIndex, d.groups.filter { it.size == 2 }.map { it[0]..it[1] },
            d.relations.map { r -> ChunkRelation(r.fromChunk, r.toChunk, ClauseRelation.entries.firstOrNull { it.name == r.kind } ?: ClauseRelation.OTHER, r.explanationVi) },
            d.check?.toDomain(), d.transfer?.let { ChunkTransfer(it.lessonId, it.utteranceIndex, it.structureVi, it.question.toDomain()) },
        )
    }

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
                    l.skillTags.map { ListeningLessonTagEntity(l.id, ListeningTagKind.SKILL, it.name) } +
                    l.responseFunctions.map { ListeningLessonTagEntity(l.id, ListeningTagKind.FUNCTION, it.name) }
            },
        )
    }

    private fun lessonEntity(l: ListeningLesson) = ListeningLessonEntity(
        id = l.id, packId = l.packId, revision = l.revision, questionType = l.questionType, jlptLevel = l.jlptLevel, difficulty = l.difficulty,
        topic = l.topic, title = l.title, situationVi = l.situationVi, optionPresentation = l.optionPresentation, durationMs = l.durationMs,
        speakersJson = json.encodeToString(ListSerializer(SpeakerJson.serializer()), l.speakers.map { SpeakerJson(it.id, it.label, it.gender?.name, it.voice) }),
        imagesJson = json.encodeToString(ListSerializer(ImageJson.serializer()), l.images.map { ImageJson(it.id, it.path, it.sha256, it.altVi) }),
        reviewStatus = l.reviewStatus, reviewedBy = l.approval?.reviewedBy, approvedAt = l.approval?.approvedAt,
        contentHash = l.contentHash, sortOrder = l.sortOrder, chunkDrillsJson = encodeDrills(l.chunkDrills),
        dictationsJson = encodeDictations(l.dictations), practiceKind = l.practice,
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
        r.practiceKind,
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
            responseFunctions = tagsOf(ListeningTagKind.FUNCTION).mapNotNull { n -> ListeningResponseFunction.entries.firstOrNull { it.name == n } }.toSet(),
            reviewStatus = l.reviewStatus,
            approval = l.reviewedBy?.let { ContentApproval(it, l.approvedAt.orEmpty()) },
            contentHash = l.contentHash, sortOrder = l.sortOrder,
            chunkDrills = decodeDrills(l.chunkDrillsJson),
            dictations = decodeDictations(l.dictationsJson),
            practice = l.practiceKind,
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

    // ---- Daily plan ----

    @Serializable private data class ReasonJson(val code: String, val skill: String? = null, val hypothesis: String? = null, val number: Int? = null, val text: String? = null)
    @Serializable private data class PlanItemJson(
        val block: String, val kind: String, val lessonId: String? = null, val itemId: String? = null, val exam: Boolean = false,
        val quickMode: String? = null, val count: Int = 0, val minutes: Int, val reasons: List<ReasonJson>, val priority: Double? = null,
        val substitute: Boolean = false, val done: Boolean = false,
    )
    @Serializable private data class GapJson(
        val kind: String, val skill: String? = null, val hypothesis: String? = null, val practice: String? = null,
        val questionType: String? = null, val difficulty: Int? = null, val grammarTag: String? = null,
    )

    fun dailyPlanRow(p: DailyListeningPlan) = ListeningDailyPlanEntity(
        date = p.date.toString(), minutes = p.minutes, configVersion = p.configVersion, sourceAttempts = p.sourceAttempts, createdAt = p.createdAt.toEpochMilli(),
        itemsJson = json.encodeToString(ListSerializer(PlanItemJson.serializer()), p.items.map { i ->
            PlanItemJson(
                i.block.name, i.item.kind.name, i.item.lessonId, i.item.itemId, i.item.exam, i.item.quickMode?.name, i.item.count, i.minutes,
                i.reasons.map { ReasonJson(it.code.name, it.skill?.name, it.hypothesis?.name, it.number, it.text) }, i.priority, i.substitute, i.done,
            )
        }),
        gapsJson = json.encodeToString(ListSerializer(GapJson.serializer()), p.gaps.map { g ->
            GapJson(g.kind.name, g.skill?.name, g.hypothesis?.name, g.practice?.name, g.questionType?.name, g.difficulty, g.grammarTag)
        }),
    )

    /** Null when the row cannot be read back (another version): the plan is then made again. */
    fun dailyPlan(r: ListeningDailyPlanEntity): DailyListeningPlan? = runCatching {
        DailyListeningPlan(
            date = LocalDate.parse(r.date), minutes = r.minutes,
            items = json.decodeFromString(ListSerializer(PlanItemJson.serializer()), r.itemsJson).map { i ->
                PlanItem(
                    PlanBlock.valueOf(i.block),
                    PracticeItem(PracticeKind.valueOf(i.kind), i.lessonId, i.itemId, i.exam, i.quickMode?.let(QuickResponseMode::valueOf), i.count),
                    i.minutes,
                    i.reasons.map { Reason(ReasonCode.valueOf(it.code), it.skill?.let(ListeningSkill::valueOf), it.hypothesis?.let(ListeningHypothesis::valueOf), it.number, it.text) },
                    i.priority, i.substitute, i.done,
                )
            },
            gaps = json.decodeFromString(ListSerializer(GapJson.serializer()), r.gapsJson).map { g ->
                ContentGap(
                    GapKind.valueOf(g.kind), g.skill?.let(ListeningSkill::valueOf), g.hypothesis?.let(ListeningHypothesis::valueOf),
                    g.practice?.let(PracticeKind::valueOf), g.questionType?.let(ListeningQuestionType::valueOf), g.difficulty, g.grammarTag,
                )
            },
            configVersion = r.configVersion, sourceAttempts = r.sourceAttempts, createdAt = Instant.ofEpochMilli(r.createdAt),
        )
    }.getOrNull()

    // ---- Error diagnosis ----

    @Serializable private data class EvidenceJson(val kind: String, val count: Int, val weight: Double)
    @Serializable private data class ComparisonJson(val targetRight: Int, val targetTotal: Int, val referenceRight: Int, val referenceTotal: Int)
    @Serializable private data class ExerciseJson(val kind: String, val lessonId: String? = null, val itemId: String? = null)

    private val evidenceList = ListSerializer(EvidenceJson.serializer())
    private val exerciseList = ListSerializer(ExerciseJson.serializer())

    fun diagnosisRows(r: DiagnosisReport, now: Instant): List<ListeningDiagnosisEntity> = r.diagnoses.map { d ->
        fun ev(list: List<EvidenceSummary>) = json.encodeToString(evidenceList, list.map { EvidenceJson(it.kind.name, it.count, it.weight) })
        ListeningDiagnosisEntity(
            hypothesis = d.hypothesis.name, engineVersion = r.engineVersion, sourceKey = r.sourceKey, status = d.status.name, confidence = d.confidence?.name,
            observations = d.observations, supportWeight = d.supportWeight, contradictWeight = d.contradictWeight, supportLessons = d.supportLessons,
            supportingJson = ev(d.supporting), contradictingJson = ev(d.contradicting),
            comparisonJson = d.comparison?.let { json.encodeToString(ComparisonJson.serializer(), ComparisonJson(it.targetRight, it.targetTotal, it.referenceRight, it.referenceTotal)) },
            exercisesJson = json.encodeToString(exerciseList, d.exercises.map { ExerciseJson(it.kind.name, it.lessonId, it.itemId) }),
            updatedAt = now.toEpochMilli(),
        )
    }

    /**
     * Null when nothing is stored, or when a row cannot be read back (an unknown enum or damaged JSON
     * from another version): the cache is then simply recomputed.
     */
    fun diagnosisReport(rows: List<ListeningDiagnosisEntity>): DiagnosisReport? {
        if (rows.isEmpty()) return null
        return runCatching {
            fun ev(s: String) = json.decodeFromString(evidenceList, s).map { EvidenceSummary(SignalKind.valueOf(it.kind), it.count, it.weight) }
            val diagnoses = rows.map { r ->
                ListeningDiagnosis(
                    hypothesis = ListeningHypothesis.valueOf(r.hypothesis), status = DiagnosisStatus.valueOf(r.status),
                    confidence = r.confidence?.let(DiagnosisConfidence::valueOf), observations = r.observations,
                    supporting = ev(r.supportingJson), contradicting = ev(r.contradictingJson),
                    supportWeight = r.supportWeight, contradictWeight = r.contradictWeight, supportLessons = r.supportLessons,
                    comparison = r.comparisonJson?.let { json.decodeFromString(ComparisonJson.serializer(), it) }
                        ?.let { DiagnosisComparison(it.targetRight, it.targetTotal, it.referenceRight, it.referenceTotal) },
                    exercises = json.decodeFromString(exerciseList, r.exercisesJson).map { DiagnosticExercise(ExerciseKind.valueOf(it.kind), it.lessonId, it.itemId) },
                )
            }.sortedBy { it.hypothesis.ordinal } // the engine's order, not the table's
            val first = rows.first()
            val consistent = rows.all { it.engineVersion == first.engineVersion && it.sourceKey == first.sourceKey }
            DiagnosisReport(first.engineVersion, if (consistent) first.sourceKey else "", diagnoses)
        }.getOrNull()
    }

    // ---- Skill tracking ----

    private val doubles = ListSerializer(Double.serializer())
    private val ints = ListSerializer(Int.serializer())

    fun skillProfileRows(p: SkillProfile, now: Instant): List<ListeningSkillProfileEntity> = p.skills.values.map { s ->
        ListeningSkillProfileEntity(
            skill = s.skill, modelVersion = p.modelVersion, mastery = s.mastery, evidence = s.evidence, observations = s.observations,
            firstAttempts = s.firstAttempts, firstCorrect = s.firstCorrect, recentJson = json.encodeToString(doubles, s.recent),
            difficultyJson = json.encodeToString(ints, s.difficultyCounts), lastPracticedAt = s.lastPracticedAt?.toEpochMilli(),
            assistedObservations = s.assistedObservations, assistedResultSum = s.assistedResultSum, sourceAttempts = p.sourceAttempts,
            updatedAt = now.toEpochMilli(),
        )
    }

    fun skillHistoryRows(p: SkillProfile): List<ListeningSkillHistoryEntity> =
        p.history.map { ListeningSkillHistoryEntity(it.skill, it.requestId, it.at.toEpochMilli(), it.mastery, it.evidence, it.score, it.assisted, p.modelVersion) }

    /** Rows of another model version are still read (the tracker then sees the version and recomputes). */
    fun skillProfile(rows: List<ListeningSkillProfileEntity>, history: List<ListeningSkillHistoryEntity>): SkillProfile {
        val first = rows.first()
        val states = rows.associate { r ->
            r.skill to SkillState(
                skill = r.skill, mastery = r.mastery, evidence = r.evidence, observations = r.observations,
                firstAttempts = r.firstAttempts, firstCorrect = r.firstCorrect,
                recent = runCatching { json.decodeFromString(doubles, r.recentJson) }.getOrDefault(emptyList()),
                difficultyCounts = runCatching { json.decodeFromString(ints, r.difficultyJson) }.getOrNull()?.takeIf { it.size == 5 } ?: List(5) { 0 },
                lastPracticedAt = r.lastPracticedAt?.let(Instant::ofEpochMilli),
                assistedObservations = r.assistedObservations, assistedResultSum = r.assistedResultSum,
            )
        }
        val points = history.map { SkillPoint(it.skill, it.requestId, Instant.ofEpochMilli(it.at), it.mastery, it.evidence, it.score, it.assisted) }
        val version = if (rows.all { it.modelVersion == first.modelVersion }) first.modelVersion else "mixed"
        return SkillProfile(version, states, points, rows.minOf { it.sourceAttempts })
    }

    fun skillEstimate(e: ListeningSkillStateEntity) = ListeningSkillEstimate(e.skill, e.rating, e.attempts, e.correct, Instant.ofEpochMilli(e.updatedAt))
}
