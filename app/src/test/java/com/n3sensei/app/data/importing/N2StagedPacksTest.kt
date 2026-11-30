package com.n3sensei.app.data.importing

import com.n3sensei.app.domain.importing.ImportRecordType
import com.n3sensei.app.domain.importing.IssueSeverity
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/**
 * The N2 packs staged by tools/content/n2_anki (local-content/n2, not bundled, not committed),
 * checked with the app's own validator: what the importer would accept, skip or warn about.
 * Skipped when the staging folder is absent (fresh clone, CI). See docs/N2_DATA.md.
 */
class N2StagedPacksTest {

    private val staging = File("../local-content/n2")
    private val bundledDir = File("src/main/assets/content")

    private fun validate(file: File): ContentPackValidator.Result {
        val parsed = ContentPackJsonParser.parse(file.readText())
        assertTrue("$file: ${parsed}", parsed is ContentPackJsonParser.Result.Parsed)
        return ContentPackValidator(importedAt = 0).validate((parsed as ContentPackJsonParser.Result.Parsed).dto)
    }

    private val stats by lazy { Json.parseToJsonElement(File(staging, "stats.json").readText()).jsonObject["after"]!!.jsonObject }
    private fun expected(pack: String, key: String) = stats[pack]!!.jsonObject[key]!!.jsonPrimitive.int

    private fun summary(name: String, result: ContentPackValidator.Result): String =
        "$name: outcome=${result.report.outcome} counts=${result.report.counts} skipped=${result.report.skippedRecords} " +
            "issues=${result.report.issues.groupingBy { "${it.severity}:${it.code}" }.eachCount()}"

    @Test
    fun stagedVocabularyAndGrammar_importWithoutSkippingAnything() {
        assumeTrue("no staged N2 data (run tools/content/n2_anki/build_dataset.py)", File(staging, "stats.json").exists())
        for ((file, pack, type) in listOf(
            Triple("n2-vocab.json", "n2-vocab", ImportRecordType.VOCABULARY),
            Triple("n2-grammar.json", "n2-grammar", ImportRecordType.GRAMMAR),
        )) {
            val result = validate(File(staging, file))
            println(summary(file, result))
            val bundle = assertNotNull(result.bundle).let { result.bundle!! }
            assertEquals(0, result.report.skippedRecords)
            assertTrue(result.report.issues.none { it.severity == IssueSeverity.ERROR || it.severity == IssueSeverity.FATAL })
            assertEquals(expected(pack, "items"), result.report.counts.getValue(type).valid)
            assertEquals(expected(pack, "examples"), result.report.counts.getValue(ImportRecordType.EXAMPLE).valid)
            assertEquals(expected(pack, "lessons"), bundle.lessons.size)
            assertTrue(bundle.lessons.all { it.jlptLevel == "N2" })
            assertEquals(pack, bundle.pack.id)
        }
    }

    @Test
    fun stagedKanji_importsWithoutSkippingAnything() {
        val file = File(staging, "kanji/n2-kanji.json")
        assumeTrue("no staged Kanji N2 pack", file.exists())
        val result = validate(file)
        println(summary("kanji/n2-kanji.json", result))
        assertEquals(0, result.report.skippedRecords)
        assertTrue(result.bundle!!.lessons.all { it.jlptLevel == "N2" })
    }

    /** Room keys items by type and id, lessons and examples by id, across packs: a reused id would abort the import. */
    @Test
    fun stagedIds_neverCollideWithBundledPacks_norWithEachOther() {
        assumeTrue(File(staging, "stats.json").exists())
        val bundled = bundledDir.listFiles { f -> f.extension == "json" }!!.mapNotNull { f ->
            (ContentPackJsonParser.parse(f.readText()) as? ContentPackJsonParser.Result.Parsed)?.let { validate(f) }?.bundle
        }.filter { it.pack.id !in setOf("n2-kanji", "n2-vocab", "n2-grammar") } // the staged packs replace these (same ids by design)
        val staged = listOf("n2-vocab.json", "n2-grammar.json").map { validate(File(staging, it)).bundle!! }
        fun keys(b: com.n3sensei.app.data.local.model.ContentPackBundle) =
            b.lessons.map { "lesson:${it.id}" } + b.vocabulary.map { "vocabulary:${it.id}" } + b.kanji.map { "kanji:${it.id}" } +
                b.grammar.map { "grammar:${it.id}" } + b.examples.map { "example:${it.id}" } + listOf("pack:${b.pack.id}")
        val taken = bundled.flatMap(::keys).toSet()
        val mine = staged.flatMap(::keys)
        assertEquals("duplicate ids inside the N2 packs", mine.size, mine.toSet().size)
        assertEquals("ids already used by a bundled pack", emptySet<String>(), mine.toSet() intersect taken)
    }
}
