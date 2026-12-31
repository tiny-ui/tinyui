package app.tinyui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.v2.runComposeUiTest
import app.tinyui.PageUI
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** `Dialog` on Compose's real one: its size, who closes it and what is reported, toasts over it (docs/components.md §3). */
@OptIn(ExperimentalTestApi::class)
class DialogTest {
    private val problems = ArrayList<PatchProblem>()
    private val dispatched = ArrayList<Pair<Int, String>>()
    private val registry = ComponentRegistry().registerBuiltins()
    private val tree = NodeTree(registry) { problems += it }
    private val renderer = NodeRenderer(registry, onEvent = { node, event, _ -> dispatched += node to event })
    private val ui = PageUI()

    /** An open Dialog (node 1) holding a filling, scrolling Column (node 2) of [lines] texts, the first of them clickable. */
    private fun dialog(lines: Int = 1, toast: String? = null, block: ComposeUiTest.() -> Unit) = runComposeUiTest {
        val texts = (0 until lines).joinToString("") { """,["c",${10 + it},"Text"],["p",${10 + it},"text","Line $it"],["i",2,${10 + it},$it]""" }
        tree.apply(
            """[["c",1,"Dialog"],["p",1,"open",true],["p",1,"onDismiss",true],["c",2,"Column"],["p",2,"width","fill"],["p",2,"scroll",true]$texts,""" +
                """["p",10,"onClick",true],["i",1,2,0],["i",0,1,0]]""",
        )
        setContent {
            MaterialTheme {
                Box(Modifier.fillMaxSize()) {
                    CompositionLocalProvider(LocalToastLayer provides ui.toasts) { renderer.Render(tree.node(1)!!) }
                    ui.Overlay(Modifier)
                }
            }
            if (toast != null) LaunchedEffect(Unit) { ui.toast(toast, null, long = true) }
        }
        waitForIdle()
        assertTrue(problems.isEmpty(), problems.toString())
        block()
    }

    private fun ComposeUiTest.patch(json: String) {
        tree.apply(json)
        waitForIdle()
    }

    private fun ComposeUiTest.window() = onAllNodes(isRoot()).onFirst().fetchSemanticsNode().size

    private fun ComposeUiTest.tapScrim() {
        onAllNodes(isRoot()).onFirst().performTouchInput { click(Offset(4f, height / 2f)) }
        waitForIdle()
    }

    @Test
    fun itIsCentredAndWithinM3sWidths() = dialog {
        val content = onNodeWithText("Line 0").fetchSemanticsNode().layoutInfo.parentInfo!!
        val left = onNodeWithText("Line 0").fetchSemanticsNode().boundsInWindow.left
        val width = content.width
        assertTrue(width / density.density in 280f..560f, "M3's 280 to 560dp: ${width / density.density}")
        assertTrue(abs(left + width / 2f - window().width / 2f) <= 1f, "centred: $left + $width / 2 in ${window().width}")
    }

    @Test
    fun aTapInsideReachesTheContentOnly() = dialog {
        onNodeWithText("Line 0").performClick()
        waitForIdle()
        assertEquals(listOf(10 to "onClick"), dispatched)
        onNodeWithText("Line 0").assertExists()
    }

    @Test
    fun theScrimClosesItAndReportsOnce() = dialog {
        tapScrim()
        onNodeWithText("Line 0").assertDoesNotExist()
        tapScrim()
        assertEquals(listOf(1 to "onDismiss"), dispatched)
    }

    /** The page has not answered `onDismiss` yet, or never does: it stays away until `open` goes false and true. */
    @Test
    fun itOpensAgainOnlyAfterOpenWentFalse() = dialog {
        tapScrim()
        patch("""[["p",1,"open",true]]""")
        onNodeWithText("Line 0").assertDoesNotExist()
        patch("""[["p",1,"open",false]]""")
        patch("""[["p",1,"open",true]]""")
        onNodeWithText("Line 0").assertExists()
    }

    @Test
    fun thePagesOwnClosingIsNotReported() = dialog {
        patch("""[["p",1,"open",false]]""")
        onNodeWithText("Line 0").assertDoesNotExist()
        assertEquals(emptyList(), dispatched)
    }

    @Test
    fun contentTallerThanTheScreenScrolls() = dialog(lines = 100) {
        val last = onNodeWithText("Line 99")
        assertTrue(last.fetchSemanticsNode().boundsInWindow.isEmpty, "out of sight at first")
        last.performScrollTo()
        assertTrue(last.fetchSemanticsNode().boundsInWindow.height > 0f)
    }

    /** Drawn once, by the dialog, below its card; back on the page when it closes. */
    @Test
    fun aToastShowsOverTheScrim() = dialog(toast = "No mail app") {
        onAllNodesWithText("No mail app").fetchSemanticsNodes().let { assertEquals(1, it.size) }
        assertTrue(ui.toasts.covered)
        val toast = onNodeWithText("No mail app").fetchSemanticsNode().boundsInWindow
        val line = onNodeWithText("Line 0").fetchSemanticsNode().boundsInWindow
        assertTrue(toast.top > line.bottom && toast.bottom <= window().height, "$toast under $line in ${window()}")
        patch("""[["p",1,"open",false]]""")
        assertTrue(!ui.toasts.covered)
        onNodeWithText("No mail app").assertExists()
    }
}
