package app.tinyui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** `onLongPress` on the containers and `Text`, alone and next to `onClick` (docs/components.md §2). */
@OptIn(ExperimentalTestApi::class)
class LongPressTest {
    private val problems = ArrayList<PatchProblem>()
    private val events = ArrayList<String>()
    private val haptics = ArrayList<HapticFeedbackType>()
    private val registry = ComponentRegistry().registerBuiltins()
    private val tree = NodeTree(registry) { problems += it }
    private val renderer = NodeRenderer(registry, onEvent = { id, event, _ -> events += "$id:$event" })
    private val recorder = object : HapticFeedback {
        override fun performHapticFeedback(hapticFeedbackType: HapticFeedbackType) { haptics += hapticFeedbackType }
    }
    private val longPressable = SemanticsMatcher.keyIsDefined(SemanticsActions.OnLongClick)

    private fun render(ops: String, scroll: Boolean = false, check: ComposeUiTest.() -> Unit) = runComposeUiTest {
        tree.apply(ops)
        setContent {
            MaterialTheme {
                CompositionLocalProvider(LocalHapticFeedback provides recorder) {
                    Box(if (scroll) Modifier.height(100.dp).verticalScroll(rememberScrollState()) else Modifier) { renderer.Render(tree.node(1)!!) }
                }
            }
        }
        waitForIdle()
        check()
        assertTrue(problems.isEmpty(), problems.toString())
    }

    /** A 200 × 80 row (1) around a text (2) in its top start corner. */
    private fun row(props: String, text: String = "") =
        """[["c",1,"Row"],["p",1,"width",200],["p",1,"height",80]$props,["c",2,"Text"],["p",2,"text","Copy"]$text,["i",0,1,0],["i",1,2,0]]"""

    private fun ComposeUiTest.tap() { onNodeWithText("Copy", useUnmergedTree = true).performTouchInput { click() }; waitForIdle() }
    private fun ComposeUiTest.hold() { onNodeWithText("Copy", useUnmergedTree = true).performTouchInput { longClick() }; waitForIdle() }

    private fun ComposeUiTest.patch(ops: String) {
        runOnUiThread { tree.apply(ops) }
        waitForIdle()
    }

    private val click = """,["p",1,"onClick",true]"""
    private val long = """,["p",1,"onLongPress",true]"""

    @Test
    fun aloneItAnswersOnlyALongPress() = render(row(long)) {
        tap()
        assertEquals(emptyList(), events)
        hold()
        assertEquals(listOf("1:onLongPress"), events)
        assertEquals(listOf(HapticFeedbackType.LongPress), haptics)
        assertEquals(0, onAllNodes(hasClickAction()).fetchSemanticsNodes().size, "not announced as clickable")
        onNode(longPressable).performSemanticsAction(SemanticsActions.OnLongClick)
        assertEquals(listOf("1:onLongPress", "1:onLongPress"), events, "a screen reader's long press")
    }

    private fun both(props: String, check: ComposeUiTest.() -> Unit = {}) = render(row(click + long + props)) {
        tap()
        assertEquals(listOf("1:onClick"), events)
        hold()
        assertEquals(listOf("1:onClick", "1:onLongPress"), events, "letting go of a long press is not a tap")
        assertEquals(listOf(HapticFeedbackType.LongPress), haptics)
        assertEquals(1, onAllNodes(hasClickAction()).fetchSemanticsNodes().size)
        assertEquals(1, onAllNodes(longPressable).fetchSemanticsNodes().size)
        check()
    }

    @Test
    fun nextToAClick() = both("")

    @Test
    fun nextToAClickWithNoPressEffect() = both(""",["p",1,"pressEffect","none"]""")

    @Test
    fun aSelectedRowStaysSelected() = both(""",["p",1,"role","radio"],["p",1,"selected",true]""") {
        onNode(longPressable).assertIsSelected()
        patch("""[["p",1,"selected",false]]""")
        assertEquals(false, onNode(longPressable).fetchSemanticsNode().config[SemanticsProperties.Selected])
    }

    @Test
    fun aTextInAClickableRowLeavesTheTapToTheRow() = render(row(click, """,["p",2,"onLongPress",true]""")) {
        tap()
        assertEquals(listOf("1:onClick"), events)
        hold()
        assertEquals(listOf("1:onClick", "2:onLongPress"), events, "and the row does not take the release for a tap")
        tap()
        assertEquals(listOf("1:onClick", "2:onLongPress", "1:onClick"), events, "the next tap is the row's again")
    }

    private fun scrolledAway(props: String) = render(row("$props,[\"p\",1,\"height\",400]"), scroll = true) {
        onNodeWithText("Copy", useUnmergedTree = true).performTouchInput {
            down(center)
            repeat(5) { moveBy(Offset(0f, -viewConfiguration.touchSlop)) }
            advanceEventTime(viewConfiguration.longPressTimeoutMillis * 2)
            up()
        }
        waitForIdle()
        assertEquals(emptyList(), events)
        assertEquals(emptyList(), haptics)
    }

    @Test
    fun scrollingCancelsIt() = scrolledAway(long)

    @Test
    fun scrollingCancelsItNextToAClick() = scrolledAway(click + long)

    @Test
    fun aLinkKeepsItsPress() = render(
        """[["c",1,"Text"],["p",1,"text","[Terms](terms)"],["p",1,"markup",true],["p",1,"onLinkClick",true],["p",1,"onLongPress",true],["i",0,1,0]]""",
    ) {
        onNodeWithText("Terms").performTouchInput { longClick() }
        waitForIdle()
        assertTrue("1:onLongPress" !in events, events.toString())
        onNodeWithText("Terms").performTouchInput { click() }
        waitForIdle()
        assertEquals("1:onLinkClick", events.last())
    }

    @Test
    fun itComesAndGoes() = render(row(click)) {
        hold()
        assertTrue("1:onLongPress" !in events, "no handler yet")
        events.clear()
        patch("""[["p",1,"onLongPress",true]]""")
        hold()
        assertEquals(listOf("1:onLongPress"), events)
        patch("""[["p",1,"onClick",false]]""")
        tap()
        hold()
        assertEquals(listOf("1:onLongPress", "1:onLongPress"), events, "alone now")
        patch("""[["p",1,"onLongPress",false]]""")
        hold()
        assertEquals(2, events.size, "gone")
        assertEquals(0, onAllNodes(longPressable).fetchSemanticsNodes().size)
    }

    @Test
    fun anInvisibleRowDoesNotAnswer() = render(row("""$long,["p",1,"invisible",true]""")) {
        assertEquals(0, onAllNodes(longPressable).fetchSemanticsNodes().size)
    }
}
