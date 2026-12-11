package com.n3sensei.app.feature.listening

import com.n3sensei.app.domain.listening.*

/** A complete listening lesson for UI tests (same shape as the JVM tests' ListeningTestData.lesson). */
internal object SessionTestLesson {
    private const val HASH = "0000000000000000000000000000000000000000000000000000000000000abc"

    fun lesson(id: String, type: ListeningQuestionType, sortOrder: Int = 0, packId: String = "p"): ListeningLesson {
        val spoken = type.optionPresentation == OptionPresentation.SPOKEN
        val duration = 20_000L
        val options = (1..type.optionCount).map { n ->
            ListeningOption(
                id = "$n", text = "選択肢$n", translationVi = "phương án $n",
                audio = if (spoken) AudioRange("main", 10_000L + n * 2_000, 11_500L + n * 2_000) else null,
                imageId = null, feedbackVi = if (n == 1) null else "sai",
            )
        }
        val lesson = ListeningLesson(
            id = id, packId = packId, revision = 1, questionType = type, jlptLevel = "N3", difficulty = 3, topic = "office",
            title = "Bài $id", situationVi = if (type == ListeningQuestionType.EXPRESSION) "Bạn muốn mượn bút." else null,
            optionPresentation = type.optionPresentation, durationMs = duration,
            speakers = listOf(ListeningSpeaker("f", "女の人", SpeakerGender.FEMALE, "v-f"), ListeningSpeaker("m", "男の人", SpeakerGender.MALE, null)),
            audio = listOf(
                ListeningAudio("main", AudioRole.MAIN, "audio/$id.opus", duration, 80_000, HASH),
                ListeningAudio("slow", AudioRole.SLOW, "audio/$id-slow.opus", 26_000, 100_000, HASH),
            ),
            images = emptyList(),
            utterances = listOf(
                ListeningUtterance(
                    0, "f", "明日、何時に来ますか。", "{明日|あした}、{何時|なんじ}に{来|き}ますか。", "あした、なんじにきますか。", "Mai mấy giờ anh đến?",
                    AudioRange("main", 0, 3_000),
                    listOf(ListeningChunk(0, "明日", "あした", "ngày mai", AudioRange("main", 0, 800)), ListeningChunk(1, "何時に来ますか", null, "mấy giờ đến", null)),
                ),
                ListeningUtterance(1, "m", "九時に行きます。", null, null, "Tôi đến lúc 9 giờ.", AudioRange("main", 3_500, 6_000), emptyList()),
            ),
            questions = listOf(
                ListeningQuestion(
                    id = "$id-q1", prompt = if (spoken) null else "男の人は何時に来ますか。", promptTranslationVi = null,
                    promptAudio = AudioRange("main", 6_500, 9_000), options = options, correctOptionId = "1",
                    explanationVi = "Anh ấy nói 九時.", evidenceUtterances = listOf(1), skillTags = setOf(ListeningSkill.INFORMATION_RETENTION),
                ),
            ),
            grammarTags = setOf("〜ます"), vocabularyTags = setOf("明日", "何時"),
            skillTags = setOf(ListeningSkill.VOCABULARY_RECOGNITION, ListeningSkill.INFORMATION_RETENTION),
            reviewStatus = ContentReviewStatus.APPROVED, approval = ContentApproval("reviewer-a", "2026-12-10"),
            contentHash = "", sortOrder = sortOrder,
        )
        return lesson.copy(contentHash = ListeningContentHash.of(lesson))
    }
}
