package com.n3sensei.app.app.navigation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Listening is one destination of the Learn tab; its three tabs live inside ListeningHomeRoute. */
class ListeningNavigationTest {

    private val listening = AppScreen.entries.filter {
        it.name.startsWith("LISTENING_") || it.name.startsWith("CHUNK_") || it.name.startsWith("DICTATION") || it.name.startsWith("QUICK_RESPONSE")
    }

    @Test
    fun everyListeningScreenIsASubScreenOfLearn_withOneHome() {
        listening.forEach {
            assertEquals(it.name, TopLevelDestination.LEARN, it.tab)
            assertEquals(it.name, false, it.isTabRoot)
        }
        assertEquals(1, AppScreen.entries.count { it.route == ListeningHomeRoute::class })
        // No route is registered twice (the tabs are not destinations of their own).
        assertEquals(AppScreen.entries.size, AppScreen.entries.map { it.route }.toSet().size)
        assertTrue(TopLevelDestination.entries.none { it.route::class == ListeningHomeRoute::class })
    }

    @Test
    fun onlyThePracticeScreensHideTheBottomBar() {
        val focus = setOf(AppScreen.LISTENING_SESSION, AppScreen.CHUNK_DRILL, AppScreen.DICTATION, AppScreen.QUICK_RESPONSE_SESSION)
        listening.forEach { assertEquals(it.name, it in focus, it.isFocusSession) }
    }
}
