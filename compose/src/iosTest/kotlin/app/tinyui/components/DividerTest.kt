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
    /** The runs along the middle of a black 4dp divider 100dp wide on white, in dp: line, gap, line, gap … */
    private fun runs(props: String): List<Dp> {
        val problems = ArrayList<PatchProblem>()
        val registry = ComponentRegistry().registerBuiltins()
        val tree = NodeTree(registry) { problems += it }
        val renderer = NodeRenderer(registry, onEvent = { _, _, _ -> })
        val runs = ArrayList<Dp>()
        runComposeUiTest {
            tree.apply("""[["c",1,"Divider"],["p",1,"width",100],["p",1,"thickness",4],["p",1,"color","#000000"]$props,["i",0,1,0]]""")
            setContent { MaterialTheme { Box(Modifier.background(Color.White)) { renderer.Render(tree.node(1)!!) } } }
            waitForIdle()
            assertTrue(problems.isEmpty(), problems.toString())
            val image = onRoot().captureToImage()
            val pixels = image.toPixelMap()
            val y = image.height / 2
            var start = 0
            for (x in 1..image.width) {
                if (x == image.width || (pixels[x, y].red < 0.5f) != (pixels[start, y].red < 0.5f)) {
                    with(density) { runs += (x - start).toDp() }
                    start = x
                }
            }
        }
        return runs
    }

    private fun assertAbout(expected: Float, actual: Dp) = assertTrue(abs(actual.value - expected) <= 1f, "expected about ${expected}dp, was $actual")

    @Test
    fun withoutDashTheLineIsSolid() {
        val runs = runs("")
        assertEquals(1, runs.size, runs.toString())
        assertAbout(100f, runs[0])
    }

    @Test
    fun dashAndDashGapSetTheDashesAndTheSpaceBetween() {
        val runs = runs(""",["p",1,"dash",10],["p",1,"dashGap",5]""")
        // 10 on, 5 off from the start: seven whole dashes in 100dp, the last cut at the end
        assertAbout(10f, runs[0])
        assertAbout(5f, runs[1])
        assertAbout(10f, runs[2])
        assertTrue(runs.size >= 13, runs.toString())
    }

    @Test
    fun withoutDashGapTheGapIsAsLongAsTheDash() {
        val runs = runs(""",["p",1,"dash",10]""")
        assertAbout(10f, runs[0])
        assertAbout(10f, runs[1])
    }
}
