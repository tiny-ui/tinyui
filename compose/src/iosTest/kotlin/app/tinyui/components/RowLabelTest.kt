package app.tinyui.components

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** A `Row` with `label` is one element to a screen reader, read as the label instead of its content (docs/components.md §3). */
@OptIn(ExperimentalTestApi::class)
class RowLabelTest {
    private val problems = ArrayList<PatchProblem>()
    private val registry = ComponentRegistry().registerBuiltins()
    private val tree = NodeTree(registry) { problems += it }
    private var taps = 0
    private val renderer = NodeRenderer(registry, onEvent = { _, event, _ -> if (event == "onClick") taps++ })

    /** A Row of two one-character Texts, the way a rolling number is put together. */
    private fun withRow(props: String, check: ComposeUiTest.() -> Unit) = runComposeUiTest {
        tree.apply("""[["c",1,"Row"]$props,["c",2,"Text"],["p",2,"text","4"],["c",3,"Text"],["p",3,"text","2"],["i",0,1,0],["i",1,2,0],["i",1,3,1]]""")
        setContent { MaterialTheme { renderer.Render(tree.node(1)!!) } }
        waitForIdle()
        check()
        assertTrue(problems.isEmpty(), problems.toString())
    }

    @Test
    fun withoutItEveryChildIsRead() = withRow("") {
        onNodeWithText("4").assertExists()
        onNodeWithText("2").assertExists()
    }

    @Test
    fun theLabelReplacesTheContent() = withRow(""",["p",1,"label","42"]""") {
        onNodeWithContentDescription("42").assertExists()
        onNodeWithText("4").assertDoesNotExist()
        onNodeWithText("2").assertDoesNotExist()
        tree.apply("""[["p",1,"label","43"]]""")
        waitForIdle()
        onNodeWithContentDescription("43").assertExists()
        tree.apply("""[["p",1,"label",null]]""")
        waitForIdle()
        onNodeWithText("4").assertExists()
    }

    @Test
    fun aClickableRowIsStillAButton() = withRow(""",["p",1,"label","42"],["p",1,"role","button"],["p",1,"onClick",true]""") {
        val row = onNodeWithContentDescription("42")
        assertEquals(Role.Button, row.fetchSemanticsNode().config[SemanticsProperties.Role])
        row.performClick()
        waitForIdle()
        assertEquals(1, taps)
    }

    @Test
    fun aScrollingRowStillScrolls() = withRow(""",["p",1,"label","42"],["p",1,"scroll",true]""") {
        assertTrue(SemanticsProperties.HorizontalScrollAxisRange in onNodeWithContentDescription("42").fetchSemanticsNode().config)
    }
}
