package app.tinyui.components

import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.v2.runComposeUiTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Animations run at the speed of the host's `MaterialTheme.motionScheme` (docs/animation.md §3). */
@OptIn(ExperimentalTestApi::class)
class MotionSchemeTest {
    private val problems = ArrayList<PatchProblem>()
    private val registry = ComponentRegistry().registerBuiltins()
    private val tree = NodeTree(registry) { problems += it }
    private val renderer = NodeRenderer(registry, onEvent = { _, _, _ -> })

    /** A second, evenly, on one of the slow specs and at once on every other: an animation on the wrong one is over in a frame. */
    private class Slow(private val spatial: Boolean) : MotionScheme {
        private fun <T> spec(slow: Boolean): FiniteAnimationSpec<T> = if (slow) tween(1000, easing = LinearEasing) else snap()
        override fun <T> defaultSpatialSpec() = spec<T>(false)
        override fun <T> fastSpatialSpec() = spec<T>(false)
        override fun <T> slowSpatialSpec() = spec<T>(spatial)
        override fun <T> defaultEffectsSpec() = spec<T>(false)
        override fun <T> fastEffectsSpec() = spec<T>(false)
        override fun <T> slowEffectsSpec() = spec<T>(!spatial)
    }

    @Test
    fun animateSizeUsesTheSlowSpatialSpec() = runComposeUiTest {
        tree.apply("""[["c",1,"Column"],["p",1,"animateSize",true],["c",2,"Box"],["p",2,"width",40],["p",2,"height",40],["i",0,1,0],["i",1,2,0]]""")
        setContent { MaterialTheme(motionScheme = Slow(spatial = true)) { Box(Modifier.testTag("wrap")) { renderer.Render(tree.node(1)!!) } } }
        waitForIdle()
        fun height() = onNodeWithTag("wrap").fetchSemanticsNode().size.height
        val start = height()
        mainClock.autoAdvance = false
        tree.apply("""[["c",3,"Box"],["p",3,"width",40],["p",3,"height",200],["i",1,3,1]]""")
        mainClock.advanceTimeBy(500)
        val mid = height()
        mainClock.advanceTimeBy(1000)
        val end = height()
        assertEquals(start * 6, end, "grows from 40 to 240")
        val way = (mid - start).toFloat() / (end - start)
        assertTrue(way > 0.35f && way < 0.55f, "about half way after half the time: $way")
        assertTrue(problems.isEmpty(), problems.toString())
    }

    @Test
    fun popoverFadesInAndOutWithTheSlowEffectsSpec() = runComposeUiTest {
        // the text is a black block on the card, so what is on screen tells how far the card has faded
        tree.apply(
            """[["c",1,"Box"],["p",1,"width",100],["p",1,"height",40],["c",2,"Popover"],["p",2,"open",false],""" +
                """["c",3,"Text"],["p",3,"text","hint"],["p",3,"width",60],["p",3,"height",60],["p",3,"background","#000000"],["i",0,1,0],["i",1,2,0],["i",2,3,0]]""",
        )
        setContent { MaterialTheme(motionScheme = Slow(spatial = false)) { Box(Modifier.testTag("wrap")) { renderer.Render(tree.node(1)!!) } } }
        waitForIdle()
        fun alpha(): Float {
            val pixels = onNodeWithText("hint").captureToImage().toPixelMap()
            return pixels[pixels.width / 2, pixels.height * 3 / 4].let { 1f - it.red * it.alpha - (1f - it.alpha) }
        }
        mainClock.autoAdvance = false
        tree.apply("""[["p",2,"open",true]]""")
        mainClock.advanceTimeBy(500)
        val opening = alpha()
        assertTrue(opening > 0.3f && opening < 0.6f, "about half way in: $opening")
        mainClock.advanceTimeBy(1000)
        assertEquals(1f, alpha(), 0.02f, "opaque once open")
        tree.apply("""[["p",2,"open",false]]""")
        mainClock.advanceTimeBy(500)
        onNodeWithText("hint").assertExists("still fading out")
        val closing = alpha()
        mainClock.advanceTimeBy(1000)
        onNodeWithText("hint").assertDoesNotExist()
        assertTrue(closing > 0.4f && closing < 0.7f, "about half way out: $closing")
        assertTrue(problems.isEmpty(), problems.toString())
    }
}
