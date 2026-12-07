package app.tinyui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.width
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * `TabPager` owns which tab is showing: a tap, a swipe and the `select` command all move it, and the page hears
 * `onChange` once it has come to rest (docs/tab-pager.md §5).
 */
@OptIn(ExperimentalTestApi::class)
class TabPagerTest {
    private val problems = ArrayList<PatchProblem>()
    private val reported = ArrayList<String>()
    private val dispatched = ArrayList<Pair<String, String>>()
    private val registry = ComponentRegistry().registerBuiltins()
    private val tree = NodeTree(registry) { problems += it }

    private val renderer = NodeRenderer(
        registry,
        onEvent = { _, event, payload -> dispatched += event to payload },
        onProblem = { _, reason -> reported += reason },
    )

    /** Tab [id] of pager 1 at [index], named [value], whose content is the one Text `[value] content` (node id + 100). */
    private fun tab(id: Int, value: String, index: Int) =
        """["c",$id,"Tab"],["p",$id,"value","$value"],["p",$id,"text","${value.uppercase()}"],""" +
            """["c",${id + 100},"Text"],["p",${id + 100},"text","$value content"],["i",$id,${id + 100},0],["i",1,$id,$index],"""

    /** A pager of three tabs, all / unpaid / done, with an `onChange` handler and the props in [extra]. */
    private fun pager(extra: String = "", block: ComposeUiTest.() -> Unit) = runComposeUiTest {
        tree.apply("""[["c",1,"TabPager"],["p",1,"onChange",true],$extra${tab(2, "all", 0)}${tab(3, "unpaid", 1)}${tab(4, "done", 2)}["i",0,1,0]]""")
        setContent { MaterialTheme { Box(Modifier.size(360.dp, 400.dp)) { renderer.Render(tree.node(1)!!) } } }
        waitForIdle()
        assertTrue(problems.isEmpty(), problems.toString())
        block()
    }

    @Test
    fun startsAtTheFirstTabAndComposesOnlyThatOne() = pager {
        onNodeWithText("ALL").assertIsSelected()
        onNodeWithText("UNPAID").assertIsNotSelected()
        onNodeWithText("all content").assertIsDisplayed()
        onNodeWithText("unpaid content").assertDoesNotExist()
        assertTrue(dispatched.isEmpty(), "where it starts is not a change: $dispatched")
        assertTrue(reported.isEmpty(), reported.toString())
    }

    @Test
    fun initialValueNamesTheStartingTab() = pager("""["p",1,"initialValue","done"],""") {
        onNodeWithText("DONE").assertIsSelected()
        onNodeWithText("done content").assertIsDisplayed()
        onNodeWithText("all content").assertDoesNotExist()
        assertTrue(dispatched.isEmpty(), dispatched.toString())
    }

    @Test
    fun anUnmatchedInitialValueStartsAtTheFirstTab() = pager("""["p",1,"initialValue","refunded"],""") {
        onNodeWithText("ALL").assertIsSelected()
        onNodeWithText("all content").assertIsDisplayed()
    }

    /** Across two tabs: the one in between is passed over, and is never reported. */
    @Test
    fun aTapOnATabShowsItAndReportsItOnce() = pager {
        onNodeWithText("DONE").performClick()
        waitForIdle()
        onNodeWithText("DONE").assertIsSelected()
        onNodeWithText("ALL").assertIsNotSelected()
        onNodeWithText("done content").assertIsDisplayed()
        assertEquals(listOf("onChange" to """{"value":"done"}"""), dispatched)
    }

    @Test
    fun aSwipeShowsTheNextTabAndReportsIt() = pager {
        onNodeWithText("all content").performTouchInput { swipeLeft() }
        waitForIdle()
        onNodeWithText("UNPAID").assertIsSelected()
        onNodeWithText("unpaid content").assertIsDisplayed()
        assertEquals(listOf("onChange" to """{"value":"unpaid"}"""), dispatched)
    }

    @Test
    fun withSwipeOffOnlyTheTabsSwitch() = pager("""["p",1,"swipe",false],""") {
        onNodeWithText("all content").performTouchInput { swipeLeft() }
        waitForIdle()
        onNodeWithText("ALL").assertIsSelected()
        assertTrue(dispatched.isEmpty(), dispatched.toString())
        onNodeWithText("UNPAID").performClick()
        waitForIdle()
        onNodeWithText("unpaid content").assertIsDisplayed()
        assertEquals(listOf("onChange" to """{"value":"unpaid"}"""), dispatched)
    }

