package app.tinyui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** An open `Menu`, and the menu of a `Select`: which option shows as chosen, and what a pick reports (docs/components.md §3). */
@OptIn(ExperimentalTestApi::class)
class MenuTest {
    private val problems = ArrayList<PatchProblem>()
    private val dispatched = ArrayList<Pair<String, String>>()
    private val registry = ComponentRegistry().registerBuiltins()
    private val tree = NodeTree(registry) { problems += it }
    private val renderer = NodeRenderer(registry, onEvent = { _, event, payload -> dispatched += event to payload })

    private val icon = "0 0 24 24|M0 0h24v24H0z"
    private val picked = listOf("onSelect" to """{"value":"cny"}""", "onDismiss" to "{}")

    private fun options(parent: Int, all: List<Pair<String, String>>) = all.withIndex().joinToString("") { (i, o) ->
        """,["c",${10 + i},"Option"],["p",${10 + i},"value","${o.first}"],["p",${10 + i},"text","${o.second}"],["i",$parent,${10 + i},$i]"""
    }

    private val currencies = listOf("usd" to "Dollar", "cny" to "Yuan")

    /** An open Menu in a Box, listening to both events, with [props] as further patch operations on it (node 2). */
    private fun menu(props: String = "", all: List<Pair<String, String>> = currencies, block: ComposeUiTest.() -> Unit) = runComposeUiTest {
        tree.apply("""[["c",1,"Box"],["c",2,"Menu"],["p",2,"open",true],["p",2,"onSelect",true],["p",2,"onDismiss",true]$props${options(2, all)},["i",1,2,0],["i",0,1,0]]""")
        show()
        block()
    }

    private fun select(props: String = "", all: List<Pair<String, String>> = currencies, block: ComposeUiTest.() -> Unit) = runComposeUiTest {
        tree.apply("""[["c",1,"Select"],["p",1,"placeholder","Choose"],["p",1,"onSelect",true]$props${options(1, all)},["i",0,1,0]]""")
        show()
        block()
    }

    private fun ComposeUiTest.show() {
        setContent { MaterialTheme { Box(Modifier.width(320.dp).height(600.dp)) { renderer.Render(tree.node(1)!!) } } }
        waitForIdle()
        assertTrue(problems.isEmpty(), problems.toString())
    }

    private fun ComposeUiTest.patch(json: String) {
        tree.apply(json)
        waitForIdle()
    }

    private fun ComposeUiTest.textLeft(text: String): Dp = onNodeWithText(text, useUnmergedTree = true).getBoundsInRoot().left

    @Test
    fun valueSelectsItsOption() = menu(""",["p",2,"value","cny"]""") {
        onNodeWithText("Yuan").assertIsSelected()
        onNodeWithText("Dollar").assertIsNotSelected()
    }

    @Test
    fun unmatchedValueSelectsNone() = menu(""",["p",2,"value",""]""") {
        onNodeWithText("Yuan").assertIsNotSelected()
        onNodeWithText("Dollar").assertIsNotSelected()
    }

    /** An empty value is a value like any other: a filter's "All" can have it. */
    @Test
    fun anEmptyValueSelectsTheOptionThatHasIt() = menu(""",["p",2,"value",""]""", all = listOf("" to "All", "cny" to "Yuan")) {
        onNodeWithText("All").assertIsSelected()
        onNodeWithText("Yuan").assertIsNotSelected()
    }

    /** Without `value` the items are actions: nothing says selected or not selected, and an icon has nobody to mark. */
    @Test
    fun withoutAValueTheItemsAreActions() = menu(""",["p",2,"selectedIcon","$icon"]""") {
        for ((_, text) in currencies) onNodeWithText(text).assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.Selected))
        val left = textLeft("Dollar")
        patch("""[["p",2,"selectedIcon",null]]""")
        assertEquals(left, textLeft("Dollar"))
    }

    /** The icon moves the texts over by its own room, all of them, whether one is chosen or none. */
    @Test
    fun theTextsLineUpBesideTheIcon() = menu(""",["p",2,"value","cny"]""") {
        val plain = textLeft("Dollar")
        assertEquals(plain, textLeft("Yuan"))
        patch("""[["p",2,"selectedIcon","$icon"]]""")
        val moved = textLeft("Yuan")
        assertTrue(moved > plain + 16.dp, "$plain -> $moved")
        assertEquals(moved, textLeft("Dollar"))
        patch("""[["p",2,"value",""]]""")
        assertEquals(moved, textLeft("Dollar"))
        assertEquals(moved, textLeft("Yuan"))
    }

    /** One place to close it: the page that only sets `open` false on `onDismiss` can open it again, the new pick showing. */
    @Test
    fun aPickReportsTheValueThenTheClosing() = menu(""",["p",2,"value","usd"]""") {
        onNodeWithText("Yuan").performClick()
        waitForIdle()
        assertEquals(picked, dispatched)
        onNodeWithText("Yuan").assertDoesNotExist()
        patch("""[["p",2,"value","cny"],["p",2,"open",false]]""")
        patch("""[["p",2,"open",true]]""")
        onNodeWithText("Yuan").assertIsSelected()
        assertEquals(picked, dispatched, "the page's own opening and closing are not reported")
    }

    /** The menu is still on screen while it fades out. */
    @Test
    fun aSecondTapWhileItFadesOutIsNotASecondPick() = menu {
        mainClock.autoAdvance = false
        onNodeWithText("Yuan").performClick()
        mainClock.advanceTimeByFrame()
        onNodeWithText("Dollar").performClick()
        mainClock.autoAdvance = true
        waitForIdle()
        assertEquals(picked, dispatched)
    }

    @Test
    fun aLongMenuScrolls() = menu(all = (1..40).map { "v$it" to "Item $it" }) {
        onNodeWithText("Item 40").performScrollTo().performClick()
        waitForIdle()
        assertEquals("onSelect" to """{"value":"v40"}""", dispatched.first())
    }

    @Test
    fun selectMarksItsValueInTheMenu() = select(""",["p",1,"value","cny"],["p",1,"selectedIcon","$icon"]""") {
        onNodeWithText("Yuan").performClick()
        waitForIdle()
        onNodeWithText("Dollar").assertIsNotSelected()
        onNode(hasText("Yuan") and isSelected()).assertExists()
        onNodeWithText("Dollar").performClick()
        waitForIdle()
        assertEquals(listOf("onSelect" to """{"value":"usd"}"""), dispatched)
    }

    @Test
    fun selectWithAnEmptyValueMarksTheOptionThatHasIt() = select(""",["p",1,"value",""]""", all = listOf("" to "All", "cny" to "Yuan")) {
        onNodeWithText("All").performClick()
        waitForIdle()
        onNode(hasText("All") and isSelected()).assertExists()
        onNodeWithText("Yuan").assertIsNotSelected()
    }

    /** An unset `value` shows the placeholder, so the menu must not mark the option whose own value is empty. */
    @Test
    fun selectWithoutAValueMarksNothing() = select(all = listOf("" to "None", "cny" to "Yuan")) {
        onNodeWithText("Choose").performClick()
        waitForIdle()
        onNodeWithText("None").assertIsNotSelected()
        onNodeWithText("Yuan").assertIsNotSelected()
    }
}
