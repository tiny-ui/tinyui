package app.tinyui.components

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A handler that goes away while the node lives (docs/runtime-api.md §3.2): the container stops answering taps and a
 * screen reader no longer hears it is clickable, until the handler is back.
 */
@OptIn(ExperimentalTestApi::class)
class ConditionalClickTest {
    private fun comesAndGoes(props: String) {
        val problems = ArrayList<PatchProblem>()
        val registry = ComponentRegistry().registerBuiltins()
        val tree = NodeTree(registry) { problems += it }
        var taps = 0
        val renderer = NodeRenderer(registry, onEvent = { _, event, _ -> if (event == "onClick") taps++ })
        runComposeUiTest {
            tree.apply("""[["c",1,"Row"],["p",1,"width",200],["p",1,"height",80]$props,["c",2,"Text"],["p",2,"text","Copy"],["i",0,1,0],["i",1,2,0]]""")
            setContent { MaterialTheme { renderer.Render(tree.node(1)!!) } }
            assertClickable(false)
            onNodeWithText("Copy").performClick()
            assertEquals(0, taps, "no handler yet")

            flag(tree, true)
            assertClickable(true)
            onNodeWithText("Copy").performClick()
            assertEquals(1, taps)

            flag(tree, false)
            assertClickable(false)
            onNodeWithText("Copy").performClick()
            assertEquals(1, taps, "the handler is gone")

            flag(tree, true)
            assertClickable(true)
            onNodeWithText("Copy").performClick()
            assertEquals(2, taps, "and back")
            assertTrue(problems.isEmpty(), problems.toString())
        }
    }

    private fun ComposeUiTest.flag(tree: NodeTree, on: Boolean) {
        runOnUiThread { tree.apply("""[["p",1,"onClick",$on]]""") }
        waitForIdle()
    }

    private fun ComposeUiTest.assertClickable(expected: Boolean) {
        waitForIdle()
        assertEquals(if (expected) 1 else 0, onAllNodes(hasClickAction()).fetchSemanticsNodes().size, "clickable nodes")
    }

    @Test
    fun aClickableRow() = comesAndGoes("")

    @Test
    fun aSelectableRow() = comesAndGoes(""",["p",1,"role","radio"],["p",1,"selected",true]""")
}
