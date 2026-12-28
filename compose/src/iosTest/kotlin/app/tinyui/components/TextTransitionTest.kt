package app.tinyui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.v2.runComposeUiTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** `Text`'s `contentTransition` and `animateOpacity` (docs/animation.md §4), rendered through the node tree like a page would. */
@OptIn(ExperimentalTestApi::class)
class TextTransitionTest {
    private val registry = ComponentRegistry().registerBuiltins()

    /** The theme's `primary`, a link's colour: a test that sets it is a host changing its theme in place. */
    private var primary by mutableStateOf(Color.Black)

    /** Mounts a tappable (so it can be found whatever it shows) black-on-white `Text` of "1" with [props]; the clock is stopped. */
    private fun withText(props: String = "", block: ComposeUiTest.(NodeTree) -> Unit) = runComposeUiTest {
        val problems = ArrayList<PatchProblem>()
        val tree = NodeTree(registry) { problems += it }
        val renderer = NodeRenderer(registry, onEvent = { _, _, _ -> })
        tree.apply("""[["c",1,"Text"],["p",1,"text","1"],["p",1,"color","#000000"],["p",1,"background","#FFFFFF"],["p",1,"fontSize",40],["p",1,"onClick",true]$props,["i",0,1,0]]""")
        // on white, so a node that has faded out shows white and not whatever the window is
        setContent { MaterialTheme(lightColorScheme(primary = primary)) { Box(Modifier.background(Color.White)) { renderer.Render(tree.node(1)!!) } } }
        waitForIdle()
        mainClock.autoAdvance = false
        block(tree)
        mainClock.autoAdvance = true
        waitForIdle()
        assertTrue(problems.isEmpty(), problems.toString())
    }

    // the first: a link in the text is tappable as well, and comes after the node it is in
    private fun ComposeUiTest.pixels() = onAllNodes(hasClickAction()).onFirst().captureToImage().toPixelMap()

    /** The rows of the node that have ink on them, as first..last over its height; ink is what is darker than [below]. */
    private fun ComposeUiTest.ink(below: Float = 0.6f): ClosedFloatingPointRange<Float>? {
        val p = pixels()
        val rows = (0 until p.height).filter { y -> (0 until p.width).any { x -> p[x, y].red < below } }
        return if (rows.isEmpty()) null else rows.first().toFloat() / p.height..rows.last().toFloat() / p.height
    }

    /** The red of the node's darkest pixel: 0 for black ink at full opacity, 1 for none. */
    private fun ComposeUiTest.darkest(): Float {
        val p = pixels()
        return (0 until p.width).minOf { x -> (0 until p.height).minOf { y -> p[x, y].red } }
    }

    private fun ComposeUiTest.shows(text: String) = onAllNodes(hasText(text)).fetchSemanticsNodes().isNotEmpty()

    private val roll = """,["p",1,"contentTransition","rollUp"]"""

    @Test
    fun withoutATransitionTheTextIsReplacedAtOnce() = withText { tree ->
        val rest = ink()
        tree.apply("""[["p",1,"text","1 "]]""")
        mainClock.advanceTimeBy(32)
        assertEquals(rest, ink())
    }

    @Test
    fun rollsOverFramesAndEndsAtRest() = withText(roll) { tree ->
        val rest = ink()!!
        // the same glyph, so ink off its resting rows can only be the roll
        tree.apply("""[["p",1,"text","1 "]]""")
        mainClock.advanceTimeBy(100)
        val mid = ink()!!
        assertTrue(mid.start < rest.start - 0.05f || mid.endInclusive > rest.endInclusive + 0.05f, "on its way: $mid, at rest $rest")
        mainClock.advanceTimeBy(2000)
        assertEquals(rest, ink())
    }

    @Test
    fun theFirstTextDoesNotRoll() = runComposeUiTest {
        val tree = NodeTree(registry) {}
        val renderer = NodeRenderer(registry, onEvent = { _, _, _ -> })
        tree.apply("""[["c",1,"Text"],["p",1,"text","1"],["p",1,"color","#000000"],["p",1,"background","#FFFFFF"],["p",1,"fontSize",40],["p",1,"onClick",true]$roll,["i",0,1,0]]""")
        mainClock.autoAdvance = false
        setContent { MaterialTheme { renderer.Render(tree.node(1)!!) } }
        mainClock.advanceTimeByFrame()
        mainClock.advanceTimeByFrame()
        val first = ink()
        mainClock.advanceTimeBy(2000)
        assertEquals(ink(), first)
    }

    @Test
    fun aTransitionSetTogetherWithTheTextRollsFromTheNextChangeOn() = withText { tree ->
        val rest = ink()
        tree.apply("""[["p",1,"text","1 "],["p",1,"contentTransition","rollDown"]]""")
        mainClock.advanceTimeBy(100)
        assertEquals(rest, ink(), "replaced at once, as with animateOpacity")
        tree.apply("""[["p",1,"text","1"]]""")
        mainClock.advanceTimeBy(100)
        assertTrue(ink() != rest, "the next one rolls")
    }

