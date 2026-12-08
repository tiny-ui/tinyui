package app.tinyui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.Dp
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** `Divider` is M3's solid line; with `dash` it is dashed, `dashGap` apart or as far apart as the dash is long. */
@OptIn(ExperimentalTestApi::class)
class DividerTest {
    /** A run of pixels of one kind along a row: [dark] or not, [length] long. */
    private data class Run(val dark: Boolean, val length: Dp)

    /** What a black divider 100dp wide on white looks like: the runs across its middle row, and how many rows are dark. */
    private class Drawn(val runs: List<Run>, val darkRows: Dp)

    private fun draw(props: String, thickness: Int = 4): Drawn {
        val problems = ArrayList<PatchProblem>()
        val registry = ComponentRegistry().registerBuiltins()
        val tree = NodeTree(registry) { problems += it }
        val renderer = NodeRenderer(registry, onEvent = { _, _, _ -> })
        var drawn: Drawn? = null
        runComposeUiTest {
            tree.apply("""[["c",1,"Divider"],["p",1,"width",100],["p",1,"thickness",$thickness],["p",1,"color","#000000"]$props,["i",0,1,0]]""")
            setContent { MaterialTheme { Box(Modifier.background(Color.White)) { renderer.Render(tree.node(1)!!) } } }
            waitForIdle()
            assertTrue(problems.isEmpty(), problems.toString())
            val image = onRoot().captureToImage()
            val pixels = image.toPixelMap()
            fun dark(x: Int, y: Int) = pixels[x, y].red < 0.5f
            // the row the line is on: the darkest one, so a line thinner than the node is found wherever it is drawn
            val y = (0 until image.height).maxBy { y -> (0 until image.width).count { dark(it, y) } }
            val runs = ArrayList<Run>()
            var start = 0
            for (x in 1..image.width) {
                if (x == image.width || dark(x, y) != dark(start, y)) {
                    with(density) { runs += Run(dark(start, y), (x - start).toDp()) }
                    start = x
                }
            }
            val firstDash = (0 until image.width).first { dark(it, y) }
            with(density) { drawn = Drawn(runs, (0 until image.height).count { dark(firstDash, it) }.toDp()) }
        }
        return drawn!!
    }

    private fun assertAbout(expected: Float, actual: Dp) = assertTrue(abs(actual.value - expected) <= 1f, "expected about ${expected}dp, was $actual")

    /** Whole dashes and gaps alternate across the row, [dash] and [gap] long, the last one cut where the line ends. */
    private fun assertDashes(runs: List<Run>, dash: Float, gap: Float) {
        assertTrue(runs.size >= 3, runs.toString())
        runs.forEachIndexed { i, run ->
            assertEquals(i % 2 == 0, run.dark, "run $i of $runs")
            if (i < runs.size - 1) assertAbout(if (run.dark) dash else gap, run.length)
        }
    }

    @Test
    fun withoutDashTheLineIsSolid() {
        val runs = draw("").runs
        assertEquals(listOf(true), runs.map { it.dark }, runs.toString())
        assertAbout(100f, runs[0].length)
    }

    @Test
    fun dashAndDashGapSetTheDashesAndTheSpaceBetween() = assertDashes(draw(""",["p",1,"dash",10],["p",1,"dashGap",5]""").runs, 10f, 5f)

    @Test
    fun withoutDashGapTheGapIsAsLongAsTheDash() = assertDashes(draw(""",["p",1,"dash",10]""").runs, 10f, 10f)

    /** A node taller than the line (a layout `height`) does not make the line thicker, dashed or not, as M3's own. */
    @Test
    fun theLineIsAsThickAsThicknessInATallerNode() {
        assertAbout(1f, draw(""",["p",1,"height",20]""", thickness = 1).darkRows)
        assertAbout(1f, draw(""",["p",1,"height",20],["p",1,"dash",10]""", thickness = 1).darkRows)
    }

    /** A dash too short to draw does not break the page: the line is still drawn, solid or dashed. */
    @Test
    fun aDashTooShortToDrawStillDrawsALine() {
        assertTrue(draw(""",["p",1,"dash",0.0001]""").runs.any { it.dark })
    }
}
