package app.tinyui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertTrue

/** What a `Loading` actually draws (docs/components.md §5, §6): which indicator, and how thick the circular one's ring is. */
@OptIn(ExperimentalTestApi::class)
class LoadingDrawTest {
    /** Black on white at the first frame: how many pixels are dark, and whether the middle one is. */
    private class Drawn(val dark: Int, val middleDark: Boolean)

    private fun capture(content: @Composable () -> Unit, change: (() -> Unit)? = null): Drawn {
        var drawn: Drawn? = null
        runComposeUiTest {
            mainClock.autoAdvance = false
            setContent { MaterialTheme { Box(Modifier.background(Color.White)) { content() } } }
            mainClock.advanceTimeByFrame()
            if (change != null) {
                change()
                mainClock.advanceTimeByFrame()
                mainClock.advanceTimeByFrame()
            }
            val pixels = onRoot().captureToImage().toPixelMap()
            var dark = 0
            for (x in 0 until pixels.width) for (y in 0 until pixels.height) if (pixels[x, y].red < 0.5f) dark++
            drawn = Drawn(dark, pixels[pixels.width / 2, pixels.height / 2].red < 0.5f)
        }
        return drawn!!
    }

    private fun loading(defaults: TinyUIDefaults, props: String, change: String? = null): Drawn {
        val problems = ArrayList<PatchProblem>()
        val registry = ComponentRegistry().registerBuiltins()
        val tree = NodeTree(registry) { problems += it }
        val renderer = NodeRenderer(registry, onEvent = { _, _, _ -> })
        tree.apply("""[["c",1,"Loading"],["p",1,"color","#000000"]$props,["i",0,1,0]]""")
        val drawn = capture(
            { CompositionLocalProvider(LocalTinyUIDefaults provides defaults) { renderer.Render(tree.node(1)!!) } },
            change?.let { { tree.apply(it) } },
        )
        assertTrue(problems.isEmpty(), problems.toString())
        return drawn
    }

    private fun ring(diameter: Dp, stroke: Dp) = capture({ CircularProgressIndicator(Modifier.size(diameter), color = Color.Black, strokeWidth = stroke) })

    private val circular = TinyUIDefaults(loading = LoadingStyle(LoadingIndicatorKind.Circular))

    private fun assertNear(expected: Int, actual: Int) =
        assertTrue(actual in (expected * 0.8).toInt()..(expected * 1.2).toInt(), "expected about $expected dark pixels, was $actual")

    /** The count tells a ring half as thick again from the right one, so the checks below can fail. */
    @Test
    fun theCountTellsStrokesApart() {
        assertTrue(ring(20.dp, 3.dp).dark > ring(20.dp, 2.dp).dark * 1.2)
    }

    @Test
    fun expressiveIsAFilledShapeAndCircularARing() {
        assertTrue(loading(TinyUIDefaults(), """,["p",1,"size",40]""").middleDark)
        assertTrue(!loading(circular, """,["p",1,"size",40]""").middleDark)
    }

    @Test
    fun circularRingIsATenthOfItsDiameter() {
        assertNear(ring(40.dp, 4.dp).dark, loading(circular, """,["p",1,"size",40]""").dark)
    }

    @Test
    fun circularRingFollowsTheSizeWidthAndHeightDrawItAt() {
        assertNear(ring(20.dp, 2.dp).dark, loading(circular, """,["p",1,"width",20],["p",1,"height",20]""").dark)
    }

    @Test
    fun circularRingStaysAtTheDrawnSizeWhenSizeChanges() {
        val drawn = loading(circular, """,["p",1,"size",24],["p",1,"width",20],["p",1,"height",20]""", change = """[["p",1,"size",30]]""")
        assertNear(ring(20.dp, 2.dp).dark, drawn.dark)
    }
}
