package app.tinyui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.v2.runComposeUiTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** `gap` comes off the container before `weight` shares out the rest: equal weights are equal sizes (docs/components.md §3). */
@OptIn(ExperimentalTestApi::class)
class GapWeightTest {
    private val problems = ArrayList<PatchProblem>()
    private val registry = ComponentRegistry().registerBuiltins()
    private val tree = NodeTree(registry) { problems += it }

    private val renderer = NodeRenderer(registry, onEvent = { _, _, _ -> })

    /** A [type] 324 long on its main axis with gap 12, one Text child per entry of [children] (its main axis prop); [expected] is start to size, in dp. */
    private fun assertLaidOut(type: String, children: List<String>, expected: List<Pair<Float, Float>>, extra: String = "") = runComposeUiTest {
        val row = type == "Row"
        val ops = children.withIndex().joinToString("") { (i, prop) -> """,["c",${i + 2},"Text"],["p",${i + 2},"text","t$i"],["p",${i + 2},$prop],["i",1,${i + 2},$i]""" }
        tree.apply("""[["c",1,"$type"],["p",1,"${if (row) "width" else "height"}",324],["p",1,"gap",12]$ops$extra,["i",0,1,0]]""")
        setContent { MaterialTheme { Box { renderer.Render(tree.node(1)!!) } } }
        waitForIdle()
        assertTrue(problems.isEmpty(), problems.toString())
        val actual = children.indices.map { i ->
            val b = onNodeWithText("t$i").getBoundsInRoot()
            if (row) b.left.value to (b.right - b.left).value else b.top.value to (b.bottom - b.top).value
        }
        assertEquals(expected, actual)
    }

    private val weight1 = """"weight",1"""

    @Test
    fun equalWeightsAreEquallyWideInARow() = assertLaidOut("Row", listOf(weight1, weight1, weight1), listOf(0f to 100f, 112f to 100f, 224f to 100f))

    @Test
    fun equalWeightsAreEquallyTallInAColumn() = assertLaidOut("Column", listOf(weight1, weight1, weight1), listOf(0f to 100f, 112f to 100f, 224f to 100f))

    @Test
    fun weightsKeepTheirRatio() = assertLaidOut("Row", listOf(weight1, """"weight",2""", weight1), listOf(0f to 75f, 87f to 150f, 249f to 75f))

    /** An open Menu takes neither a gap nor a share: 324 less one gap, halved. */
    @Test
    fun anOpenMenuTakesNothing() = assertLaidOut(
        "Row", listOf(weight1, weight1), listOf(0f to 156f, 168f to 156f),
        extra = """,["c",9,"Menu"],["p",9,"open",true],["c",10,"Option"],["p",10,"value","en"],["p",10,"text","English"],["i",1,9,2],["i",9,10,0]""",
    )
}