    @Test
    fun theSelectCommandShowsATabByItsValue() = pager {
        tree.apply("""[["x",1,"select",{"value":"unpaid"}]]""")
        waitForIdle()
        onNodeWithText("UNPAID").assertIsSelected()
        onNodeWithText("unpaid content").assertIsDisplayed()
        assertEquals(listOf("onChange" to """{"value":"unpaid"}"""), dispatched)
        assertTrue(reported.isEmpty(), reported.toString())
    }

    @Test
    fun selectingAValueNoTabHasIsReportedAndChangesNothing() = pager {
        tree.apply("""[["x",1,"select",{"value":"refunded"}]]""")
        waitForIdle()
        onNodeWithText("ALL").assertIsSelected()
        assertTrue(dispatched.isEmpty(), dispatched.toString())
        assertEquals(1, reported.size, reported.toString())
    }

    /** The command runs once its flush is applied, before the recomposition: the pager must already know the new tab. */
    @Test
    fun aTabAddedAndSelectedInOneFlushIsReached() = pager {
        tree.apply("""[${tab(5, "refunded", 3)}["x",1,"select",{"value":"refunded"}]]""")
        waitForIdle()
        assertTrue(reported.isEmpty(), reported.toString())
        onNodeWithText("REFUNDED").assertIsSelected()
        onNodeWithText("refunded content").assertIsDisplayed()
        assertEquals(listOf("onChange" to """{"value":"refunded"}"""), dispatched)
    }

    /** The tab showing is a node, not a position: one added before it moves its page and is not a change. */
    @Test
    fun aTabAddedBeforeTheOneShowingLeavesItShowing() = pager("""["p",1,"initialValue","unpaid"],""") {
        tree.apply("[${tab(5, "refunded", 0).trimEnd(',')}]")
        waitForIdle()
        onNodeWithText("REFUNDED").assertExists()
        onNodeWithText("UNPAID").assertIsSelected()
        onNodeWithText("unpaid content").assertIsDisplayed()
        assertTrue(dispatched.isEmpty(), dispatched.toString())
    }

    @Test
    fun removingTheTabShowingShowsAnotherAndReportsIt() = pager("""["p",1,"initialValue","done"],""") {
        tree.apply("""[["r",4]]""")
        waitForIdle()
        onNodeWithText("DONE").assertDoesNotExist()
        onNodeWithText("UNPAID").assertIsSelected()
        onNodeWithText("unpaid content").assertIsDisplayed()
        assertEquals(listOf("onChange" to """{"value":"unpaid"}"""), dispatched)
    }

    /** A command sent with the patches that make the pager: where it started is still the first tab, so this is a change. */
    @Test
    fun aSelectSentWithThePagerItselfIsReported() = runComposeUiTest {
        tree.apply("""[["c",1,"TabPager"],["p",1,"onChange",true],${tab(2, "all", 0)}${tab(3, "unpaid", 1)}${tab(4, "done", 2)}["i",0,1,0]]""")
        setContent { MaterialTheme { Box(Modifier.size(360.dp, 400.dp)) { renderer.Render(tree.node(1)!!) } } }
        tree.apply("""[["x",1,"select",{"value":"done"}]]""")
        waitForIdle()
        onNodeWithText("DONE").assertIsSelected()
        assertEquals(listOf("onChange" to """{"value":"done"}"""), dispatched)
    }

    /** The tab row is drawn from the new tabs in the same frame the pager still counts pages the old way. */
    @Test
    fun aTabAddedBeforeTheOneShowingNeverLightsItsNeighbour() = pager("""["p",1,"initialValue","unpaid"],""") {
        mainClock.autoAdvance = false
        tree.apply("[${tab(5, "refunded", 0).trimEnd(',')}]")
        repeat(4) {
            mainClock.advanceTimeByFrame()
            onNodeWithText("UNPAID").assertIsSelected()
            onNodeWithText("ALL").assertIsNotSelected()
        }
    }

