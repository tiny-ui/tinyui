package app.tinyui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * `PullToRefresh` owns whether a refresh is running: a pull past the threshold starts one and fires `onRefresh`, and
 * only the `finish` command ends it (docs/pull-to-refresh.md §4).
 */
@OptIn(ExperimentalTestApi::class)
class PullToRefreshTest {
    private val problems = ArrayList<PatchProblem>()
    private val dispatched = ArrayList<Pair<String, String>>()
    private val registry = ComponentRegistry().registerBuiltins()
    private val tree = NodeTree(registry) { problems += it }
    private val renderer = NodeRenderer(registry, onEvent = { _, event, payload -> dispatched += event to payload }, onProblem = { _, _ -> })

    /** PullToRefresh 1 with the props in [props], around a list (2) of forty rows `row 0` … `row 39`. */
    private fun refresher(props: String = """["p",1,"onRefresh",true],""", block: ComposeUiTest.() -> Unit) = runComposeUiTest {
        val rows = (0 until 40).joinToString("") { """["c",${10 + it},"Text"],["p",${10 + it},"text","row $it"],["p",${10 + it},"height",48],["i",2,${10 + it},$it],""" }
        tree.apply("""[["c",1,"PullToRefresh"],$props["c",2,"LazyColumn"],["p",2,"width","fill"],["p",2,"height","fill"],$rows["i",1,2,0],["i",0,1,0]]""")
        setContent { MaterialTheme { Box(Modifier.size(360.dp, 400.dp)) { renderer.Render(tree.node(1)!!) } } }
        waitForIdle()
        assertTrue(problems.isEmpty(), problems.toString())
        block()
    }

    private fun ComposeUiTest.pull() {
        onNodeWithText("row 1").performTouchInput { swipeDown(startY = centerY, endY = centerY + 300.dp.toPx()) }
        waitForIdle()
    }

    private val refreshed get() = dispatched.count { it.first == "onRefresh" }

    @Test
    fun aPullFromTheTopFiresOnRefreshOnce() = refresher {
        pull()
        assertEquals(listOf("onRefresh" to "{}"), dispatched)
    }

    /** The refresh is this side's from the moment the finger lifts: nothing a page does not send ends it. */
    @Test
    fun aRefreshRunsUntilFinishAndAnotherPullMeanwhileStartsNone() = refresher {
        pull()
        pull()
        assertEquals(1, refreshed, "still refreshing: a second pull is not a second refresh")
        tree.apply("""[["x",1,"finish",{}]]""")
        waitForIdle()
        pull()
        assertEquals(2, refreshed)
    }

    /** The list takes the drag first: only what it has no use for, at its top, pulls the indicator. */
    @Test
    fun aListScrolledDownScrollsBackInsteadOfRefreshing() = refresher {
        onNodeWithText("row 1").performTouchInput { swipeUp(startY = centerY, endY = centerY - 300.dp.toPx()) }
        waitForIdle()
        onNodeWithText("row 0").assertDoesNotExist()
        onRoot().performTouchInput { swipeDown(startY = centerY, endY = centerY + 150.dp.toPx()) }
        waitForIdle()
        assertEquals(0, refreshed)
    }

    @Test
    fun disabledIgnoresThePull() = refresher("""["p",1,"onRefresh",true],["p",1,"enabled",false],""") {
        pull()
        assertEquals(0, refreshed)
        onNodeWithText("row 0").assertIsDisplayed()
    }

    @Test
    fun withoutAHandlerThereIsNothingToPull() = refresher("") {
        pull()
        assertEquals(0, refreshed)
    }

    @Test
    fun enablingItLaterAnswersThePull() = refresher("""["p",1,"onRefresh",true],["p",1,"enabled",false],""") {
        tree.apply("""[["p",1,"enabled",true]]""")
        waitForIdle()
        pull()
        assertEquals(1, refreshed)
    }
}
