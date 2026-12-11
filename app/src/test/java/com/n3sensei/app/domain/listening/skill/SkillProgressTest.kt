package com.n3sensei.app.domain.listening.skill

import com.n3sensei.app.domain.listening.ListeningMode
import com.n3sensei.app.domain.listening.ListeningQuestionType
import com.n3sensei.app.domain.listening.ListeningSkill
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

/** Weekly progress comes only from stored points. */
class SkillProgressTest {

    private fun e(i: Int, day: Long, transcript: Boolean = false) = SkillEvidence(
        "r$i", "item$i", Instant.parse("2026-12-01T10:00:00Z").plusSeconds(day * 86_400 + i), ListeningMode.EXAM, ListeningQuestionType.TASK_BASED, 3,
        setOf(ListeningSkill.INFORMATION_RETENTION), emptySet(), 1.0, transcriptShown = transcript,
    )

    @Test
    fun weeks_groupThePoints_byMonday_withTheBandAtTheEnd() {
        // 2026-12-01 is a Tuesday: days 0..5 are in the week of 11-30, day 6 starts the next one.
        val evidence = (0 until 6).map { e(it, it.toLong()) } + e(6, 6) + e(7, 7, transcript = true)
        val p = SkillTrackingEngine().replay(evidence)
        val weeks = SkillProgress.weeks(p, ListeningSkill.INFORMATION_RETENTION, ZoneOffset.UTC)
        assertEquals(listOf(LocalDate.of(2026, 11, 30), LocalDate.of(2026, 12, 7)), weeks.map { it.weekStart })
        assertEquals(listOf(6, 1), weeks.map { it.answers })
        assertEquals(listOf(0, 1), weeks.map { it.assisted })
        assertEquals(p.history.filter { it.skill == ListeningSkill.INFORMATION_RETENTION }.last().mastery, weeks.last().masteryAtEnd, 0.0)
        assertEquals(7, SkillProgress.trend(p, ListeningSkill.INFORMATION_RETENTION).size)
        assertTrue(SkillProgress.weeks(p, ListeningSkill.MAIN_IDEA_COMPREHENSION).isEmpty())
    }
}
