package com.n3sensei.app.data.importing

import com.n3sensei.app.data.local.dao.ListeningDao
import com.n3sensei.app.data.repository.OfflineListeningContentRepository
import com.n3sensei.app.domain.listening.validation.InstalledListeningContent
import com.n3sensei.app.domain.listening.validation.ListeningIssue
import com.n3sensei.app.domain.listening.validation.ListeningPackValidator
import com.n3sensei.app.domain.listening.validation.ListeningSeverity
import com.n3sensei.app.domain.listening.validation.ListeningValidationPolicy
import com.n3sensei.app.domain.repository.ListeningImportOptions
import com.n3sensei.app.domain.repository.ListeningImportReport
import com.n3sensei.app.domain.repository.ListeningPackInstaller
import com.n3sensei.app.domain.repository.ListeningPackSource
import java.security.MessageDigest
import java.time.Clock

/**
 * Installs a listening pack's pack.json (docs/LISTENING_ARCHITECTURE.md §11):
 *
 * parse (strict, schema shape) → version against the installed pack → cross-field validation with
 * the installed content (ids owned by another pack, revisions) and the review policy (D6) → ONE
 * Room transaction replacing the pack's content rows.
 *
 * Any ERROR refuses the whole pack: nothing is written and the content installed before stays.
 * Learner data (attempts, sessions, slots, lesson states, skill profile) is never touched, whatever
 * the outcome: those tables have no foreign key to the content, and lessons that leave the pack keep
 * their history.
 *
 * Audio files are not read here: unpacking a zip, checking each file's sha256 and moving the
 * directory into place is the next step of M3 (ListeningAudioStore); [ListeningPackSource] records
 * where they are.
 */
class ListeningPackImporter(
    private val dao: ListeningDao,
    private val clock: Clock,
) : ListeningPackInstaller {

    private val content = OfflineListeningContentRepository(dao)

    override suspend fun import(packJson: String, source: ListeningPackSource, options: ListeningImportOptions): ListeningImportReport {
        val parsed = ListeningPackParser.parse(packJson)
        val draft = parsed.draft ?: return ListeningImportReport(ListeningImportReport.Outcome.FAILED, null, null, null, parsed.issues)
        val info = draft.info
        val installed = content.pack(info.id)
        fun report(outcome: ListeningImportReport.Outcome, issues: List<ListeningIssue>, error: String? = null) =
            ListeningImportReport(outcome, info.id, info.contentVersion, installed?.contentVersion, issues, if (outcome == ListeningImportReport.Outcome.IMPORTED) draft.lessons.size else 0, error)

        if (installed != null && !options.allowSameOrOlderVersion) {
            if (info.contentVersion == installed.contentVersion) return report(ListeningImportReport.Outcome.UP_TO_DATE, emptyList())
            if (info.contentVersion < installed.contentVersion) return report(ListeningImportReport.Outcome.OLDER_VERSION, emptyList())
        }

        val known = InstalledListeningContent(
            lessonOwners = dao.lessonOwners().associate { it.id to it.value },
            questionOwners = dao.questionOwners().associate { it.id to it.value },
            sameIdLessons = dao.installedLessons(info.id).associate { it.id to (it.revision to it.contentHash) },
        )
        val issues = ListeningPackValidator.validate(draft, ListeningValidationPolicy(requireApproved = options.requireApproved), known)
        if (issues.any { it.severity == ListeningSeverity.ERROR }) return report(ListeningImportReport.Outcome.FAILED, issues)

        return try {
            content.replacePack(info, draft.lessons, source.storage, source.rootPath, sha256(packJson), clock.instant())
            report(ListeningImportReport.Outcome.IMPORTED, issues)
        } catch (e: Exception) {
            // Room rolled the transaction back: the content installed before is unchanged.
            report(ListeningImportReport.Outcome.FAILED, issues, e.javaClass.simpleName + ": " + e.message)
        }
    }

    private fun sha256(text: String): String =
        MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
}
