package app.tinyui.components.impl

import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import kotlin.test.Test
import kotlin.test.assertEquals

/** Nodes beyond the expected ones are open popups: no share of the free space, placed right after the node before them. */
class SpaceBetweenInFlowTest {
    private fun arrange(inFlow: Int, popupsAt: Set<Int>, total: Int, vararg sizes: Int, direction: LayoutDirection = LayoutDirection.Ltr): List<Int> {
        val positions = IntArray(sizes.size)
        with(SpaceBetweenInFlow(inFlow, popupsAt)) { Density(1f).arrange(total, sizes, direction, positions) }
        return positions.toList()
    }

    @Test
    fun popupsFollowTheNodeBefore() = assertEquals(listOf(0, 0, 50, 125, 250, 300), arrange(3, setOf(0, 1, 3), 300, 0, 50, 0, 50, 50, 0))

    @Test
    fun mirroredRightToLeft() = assertEquals(listOf(300, 250, 250, 125, 0, 0), arrange(3, setOf(0, 1, 3), 300, 0, 50, 0, 50, 50, 0, direction = LayoutDirection.Rtl))

    /** Three children of 50 and an empty one, gap 12: the empty one keeps its place in the row, as in Compose's own. */
    @Test
    fun anEmptyChildKeepsItsShare() = assertEquals(listOf(0, 70, 102, 172, 204, 274, 306), arrange(7, setOf(1), 306, 50, 12, 50, 12, 50, 12, 0))

    @Test
    fun soItDoesWithAPopupOpenAfterIt() = assertEquals(listOf(0, 70, 102, 172, 204, 274, 306, 306), arrange(7, setOf(7), 306, 50, 12, 50, 12, 50, 12, 0, 0))

    @Test
    fun andWithOneOpenBeforeIt() = assertEquals(listOf(0, 50, 70, 102, 172, 204, 274, 306), arrange(7, setOf(1), 306, 50, 0, 12, 50, 12, 50, 12, 0))

    @Test
    fun onlyPopups() = assertEquals(listOf(0, 0), arrange(0, setOf(0), 300, 0, 0))
}
