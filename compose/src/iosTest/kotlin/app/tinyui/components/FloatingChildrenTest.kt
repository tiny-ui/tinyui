package app.tinyui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.assertWidthIsEqualTo
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** A child without layout (`Menu`, `Popover`, `BackHandler`) takes no room in a `Row` / `Column`, open or closed: no `gap`, no share of `spaceBetween` (docs/components.md §3). */
@OptIn(ExperimentalTestApi::class)
class FloatingChildrenTest {
    private val problems = ArrayList<PatchProblem>()
    private val registry = ComponentRegistry().registerBuiltins()
    private val tree = NodeTree(registry) { problems += it }

    private val renderer = NodeRenderer(registry, onEvent = { _, _, _ -> })

    /** A Row with gap 4 holding two fixed-width boxes and a Menu, like the language trigger of a top bar: 20 + 4 + 30 wide, menu or no menu. */
    private fun assertRowWidth(menuOpen: Boolean) = runComposeUiTest {
        tree.apply(
            """[["c",1,"Row"],["p",1,"gap",4],["c",2,"Box"],["p",2,"width",20],["p",2,"height",20],["c",3,"Box"],["p",3,"width",30],["p",3,"height",20],""" +
                """["c",4,"Menu"],["p",4,"open",$menuOpen],["c",5,"Option"],["p",5,"value","en"],["p",5,"text","English"],""" +
                """["i",0,1,0],["i",1,2,0],["i",1,3,1],["i",1,4,2],["i",4,5,0]]""",
        )
        setContent { MaterialTheme { Box(Modifier.testTag("row")) { renderer.Render(tree.node(1)!!) } } }
        waitForIdle()
        assertTrue(problems.isEmpty(), problems.toString())
        onNodeWithTag("row").assertWidthIsEqualTo(54.dp)
    }

    @Test
    fun gapIgnoresAClosedMenu() = assertRowWidth(menuOpen = false)

    @Test
    fun gapIgnoresAnOpenMenu() = assertRowWidth(menuOpen = true)

    /** An open `Dialog` between two boxes in a Column with gap 4 takes no room: 20 + 4 + 20. */
    @Test
    fun gapIgnoresAnOpenDialog() = runComposeUiTest {
        tree.apply(
            """[["c",1,"Column"],["p",1,"gap",4],["c",2,"Box"],["p",2,"width",20],["p",2,"height",20],["c",3,"Dialog"],["p",3,"open",true],["c",5,"Text"],["p",5,"text","Hi"],""" +
                """["c",4,"Box"],["p",4,"width",20],["p",4,"height",20],["i",0,1,0],["i",1,2,0],["i",1,3,1],["i",1,4,2],["i",3,5,0]]""",
        )
        setContent { MaterialTheme { Box(Modifier.testTag("column")) { renderer.Render(tree.node(1)!!) } } }
        waitForIdle()
        assertTrue(problems.isEmpty(), problems.toString())
        onNodeWithText("Hi").assertExists()
        onNodeWithTag("column").assertHeightIsEqualTo(44.dp)
    }

    /** A `BackHandler` first in a Column with gap 4 takes no room either: the first box gets no leading gap, height is 20 + 4 + 20. */
    @Test
    fun gapIgnoresABackHandlerInFirstPlace() = runComposeUiTest {
        tree.apply(
            """[["c",1,"Column"],["p",1,"gap",4],["c",2,"BackHandler"],["p",2,"enabled",false],["c",3,"Box"],["p",3,"width",20],["p",3,"height",20],""" +
                """["c",4,"Box"],["p",4,"width",20],["p",4,"height",20],["i",0,1,0],["i",1,2,0],["i",1,3,1],["i",1,4,2]]""",
        )
        setContent { MaterialTheme { Box(Modifier.testTag("column")) { renderer.Render(tree.node(1)!!) } } }
        waitForIdle()
        assertTrue(problems.isEmpty(), problems.toString())
        onNodeWithTag("column").assertHeightIsEqualTo(44.dp)
    }