    /** A scroll is to a tab, not to the page it had when the scroll began. */
    @Test
    fun aTabAddedWhileScrollingToAnotherDoesNotDivertIt() = pager {
        mainClock.autoAdvance = false
        tree.apply("""[["x",1,"select",{"value":"done"}]]""")
        repeat(3) { mainClock.advanceTimeByFrame() }
        onNodeWithText("unpaid content").assertExists() // on its way, passing the tab in between
        tree.apply("[${tab(5, "refunded", 0).trimEnd(',')}]")
        mainClock.autoAdvance = true
        waitForIdle()
        onNodeWithText("DONE").assertIsSelected()
        onNodeWithText("done content").assertIsDisplayed()
        assertEquals(listOf("onChange" to """{"value":"done"}"""), dispatched)
    }

    /** Between where the scroll is and where it is going: the page of the tab it is going to moves, the one it is on does not. */
    @Test
    fun aTabAddedBetweenHereAndThereDoesNotDivertTheScroll() = pager {
        mainClock.autoAdvance = false
        tree.apply("""[["x",1,"select",{"value":"done"}]]""")
        repeat(3) { mainClock.advanceTimeByFrame() }
        tree.apply("[${tab(5, "refunded", 2).trimEnd(',')}]")
        mainClock.autoAdvance = true
        waitForIdle()
        onNodeWithText("DONE").assertIsSelected()
        onNodeWithText("done content").assertIsDisplayed()
        assertEquals(listOf("onChange" to """{"value":"done"}"""), dispatched)
    }

    /** In one flush the tab asked for takes the page number the one showing had: the pager has not counted again yet. */
    @Test
    fun aSelectOfTheTabThatTookThePageOfTheOneShowingIsReached() = pager("""["p",1,"initialValue","unpaid"],""") {
        tree.apply("""[${tab(5, "refunded", 0)}["x",1,"select",{"value":"all"}]]""")
        waitForIdle()
        onNodeWithText("ALL").assertIsSelected()
        onNodeWithText("all content").assertIsDisplayed()
        assertEquals(listOf("onChange" to """{"value":"all"}"""), dispatched)
    }

    /**
     * A swipe is a distance, not a destination: a tab that comes in between the one being left and the one the swipe
     * was settling on is where it stops. The label lit, the content and the report all say so.
     */
    @Test
    fun aSwipeSettlesOnATabAddedInItsWay() = pager("""["p",1,"initialValue","unpaid"],""") {
        mainClock.autoAdvance = false
        onNodeWithText("unpaid content").performTouchInput { swipeRight() }
        mainClock.advanceTimeByFrame()
        onNodeWithText("ALL").assertIsSelected() // settling, not there yet
        onNodeWithText("unpaid content").assertExists()
        tree.apply("[${tab(5, "refunded", 1).trimEnd(',')}]")
        mainClock.autoAdvance = true
        waitForIdle()
        onNodeWithText("REFUNDED").assertIsSelected()
        onNodeWithText("refunded content").assertIsDisplayed()
        assertEquals(listOf("onChange" to """{"value":"refunded"}"""), dispatched)
    }

    /** What a tab's content retains outlives its leaving the composition: a list comes back where it was scrolled to. */
    @Test
    fun aTabComesBackAsItWasLeft() = runComposeUiTest {
        val rows = (20..79).joinToString("") { id -> """["c",$id,"Text"],["p",$id,"text","row $id"],["i",10,$id,${id - 20}],""" }
        tree.apply(
            """[["c",1,"TabPager"],["c",2,"Tab"],["p",2,"value","list"],["p",2,"text","LIST"],""" +
                """["c",10,"LazyColumn"],["p",10,"width","fill"],["p",10,"height","fill"],$rows["i",2,10,0],["i",1,2,0],""" +
                """${tab(3, "other", 1)}${tab(4, "far", 2)}["i",0,1,0]]""",
        )
        setContent { MaterialTheme { Box(Modifier.size(360.dp, 400.dp)) { renderer.Render(tree.node(1)!!) } } }
        waitForIdle()
        tree.apply("""[["x",10,"scrollTo",{"index":50}]]""")
        waitForIdle()
        onNodeWithText("row 70").assertIsDisplayed()
        // two tabs away: the list is out of the composition, not just off screen
        onNodeWithText("FAR").performClick()
        waitForIdle()
        onNodeWithText("row 70").assertDoesNotExist()
        onNodeWithText("LIST").performClick()
        waitForIdle()
        onNodeWithText("row 70").assertIsDisplayed()
        onNodeWithText("row 20").assertDoesNotExist()
        assertTrue(problems.isEmpty(), problems.toString())
    }

