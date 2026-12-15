package com.n3sensei.app.data.importing

import com.n3sensei.app.domain.listening.ListeningContentPack
import com.n3sensei.app.domain.listening.ListeningTestData
import com.n3sensei.app.domain.listening.ListeningLesson
import com.n3sensei.app.domain.listening.ListeningLessonFilter
import com.n3sensei.app.domain.listening.ListeningLessonSummary
import com.n3sensei.app.domain.listening.validation.ListeningIssueCode
import com.n3sensei.app.domain.repository.ListeningContentRepository
import com.n3sensei.app.domain.repository.ListeningImportOptions
import com.n3sensei.app.domain.repository.ListeningImportProgress
import com.n3sensei.app.domain.repository.ListeningImportReport
import com.n3sensei.app.domain.repository.ListeningImportReport.Outcome
import com.n3sensei.app.domain.repository.ListeningPackInstaller
import com.n3sensei.app.domain.repository.ListeningPackSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Content pack archives on the JVM: the sample test pack built by tools/listening_ai/pack.py
 * (src/debug/assets/listening-packs), and broken variants made from it. The Room side (one
 * transaction, learner history kept) is covered by the instrumented ListeningArchiveInstallTest.
 */
class ListeningArchiveImporterTest {

    private val sampleFile = File("src/debug/assets/listening-packs/sample-listening-mock-v1.n3lpack")
    private lateinit var sample: LinkedHashMap<String, ByteArray>
    private lateinit var tmp: File
    private lateinit var base: File
    private lateinit var installer: FakePackInstaller
    private lateinit var content: FakeContent

    @Before
    fun setUp() {
        sample = unzip(sampleFile.readBytes())
        tmp = Files.createTempDirectory("archive-test").toFile()
        base = File(tmp, "files/listening")
        content = FakeContent()
        installer = FakePackInstaller(content)
    }

    @After
    fun tearDown() {
        tmp.deleteRecursively()
    }

    private fun importer(allowTestPacks: Boolean = true, limits: SafeZipExtractor.Limits = SafeZipExtractor.Limits()) =
        ListeningArchiveImporter(base, installer, content, allowTestPacks, limits, Dispatchers.Unconfined)

    private suspend fun install(
        bytes: ByteArray,
        importer: ListeningArchiveImporter = importer(),
        allowSame: Boolean = false,
        progress: MutableList<ListeningImportProgress>? = null,
    ): ListeningImportReport = importer.install({ ByteArrayInputStream(bytes) }, bytes.size.toLong(), allowSame) { progress?.add(it) }

    private fun codes(r: ListeningImportReport) = r.issues.map { it.code }.toSet()

    /** Nothing left behind: no staging directory content, no pack directory. */
    private fun assertNoFilesLeft() {
        assertTrue(File(base, "staging").listFiles().orEmpty().isEmpty())
        assertTrue(File(base, "packs").walkTopDown().none { it.isFile })
    }

    // ---- Valid pack -----------------------------------------------------------------------------

    @Test
    fun validPack_isInstalledIntoItsOwnDirectory_withProgress() = runTest {
        val progress = mutableListOf<ListeningImportProgress>()
        val r = install(sampleFile.readBytes(), progress = progress)
        assertEquals(r.issues.toString(), Outcome.IMPORTED, r.outcome)
        assertEquals(15, r.lessonCount)
        val root = File(installer.lastSource!!.rootPath)
        assertTrue(root.path.startsWith(File(base, "packs/sample-listening-mock").path))
        assertTrue(File(root, "pack.json").isFile)
        assertEquals(15, File(root, "audio").listFiles()!!.size)
        assertTrue("test pack: lessons are not APPROVED, so not required", !installer.lastOptions!!.requireApproved)
        assertEquals(listOf(ListeningImportProgress.Stage.READING, ListeningImportProgress.Stage.VERIFYING, ListeningImportProgress.Stage.SAVING), progress.map { it.stage }.distinct())
        assertTrue(File(base, "staging").listFiles().orEmpty().isEmpty())
    }

    @Test
    fun testPack_isRefusedByReleaseBuilds() = runTest {
        val r = install(sampleFile.readBytes(), importer(allowTestPacks = false))
        assertEquals(Outcome.FAILED, r.outcome)
        assertEquals(setOf(ListeningIssueCode.TEST_PACK_REFUSED), codes(r))
        assertEquals(0, installer.calls)
        assertNoFilesLeft()
    }