    @Test
    fun aTransitionAloneDoesNotRoll() = withText { tree ->
        val rest = ink()
        tree.apply("""[["p",1,"contentTransition","rollDown"]]""")
        mainClock.advanceTimeBy(100)
        assertEquals(rest, ink())
    }

    @Test
    fun aScreenReaderGetsTheNewTextOnly() = withText(roll) { tree ->
        tree.apply("""[["p",1,"text","2"]]""")
        mainClock.advanceTimeBy(100)
        assertTrue(shows("2"))
        assertTrue(!shows("1"), "the text on its way out is not content")
    }

    @Test
    fun aChangeHalfwayEndsAtTheLatest() = withText(roll) { tree ->
        tree.apply("""[["p",1,"text","2"]]""")
        mainClock.advanceTimeBy(100)
        tree.apply("""[["p",1,"text","3"],["p",1,"contentTransition","rollDown"]]""")
        mainClock.advanceTimeBy(100)
        tree.apply("""[["p",1,"text","1"]]""")
        mainClock.advanceTimeBy(2000)
        assertTrue(shows("1") && !shows("2") && !shows("3"))
    }

    @Test
    fun aTextThatGoesBackHalfwayLeavesInTheNewDirection() = withText(roll) { tree ->
        // from and back to a blank, so the only ink is the "1" that comes in and then has to leave
        tree.apply("""[["p",1,"text","\u00a0"]]""")
        mainClock.advanceTimeBy(2000)
        tree.apply("""[["p",1,"text","1"]]""")
        mainClock.advanceTimeBy(160)
        tree.apply("""[["p",1,"text","\u00a0"],["p",1,"contentTransition","rollDown"]]""")
        // two frames for what is left of the way in; it fades as it goes, so faint ink counts
        mainClock.advanceTimeBy(32)
        val turned = ink(below = 0.95f)!!
        mainClock.advanceTimeBy(64)
        val leaving = ink(below = 0.95f)!!
        assertTrue(leaving.start > turned.start, "rollDown leaves downwards: $leaving, was $turned")
    }

    @Test
    fun aLinksNewColourDoesNotRoll() = withText("""$roll,["p",1,"markup",true],["p",1,"text","[1](t)"]""") { _ ->
        val rest = ink()
        primary = Color(0xFF400000)
        repeat(8) {
            mainClock.advanceTimeBy(48)
            assertEquals(rest, ink())
        }
        assertEquals(0x40 / 255f, darkest(), 0.02f, "the new colour is shown")
    }

    @Test
    fun theColourChangesWhileItRolls() = withText(roll) { tree ->
        tree.apply("""[["p",1,"text","2"]]""")
        mainClock.advanceTimeBy(2000)
        tree.apply("""[["p",1,"color","#FFFFFF"]]""")
        mainClock.advanceTimeBy(100)
        assertEquals(null, ink(), "white on white")
    }

    @Test
    fun alignEndKeepsTheTextAtTheEndOfAWiderNode() = withText("""$roll,["p",1,"width",200],["p",1,"align","end"]""") { tree ->
        tree.apply("""[["p",1,"text","2"]]""")
        mainClock.advanceTimeBy(2000)
        val p = onNode(hasClickAction()).captureToImage().toPixelMap()
        val columns = (0 until p.width).filter { x -> (0 until p.height).any { y -> p[x, y].red < 0.6f } }
        assertTrue(columns.first() > p.width / 2, "ink starts at ${columns.first()} of ${p.width}")
    }

    @Test
    fun animateOpacityFadesOverFrames() = withText(""",["p",1,"opacity",1],["p",1,"animateOpacity",true]""") { tree ->
        assertTrue(darkest() < 0.1f)
        tree.apply("""[["p",1,"opacity",0]]""")
        mainClock.advanceTimeBy(64)
        val mid = darkest()
        assertTrue(mid > 0.05f && mid < 0.95f, "on its way: $mid")
        mainClock.advanceTimeBy(2000)
        assertTrue(darkest() > 0.98f)
    }

    @Test
    fun aTransitionSetOrClearedKeepsTheFade() = withText(""",["p",1,"opacity",1],["p",1,"animateOpacity",true]""") { tree ->
        tree.apply("""[["p",1,"opacity",0],["p",1,"contentTransition","rollUp"]]""")
        mainClock.advanceTimeBy(64)
        val set = darkest()
        assertTrue(set > 0.05f && set < 0.95f, "on its way after it was set: $set")
        tree.apply("""[["p",1,"contentTransition",null]]""")
        mainClock.advanceTimeBy(32)
        val cleared = darkest()
        assertTrue(cleared > set && cleared < 0.95f, "still on its way after it was cleared: $cleared, was $set")
        mainClock.advanceTimeBy(2000)
        assertTrue(darkest() > 0.98f)
    }
}