    /** Eight tabs t1 … t8 (nodes 11 … 18) in a pager 360dp wide, with the props in [props] and the host's [defaults]. */
    private fun eightTabs(props: String, defaults: TinyUIDefaults = TinyUIDefaults(), block: ComposeUiTest.() -> Unit) = runComposeUiTest {
        val tabs = (1..8).joinToString("") { tab(10 + it, "t$it", it - 1) }
        tree.apply("""[["c",1,"TabPager"],["p",1,"onChange",true],$props$tabs["i",0,1,0]]""")
        setContent {
            MaterialTheme {
                CompositionLocalProvider(LocalTinyUIDefaults provides defaults) { Box(Modifier.size(360.dp, 400.dp)) { renderer.Render(tree.node(1)!!) } }
            }
        }
        waitForIdle()
        assertTrue(problems.isEmpty(), problems.toString())
        block()
    }

    @Test
    fun byDefaultTheTabsShareTheWidthHoweverMany() = eightTabs("") {
        onNodeWithText("T8").assertIsDisplayed()
        assertEquals(45.dp, onNodeWithText("T8").getBoundsInRoot().width)
    }

    /** As wide as M3 lets a tab be at least, so the row runs past the edge and what is past it is not on screen. */
    @Test
    fun scrollableTabsKeepTheirWidthAndTheRowScrolls() = eightTabs("""["p",1,"scrollable",true],""") {
        onNodeWithText("T1").assertIsDisplayed().assertIsSelected()
        assertTrue(onNodeWithText("T1").getBoundsInRoot().width >= 90.dp)
        onNodeWithText("T8").assertIsNotDisplayed()
        onNodeWithText("T1").performTouchInput { swipeLeft(startX = centerX, endX = centerX - 300.dp.toPx()) }
        waitForIdle()
        onNodeWithText("T1").assertIsNotDisplayed()
        // the row scrolled, the pager did not move
        onNodeWithText("t1 content").assertIsDisplayed()
        assertTrue(dispatched.isEmpty(), dispatched.toString())
    }

    /** M3 starts a scrolling row 52dp in when the host says nothing. */
    @Test
    fun scrollableTabsStartWhereM3StartsThem() = eightTabs("""["p",1,"scrollable",true],""") {
        assertEquals(52.dp, onNodeWithText("T1").getBoundsInRoot().left)
    }

    /** A host that sets the edge padding and least tab width to 0 has tabs from the edge, as wide as their labels. */
    @Test
    fun theHostSetsWhereScrollableTabsStartAndHowNarrowTheyGo() =
        eightTabs("""["p",1,"scrollable",true],""", TinyUIDefaults(tabPager = TabPagerStyle(edgePadding = 0.dp, minTabWidth = 0.dp))) {
            val first = onNodeWithText("T1").getBoundsInRoot()
            assertEquals(0.dp, first.left)
            // M3's 16dp either side of the label, and no more
            assertTrue(first.width < 90.dp, first.width.toString())
            assertEquals(first.right, onNodeWithText("T2").getBoundsInRoot().left)
        }

    /** The host's tab row style is for the scrolling row only: equal-width tabs share the width as before. */
    @Test
    fun equalWidthTabsIgnoreTheHostsScrollingRowStyle() = eightTabs("", TinyUIDefaults(tabPager = TabPagerStyle(edgePadding = 0.dp, minTabWidth = 0.dp))) {
        assertEquals(45.dp, onNodeWithText("T8").getBoundsInRoot().width)
    }

    /** The row follows the pager: a tab that was past the edge is brought into view when it becomes the one showing. */
    @Test
    fun theScrollableRowBringsTheTabShowingIntoView() = eightTabs("""["p",1,"scrollable",true],""") {
        tree.apply("""[["x",1,"select",{"value":"t8"}]]""")
        waitForIdle()
        onNodeWithText("T8").assertIsDisplayed().assertIsSelected()
        onNodeWithText("t8 content").assertIsDisplayed()
        assertEquals(listOf("onChange" to """{"value":"t8"}"""), dispatched)
        onNodeWithText("T7").performClick()
        waitForIdle()
        onNodeWithText("T7").assertIsSelected()
        onNodeWithText("t7 content").assertIsDisplayed()
    }

