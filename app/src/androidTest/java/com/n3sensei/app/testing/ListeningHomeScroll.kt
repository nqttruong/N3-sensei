package com.n3sensei.app.testing

import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.SemanticsNodeInteractionsProvider
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import com.n3sensei.app.feature.listening.ListeningTags

/**
 * Brings a node of the Listening home into view. The home is a LazyColumn (items off screen are not
 * composed, so performScrollTo cannot reach them): scroll the list to the node. Elsewhere (plain
 * scrolling columns) this is performScrollTo.
 */
fun SemanticsNodeInteractionsProvider.scrolledTo(matcher: SemanticsMatcher): SemanticsNodeInteraction {
    if (onAllNodes(hasTestTag(ListeningTags.HOME_LIST)).fetchSemanticsNodes().isNotEmpty()) {
        onNode(hasTestTag(ListeningTags.HOME_LIST)).performScrollToNode(matcher)
        // Then every scrolling ancestor (e.g. a sideways row of filter chips) brings it fully into view.
        return onNode(matcher).performScrollTo()
    }
    return onNode(matcher).performScrollTo()
}

fun SemanticsNodeInteractionsProvider.scrolledToTag(tag: String): SemanticsNodeInteraction = scrolledTo(hasTestTag(tag))

fun SemanticsNodeInteractionsProvider.scrolledToText(text: String): SemanticsNodeInteraction = scrolledTo(hasText(text))

/** For waits: true once the node exists, scrolling the home list to it if needed (never throws). */
fun SemanticsNodeInteractionsProvider.revealed(tag: String): Boolean =
    runCatching { scrolledToTag(tag) }.isSuccess && onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty()
