package app.tinyui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** `Text`'s `minFontSize` (docs/components.md §3): text too long for its line shrinks, down to that size. */
@OptIn(ExperimentalTestApi::class)
class TextMinFontSizeTest {
    private val problems = ArrayList<PatchProblem>()
    private val registry = ComponentRegistry().registerBuiltins()
    private var tree = NodeTree(registry) { problems += it }
    private val renderer = NodeRenderer(registry, onEvent = { _, _, _ -> })

    private val short = "1,234.00"
    private val long = "123,456,789,012.00"
    private val longest = "123,456,789,012,345,678,901,234,567.00"

    private fun ComposeUiTest.laidOut(text: String): TextLayoutResult {
        val results = ArrayList<TextLayoutResult>()
        onNodeWithText(text).fetchSemanticsNode().config.getOrNull(SemanticsActions.GetTextLayoutResult)!!.action!!(results)
        return results.single()
    }

    private lateinit var measurer: TextMeasurer
    private lateinit var headline: TextStyle

    /** The size drawn, told by how wide the text came out: `layoutInput` has the style as it was before shrinking. No letter spacing in headlineMedium, so width is in proportion. */
    private val TextLayoutResult.fontSize: Float
        get() = 28f * multiParagraph.maxIntrinsicWidth / measurer.measure(layoutInput.text, headline).multiParagraph.maxIntrinsicWidth

    private fun assertSize(expected: Float, actual: Float, message: String? = null) = assertEquals(expected, actual, 0.1f, message)
    private fun assertShrunk(size: Float) = assertTrue(size > 14.1f && size < 27.9f, "$size")

    private val TextLayoutResult.cut get() = isLineEllipsized(lineCount - 1)

    /** [ops] in 200dp. */
    private fun render(ops: String, check: ComposeUiTest.() -> Unit) = runComposeUiTest {
        tree = NodeTree(registry) { problems += it }
        tree.apply(ops)
        setContent { MaterialTheme { measurer = rememberTextMeasurer(); headline = MaterialTheme.typography.headlineMedium; Box(Modifier.width(200.dp)) { renderer.Render(tree.node(1)!!) } } }
        waitForIdle()
        assertTrue(problems.isEmpty(), problems.toString())
        check()
    }

    /** A Text alone in 200dp, 28sp. */
    private fun text(text: String, props: String, check: ComposeUiTest.(TextLayoutResult) -> Unit) =
        render("""[["c",1,"Text"],["p",1,"text","$text"],["p",1,"style","headlineMedium"]$props,["i",0,1,0]]""") { check(laidOut(text)) }

    private val min14 = """,["p",1,"minFontSize",14]"""

    @Test
    fun textThatFitsKeepsItsSize() = text(short, min14) { assertSize(28f, it.fontSize) }

    @Test
    fun textTooLongShrinksAndIsWhole() = text(long, min14) {
        assertShrunk(it.fontSize)
        assertEquals(1, it.lineCount)
        assertFalse(it.cut)
    }

    @Test
    fun withoutItTextIsCutAtItsOwnSize() = text(long, """,["p",1,"maxLines",1]""") {
        assertSize(28f, it.fontSize)
        assertTrue(it.cut)
    }

    /** An ellipsis, not a clip: an amount short of a few digits would read as another amount. */
    @Test
    fun stillTooLongAtTheSmallestSizeEndsInAnEllipsis() = text(longest, min14) {
        assertSize(14f, it.fontSize)
        assertEquals(1, it.lineCount)
        assertTrue(it.cut)
    }

    /** Words are where a line could break: it still is one line, shrunk, not the first words of it. */
    @Test
    fun wordsShrinkToo() = text("Total balance 1 234,00", min14) {
        assertShrunk(it.fontSize)
        assertEquals(1, it.lineCount)
        assertFalse(it.cut)
    }

