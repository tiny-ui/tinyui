package app.tinyui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** `AnimatedShow` (docs/animation.md §6): its content comes and goes over frames, and nothing jumps when it is taken away. */
@OptIn(ExperimentalTestApi::class)
class AnimatedShowTest {
    private val problems = ArrayList<PatchProblem>()
    private val reported = ArrayList<String>()
    private val events = ArrayList<Pair<Int, String>>()
    private val registry = ComponentRegistry().registerBuiltins()
    private val tree = NodeTree(registry) { problems += it }
    private val renderer = NodeRenderer(registry, onEvent = { id, event, _ -> events += id to event }, onProblem = { _, reason -> reported += reason })
    private val hidden get() = events.count { it.second == "onHidden" }

    private fun page(ops: String, effects: CoroutineContext = EmptyCoroutineContext, check: ComposeUiTest.() -> Unit) = runComposeUiTest(effectContext = effects) {
        tree.apply(ops)
        setContent { MaterialTheme { Box(Modifier.width(300.dp).height(300.dp)) { Box(Modifier.testTag("wrap")) { renderer.Render(tree.node(1)!!) } } } }
        waitForIdle()
        mainClock.autoAdvance = false
        check()
        assertTrue(problems.isEmpty(), problems.toString())
    }

    /** A text of 40 on the container's main axis, [id], and an AnimatedShow, [show], ready to hold it. */
    private fun show(show: Int, at: Int, visible: Boolean = false) = """["c",$show,"AnimatedShow"],["p",$show,"visible",$visible],["p",$show,"onHidden",true],["i",1,$show,$at]"""
    private fun content(show: Int, id: Int, main: String) = """["c",$id,"Text"],["p",$id,"text","s$id"],["p",$id,"$main",40],["i",$show,$id,0]"""
    private fun solid(id: Int, at: Int, main: String) = """["c",$id,"Text"],["p",$id,"text","t$id"],["p",$id,"$main",20],["i",1,$id,$at]"""

    private fun ComposeUiTest.size(vertical: Boolean): Int = onNodeWithTag("wrap").fetchSemanticsNode().size.let { if (vertical) it.height else it.width }

    /**
     * [shows] of the places in a container of gap 10 come and go together. The container grows and shrinks a bit every
     * frame, and is as big right before the content is taken away as after.
     */
    private fun comesAndGoes(type: String, places: Int, shows: Set<Int>) {
        val vertical = type == "Column"
        val main = if (vertical) "height" else "width"
        val children = (0 until places).joinToString(",") { if (it in shows) show(it + 10, it) else solid(it + 10, it, main) }
        page("""[["c",1,"$type"],["p",1,"gap",10],$children,["i",0,1,0]]""") {
            val px = onNodeWithTag("wrap").fetchSemanticsNode().layoutInfo.density.density
            val rest = places - shows.size
            fun total(n: Int) = ((if (n > 0) (n - 1) * 10 else 0) * px).toInt()
            val away = (rest * 20 * px).toInt() + total(rest)
            val there = (rest * 20 * px).toInt() + (shows.size * 40 * px).toInt() + total(places)
            assertEquals(away, size(vertical), "$type $shows before")

            fun play(ops: String, target: Int) {
                tree.apply(ops)
                var last = size(vertical)
                var steps = 0
                repeat(90) {
                    mainClock.advanceTimeByFrame()
                    val now = size(vertical)
                    if (now != last) steps++
                    // 50 a show, in well over ten frames
                    assertTrue(abs(now - last) <= shows.size * 50 * px / 4, "$type $shows jumps from $last to $now")
                    last = now
                }
                assertEquals(target, last, "$type $shows ends")
                assertTrue(steps > 8, "$type $shows is animated: $steps steps")
            }
            play("[" + shows.joinToString(",") { content(it + 10, it + 20, main) + ""","p",${it + 10},"visible",true]""".let { p -> ",[" + p.drop(1) } } + "]", there)
            assertEquals(0, hidden)
            play("[" + shows.joinToString(",") { """["p",${it + 10},"visible",false]""" } + "]", away)
            assertEquals(shows.size, hidden, "$type $shows reported once each")
            tree.apply("[" + shows.joinToString(",") { """["r",${it + 20}]""" } + "]")
            mainClock.advanceTimeByFrame()
            mainClock.advanceTimeByFrame()
            assertEquals(away, size(vertical), "$type $shows taken away")
        }
    }

    @Test fun firstInAColumn() = comesAndGoes("Column", 3, setOf(0))
    @Test fun middleOfAColumn() = comesAndGoes("Column", 3, setOf(1))
    @Test fun lastInAColumn() = comesAndGoes("Column", 3, setOf(2))
    @Test fun middleOfARow() = comesAndGoes("Row", 3, setOf(1))
    @Test fun firstInARow() = comesAndGoes("Row", 3, setOf(0))
    @Test fun twoNextToEachOther() = comesAndGoes("Column", 4, setOf(1, 2))
    @Test fun twoAtTheStart() = comesAndGoes("Column", 3, setOf(0, 1))
    @Test fun nothingElse() = comesAndGoes("Column", 2, setOf(0, 1))

    private fun one(visible: Boolean, type: String = "Column", props: String = "") =
        """[["c",1,"$type"]$props,${show(2, 0, visible)},${content(2, 3, "height")},["i",0,1,0]]"""