    @Test
    fun productionPack_requiresApprovedLessons() = runTest {
        val r = install(rebuild(manifest = { it.replace("\"production\": false", "\"production\": true") }), importer(allowTestPacks = false))
        // The archive itself is fine; the Room importer is asked to require APPROVED lessons, and refuses them.
        assertEquals(1, installer.calls)
        assertTrue(installer.lastOptions!!.requireApproved)
        assertEquals(Outcome.FAILED, r.outcome)
        assertTrue(codes(r).contains(ListeningIssueCode.NOT_APPROVED))
        assertNoFilesLeft()
    }

    // ---- Unsafe or malformed archives -----------------------------------------------------------

    @Test
    fun pathTraversal_isRefused_andNothingIsWrittenOutsideStorage() = runTest {
        for (name in listOf("../evil.opus", "../../files/evil.json", "/etc/evil.json", "audio/../../evil.opus", "audio\\..\\evil.opus", "C:/evil.json", "./pack.json")) {
            val bytes = zip(sample + (name to "x".toByteArray()))
            val r = install(bytes)
            assertEquals(name, Outcome.FAILED, r.outcome)
            assertTrue("$name: ${r.issues}", ListeningIssueCode.UNSAFE_PATH in codes(r))
        }
        assertTrue(tmp.walkTopDown().none { it.name.startsWith("evil") })
        assertNoFilesLeft()
    }

    @Test
    fun unexpectedFiles_areRefused() = runTest {
        for (name in listOf("run.sh", "audio/sub/x.opus", "audio/X.opus", "images/a.gif", ".hidden", "audio/.x.opus")) {
            val r = install(zip(sample + (name to "x".toByteArray())))
            assertEquals(name, setOf(ListeningIssueCode.UNEXPECTED_FILE), codes(r))
        }
        assertNoFilesLeft()
    }

    @Test
    fun zipBomb_isStoppedByTheUnpackedSizeLimits() = runTest {
        val zeros = ByteArray(8 * 1024 * 1024) // compresses to a few KB
        val bomb = zip(sample + ("audio/zz.opus" to zeros))
        assertTrue(bomb.size < 2 * 1024 * 1024)
        val perFile = install(bomb, importer(limits = SafeZipExtractor.Limits(maxFileBytes = 4L * 1024 * 1024)))
        assertEquals(setOf(ListeningIssueCode.TOO_LARGE), codes(perFile))
        val total = install(sampleFile.readBytes(), importer(limits = SafeZipExtractor.Limits(maxTotalBytes = 300_000)))
        assertEquals(setOf(ListeningIssueCode.TOO_LARGE), codes(total))
        val entries = install(sampleFile.readBytes(), importer(limits = SafeZipExtractor.Limits(maxEntries = 3)))
        assertEquals(setOf(ListeningIssueCode.TOO_MANY_FILES), codes(entries))
        assertNoFilesLeft()
    }

    @Test
    fun notAZip_andMissingManifest() = runTest {
        assertEquals(setOf(ListeningIssueCode.NOT_A_ZIP), codes(install("not a zip".toByteArray())))
        assertEquals(setOf(ListeningIssueCode.MISSING_MANIFEST), codes(install(zip(LinkedHashMap(sample).apply { remove("manifest.json") }))))
        assertEquals(setOf(ListeningIssueCode.INVALID_MANIFEST), codes(install(zip(sample + ("manifest.json" to "{\"format\":1}".toByteArray())))))
        assertNoFilesLeft()
    }

    // ---- Checksums and files ----------------------------------------------------------------------

    @Test
    fun wrongChecksum_isRefused() = runTest {
        val audio = sample.keys.first { it.startsWith("audio/") }
        val tampered = sample[audio]!!.copyOf().also { it[it.size / 2] = (it[it.size / 2] + 1).toByte() }
        val r = install(zip(sample + (audio to tampered)))
        assertEquals(Outcome.FAILED, r.outcome)
        assertEquals(setOf(ListeningIssueCode.CHECKSUM_MISMATCH), codes(r))
        assertEquals(audio, r.issues.single().path)
        assertEquals(0, installer.calls)
        assertNoFilesLeft()
    }

    @Test
    fun manifestRehashed_butPackJsonStillDisagrees_isRefused() = runTest {
        val audio = sample.keys.first { it.startsWith("audio/") }
        val tampered = sample[audio]!!.copyOf().also { it[it.size / 2] = (it[it.size / 2] + 1).toByte() }
        val r = install(rebuild(files = mapOf(audio to tampered)))
        assertTrue(r.issues.toString(), codes(r) == setOf(ListeningIssueCode.CHECKSUM_MISMATCH) && r.issues.single().detail == "differs from pack.json")
    }

