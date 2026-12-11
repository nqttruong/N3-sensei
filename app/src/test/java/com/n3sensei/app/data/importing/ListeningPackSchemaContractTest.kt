package com.n3sensei.app.data.importing

import com.n3sensei.app.domain.listening.dictation.DictationChecker
import com.n3sensei.app.domain.listening.dictation.DictationPlan
import com.n3sensei.app.domain.listening.chunk.ChunkDrillPlan
import com.n3sensei.app.domain.listening.ClauseRelation
import com.n3sensei.app.domain.listening.AudioRole
import com.n3sensei.app.domain.listening.ContentReviewStatus
import com.n3sensei.app.domain.listening.ListeningContentHash
import com.n3sensei.app.domain.listening.ListeningQuestionType
import com.n3sensei.app.domain.listening.ListeningSkill
import com.n3sensei.app.domain.listening.ListeningTestData
import com.n3sensei.app.domain.listening.OptionPresentation
import com.n3sensei.app.domain.listening.SpeakerGender
import com.n3sensei.app.domain.listening.validation.ListeningIssueCode
import com.n3sensei.app.domain.listening.validation.ListeningPackValidator
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The Android side of the pack contract shared with the Python pipeline: the JSON Schema
 * (docs/listening/listening-pack.schema.json) and the Kotlin parser must agree on enums, rules,
 * required and allowed fields. tools/content/listening/test_pack_schema.py checks the Python side
 * against the same file.
 */
class ListeningPackSchemaContractTest {

    private val schema = Json.parseToJsonElement(ListeningTestData.schemaFile.readText()).jsonObject
    private val defs = schema.getValue("\$defs").jsonObject
    private val sampleText = ListeningTestData.sampleFile.readText()

    private fun enumOf(def: String) = defs.getValue(def).jsonObject.getValue("enum").jsonArray.map { it.jsonPrimitive.content }

    @Test
    fun formatConstants_matchTheParser() {
        val props = schema.getValue("properties").jsonObject
        assertEquals(ListeningPackParser.FORMAT, props.getValue("format").jsonObject.getValue("const").jsonPrimitive.content)
        assertEquals(ListeningPackParser.FORMAT_VERSION, props.getValue("formatVersion").jsonObject.getValue("const").jsonPrimitive.int)
    }

    @Test
    fun schemaEnums_equalTheKotlinEnums() {
        assertEquals(ListeningQuestionType.entries.map { it.name }, enumOf("questionType"))
        assertEquals(ListeningSkill.entries.map { it.name }, enumOf("skill"))
        assertEquals(ContentReviewStatus.entries.map { it.name }, enumOf("reviewStatus"))
        assertEquals(OptionPresentation.entries.map { it.name }, enumOf("optionPresentation"))
        assertEquals(AudioRole.entries.map { it.name }, enumOf("audioRole"))
        assertEquals(SpeakerGender.entries.map { it.name }, enumOf("gender"))
        assertEquals(ClauseRelation.entries.map { it.name }, enumOf("clauseRelation"))
    }

    @Test
    fun questionTypeRules_inTheSchema_equalListeningQuestionType() {
        val rules = defs.getValue("questionType").jsonObject.getValue("x-n3sensei-rules").jsonObject
        ListeningQuestionType.entries.forEach { type ->
            val r = rules.getValue(type.name).jsonObject
            assertEquals(type.jlptName, r.getValue("jlptName").jsonPrimitive.content)
            assertEquals(type.optionCount, r.getValue("optionCount").jsonPrimitive.int)
            assertEquals(type.optionPresentation.name, r.getValue("optionPresentation").jsonPrimitive.content)
            assertEquals(type.examQuestionCount, r.getValue("examQuestionCount").jsonPrimitive.int)
        }
        assertEquals(ListeningQuestionType.entries.map { it.name }.toSet(), rules.keys - "description")
    }

    @Test
    fun theSample_parsesAndValidates() {
        val parsed = ListeningPackParser.parse(sampleText)
        assertEquals(emptyList<Any>(), parsed.issues)
        val draft = checkNotNull(parsed.draft)
        assertEquals("n3-listening-sample", draft.info.id)
        assertEquals(listOf(ListeningQuestionType.TASK_BASED, ListeningQuestionType.QUICK_RESPONSE), draft.lessons.map { it.questionType })
        val task = draft.lessons[0]
        assertEquals(6, task.utterances.size)
        assertEquals(listOf(0, 1, 2, 3, 4, 5), task.utterances.map { it.index })
        assertEquals("2", task.questions[0].correctOptionId)
        assertEquals("部長に資料を見せる", task.questions[0].correctOption.text)
        assertEquals(listOf(3, 4), task.questions[0].evidenceUtterances)
        assertEquals(2, task.utterances[1].chunks.size)
        assertEquals(setOf("〜てもらう", "〜てから"), task.grammarTags)
        assertEquals(ListeningContentHash.of(task), task.contentHash)
        val drill = task.chunkDrills.single()
        assertEquals(3, drill.utteranceIndex)
        assertEquals(ClauseRelation.SEQUENCE, drill.relations.single().kind)
        assertEquals("1", drill.check?.correctOptionId)
        assertEquals(null, drill.transfer?.lessonId)
        assertEquals(4, drill.transfer?.utteranceIndex)
        assertEquals(2, drill.transfer?.question?.options?.size)
        assertTrue(ChunkDrillPlan.of(task, drill).usable)
        assertTrue("generator kept verbatim", draft.info.generatorJson.contains("claude-opus-5-5"))
        assertEquals(emptyList<Any>(), ListeningPackValidator.validate(draft))
    }

