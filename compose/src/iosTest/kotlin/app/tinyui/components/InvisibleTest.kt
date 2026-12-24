package app.tinyui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsEqualTo
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertEquals

/** `invisible`: room kept, nothing drawn, transparent to touch (the subtree is not hit, what is around it is), nothing read (docs/components.md §2). */
@OptIn(ExperimentalTestApi::class)
class InvisibleTest {
    @Test
    fun keepsItsRoom() = runComposeUiTest {
        setContent {
            Row(Modifier.testTag("row")) {
                Box(Modifier.size(50.dp).invisible())
                Box(Modifier.size(30.dp))
            }
        }
        onNodeWithTag("row").assertWidthIsEqualTo(80.dp)
    }

    @Test
    fun isNotRead() = runComposeUiTest {
        setContent { Box(Modifier.invisible()) { Text("Ghost") } }
        onNodeWithText("Ghost").assertDoesNotExist()
    }

    /**
     * A tap over an invisible node is not taken by it or anything under it, a clickable child included: it goes through
     * to what is around — here the clickable box the invisible one sits in. Visible, the child takes it instead. This is
     * what a placeholder label inside a button relies on: the button must still get the tap.
     */
    @Test
    fun isTransparentToTouch() {
        assertEquals(0 to 1, clicks(invisible = true))
        assertEquals(1 to 0, clicks(invisible = false))
    }

    /** (clicks the inner child got, clicks the outer box got) */
    private fun clicks(invisible: Boolean): Pair<Int, Int> {
        var inner = 0
        var outer = 0
        runComposeUiTest {
            setContent {
                Box(Modifier.testTag("wrap").size(100.dp).clickable { outer++ }) {
                    Box(Modifier.size(100.dp).then(if (invisible) Modifier.invisible() else Modifier)) {
                        Box(Modifier.size(100.dp).clickable { inner++ })
                    }
                }
            }
            onNodeWithTag("wrap").performTouchInput { click() }
            waitForIdle()
        }
        return inner to outer
    }

    /** The use it was added for: a label that changes keeps the width of its widest form by stacking it, invisible. */
    @Test
    fun reservesTheWidestLabel() = runComposeUiTest {
        setContent {
            MaterialTheme {
                Row {
                    Box(Modifier.testTag("stack")) {
                        Text("Resend", Modifier.invisible())
                        Text("9s")
                    }
                    Text("Resend", Modifier.testTag("ref"))
                }
            }
        }
        val ref = onNodeWithTag("ref").fetchSemanticsNode().size.width
        assertEquals(ref, onNodeWithTag("stack").fetchSemanticsNode().size.width)
    }

    /**
     * Under 48dp Compose takes a touch near a node as one on it (the minimum touch target), whatever the node is clipped
     * to: a small invisible node must let the touch through all the same. By the built-ins, in a clickable parent.
     */
    @Test
    fun aSmallNodeIsTransparentToTouchToo() {
        val child = """["c",1,"Box"],["c",2,"Box"],["p",2,"width",40],["p",2,"height",40],["p",2,"onClick",true],["i",1,2,0]"""
        val link = """["c",1,"Text"],["p",1,"text","[terms](t)"],["p",1,"markup",true],["p",1,"onLinkClick",true]"""
        val field = """["c",1,"TextField"],["p",1,"size","small"],["p",1,"height",40],["p",1,"onFocusChange",true]"""
        for ((ops, event) in listOf(child to "onClick", link to "onLinkClick", field to "onFocusChange")) {
            assertEquals(event, tapped(ops, invisible = false).first(), "$event, visible")
            assertEquals(listOf("parent"), tapped(ops, invisible = true), "$event, invisible")
            assertEquals(listOf("parent"), tapped(ops, invisible = true, shownFirst = true), "$event, invisible after being shown")
        }
    }

    /** A page may hide a node and show it again: it is drawn, read and hit as before. */
    @Test
    fun comesBack() {
        val events = ArrayList<String>()
        val registry = ComponentRegistry().registerBuiltins()
        val tree = NodeTree(registry) { events += it.reason }
        val renderer = NodeRenderer(registry, onEvent = { _, event, _ -> events += event }, onProblem = { _, reason -> events += reason })
        runComposeUiTest {
            tree.apply("""[["c",1,"Button"],["p",1,"text","Go"],["p",1,"onClick",true],["i",0,1,0]]""")
            setContent { MaterialTheme { renderer.Render(tree.node(1)!!) } }
            onNodeWithText("Go").performTouchInput { click() }
            tree.apply("""[["p",1,"invisible",true]]""")
            waitForIdle()
            onNodeWithText("Go").assertDoesNotExist()
            tree.apply("""[["p",1,"invisible",false]]""")
            waitForIdle()
            onNodeWithText("Go").assertIsDisplayed().performTouchInput { click() }
            waitForIdle()
        }
        assertEquals(listOf("onClick", "onClick"), events)
    }

    /** What a tap on the middle of node 1, made by [ops], reports in a clickable parent. */
    private fun tapped(ops: String, invisible: Boolean, shownFirst: Boolean = false): List<String> {
        val events = ArrayList<String>()
        val registry = ComponentRegistry().registerBuiltins()
        val tree = NodeTree(registry) { events += it.reason }
        val renderer = NodeRenderer(registry, onEvent = { _, event, _ -> events += event }, onProblem = { _, reason -> events += reason })
        runComposeUiTest {
            tree.apply("""[$ops,["p",1,"invisible",${invisible && !shownFirst}],["i",0,1,0]]""")
            setContent {
                MaterialTheme {
                    Box(Modifier.size(300.dp).clickable { events += "parent" }) { Box(Modifier.testTag("node")) { renderer.Render(tree.node(1)!!) } }
                }
            }
            waitForIdle()
            if (shownFirst) tree.apply("""[["p",1,"invisible",$invisible]]""")
            waitForIdle()
            onNodeWithTag("node", useUnmergedTree = true).performTouchInput { click() }
            waitForIdle()
        }
        return events
    }
}
