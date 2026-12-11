package com.n3sensei.app.domain.listening

// Listening content (docs/LISTENING_ARCHITECTURE.md §5). Pure Kotlin. Content comes from
// listening packs built outside the app (docs/listening/listening-pack.schema.json) and is
// replaced whenever a pack is installed again; learner data (ListeningLearnerModels.kt) is keyed by
// the stable ids below and never deleted with the content.
//
// Enum names are stored in Room and written in pack JSON: never rename an entry.

/** The five JLPT listening question types (問題1–5 of the N3 listening section). */
enum class ListeningQuestionType(
    /** The JLPT name, as printed on the test. */
    val jlptName: String,
    /** Options per question on the real test. */
    val optionCount: Int,
    /** How the options reach the learner on the real test. */
    val optionPresentation: OptionPresentation,
    /** Questions of this type in one N3 listening section: the weights of a mock section. */
    val examQuestionCount: Int,
) {
    TASK_BASED("課題理解", 4, OptionPresentation.PRINTED, 6),
    POINT_COMPREHENSION("ポイント理解", 4, OptionPresentation.PRINTED, 6),
    SUMMARY_COMPREHENSION("概要理解", 4, OptionPresentation.SPOKEN, 3),
    EXPRESSION("発話表現", 3, OptionPresentation.SPOKEN, 4),
    QUICK_RESPONSE("即時応答", 3, OptionPresentation.SPOKEN, 9),
}

/** PRINTED: the options are shown as text. SPOKEN: they are only heard (text revealed after answering). */
enum class OptionPresentation { PRINTED, SPOKEN }

/** The listening sub-skills a lesson or a question trains; the axes of [ListeningSkillProfile]. */
enum class ListeningSkill {
    VOCABULARY_RECOGNITION,
    GRAMMAR_RECOGNITION,
    LONG_SENTENCE_COMPREHENSION,
    PROCESSING_SPEED,
    INFORMATION_RETENTION,
    MAIN_IDEA_COMPREHENSION,
    CONVERSATIONAL_RESPONSE,
    REDUCED_SPEECH_RECOGNITION,
}

/**
 * What a QUICK_RESPONSE line does, and its setting (pack `tags.functions`). Used to vary quick-response
 * sessions and to analyse results; a line may have several (a polite request at work: REQUEST, HONORIFIC, WORK).
 */
enum class ListeningResponseFunction { REQUEST, PERMISSION, REFUSAL, AGREEMENT, SUGGESTION, CLARIFICATION, HONORIFIC, WORK, DAILY_LIFE }

/**
 * Editorial status of a lesson. Only [APPROVED] content (with a named reviewer) may ship in a
 * release pack (D6); the importer refuses anything else unless told to accept drafts (tests, debug).
 */
enum class ContentReviewStatus { DRAFT, AI_GENERATED, IN_REVIEW, APPROVED, REJECTED }

/** Where the files of an installed pack live: APK assets (bundled pack) or the app's files dir (imported). */
enum class PackStorage { ASSET, FILE }

/** What an audio file of a lesson contains. */
enum class AudioRole {
    /** The whole item as played on the test (instructions, dialogue, question, spoken options). */
    MAIN,

    /** Optional extra recordings, e.g. a slower reading for practice. */
    SLOW,
    EXTRA,
}

enum class SpeakerGender { FEMALE, MALE, OTHER }

/** A span of one audio file of the lesson, in milliseconds from its start. */
data class AudioRange(val audioId: String, val startMs: Long, val endMs: Long) {
    val durationMs: Long get() = endMs - startMs
}

/** Metadata of one audio file. [path] is relative to the pack root ("audio/<file>.opus"). */
data class ListeningAudio(
    val id: String,
    val role: AudioRole,
    val path: String,
    val durationMs: Long,
    val bytes: Long,
    val sha256: String,
)

/** An optional illustration (picture questions are out of scope for v1, the model allows them). */
data class ListeningImage(val id: String, val path: String, val sha256: String, val altVi: String)

data class ListeningSpeaker(val id: String, val label: String, val gender: SpeakerGender?, val voice: String?)

/** A meaningful chunk of an utterance (Chunk Listening plays and explains them one by one). */
data class ListeningChunk(
    val index: Int,
    val text: String,
    val reading: String?,
    val meaningVi: String?,
    val audio: AudioRange?,
)

/** One line of the script, by one speaker (null: narrator / instructions). */
data class ListeningUtterance(
    val index: Int,
    val speakerId: String?,
    val text: String,
    /** Text with {漢字|かんじ} markup, as elsewhere in the app. */
    val furigana: String?,
    val reading: String?,
    val translationVi: String?,
    val audio: AudioRange?,
    val chunks: List<ListeningChunk>,
)