    private fun sampleWith(change: (JsonObject) -> JsonElement): String = change(Json.parseToJsonElement(sampleText).jsonObject).toString()

    private fun JsonObject.with(key: String, value: JsonElement?) = JsonObject(if (value == null) this - key else this + (key to value))

    private fun JsonObject.withLesson0(change: (JsonObject) -> JsonObject): JsonObject {
        val lessons = getValue("lessons").jsonArray
        return with("lessons", JsonArray(listOf(change(lessons[0].jsonObject)) + lessons.drop(1)))
    }

    private fun issue(text: String) = ListeningPackParser.parse(text).let { assertNull(it.draft); it.issues.single().code }

    @Test
    fun strictParsing_mirrorsTheSchema() {
        assertEquals(ListeningIssueCode.INVALID_JSON, issue("{ not json"))
        assertEquals(ListeningIssueCode.SCHEMA_VIOLATION, issue("[]"))
        assertEquals(ListeningIssueCode.UNSUPPORTED_FORMAT, issue(sampleWith { it.with("format", JsonPrimitive("n3sensei-contrast-pack")) }))
        assertEquals(ListeningIssueCode.UNSUPPORTED_FORMAT, issue(sampleWith { it.with("formatVersion", JsonPrimitive(2)) }))
        // additionalProperties: false
        assertEquals(ListeningIssueCode.SCHEMA_VIOLATION, issue(sampleWith { r -> r.withLesson0 { it.with("surprise", JsonPrimitive(1)) } }))
        // required
        assertEquals(ListeningIssueCode.SCHEMA_VIOLATION, issue(sampleWith { r -> r.withLesson0 { it.with("review", null) } }))
        // enums
        assertEquals(ListeningIssueCode.SCHEMA_VIOLATION, issue(sampleWith { r -> r.withLesson0 { it.with("questionType", JsonPrimitive("LISTENING")) } }))
        assertEquals(ListeningIssueCode.SCHEMA_VIOLATION, issue(sampleWith { r -> r.withLesson0 { it.with("tags", JsonObject(mapOf("skills" to JsonArray(listOf(JsonPrimitive("SPEAKING")))))) } }))
        // types
        assertEquals(ListeningIssueCode.SCHEMA_VIOLATION, issue(sampleWith { r -> r.withLesson0 { it.with("difficulty", JsonPrimitive("hard")) } }))
    }

    @Test
    fun optionalFields_mayBeLeftOut() {
        val minimal = sampleWith { r ->
            r.withLesson0 { l ->
                val utterances = l.getValue("utterances").jsonArray.map { u -> JsonObject(mapOf("text" to u.jsonObject.getValue("text"))) }
                l.with("utterances", JsonArray(utterances)).with("situationVi", null).with("images", null)
            }
        }
        val parsed = ListeningPackParser.parse(minimal)
        assertEquals(emptyList<Any>(), parsed.issues)
        val lesson = parsed.draft!!.lessons[0]
        assertTrue(lesson.utterances.all { it.speakerId == null && it.audio == null && it.chunks.isEmpty() && it.translationVi == null })
    }

    @Test
    fun chunkDrills_areOptional_andParsedStrictly() {
        assertEquals(emptyList<Any>(), ListeningPackParser.parse(sampleWith { root -> root.withLesson0 { it.with("chunkDrills", null) } }).issues)
        val unknownField = sampleWith { root ->
            root.withLesson0 { l ->
                val drills = l.getValue("chunkDrills").jsonArray
                l.with("chunkDrills", JsonArray(listOf(drills[0].jsonObject.with("hint", JsonPrimitive("x")))))
            }
        }
        assertEquals(ListeningIssueCode.SCHEMA_VIOLATION, issue(unknownField))
        val badKind = sampleText.replace("\"SEQUENCE\"", "\"WHATEVER\"")
        assertEquals(ListeningIssueCode.SCHEMA_VIOLATION, issue(badKind))
    }

    @Test
    fun dictations_areOptional_andParsedStrictly() {
        assertEquals(emptyList<Any>(), ListeningPackParser.parse(sampleWith { root -> root.withLesson0 { it.with("dictations", null) } }).issues)
        val unknownField = sampleWith { root ->
            root.withLesson0 { l ->
                val items = l.getValue("dictations").jsonArray
                l.with("dictations", JsonArray(listOf(items[0].jsonObject.with("hint", JsonPrimitive("x")))))
            }
        }
        assertEquals(ListeningIssueCode.SCHEMA_VIOLATION, issue(unknownField))
    }
}
