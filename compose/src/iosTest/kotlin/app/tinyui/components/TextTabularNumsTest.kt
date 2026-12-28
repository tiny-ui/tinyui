package app.tinyui.components

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.v2.runComposeUiTest
import app.tinyui.components.impl.withTabularNums
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** `tabularNums` gives every digit the same width (docs/components.md §3). */
@OptIn(ExperimentalTestApi::class)
class TextTabularNumsTest {
    /** How wide "1111" and "4444" come out: the platform's own font has a narrow 1. */
    private fun widths(props: String, typography: Typography = Typography()): Pair<Int, Int> {
        val problems = ArrayList<PatchProblem>()
        val registry = ComponentRegistry().registerBuiltins()
        val tree = NodeTree(registry) { problems += it }
        val renderer = NodeRenderer(registry, onEvent = { _, _, _ -> })
        var ones = 0
        var fours = 0
        runComposeUiTest {
            val texts = listOf(2 to "1111", 3 to "4444").joinToString(",") { (id, text) -> """["c",$id,"Text"],["p",$id,"text","$text"],["p",$id,"fontSize",40]$props,["i",1,$id,${id - 2}]""".replace("#id", "$id") }
            tree.apply("""[["c",1,"Column"],$texts,["i",0,1,0]]""")
            setContent { MaterialTheme(typography = typography) { renderer.Render(tree.node(1)!!) } }
            waitForIdle()
            ones = onNodeWithText("1111").fetchSemanticsNode().size.width
            fours = onNodeWithText("4444").fetchSemanticsNode().size.width
        }
        assertTrue(problems.isEmpty(), problems.toString())
        return ones to fours
    }

    @Test
    fun digitsKeepTheirOwnWidthByDefault() {
        val (ones, fours) = widths("")
        assertTrue(ones < fours, "$ones < $fours")
    }

    @Test
    fun tabularNumsMakesDigitsEquallyWide() {
        val (ones, fours) = widths(""",["p",#id,"tabularNums",true]""")
        assertEquals(fours, ones)
    }

    @Test
    fun tabularNumsAddsToTheFeaturesOfTheHostsStyle() {
        assertEquals("tnum", withTabularNums(Typography().bodyLarge).fontFeatureSettings)
        assertEquals("ss01, tnum", withTabularNums(Typography().bodyLarge.copy(fontFeatureSettings = "ss01")).fontFeatureSettings)
        // and the two together are still understood by the text engine
        val host = Typography().let { it.copy(bodyLarge = it.bodyLarge.copy(fontFeatureSettings = "ss01")) }
        val (ones, fours) = widths(""",["p",#id,"style","bodyLarge"],["p",#id,"tabularNums",true]""", host)
        assertEquals(fours, ones)
    }
}
