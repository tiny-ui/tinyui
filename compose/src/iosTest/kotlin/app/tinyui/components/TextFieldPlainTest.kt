package app.tinyui.components

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextInputSelection
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.sp
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** `variant="plain"`, `style`, `keyboard="decimal"` and `grouping` on a `TextField` (docs/components.md §3). */
@OptIn(ExperimentalTestApi::class)
class TextFieldPlainTest {
    private val problems = ArrayList<PatchProblem>()
    private val registry = ComponentRegistry().registerBuiltins()
    private val tree = NodeTree(registry) { problems += it }
    private val events = ArrayList<String>()
    private val renderer = NodeRenderer(registry, onEvent = { _, event, payload -> events += "$event $payload" })
    private val scheme = lightColorScheme(outline = Color.Black, onSurface = Color.White, onSurfaceVariant = Color.White, error = Color.Red)
    private val typography = Typography(headlineSmall = TextStyle(fontSize = 24.sp, lineHeight = 34.sp))

    private fun field(props: String) = """[["c",1,"TextField"],["p",1,"width",300]$props,["i",0,1,0]]"""

    private fun height(props: String): Dp {
        var height = 0.dp
        runComposeUiTest {
            tree.apply(field(props))
            setContent { MaterialTheme(scheme, typography = typography) { renderer.Render(tree.node(1)!!) } }
            waitForIdle()
            assertTrue(problems.isEmpty(), problems.toString())
            height = onRoot().getBoundsInRoot().height
        }
        return height
    }

    @Test
    fun plainIsOneLineOfItsStyleTall() {
        assertEquals(34.dp, height(""",["p",1,"variant","plain"],["p",1,"style","headlineSmall"],["p",1,"placeholder","0.00"]"""))
    }

    /** Whether any pixel is [match], with [text] set. */
    private fun anyPixel(props: String, match: (Color) -> Boolean): Boolean {
        var found = false
        runComposeUiTest {
            tree.apply(field(props))
            setContent { MaterialTheme(scheme, typography = typography) { renderer.Render(tree.node(1)!!) } }
            waitForIdle()
            assertTrue(problems.isEmpty(), problems.toString())
            val image = onRoot().captureToImage()
            val pixels = image.toPixelMap()
            found = (0 until image.width).any { x -> (0 until image.height).any { y -> match(pixels[x, y]) } }
        }
        return found
    }

    private fun black(c: Color) = c.alpha > 0.5f && c.red < 0.3f && c.green < 0.3f && c.blue < 0.3f
    private fun red(c: Color) = c.alpha > 0.5f && c.red > 0.8f && c.green < 0.3f && c.blue < 0.3f

    @Test
    fun outlinedHasAnOutline() = assertTrue(anyPixel("", ::black))

    @Test
    fun plainHasNone() = assertTrue(!anyPixel(""",["p",1,"variant","plain"]""", ::black))

    @Test
    fun anErrorColoursThePlainText() =
        assertTrue(anyPixel(""",["p",1,"variant","plain"],["p",1,"initialText","35000"],["p",1,"error",true]""", ::red))

    @Test
    fun groupingIsShownAndNotReported() = runComposeUiTest {
        tree.apply(field(""",["p",1,"keyboard","decimal"],["p",1,"grouping",true],["p",1,"onChange",true]"""))
        setContent { MaterialTheme(scheme) { renderer.Render(tree.node(1)!!) } }
        waitForIdle()
        onNode(hasSetTextAction()).performTextInput("20000")
        waitForIdle()
        assertTrue("\"20000\"" in events.last(), events.toString())
        // an edit in the middle lands where the plain text has it: 20000 -> 201000
        onNode(hasSetTextAction()).performTextInputSelection(TextRange(2))
        onNode(hasSetTextAction()).performTextInput("1")
        waitForIdle()
        assertTrue("\"201000\"" in events.last(), events.toString())
        assertTrue(problems.isEmpty(), problems.toString())
    }

    @Test
    fun aTypedCommaIsTheDecimalSeparator() = runComposeUiTest {
        tree.apply(field(""",["p",1,"keyboard","decimal"],["p",1,"onChange",true]"""))
        setContent { MaterialTheme(scheme) { renderer.Render(tree.node(1)!!) } }
        waitForIdle()
        for (key in listOf("1", ",", "5")) onNode(hasSetTextAction()).performTextInput(key)
        waitForIdle()
        assertTrue("\"1.5\"" in events.last(), events.toString())
        assertTrue(events.none { "," in it.substringAfter("text\":") }, events.toString())
    }

    @Test
    fun aPagesTextIsNotReadAsTyping() = runComposeUiTest {
        tree.apply(field(""",["p",1,"keyboard","decimal"],["p",1,"grouping",true],["p",1,"onChange",true],["x",1,"setText",{"text":"20000.00"}]"""))
        setContent { MaterialTheme(scheme) { renderer.Render(tree.node(1)!!) } }
        waitForIdle()
        assertTrue("\"20000.00\"" in events.single(), events.toString())
    }
}