    @Test
    fun whatIsThereAtFirstDoesNotPlay() = runComposeUiTest {
        tree.apply(one(visible = true))
        mainClock.autoAdvance = false
        setContent { MaterialTheme { Box(Modifier.testTag("wrap")) { renderer.Render(tree.node(1)!!) } } }
        mainClock.advanceTimeByFrame()
        assertEquals(40.dp, onNodeWithTag("wrap").getBoundsInRoot().let { it.bottom - it.top })
    }

    @Test
    fun itIsReportedAsSoonAsItIsGone() = page(one(visible = true).replace(""""height",40""", """"height",240""")) {
        tree.apply("""[["p",2,"visible",false]]""")
        var frames = 0
        while (size(true) > 0 && frames++ < 200) mainClock.advanceTimeByFrame()
        var after = 0
        while (hidden == 0 && after++ < 200) mainClock.advanceTimeByFrame()
        assertTrue(after <= 6, "reported $after frames after it is gone")
    }

    @Test
    fun turningBackHalfwayReportsNothing() = page(one(visible = true)) {
        val full = size(true)
        tree.apply("""[["p",2,"visible",false]]""")
        mainClock.advanceTimeBy(100)
        val mid = size(true)
        assertTrue(mid in 1 until full, "on its way: $mid of $full")
        tree.apply("""[["p",2,"visible",true]]""")
        mainClock.advanceTimeByFrame()
        assertTrue(size(true) in 1 until full, "goes on from where it was: ${size(true)}")
        mainClock.advanceTimeBy(2000)
        assertEquals(full, size(true))
        assertEquals(0, hidden)
    }

    @Test
    fun hiddenBeforeItsFirstFrameIsReported() = page("""[["c",1,"Column"],${show(2, 0)},["i",0,1,0]]""") {
        tree.apply("""[${content(2, 3, "height")},["p",2,"visible",true]]""")
        tree.apply("""[["p",2,"visible",false]]""")
        mainClock.advanceTimeBy(2000)
        assertEquals(1, hidden)
    }

    @Test
    fun hiddenWhileOutOfCompositionIsReportedOnReturn() {
        var there by mutableStateOf(true)
        runComposeUiTest {
            tree.apply(one(visible = true))
            setContent { MaterialTheme { if (there) renderer.Render(tree.node(1)!!) } }
            waitForIdle()
            there = false
            waitForIdle()
            tree.apply("""[["p",2,"visible",false]]""")
            waitForIdle()
            assertEquals(0, hidden)
            there = true
            waitForIdle()
            assertEquals(1, hidden)
        }
    }

    @Test
    fun withAnimationsOffItGoesAtOnce() = page(one(visible = true), effects = object : MotionDurationScale { override val scaleFactor = 0f }) {
        tree.apply("""[["p",2,"visible",false]]""")
        repeat(4) { mainClock.advanceTimeByFrame() }
        assertEquals(0, size(true))
        assertEquals(1, hidden)
    }

    @Test
    fun contentOnItsWayOutIsNeitherTappedNorRead() = page(one(visible = true).replace("""["i",2,3,0]""", """["p",3,"onClick",true],["i",2,3,0]""")) {
        onNodeWithText("s3").performTouchInput { click() }
        mainClock.advanceTimeByFrame()
        assertEquals(1, events.count { it.second == "onClick" })
        tree.apply("""[["p",2,"visible",false]]""")
        mainClock.advanceTimeBy(64)
        assertTrue(size(true) > 0, "still on screen")
        onNodeWithText("s3").assertDoesNotExist()
        onNodeWithTag("wrap").performTouchInput { click(Offset(5f, 5f)) }
        mainClock.advanceTimeByFrame()
        assertEquals(1, events.count { it.second == "onClick" })
    }

    /** An overlay in a Box lets touches through where its content takes none, as without the AnimatedShow. */
    @Test
    fun whatIsBehindItIsStillTapped() = page(
        """[["c",1,"Box"],["c",5,"Box"],["p",5,"width",100],["p",5,"height",100],["p",5,"onClick",true],["i",1,5,0],${show(2, 1, true)},${content(2, 3, "height")},["i",0,1,0]]""",
    ) {
        onNodeWithTag("wrap").performTouchInput { click(Offset(5f, 5f)) }
        mainClock.advanceTimeByFrame()
        assertEquals(listOf(5 to "onClick"), events.toList())
    }

    /** `weight` and `stretch` of the content count in the Row as if the AnimatedShow were not there. */
    @Test
    fun theContentIsLaidOutAsTheRowsOwnChild() = page(
        """[["c",1,"Row"],["p",1,"width",200],["p",1,"align","stretch"],["c",4,"Text"],["p",4,"text","tall"],["p",4,"width",50],["p",4,"height",60],["i",1,4,0],""" +
            """${show(2, 1, true)},["c",3,"Text"],["p",3,"text","s3"],["p",3,"weight",1],["i",2,3,0],["i",0,1,0]]""",
    ) {
        val bounds = onNodeWithText("s3").getBoundsInRoot()
        assertEquals(150.dp, bounds.right - bounds.left)
        assertEquals(60.dp, bounds.bottom - bounds.top)
    }

    @Test
    fun aRowOfALazyColumnIsReported() = page("""[["c",1,"LazyColumn"],${show(2, 0, true)},${content(2, 3, "height")},["i",0,1,0]]""") {
        onNodeWithText("s3").assertExists()
        assertEquals(1, reported.size, reported.toString())
    }
}
