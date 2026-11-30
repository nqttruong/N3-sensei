package com.n3sensei.app.data.importing

import com.n3sensei.app.data.local.dao.ContentPackDao
import com.n3sensei.app.data.local.model.ContentPackBundle
import com.n3sensei.app.domain.importing.ImportCheck
import com.n3sensei.app.domain.importing.ImportIssue
import com.n3sensei.app.domain.importing.ImportOutcome
import com.n3sensei.app.domain.importing.ImportPreview
import com.n3sensei.app.domain.importing.ImportReport
import com.n3sensei.app.domain.importing.IssueCode
import com.n3sensei.app.domain.importing.IssueSeverity
import com.n3sensei.app.domain.model.ItemType
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import java.time.Clock

/**
 * Parses, validates and writes a content pack. The write is one transaction
 * ([ContentPackDao.replacePack]): either the whole valid part of the pack replaces the old
 * version, or nothing changes. Progress and marks are keyed by stable item IDs and are never
 * touched.
 */
class ContentPackImporter(
    private val packDao: ContentPackDao,
    private val clock: Clock,
) {
    /**
     * @param onlyIfNewer skip the write when the same pack is installed at this or a newer
     *   version (used for content bundled with the app).
     */
    /**
     * A bundled pack at start-up. When a pack was installed from a file with this [sha256], nothing
     * is read or parsed (UP_TO_DATE at once): the check costs one hash and one indexed query.
     * Otherwise the usual [import] with `onlyIfNewer`, recording [sha256] with the rows it writes.
     */
    suspend fun importBundled(text: String, sha256: String): ImportReport {
        packDao.getPackByChecksum(sha256)?.let { installed ->
            return ImportReport(ImportOutcome.UP_TO_DATE, packId = installed.id, packTitle = installed.title, packVersion = installed.version)
        }
        return import(text, onlyIfNewer = true, sha256 = sha256)
    }

    /**
     * @param sha256 checksum of [text], stored with the pack in the same transaction as its rows
     *   (and on an installed pack of the same version that has none yet).
     */
    suspend fun import(text: String, onlyIfNewer: Boolean = false, sha256: String? = null): ImportReport {
        val dto = when (val parsed = ContentPackJsonParser.parse(text)) {
            is ContentPackJsonParser.Result.Parsed -> parsed.dto
            is ContentPackJsonParser.Result.Invalid -> return parsed.report
        }

        val result = ContentPackValidator(importedAt = clock.millis()).validate(dto)
        val bundle = result.bundle ?: return result.report

        val installed = packDao.getPack(bundle.pack.id)
        if (onlyIfNewer && installed != null && installed.version >= bundle.pack.version) {
            // Installed before checksums existed (v21): remember this file for the next start.
            if (sha256 != null && installed.contentSha256 == null && installed.version == bundle.pack.version) {
                packDao.setChecksum(installed.id, installed.version, sha256)
            }
            return result.report.copy(outcome = ImportOutcome.UP_TO_DATE)
        }
        val versionWarning = installed?.takeIf { it.version > bundle.pack.version }?.let {
            ImportIssue(IssueSeverity.WARNING, IssueCode.OLDER_VERSION, "pack.version", "${bundle.pack.version} < ${it.version}")
        }
        val identity = identityIssues(bundle)
        if (identity.any { it.severity == IssueSeverity.FATAL }) {
            return result.report.copy(outcome = ImportOutcome.FAILED, issues = result.report.issues + identity)
        }

        return try {
            packDao.replacePack(bundle.copy(pack = bundle.pack.copy(contentSha256 = sha256)))
            result.report.copy(issues = result.report.issues + listOfNotNull(versionWarning) + identity)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // The transaction was rolled back; the previously installed content is unchanged.
            result.report.copy(
                outcome = ImportOutcome.FAILED,
                issues = result.report.issues +
                    ImportIssue(IssueSeverity.FATAL, IssueCode.DATABASE_ERROR, "", e.message?.take(MAX_DETAIL)),
            )
        }
    }

    /**
     * Validates [text] and compares it with the installed pack of the same id, without writing.
     * The same checks run again in [import] when the user confirms.
     */
    suspend fun check(text: String): ImportCheck {
        val dto = when (val parsed = ContentPackJsonParser.parse(text)) {
            is ContentPackJsonParser.Result.Parsed -> parsed.dto
            is ContentPackJsonParser.Result.Invalid -> return ImportCheck.Failed(parsed.report)
        }
        val result = ContentPackValidator(importedAt = clock.millis()).validate(dto)
        val bundle = result.bundle ?: return ImportCheck.Failed(result.report)
        val identity = identityIssues(bundle)
        if (identity.any { it.severity == IssueSeverity.FATAL }) {
            return ImportCheck.Failed(result.report.copy(outcome = ImportOutcome.FAILED, issues = result.report.issues + identity))
        }
        val installed = packDao.getPack(bundle.pack.id)
        val versionWarning = installed?.takeIf { it.version > bundle.pack.version }?.let {
            ImportIssue(IssueSeverity.WARNING, IssueCode.OLDER_VERSION, "pack.version", "${bundle.pack.version} < ${it.version}")
        }
        val removed = if (installed == null) {
            emptyList()
        } else {
            val incoming = bundle.vocabulary.map { "VOCABULARY:${it.id}" } + bundle.kanji.map { "KANJI:${it.id}" } + bundle.grammar.map { "GRAMMAR:${it.id}" }
            packDao.getItemKeys(installed.id) - incoming.toSet()
        }
        return ImportCheck.Ready(
            ImportPreview(
                report = result.report.copy(issues = result.report.issues + listOfNotNull(versionWarning) + identity),
                installedVersion = installed?.version,
                removedItems = removed.size,
                removedWithProgress = removed.chunked(MAX_SQL_ARGS).sumOf { packDao.countWithProgress(it) },
                source = text,
            ),
        )
    }

    /**
     * Learner progress is keyed by `(item_type, item_id)` only, so an item ID must name one content
     * item. FATAL when an ID of the pack belongs to another installed pack (another level could
     * otherwise take over that item's schedule); nothing is written. WARNING when an ID has progress
     * left by removed content: it is kept (never reset) and applies to the new item, which is how a
     * pack that brings an item back finds its history.
     */
    private suspend fun identityIssues(bundle: ContentPackBundle): List<ImportIssue> {
        val packId = bundle.pack.id
        val ids = mapOf(
            ItemType.VOCABULARY to bundle.vocabulary.map { it.id },
            ItemType.KANJI to bundle.kanji.map { it.id },
            ItemType.GRAMMAR to bundle.grammar.map { it.id },
        )
        val issues = mutableListOf<ImportIssue>()
        for ((type, list) in ids) {
            val taken = list.chunked(MAX_SQL_ARGS).flatMap { chunk ->
                when (type) {
                    ItemType.VOCABULARY -> packDao.vocabularyOfOtherPacks(packId, chunk)
                    ItemType.KANJI -> packDao.kanjiOfOtherPacks(packId, chunk)
                    ItemType.GRAMMAR -> packDao.grammarOfOtherPacks(packId, chunk)
                }
            }
            if (taken.isNotEmpty()) {
                issues += ImportIssue(IssueSeverity.FATAL, IssueCode.ID_OF_ANOTHER_PACK, type.name.lowercase(), sample(taken))
            }
            val orphans = list.chunked(MAX_SQL_ARGS).flatMap { packDao.orphanProgress(type, it) }
            if (orphans.isNotEmpty()) {
                issues += ImportIssue(IssueSeverity.WARNING, IssueCode.PROGRESS_REATTACHED, type.name.lowercase(), sample(orphans))
            }
        }
        return issues
    }

    private fun sample(ids: List<String>) = (ids.take(5).joinToString() + if (ids.size > 5) " (+${ids.size - 5})" else "").take(MAX_DETAIL)

    companion object {
        internal const val MAX_DETAIL = 300
        private const val MAX_SQL_ARGS = 500

        fun failed(code: IssueCode, location: String, detail: String? = null) = ImportReport(
            outcome = ImportOutcome.FAILED,
            issues = listOf(ImportIssue(IssueSeverity.FATAL, code, location, detail)),
        )
    }
}

/** JSON → [ContentPackDto]; syntax or type errors become a FAILED report. */
object ContentPackJsonParser {
    private val json = Json { ignoreUnknownKeys = true }

    sealed interface Result {
        data class Parsed(val dto: ContentPackDto) : Result
        data class Invalid(val report: ImportReport) : Result
    }

    fun parse(text: String): Result = try {
        Result.Parsed(json.decodeFromString(ContentPackDto.serializer(), text))
    } catch (e: SerializationException) {
        invalid(e)
    } catch (e: IllegalArgumentException) {
        invalid(e)
    }

    private fun invalid(e: Exception) =
        Result.Invalid(ContentPackImporter.failed(IssueCode.INVALID_JSON, "", e.message?.take(ContentPackImporter.MAX_DETAIL)))
}
