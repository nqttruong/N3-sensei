package com.n3sensei.app.feature.learn

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.n3sensei.app.R
import com.n3sensei.app.core.designsystem.theme.N3SenseiTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The Học hub after "Thi thử JLPT", "Sổ lỗi sai" and "Phân tích JLPT" were removed and "Nghe" was
 * added: every study section opens its own destination, and the removed sections are gone.
 */
@RunWith(AndroidJUnit4::class)
class LearnHubScreenTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun studySectionsRemain_andEachOpensItsDestination_removedSectionsAreGone() {
        val opened = mutableListOf<String>()
        composeRule.setContent {
            N3SenseiTheme {
                LearnHubScreen(
                    onOpenLessons = { opened += "lessons" },
                    onOpenVocabulary = { opened += "vocabulary" },
                    onOpenKanji = { opened += "kanji" },
                    onOpenGrammar = { opened += "grammar" },
                    onOpenMyWords = { opened += "myWords" },
                    onOpenContrast = { opened += "contrast" },
                    onOpenListening = { opened += "listening" },
                )
            }
        }

        val sections = listOf(
            R.string.lessons_title to "lessons",
            R.string.vocabulary_title to "vocabulary",
            R.string.kanji_title to "kanji",
            R.string.grammar_title to "grammar",
            R.string.learn_my_words to "myWords",
            R.string.learn_contrast_title to "contrast",
            R.string.learn_listening_title to "listening",
        )
        for ((title, _) in sections) {
            composeRule.onNodeWithText(context.getString(title)).performScrollTo().performClick()
        }
        assertEquals(sections.map { it.second }, opened)

        for (removed in listOf("Thi thử JLPT", "Sổ lỗi sai", "Phân tích JLPT")) {
            composeRule.onAllNodesWithText(removed, substring = true).assertCountEquals(0)
        }
    }
}