    /** Labels before the tab showing grow under it (the language changed): the row brings it back into view. */
    @Test
    fun theTabShowingStaysInViewWhenLabelsChangeWidth() = eightTabs("""["p",1,"scrollable",true],""") {
        tree.apply("""[["x",1,"select",{"value":"t8"}]]""")
        waitForIdle()
        onNodeWithText("T8").assertIsDisplayed()
        tree.apply("[" + (1..7).joinToString(",") { """["p",${10 + it},"text","A MUCH LONGER LABEL $it"]""" } + "]")
        waitForIdle()
        onNodeWithText("t8 content").assertIsDisplayed()
        onNodeWithText("T8").assertIsDisplayed().assertIsSelected()
        assertEquals(listOf("onChange" to """{"value":"t8"}"""), dispatched)
    }

    /** A host that changes its tab row style while the page runs (a theme swapped) keeps the tab showing in view. */
    @Test
    fun theTabShowingStaysInViewWhenTheHostChangesTheRowStyle() = runComposeUiTest {
        val tabs = (1..8).joinToString("") { tab(10 + it, "t$it", it - 1) }
        tree.apply("""[["c",1,"TabPager"],["p",1,"onChange",true],["p",1,"scrollable",true],$tabs["i",0,1,0]]""")
        var defaults by mutableStateOf(TinyUIDefaults(tabPager = TabPagerStyle(edgePadding = 0.dp, minTabWidth = 0.dp)))
        setContent {
            MaterialTheme {
                CompositionLocalProvider(LocalTinyUIDefaults provides defaults) { Box(Modifier.size(360.dp, 400.dp)) { renderer.Render(tree.node(1)!!) } }
            }
        }
        waitForIdle()
        tree.apply("""[["x",1,"select",{"value":"t8"}]]""")
        waitForIdle()
        onNodeWithText("T8").assertIsDisplayed()
        defaults = TinyUIDefaults(tabPager = TabPagerStyle(edgePadding = 0.dp, minTabWidth = 160.dp))
        waitForIdle()
        onNodeWithText("T8").assertIsDisplayed().assertIsSelected()
    }

    @Test
    fun aSwipeOfTheContentMovesAScrollableRowToo() = eightTabs("""["p",1,"scrollable",true],""") {
        repeat(4) {
            // across most of the pager: the content is a short text at its left edge
            onNodeWithText("t${it + 1} content").performTouchInput { swipeLeft(startX = 300.dp.toPx(), endX = 20.dp.toPx()) }
            waitForIdle()
        }
        onNodeWithText("T5").assertIsDisplayed().assertIsSelected()
        assertEquals((2..5).map { "onChange" to """{"value":"t$it"}""" }, dispatched)
    }

    @Test
    fun childrenThatAreNotTabsAndRepeatedValuesAreLeftOutAndReported() = runComposeUiTest {
        tree.apply(
            """[["c",1,"TabPager"],${tab(2, "all", 0)}["c",5,"Text"],["p",5,"text","stray"],["i",1,5,1],""" +
                """["c",6,"Tab"],["p",6,"value","all"],["p",6,"text","AGAIN"],["i",1,6,2],["i",0,1,0]]""",
        )
        setContent { MaterialTheme { Box(Modifier.size(360.dp, 400.dp)) { renderer.Render(tree.node(1)!!) } } }
        waitForIdle()
        onNodeWithText("ALL").assertIsSelected()
        onNodeWithText("stray").assertDoesNotExist()
        onNodeWithText("AGAIN").assertDoesNotExist()
        assertEquals(2, reported.size, reported.toString())
    }

    @Test
    fun aTabOutsideATabPagerShowsNothingAndIsReported() = runComposeUiTest {
        tree.apply("""[["c",1,"Column"],${tab(2, "all", 0)}["i",0,1,0]]""")
        setContent { MaterialTheme { Box(Modifier.size(360.dp, 400.dp)) { renderer.Render(tree.node(1)!!) } } }
        waitForIdle()
        onNodeWithText("ALL").assertDoesNotExist()
        onNodeWithText("all content").assertDoesNotExist()
        assertEquals(1, reported.size, reported.toString())
    }
}