    /**
     * A [type] 300 long on its main axis with gap 12 and `spaceBetween`: three Texts of 50 with a Menu after the first.
     * They start at 0, 125 and 250, menu or no menu; mirrored in a right-to-left Row.
     */
    private fun assertSpacedBetween(menuOpen: Boolean, type: String = "Row", direction: LayoutDirection = LayoutDirection.Ltr) = runComposeUiTest {
        val main = if (type == "Row") "width" else "height"
        val texts = (0..2).joinToString(",") { i -> """["c",${i + 2},"Text"],["p",${i + 2},"text","t$i"],["p",${i + 2},"$main",50],["i",1,${i + 2},$i]""" }
        tree.apply(
            """[["c",1,"$type"],["p",1,"$main",300],["p",1,"gap",12],["p",1,"justify","spaceBetween"],$texts,""" +
                """["c",8,"Menu"],["p",8,"open",$menuOpen],["c",9,"Option"],["p",9,"value","en"],["p",9,"text","English"],["i",1,8,1],["i",8,9,0],["i",0,1,0]]""",
        )
        setContent { CompositionLocalProvider(LocalLayoutDirection provides direction) { MaterialTheme { Box(Modifier.testTag("container")) { renderer.Render(tree.node(1)!!) } } } }
        waitForIdle()
        assertTrue(problems.isEmpty(), problems.toString())
        val container = onNodeWithTag("container").getBoundsInRoot()
        val starts = (0..2).map { i -> onNodeWithText("t$i").getBoundsInRoot().let { if (type == "Row") it.left - container.left else it.top - container.top } }
        assertEquals(listOf(0.dp, 125.dp, 250.dp), if (direction == LayoutDirection.Rtl) starts.reversed() else starts)
    }

    @Test
    fun spaceBetweenIgnoresAClosedMenu() = assertSpacedBetween(menuOpen = false)

    @Test
    fun spaceBetweenIgnoresAnOpenMenu() = assertSpacedBetween(menuOpen = true)

    @Test
    fun spaceBetweenIgnoresAnOpenMenuInAColumn() = assertSpacedBetween(menuOpen = true, type = "Column")

    @Test
    fun spaceBetweenIgnoresAnOpenMenuRightToLeft() = assertSpacedBetween(menuOpen = true, direction = LayoutDirection.Rtl)

    /** Texts 50, 50 and an empty Box, 224 wide with gap 12 and a Menu after the first: the 124 left over split in two, so the second starts at 50 + 62, menu or no menu. */
    private fun assertSpacedBetweenWithAnEmptyChild(menuOpen: Boolean) = runComposeUiTest {
        tree.apply(
            """[["c",1,"Row"],["p",1,"width",224],["p",1,"gap",12],["p",1,"justify","spaceBetween"],["c",2,"Text"],["p",2,"text","t0"],["p",2,"width",50],["i",1,2,0],""" +
                """["c",3,"Text"],["p",3,"text","t1"],["p",3,"width",50],["i",1,3,1],["c",4,"Box"],["i",1,4,2],""" +
                """["c",8,"Menu"],["p",8,"open",$menuOpen],["c",9,"Option"],["p",9,"value","en"],["p",9,"text","English"],["i",1,8,1],["i",8,9,0],["i",0,1,0]]""",
        )
        setContent { MaterialTheme { Box { renderer.Render(tree.node(1)!!) } } }
        waitForIdle()
        assertTrue(problems.isEmpty(), problems.toString())
        assertEquals(112.dp, onNodeWithText("t1").getBoundsInRoot().left)
    }

    @Test
    fun anEmptyChildKeepsItsShareWithAClosedMenu() = assertSpacedBetweenWithAnEmptyChild(menuOpen = false)

    @Test
    fun anEmptyChildKeepsItsShareWithAnOpenMenu() = assertSpacedBetweenWithAnEmptyChild(menuOpen = true)
}
