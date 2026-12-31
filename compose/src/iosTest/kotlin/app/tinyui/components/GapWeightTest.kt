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

    /** Start and end of each text along the main axis of a [type] 324 long, gap 12: `[text][tail]`, the first with weight 1 and `weightFill` off, plus [extra] on it. */
    private fun ends(type: String, text: String, extra: String = "", shown: Boolean = false): List<Pair<Float, Float>> {
        val row = type == "Row"
        val ends = ArrayList<Pair<Float, Float>>()
        val tree = NodeTree(registry) { problems += it }
        runComposeUiTest {
            // the same texts, the first of them inside an AnimatedShow or not
            val place = if (shown) """["c",4,"AnimatedShow"],["p",4,"visible",true],["i",4,2,0],["i",1,4,0]""" else """["i",1,2,0]"""
            tree.apply(
                """[["c",1,"$type"],["p",1,"${if (row) "width" else "height"}",324],["p",1,"gap",12],""" +
                    """["c",2,"Text"],["p",2,"text","$text"],["p",2,"maxLines",${if (row) 1 else 0}],["p",2,"weight",1],["p",2,"weightFill",false]$extra,""" +
                    """["c",3,"Text"],["p",3,"text","tail"],$place,["i",1,3,1],["i",0,1,0]]""",
            )
            setContent { MaterialTheme { Box { renderer.Render(tree.node(1)!!) } } }
            waitForIdle()
            assertTrue(problems.isEmpty(), problems.toString())
            for (each in listOf(text, "tail")) {
                val b = onNodeWithText(each).getBoundsInRoot()
                ends += if (row) b.left.value to b.right.value else b.top.value to b.bottom.value
            }
        }
        return ends
    }

    private val long = List(80) { "word" }.joinToString(" ")

    /** With `weightFill={false}` the share is a limit: the next child comes right after a short one, and keeps its room after a long one. */
    @Test
    fun aShareThatIsNotFilledIsOnlyALimit() {
        for (type in listOf("Row", "Column")) for (shown in listOf(false, true)) {
            val (short, afterShort) = ends(type, "short", shown = shown)
            assertTrue(short.second < 100f, "$type: $short is its own size")
            assertEquals(short.second + 12f, afterShort.first, 0.5f, "$type, shown $shown")
            // a text is cut to whole lines, so what is long in a Column is a height of its own
            val (_, afterLong) = if (type == "Row") ends(type, long, shown = shown) else ends(type, "tall", """,["p",2,"height",1000]""", shown)
            assertEquals(324f, afterLong.second, 0.5f, "$type, shown $shown: the tail is at the end, whole")
            assertEquals(afterShort.second - afterShort.first, afterLong.second - afterLong.first, 0.5f, "$type, shown $shown")
        }
    }
}