    @Test
    fun missingAndUnlistedFiles_areRefused() = runTest {
        val audio = sample.keys.first { it.startsWith("audio/") }
        assertEquals(setOf(ListeningIssueCode.MISSING_FILE), codes(install(zip(LinkedHashMap(sample).apply { remove(audio) }))))
        assertEquals(setOf(ListeningIssueCode.UNLISTED_FILE), codes(install(zip(sample + ("audio/extra.opus" to sample[audio]!!)))))
        assertEquals(setOf(ListeningIssueCode.SIZE_MISMATCH), codes(install(zip(sample + (audio to sample[audio]!! + byteArrayOf(0))))))
    }

    @Test
    fun audioThatIsNotPlayable_isRefused_evenWithMatchingChecksums() = runTest {
        val audio = sample.keys.first { it.startsWith("audio/") }
        val garbage = ByteArray(sample[audio]!!.size) { (it * 31).toByte() }
        val r = install(rebuild(files = mapOf(audio to garbage), fixPackJson = true))
        assertEquals(r.issues.toString(), setOf(ListeningIssueCode.INCOMPATIBLE_AUDIO), codes(r))
    }

    // ---- Versions ---------------------------------------------------------------------------------

    @Test
    fun incompatibleSchemaVersions_areRefused() = runTest {
        val archive = install(rebuild(manifest = { it.replace("\"archiveVersion\": 1", "\"archiveVersion\": 2") }))
        assertEquals(setOf(ListeningIssueCode.UNSUPPORTED_ARCHIVE_VERSION), codes(archive))
        val packFormat = install(rebuild(manifest = { it.replace("\"packFormatVersion\": 1", "\"packFormatVersion\": 2") }))
        assertEquals(setOf(ListeningIssueCode.UNSUPPORTED_FORMAT), codes(packFormat))
        val inner = install(rebuild(packJson = { it.replace("\"formatVersion\": 1", "\"formatVersion\": 2") }))
        assertEquals(setOf(ListeningIssueCode.UNSUPPORTED_FORMAT), codes(inner))
        val mismatch = install(rebuild(manifest = { it.replace("\"contentVersion\": 1", "\"contentVersion\": 2") }))
        assertEquals(setOf(ListeningIssueCode.MANIFEST_PACK_MISMATCH), codes(mismatch))
        assertNoFilesLeft()
    }

    @Test
    fun sameVersionAgain_isUpToDate_andWritesNothing() = runTest {
        install(sampleFile.readBytes())
        val root = installer.lastSource!!.rootPath
        val again = install(sampleFile.readBytes())
        assertEquals(Outcome.UP_TO_DATE, again.outcome)
        assertEquals(1, installer.calls)
        assertEquals(listOf(File(root).name), File(base, "packs/sample-listening-mock").list()!!.toList())
        assertTrue(File(base, "staging").listFiles().orEmpty().isEmpty())
    }

    @Test
    fun sameVersionAgain_restoresAudioFilesDeletedSince_withoutTouchingTheDatabase() = runTest {
        install(sampleFile.readBytes())
        val root = File(installer.lastSource!!.rootPath)
        val audio = File(root, "audio").listFiles()!!.sortedBy { it.name }
        val bytes = audio[0].readBytes()
        assertTrue(audio[0].delete())
        audio[1].writeBytes(ByteArray(10)) // damaged: another size
        val again = install(sampleFile.readBytes())
        assertEquals(Outcome.REPAIRED, again.outcome)
        assertEquals("the rows are not imported again", 1, installer.calls)
        assertTrue(bytes.contentEquals(audio[0].readBytes()))
        assertTrue(audio[1].length() > 10)
        assertEquals(listOf(root.name), File(base, "packs/sample-listening-mock").list()!!.toList())
        assertEquals(Outcome.UP_TO_DATE, install(sampleFile.readBytes()).outcome)
        assertTrue(File(base, "staging").listFiles().orEmpty().isEmpty())
    }

    @Test
    fun reinstallSameVersion_whenAllowed_replacesTheDirectory() = runTest {
        install(sampleFile.readBytes())
        val first = installer.lastSource!!.rootPath
        assertEquals(Outcome.IMPORTED, install(sampleFile.readBytes(), allowSame = true).outcome)
        val second = installer.lastSource!!.rootPath
        assertFalse(File(first).exists())
        assertTrue(File(second).isDirectory)
    }

    @Test
    fun update_installsTheNewVersion_andRemovesTheOldFiles() = runTest {
        install(sampleFile.readBytes())
        val v1 = installer.lastSource!!.rootPath
        val r = install(version2())
        assertEquals(Outcome.IMPORTED, r.outcome)
        assertEquals(1, r.previousVersion)
        val v2 = installer.lastSource!!.rootPath
        assertFalse(File(v1).exists())
        assertTrue(File(v2, "pack.json").isFile)
        assertEquals(2, content.pack("sample-listening-mock")!!.contentVersion)
        // And going back is refused.
        assertEquals(Outcome.OLDER_VERSION, install(sampleFile.readBytes()).outcome)
    }

