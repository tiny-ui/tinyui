package app.tinyui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.text.TextLayoutResult
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/** In a text of several lines a touch opens a link only on the link's own text; anywhere else it is the parent's (docs/components.md §3). */
@OptIn(ExperimentalTestApi::class)
class TextLinkHitTest {
    private val registry = ComponentRegistry().registerBuiltins()
    private val shown = "I agree to the Privacy Policy and the Terms of Service"

    /** Touches a checkbox-style Row holding [shown], [width] dp wide, where [at] says; [expected] is the one event it must raise. */
    private fun touch(expected: String, width: Int, wraps: Boolean, at: (TextLayoutResult) -> Offset) = runComposeUiTest {
        val events = ArrayList<String>()
        val problems = ArrayList<PatchProblem>()
        val renderer = NodeRenderer(registry, onEvent = { id, name, _ -> events += "$id $name" })
        val tree = NodeTree(registry) { problems += it }
        tree.apply(
            """[["c",1,"Row"],["p",1,"width",$width],["p",1,"onClick",true],["c",2,"Text"],["p",2,"weight",1],["p",2,"style","bodyMedium"],["p",2,"markup",true],["p",2,"onLinkClick",true],""" +
                """["p",2,"text","I agree to the [Privacy Policy](privacy) and the [Terms of Service](terms)"],["i",1,2,0],["i",0,1,0]]""",
        )
        setContent { MaterialTheme { Box { renderer.Render(tree.node(1)!!) } } }
        waitForIdle()
        assertTrue(problems.isEmpty(), problems.toString())
        val text = onNodeWithText(shown, useUnmergedTree = true)
        val layout = ArrayList<TextLayoutResult>().also { text.fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action!!(it) }.single()
        val first = layout.getLineForOffset(shown.indexOf("Terms"))
        val last = layout.getLineForOffset(shown.length - 1)
        if (wraps) assertNotEquals(first, last, "the link must break over two lines") else assertEquals(first, last)
        text.performTouchInput { click(at(layout)) }
        waitForIdle()
        assertEquals(listOf(expected), events)
    }

    private fun on(word: String): (TextLayoutResult) -> Offset = { it.getBoundingBox(shown.indexOf(word) + 1).center }

    private val row = "1 onClick"
    private val link = "2 onLinkClick"

    @Test
    fun plainTextOnTheFirstLineOfABrokenLinkIsTheRows() = touch(row, 300, wraps = true, on("agree"))

    @Test
    fun plainTextBetweenTwoLinksIsTheRows() = touch(row, 300, wraps = true, on("and the"))

    @Test
    fun theBlankAfterABrokenLinkIsTheRows() = touch(row, 300, wraps = true) { Offset(it.size.width - 4f, on("Service")(it).y) }

    @Test
    fun bothLinesOfABrokenLinkOpenIt() {
        touch(link, 300, wraps = true, on("Terms"))
        touch(link, 300, wraps = true, on("Service"))
    }

    /** Narrow enough that plain text runs above and below a link that is itself on one line. */
    @Test
    fun plainTextAboveALinkIsTheRows() = touch(row, 200, wraps = false) { l ->
        val terms = l.getBoundingBox(shown.indexOf("Terms") + 1)
        Offset(terms.center.x, terms.top - 4f)
    }

    /** With no other line to take from, a link keeps the 48dp minimum: a touch just under the letters still opens it. */
    @Test
    fun aLinkInATextOfOneLineKeepsItsTouchTarget() {
        touch(link, 700, wraps = false) { l ->
            assertEquals(1, l.lineCount)
            Offset(on("Terms")(l).x, l.size.height + 8f)
        }
        touch(row, 700, wraps = false, on("agree"))
    }
}
