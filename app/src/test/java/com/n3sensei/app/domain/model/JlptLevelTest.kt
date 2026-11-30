package com.n3sensei.app.domain.model

import com.n3sensei.app.data.importing.CONTENT_PACK_FORMAT
import com.n3sensei.app.data.importing.CONTENT_PACK_FORMAT_VERSION
import com.n3sensei.app.data.importing.ContentPackDto
import com.n3sensei.app.data.importing.ContentPackValidator
import com.n3sensei.app.data.importing.LessonDto
import com.n3sensei.app.data.importing.PackDto
import com.n3sensei.app.data.importing.SourceDto
import com.n3sensei.app.data.importing.VocabularyDto
import com.n3sensei.app.domain.importing.IssueCode
import com.n3sensei.app.domain.importing.IssueSeverity
import com.n3sensei.app.domain.session.key
import com.n3sensei.app.domain.session.reviewScopeOf
import com.n3sensei.app.domain.srs.ReviewMode
import com.n3sensei.app.domain.srs.ReviewScope
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class JlptLevelTest {

    @Test
    fun codes_parseCaseAndSpaces_neverGuessUnknownText() {
        assertEquals(JlptLevel.N2, JlptLevel.fromCode("N2"))
        assertEquals(JlptLevel.N2, JlptLevel.fromCode(" n2 "))
        assertEquals(JlptLevel.N1, JlptLevel.fromCode("JLPT N1"))
        assertNull(JlptLevel.fromCode("N6"))
        assertNull(JlptLevel.fromCode("N2.5"))
        assertNull(JlptLevel.fromCode(""))
        assertNull(JlptLevel.fromCode(null))
    }

    /** Declared easiest first; SQL "ORDER BY jlpt_level DESC" sorts the codes the same way. */
    @Test
    fun order_isEasiestFirst_likeTheSqlOrder() {
        assertEquals(listOf("N5", "N4", "N3", "N2", "N1"), JlptLevel.entries.map { it.code })
        assertEquals(JlptLevel.entries.map { it.code }, JlptLevel.entries.map { it.code }.sortedDescending())
        assertEquals(listOf("N3", "N2"), JlptLevel.sortedCodes(listOf("N2", "N3", "n3", "X")))
        assertEquals(JlptLevel.N3, JlptLevel.DEFAULT)
    }

    @Test
    fun scopeKeys_withoutALevel_areTheKeysUsedBefore_andALevelRoundTrips() {
        assertEquals("SCHEDULED:ALL", ReviewScope.ALL.key)
        assertEquals("DUE_ONLY:KANJI", ReviewScope(ItemType.KANJI, ReviewMode.DUE_ONLY).key)
        val n2 = ReviewScope(ItemType.KANJI, ReviewMode.SCHEDULED, JlptLevel.N2)
        assertEquals("SCHEDULED:KANJI:N2", n2.key)
        assertEquals(n2, reviewScopeOf(n2.key))
        assertEquals(ReviewScope.ALL, reviewScopeOf("SCHEDULED:ALL"))
        assertNull(reviewScopeOf("SCHEDULED:ALL:N9"))
    }

    private fun pack(level: String?) = ContentPackDto(
        CONTENT_PACK_FORMAT, CONTENT_PACK_FORMAT_VERSION,
        PackDto(id = "p", title = "Pack", version = 1, jlptLevel = level),
        listOf(SourceDto(id = "s", name = "S", license = "x", licenseVerified = true)), emptyList(), emptyList(),
        listOf(LessonDto(id = "l1", number = 1, title = "Bài 1", vocabulary = listOf(VocabularyDto(id = "v1", expression = "経験", reading = "けいけん", meaningVi = "kinh nghiệm")))),
    )

    @Test
    fun validator_storesThePackLevelCode_onPackLessonsAndWords() {
        for ((declared, stored) in listOf("N2" to "N2", " n2 " to "N2", null to "N3")) {
            val result = ContentPackValidator(importedAt = 1).validate(pack(declared))
            val bundle = result.bundle!!
            assertEquals(declared.toString(), stored, bundle.pack.jlptLevel)
            assertTrue(bundle.lessons.all { it.jlptLevel == stored })
            assertTrue(bundle.vocabulary.all { it.jlptLevel == stored })
            assertTrue(result.report.issues.none { it.code == IssueCode.INVALID_VALUE })
        }
    }

    @Test
    fun validator_unknownLevel_isReported_andThePackKeepsN3() {
        val result = ContentPackValidator(importedAt = 1).validate(pack("N2.5"))
        assertEquals("N3", result.bundle!!.pack.jlptLevel)
        assertTrue(result.report.issues.any { it.severity == IssueSeverity.WARNING && it.code == IssueCode.INVALID_VALUE && it.location == "pack.jlptLevel" })
    }
}
