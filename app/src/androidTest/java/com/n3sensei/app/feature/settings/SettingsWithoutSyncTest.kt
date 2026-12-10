package com.n3sensei.app.feature.settings

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.n3sensei.app.MainActivity
import com.n3sensei.app.R
import com.n3sensei.app.app.navigation.TopLevelDestination
import com.n3sensei.app.testing.AppTestState
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Settings after "Đồng bộ JLPT AI Review" and "JLPT AI Review" were removed: no entry point is left. */
@RunWith(AndroidJUnit4::class)
class SettingsWithoutSyncTest {
    @get:Rule val composeRule = createEmptyComposeRule()
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Before fun setUp() = AppTestState.reset(seedContent = true)

    @After fun tearDown() = AppTestState.reset(seedContent = false)

    @Test fun settings_hasNoSyncNorAiReviewSection_andKeepsTheOtherSections() {
        ActivityScenario.launch(MainActivity::class.java).use {
            composeRule.waitUntil(10_000) { composeRule.onAllNodes(hasTestTag(TopLevelDestination.SETTINGS.testTag)).fetchSemanticsNodes().isNotEmpty() }
            composeRule.onAllNodes(hasTestTag(TopLevelDestination.SETTINGS.testTag))[0].performClick()
            val reminders = context.getString(R.string.reminder_settings_title)
            composeRule.waitUntil(10_000) { composeRule.onAllNodes(hasText(reminders)).fetchSemanticsNodes().isNotEmpty() }

            // The settings column is not lazy: every row is in the tree, scrolled into view or not.
            for (removed in listOf("JLPT AI Review", "Đồng bộ", "Ghép nối", "Quét mã QR")) {
                composeRule.onAllNodesWithText(removed, substring = true, ignoreCase = true).assertCountEquals(0)
            }
            composeRule.onAllNodesWithTag("jlpt_sync_section").assertCountEquals(0)
            for (kept in listOf(R.string.settings_appearance, R.string.settings_review, R.string.settings_quick_translate, R.string.settings_content)) {
                composeRule.onAllNodesWithText(context.getString(kept)).fetchSemanticsNodes().let { check(it.isNotEmpty()) { context.getString(kept) } }
            }
        }
    }
}
