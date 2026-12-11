package com.n3sensei.app.domain.listening.recommend

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.time.Instant
import java.time.LocalDate

/**
 * What the content bank lacked when plans were made, counted over days, as JSON for the content
 * pipeline (tools/listening_ai): each entry says which kind of item to generate. No learner data
 * beyond counts and dates is in it.
 */
data class ContentGapReport(val generatedAt: Instant, val engineVersion: String, val entries: List<Entry>) {

    data class Entry(val gap: ContentGap, val days: Int, val lastSeen: LocalDate)

    fun toJson(): String = pretty.encodeToString(
        kotlinx.serialization.json.JsonObject.serializer(),
        buildJsonObject {
            put("format", "n3sensei-listening-content-gaps")
            put("version", 1)
            put("generatedAt", generatedAt.toString())
            put("recommender", engineVersion)
            put(
                "gaps",
                buildJsonArray {
                    entries.forEach { e ->
                        add(
                            buildJsonObject {
                                put("kind", e.gap.kind.name)
                                e.gap.skill?.let { put("skill", it.name) }
                                e.gap.hypothesis?.let { put("hypothesis", it.name) }
                                e.gap.practice?.let { put("practice", it.name) }
                                e.gap.questionType?.let { put("questionType", it.name) }
                                e.gap.difficulty?.let { put("difficulty", it) }
                                e.gap.grammarTag?.let { put("grammarTag", it) }
                                put("days", e.days)
                                put("lastSeen", JsonPrimitive(e.lastSeen.toString()))
                            },
                        )
                    }
                },
            )
        },
    )

    companion object {
        private val pretty = Json { prettyPrint = true }

        fun of(plans: List<DailyListeningPlan>, now: Instant, version: String): ContentGapReport {
            val byGap = linkedMapOf<ContentGap, MutableSet<LocalDate>>()
            plans.sortedBy { it.date }.forEach { p -> p.gaps.forEach { g -> byGap.getOrPut(g) { mutableSetOf() } += p.date } }
            val entries = byGap.map { (g, dates) -> Entry(g, dates.size, dates.max()) }
                .sortedWith(compareByDescending<Entry> { it.days }.thenByDescending { it.lastSeen }.thenBy { it.gap.kind }.thenBy { it.gap.toString() })
            return ContentGapReport(now, version, entries)
        }
    }
}