    @Test
    fun maxLinesOfItsOwnIsKept() {
        text(long, """$min14,["p",1,"maxLines",2]""") { assertSize(28f, it.fontSize); assertEquals(2, it.lineCount) }
        text(longest, """$min14,["p",1,"maxLines",2]""") {
            assertShrunk(it.fontSize)
            assertEquals(2, it.lineCount)
            assertFalse(it.cut)
        }
        // 0 is no limit, said out loud
        text(longest, """$min14,["p",1,"maxLines",0]""") {
            assertSize(28f, it.fontSize)
            assertTrue(it.lineCount > 2, "${it.lineCount}")
        }
    }

    /** headlineMedium is 28sp on a line of 36: the line keeps its height, so nothing under it moves. */
    @Test
    fun theSizeOfTheStyleIsTheLargestAndTheLineKeepsItsHeight() {
        val heights = ArrayList<Int>()
        text(short, min14) { assertSize(28f, it.fontSize); heights += it.size.height }
        text(long, min14) { assertShrunk(it.fontSize); heights += it.size.height }
        assertEquals(heights[0], heights[1])
        // a fontSize of the page's own is the largest instead
        text(short, """$min14,["p",1,"fontSize",20]""") { assertSize(20f, it.fontSize) }
    }

    /** Not below the size it has: nothing to shrink, but still the one line the page asked for, whatever size the host's style has. */
    @Test
    fun aSmallestSizeNotBelowItsOwnKeepsTheSizeAndTheLine() {
        for (min in listOf(28, 40)) for (amount in listOf(short, long)) text(amount, """,["p",1,"minFontSize",$min]""") {
            assertSize(28f, it.fontSize, "$min")
            assertEquals(1, it.lineCount, "$min")
            assertEquals(amount == long, it.cut, "$min")
        }
    }

    /** No size at all: as if it were not set, wrapping included. */
    @Test
    fun aSmallestSizeOfZeroOrLessIsNotSet() {
        for (min in listOf(0, -1)) text(long, """,["p",1,"minFontSize",$min]""") {
            assertSize(28f, it.fontSize, "$min")
            assertTrue(it.lineCount > 1, "$min: ${it.lineCount}")
        }
    }

    @Test
    fun itFollowsTheTextAndTheProp() = text(long, min14) {
        tree.apply("""[["p",1,"text","$short"]]""")
        waitForIdle()
        assertSize(28f, laidOut(short).fontSize)
        tree.apply("""[["p",1,"text","$long"]]""")
        waitForIdle()
        assertShrunk(laidOut(long).fontSize)
        tree.apply("""[["p",1,"minFontSize",null]]""")
        waitForIdle()
        assertSize(28f, laidOut(long).fontSize)
    }

    @Test
    fun aRollingTextAndOneWithMarksShrink() {
        text(long, """$min14,["p",1,"contentTransition","rollUp"]""") { assertShrunk(it.fontSize); assertFalse(it.cut) }
        render("""[["c",1,"Text"],["p",1,"text","**$long**"],["p",1,"markup",true],["p",1,"style","headlineMedium"],["p",1,"minFontSize",14],["i",0,1,0]]""") {
            assertShrunk(laidOut(long).fontSize)
            assertFalse(laidOut(long).cut)
        }
    }

    /** The case it is for: an amount and its currency on one line, the currency right after a short amount and whole after a long one. */
    @Test
    fun anAmountLeavesRoomForItsCurrency() {
        fun currency(amount: String): Pair<Float, Float> {
            var at = 0f to 0f
            render(
                """[["c",1,"Row"],["p",1,"gap",4],["c",2,"Text"],["p",2,"text","$amount"],["p",2,"fontSize",28],["p",2,"minFontSize",14],["p",2,"weight",1],["p",2,"weightFill",false],""" +
                    """["c",3,"Text"],["p",3,"text","CNY"],["i",1,2,0],["i",1,3,1],["i",0,1,0]]""",
            ) {
                assertFalse(laidOut(amount).cut, amount)
                val b = onNodeWithText("CNY").getBoundsInRoot()
                assertEquals(onNodeWithText(amount).getBoundsInRoot().right.value + 4f, b.left.value, 0.5f)
                at = b.left.value to (b.right - b.left).value
            }
            return at
        }
        val (left, width) = currency(short)
        val (pushed, whole) = currency(long)
        assertTrue(left < pushed, "$left < $pushed")
        assertEquals(width, whole, 0.5f)
    }
}
