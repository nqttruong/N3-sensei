package com.n3sensei.app.data.repository

import com.n3sensei.app.data.local.dao.ListeningPackRow
import com.n3sensei.app.data.local.entity.ListeningTagKind
import com.n3sensei.app.domain.listening.ListeningAssistance
import com.n3sensei.app.domain.listening.ListeningAttempt
import com.n3sensei.app.domain.listening.ListeningImage
import com.n3sensei.app.domain.listening.ListeningLessonState
import com.n3sensei.app.domain.listening.ListeningMode
import com.n3sensei.app.domain.listening.ListeningQuestionType
import com.n3sensei.app.domain.listening.ListeningSession
import com.n3sensei.app.domain.listening.ListeningSessionSlot
import com.n3sensei.app.domain.listening.ListeningSessionStatus
import com.n3sensei.app.domain.listening.ListeningSkill
import com.n3sensei.app.domain.listening.ListeningSkillEstimate
import com.n3sensei.app.domain.listening.ListeningSlotState
import com.n3sensei.app.domain.listening.ListeningTestData
import com.n3sensei.app.domain.listening.PackStorage
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Instant

class ListeningMappersTest {

    private val now = Instant.parse("2026-12-10T05:00:00Z")
    private val draft = ListeningTestData.draft()

    @Test
    fun everyLesson_survivesTheRoundTripThroughRows() {
        val withImage = draft.lessons[0].let { l ->
            l.copy(
                images = listOf(ListeningImage("img1", "images/a.webp", "f".repeat(64), "Hình minh họa")),
                questions = l.questions.map { q -> q.copy(options = q.options.mapIndexed { i, o -> if (i == 0) o.copy(imageId = "img1") else o }) },
            )
        }
        val lessons = listOf(withImage) + draft.lessons.drop(1)
        val rows = ListeningMappers.packRows(draft.info, lessons, PackStorage.FILE, "listening/p/v1", "sha", now)

        lessons.forEach { lesson ->
            val questionIds = lesson.questions.map { it.id }.toSet()
            val back = ListeningMappers.lesson(
                rows.lessons.single { it.id == lesson.id },
                // Rows are read back in any order: the mapper restores the sort order.
                rows.audio.filter { it.lessonId == lesson.id }.reversed(),
                rows.utterances.filter { it.lessonId == lesson.id }.reversed(),
                rows.questions.filter { it.lessonId == lesson.id },
                rows.options.filter { it.questionId in questionIds }.reversed(),
                rows.tags.filter { it.lessonId == lesson.id },
            )
            assertEquals(lesson, back)
        }
    }

    @Test
    fun packRows_splitTagsByKind_andKeepPackMetadata() {
        val lesson = draft.lessons[0]
        val rows = ListeningMappers.packRows(draft.info, listOf(lesson), PackStorage.ASSET, "listening/n3-listening-test", "abc", now)
        assertEquals(PackStorage.ASSET, rows.pack.storage)
        assertEquals(now.toEpochMilli(), rows.pack.installedAt)
        assertEquals(lesson.grammarTags, rows.tags.filter { it.kind == ListeningTagKind.GRAMMAR }.map { it.tag }.toSet())
        assertEquals(lesson.vocabularyTags, rows.tags.filter { it.kind == ListeningTagKind.VOCABULARY }.map { it.tag }.toSet())
        assertEquals(lesson.skillTags.map { it.name }.toSet(), rows.tags.filter { it.kind == ListeningTagKind.SKILL }.map { it.tag }.toSet())

        val pack = ListeningMappers.pack(ListeningPackRow(rows.pack, lessonCount = 1))
        assertEquals(draft.info, pack.info)
        assertEquals("listening/n3-listening-test", pack.rootPath)
        assertEquals(1, pack.lessonCount)
    }

    @Test
    fun attempt_roundTrip_keepsEveryRecordedDetail() {
        val answer = ListeningTestData.answer(
            "req-1", correct = false, sessionId = "s1", slotPosition = 3,
            assistance = ListeningAssistance(listenCount = 3, playbackSpeed = 0.85f, transcriptShown = true, hintsUsed = 2),
        ).copy(typedText = "あした", utteranceIndex = 1)
        val entity = ListeningMappers.attemptEntity(answer, attemptNumber = 2)
        assertEquals(3, entity.listenCount)
        assertEquals(0.85f, entity.playbackSpeed)
        assertEquals(true, entity.transcriptShown)
        assertEquals(2, entity.hintsUsed)
        assertEquals(4_200L, entity.responseTimeMs)
        assertEquals(ListeningAttempt(answer, 2), ListeningMappers.attempt(entity))
    }

    @Test
    fun session_roundTrip_withOptionsAndSlots() {
        val session = ListeningSession(
            "s1", ListeningMode.QUICK_RESPONSE, ListeningQuestionType.QUICK_RESPONSE, ListeningSessionStatus.PAUSED, now, now.plusSeconds(60), null,
            mapOf("examConditions" to "true", "speed" to "1.0"),
            listOf(
                ListeningSessionSlot(0, "l1", "l1-q1", null, "s1-0", "h1", ListeningSlotState.ANSWERED),
                ListeningSessionSlot(1, "l2", null, 2, "s1-1", "h2", ListeningSlotState.PENDING),
            ),
        )
        assertEquals(session, ListeningMappers.session(ListeningMappers.sessionEntity(session), ListeningMappers.slotEntities(session).reversed()))
    }

    @Test
    fun lessonStateAndSkillEstimate_roundTrip() {
        val state = ListeningLessonState("l1", ListeningMode.DICTATION, 2, now.plusSeconds(86_400), 0.8, 4, 1, now)
        assertEquals(state, ListeningMappers.lessonState(ListeningMappers.lessonStateEntity(state)))
        val unscheduled = state.copy(dueAt = null)
        assertEquals(unscheduled, ListeningMappers.lessonState(ListeningMappers.lessonStateEntity(unscheduled)))

        val estimate = ListeningSkillEstimate(ListeningSkill.PROCESSING_SPEED, -0.25, 7, 3, null)
        val stored = ListeningMappers.skillEstimate(ListeningMappers.skillStateEntity(estimate, now))
        assertEquals(estimate.copy(updatedAt = now), stored)
    }
}