    @Test
    fun databaseFailure_rollsBack_andKeepsTheInstalledVersionsFiles() = runTest {
        install(sampleFile.readBytes())
        val v1 = installer.lastSource!!.rootPath
        installer.failNext = true
        val r = install(version2())
        assertEquals(Outcome.FAILED, r.outcome)
        assertTrue(r.databaseError!!.contains("disk I/O"))
        assertTrue(File(v1, "pack.json").isFile)
        assertEquals(listOf(File(v1).name), File(base, "packs/sample-listening-mock").list()!!.toList())
        assertEquals(1, content.pack("sample-listening-mock")!!.contentVersion)
    }

    @Test
    fun cleanUp_removesInterruptedImports_andOrphanDirectories() = runTest {
        val importer = importer()
        install(sampleFile.readBytes(), importer)
        val live = installer.lastSource!!.rootPath
        File(base, "staging/dead/audio").mkdirs()
        File(base, "packs/sample-listening-mock/9-orphan").mkdirs()
        File(base, "packs/other/1-x").mkdirs()
        importer.cleanUp()
        assertTrue(File(live, "pack.json").isFile)
        assertEquals(listOf(File(live).name), File(base, "packs/sample-listening-mock").list()!!.toList())
        assertFalse(File(base, "packs/other").exists())
        assertTrue(File(base, "staging").listFiles().orEmpty().isEmpty())
    }

    @Test
    fun archiveSchema_matchesTheKotlinConstants() {
        val schema = Json.parseToJsonElement(File(ListeningTestData.schemaFile.parentFile, "listening-archive.schema.json").readText()).jsonObject
        val props = schema.getValue("properties").jsonObject
        fun const(name: String) = props.getValue(name).jsonObject.getValue("const").jsonPrimitive.content
        assertEquals(ListeningArchiveImporter.ARCHIVE_FORMAT, const("format"))
        assertEquals(ListeningArchiveImporter.ARCHIVE_VERSION.toString(), const("archiveVersion"))
        assertEquals(ListeningPackParser.FORMAT_VERSION.toString(), const("packFormatVersion"))
        val pattern = props.getValue("files").jsonObject.getValue("items").jsonObject.getValue("properties").jsonObject
            .getValue("path").jsonObject.getValue("pattern").jsonPrimitive.content
        // Every name the manifest may list is accepted by the extractor, and nothing else (manifest.json aside).
        for (name in listOf("pack.json", "audio/a-1.opus", "audio/x.m4a", "images/p.webp", "audio/../x.opus", "manifest.json", "audio/A.opus", "x.json", "images/a.gif")) {
            assertEquals(name, Regex(pattern).matches(name), SafeZipExtractor.allowedName(name) && name != "manifest.json")
        }
    }

    // ---- Media checks -----------------------------------------------------------------------------

    @Test
    fun opusDuration_isCheckedAgainstPackJson() {
        val audio = sample.keys.first { it.startsWith("audio/") }
        val f = File(tmp, "a.opus").apply { writeBytes(sample[audio]!!) }
        val declared = Regex("\"path\": \"$audio\",\\s*\"durationMs\": (\\d+)").find(String(sample["pack.json"]!!))!!.groupValues[1].toLong()
        assertEquals(ListeningMediaCheck.Result.Ok, ListeningMediaCheck.audio(f, declared))
        assertTrue(ListeningMediaCheck.audio(f, declared + 5_000) is ListeningMediaCheck.Result.Bad)
        val truncated = File(tmp, "b.opus").apply { writeBytes(sample[audio]!!.copyOf(200)) }
        assertTrue(ListeningMediaCheck.audio(truncated, declared) is ListeningMediaCheck.Result.Bad)
        assertTrue(ListeningMediaCheck.audio(File(tmp, "c.m4a").apply { writeBytes(sample[audio]!!) }, declared) is ListeningMediaCheck.Result.Bad)
    }

    // ---- Archive helpers ----------------------------------------------------------------------------

    private operator fun LinkedHashMap<String, ByteArray>.plus(pair: Pair<String, ByteArray>): LinkedHashMap<String, ByteArray> =
        LinkedHashMap(this).apply { put(pair.first, pair.second) }

    private fun version2(): ByteArray = rebuild(
        packJson = { it.replaceFirst("\"contentVersion\": 1", "\"contentVersion\": 2") },
        manifest = { it.replace("\"contentVersion\": 1", "\"contentVersion\": 2") },
    )