data class ListeningOption(
    /** Stable within the question ("1".."4"); attempts store it. */
    val id: String,
    val text: String,
    val translationVi: String?,
    /** SPOKEN options: where the option is heard. */
    val audio: AudioRange?,
    val imageId: String?,
    /** Why this option is right or wrong (optional, shown after answering). */
    val feedbackVi: String?,
)

data class ListeningQuestion(
    val id: String,
    val prompt: String?,
    val promptTranslationVi: String?,
    val promptAudio: AudioRange?,
    val options: List<ListeningOption>,
    val correctOptionId: String,
    val explanationVi: String,
    /** Indexes of the utterances that justify the answer. */
    val evidenceUtterances: List<Int>,
    val skillTags: Set<ListeningSkill>,
) {
    val correctOption: ListeningOption get() = options.first { it.id == correctOptionId }
}

/** Who approved a lesson, as the pack states it. */
data class ContentApproval(val reviewedBy: String, val approvedAt: String)

/** One listening item ("bài nghe"): its audio, script and questions. */
data class ListeningLesson(
    /** Stable, never reused for other content: progress is keyed by it. */
    val id: String,
    val packId: String,
    /** Incremented by the pipeline whenever the lesson's content changes. */
    val revision: Int,
    val questionType: ListeningQuestionType,
    val jlptLevel: String,
    /** 1 (easiest) .. 5. */
    val difficulty: Int,
    val topic: String,
    val title: String,
    /** The situation read before the audio (e.g. the picture of 発話表現, described in words for v1). */
    val situationVi: String?,
    val optionPresentation: OptionPresentation,
    val durationMs: Long,
    val speakers: List<ListeningSpeaker>,
    val audio: List<ListeningAudio>,
    val images: List<ListeningImage>,
    val utterances: List<ListeningUtterance>,
    val questions: List<ListeningQuestion>,
    val grammarTags: Set<String>,
    val vocabularyTags: Set<String>,
    val skillTags: Set<ListeningSkill>,
    val reviewStatus: ContentReviewStatus,
    val approval: ContentApproval?,
    /** SHA-256 of the lesson's content ([ListeningContentHash]); a change marks frozen session slots unavailable. */
    val contentHash: String,
    val sortOrder: Int,
    /** Chunk Listening drills on some of the lesson's utterances (optional). */
    val chunkDrills: List<ListeningChunkDrill> = emptyList(),
    /** Dictation items (optional in the pack). */
    val dictations: List<ListeningDictation> = emptyList(),
    /** QUICK_RESPONSE only: what the line does (optional in the pack). */
    val responseFunctions: Set<ListeningResponseFunction> = emptySet(),
) {
    val mainAudio: ListeningAudio? get() = audio.firstOrNull { it.role == AudioRole.MAIN }
}

/** A lesson without its script, for lists and planning. */
data class ListeningLessonSummary(
    val id: String,
    val packId: String,
    val revision: Int,
    val questionType: ListeningQuestionType,
    val difficulty: Int,
    val topic: String,
    val title: String,
    val durationMs: Long,
    val questionCount: Int,
    val reviewStatus: ContentReviewStatus,
    val contentHash: String,
)

/** Pack metadata, as stated in pack.json. */
data class ListeningPackInfo(
    val id: String,
    val title: String,
    val jlptLevel: String,
    /** The pack's content version: higher replaces lower. */
    val contentVersion: Int,
    val formatVersion: Int,
    val license: String,
    val licenseVerified: Boolean,
    val aiGenerated: Boolean,
    /** The generator section (models, prompt version, TTS) kept verbatim as JSON, for provenance. */
    val generatorJson: String,
)

/** An installed pack ("phiên bản ngân hàng nội dung"). */
data class ListeningContentPack(
    val info: ListeningPackInfo,
    val storage: PackStorage,
    /** Root of the pack's files: an asset dir ("listening/<id>") or a dir under filesDir. */
    val rootPath: String,
    /** SHA-256 of the pack.json text that was installed. */
    val contentSha256: String,
    val installedAtMillis: Long,
    val lessonCount: Int,
) {
    val id: String get() = info.id
    val contentVersion: Int get() = info.contentVersion
}

/** Filter for [com.n3sensei.app.domain.repository.ListeningContentRepository.lessons]; null fields match everything. */
data class ListeningLessonFilter(
    val questionType: ListeningQuestionType? = null,
    val minDifficulty: Int? = null,
    val maxDifficulty: Int? = null,
    val skill: ListeningSkill? = null,
    val grammarTag: String? = null,
    val vocabularyTag: String? = null,
    val packId: String? = null,
)
