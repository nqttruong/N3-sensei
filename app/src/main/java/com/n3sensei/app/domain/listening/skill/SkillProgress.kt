package com.n3sensei.app.domain.listening.skill

import com.n3sensei.app.domain.listening.ListeningSkill
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.TemporalAdjusters

/** One week of a skill's evolution, from the stored points only (nothing interpolated). */
data class SkillWeek(
    /** Monday of the week. */
    val weekStart: LocalDate,
    /** Answers that counted (independent: no transcript or hint). */
    val answers: Int,
    val assisted: Int,
    /** Where the estimate stood at the end of the week. */
    val bandAtEnd: MasteryBand,
    val masteryAtEnd: Double,
)

object SkillProgress {
    /** Weeks with at least one answer for [skill], oldest first. */
    fun weeks(profile: SkillProfile, skill: ListeningSkill, zone: ZoneId = ZoneId.systemDefault()): List<SkillWeek> =
        profile.history.filter { it.skill == skill }.sortedWith(compareBy<SkillPoint> { it.at }.thenBy { it.requestId })
            .groupBy { it.at.atZone(zone).toLocalDate().with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)) }
            .map { (week, points) ->
                val last = points.last()
                SkillWeek(week, points.count { !it.assisted }, points.count { it.assisted }, MasteryBand.of(last.mastery, EvidenceLevel.of(last.evidence)), last.mastery)
            }

    /** The mastery after each independent answer, oldest first (for a trend line; no prior point added). */
    fun trend(profile: SkillProfile, skill: ListeningSkill): List<Double> =
        profile.history.filter { it.skill == skill && !it.assisted }.sortedWith(compareBy<SkillPoint> { it.at }.thenBy { it.requestId }).map { it.mastery }
}