    /**
     * The sample with edits, then the manifest's sizes and checksums recomputed (so only the edit is
     * wrong). [fixPackJson]: also replace the old audio checksums inside pack.json.
     */
    private fun rebuild(
        files: Map<String, ByteArray> = emptyMap(),
        packJson: (String) -> String = { it },
        manifest: (String) -> String = { it },
        fixPackJson: Boolean = false,
    ): ByteArray {
        val entries = LinkedHashMap(sample)
        files.forEach { (k, v) -> entries[k] = v }
        var pack = packJson(String(sample["pack.json"]!!))
        if (fixPackJson) files.forEach { (k, v) -> pack = pack.replace(sha256(sample[k]!!), sha256(v)) }
        entries["pack.json"] = pack.toByteArray()
        var m = String(sample["manifest.json"]!!)
        for (name in listOf("pack.json") + files.keys) {
            m = m.replace(sha256(sample[name]!!), sha256(entries[name]!!))
                .replace(Regex("(\"path\": \"${Regex.escape(name)}\",\\s*\"bytes\": )\\d+"), "$1${entries[name]!!.size}")
        }
        entries["manifest.json"] = manifest(m).toByteArray()
        return zip(entries)
    }

    private fun sha256(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }

    private fun unzip(bytes: ByteArray): LinkedHashMap<String, ByteArray> {
        val out = LinkedHashMap<String, ByteArray>()
        ZipInputStream(ByteArrayInputStream(bytes)).use { z ->
            while (true) {
                val e = z.nextEntry ?: break
                out[e.name] = z.readBytes()
            }
        }
        return out
    }

    private fun zip(entries: Map<String, ByteArray>): ByteArray {
        val bos = ByteArrayOutputStream()
        ZipOutputStream(bos).use { z ->
            entries.forEach { (name, data) ->
                z.putNextEntry(ZipEntry(name))
                z.write(data)
                z.closeEntry()
            }
        }
        return bos.toByteArray()
    }

    // ---- Fakes: the Room importer and content repository ---------------------------------------------

    private class FakeContent : ListeningContentRepository {
        val packs = MutableStateFlow<List<ListeningContentPack>>(emptyList())
        override fun observePacks(): Flow<List<ListeningContentPack>> = packs
        override suspend fun pack(packId: String) = packs.value.firstOrNull { it.id == packId }
        override suspend fun lessons(filter: ListeningLessonFilter): List<ListeningLessonSummary> = emptyList()
        override suspend fun lesson(lessonId: String): ListeningLesson? = null
        override suspend fun contentHashes(lessonIds: Collection<String>): Map<String, String> = emptyMap()
        override suspend fun deletePack(packId: String) {
            packs.value = packs.value.filter { it.id != packId }
        }
    }

    /** Parses and validates like [ListeningPackImporter], then "commits" into [FakeContent]; can fail like a database. */
    private class FakePackInstaller(private val content: FakeContent) : ListeningPackInstaller {
        var calls = 0
        var failNext = false
        var lastSource: ListeningPackSource? = null
        var lastOptions: ListeningImportOptions? = null

        override suspend fun import(packJson: String, source: ListeningPackSource, options: ListeningImportOptions): ListeningImportReport {
            calls++
            lastSource = source
            lastOptions = options
            val draft = ListeningPackParser.parse(packJson).draft!!
            val issues = com.n3sensei.app.domain.listening.validation.ListeningPackValidator.validate(
                draft,
                com.n3sensei.app.domain.listening.validation.ListeningValidationPolicy(requireApproved = options.requireApproved),
                com.n3sensei.app.domain.listening.validation.InstalledListeningContent(),
            )
            val previous = content.pack(draft.info.id)?.contentVersion
            if (issues.any { it.severity == com.n3sensei.app.domain.listening.validation.ListeningSeverity.ERROR }) {
                return ListeningImportReport(Outcome.FAILED, draft.info.id, draft.info.contentVersion, previous, issues)
            }
            if (failNext) {
                failNext = false
                return ListeningImportReport(Outcome.FAILED, draft.info.id, draft.info.contentVersion, previous, issues, databaseError = "SQLiteException: disk I/O error")
            }
            content.packs.value = content.packs.value.filter { it.id != draft.info.id } +
                ListeningContentPack(draft.info, source.storage, source.rootPath, "x", 0, draft.lessons.size)
            return ListeningImportReport(Outcome.IMPORTED, draft.info.id, draft.info.contentVersion, previous, issues, draft.lessons.size)
        }
    }
}
