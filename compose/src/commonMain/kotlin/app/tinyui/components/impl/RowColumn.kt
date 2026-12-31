package app.tinyui.components.impl

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.key
import androidx.compose.runtime.retain.retain
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.tinyui.components.ComponentRegistry
import app.tinyui.components.NodeScope
import app.tinyui.components.SizeValue
import app.tinyui.components.UINode
import kotlin.math.roundToInt

/**
 * What a user did to a component that a retained page must come back with (docs/app-model.md §5): typed text, code
 * digits and scroll positions are `retain`ed, so they live as long as the page; focus and an open menu are
 * `remember`ed and start over. Under the default store `retain` is `remember`.
 */
@Composable
internal fun retainScrollState(): ScrollState = retain { ScrollState(0) }

// a scrolling axis is unbounded, so there is no remaining space to share: weight is ignored there rather than collapsing the child to 0
internal fun weightOf(child: UINode): Float? = (child.inFlow()?.props?.get("weight") as? Double)?.toFloat()?.takeIf { it > 0f }

/** Whether [child] is as long as its share of the weight; with `weightFill={false}` that is only the most it may take. */
internal fun fillsWeight(child: UINode): Boolean = child.inFlow()?.props?.get("weightFill") != false

/**
 * How `align="stretch"` plays out (docs/components.md §3), as in CSS: every child that takes room and sets no size of
 * its own on the cross axis fills the container's. With a fixed or `fill` cross size that is just a fill; otherwise the
 * container first sizes itself from its children (an intrinsic measurement: a Row as tall as its tallest child, a
 * Column as wide as its widest), which asks the whole subtree. A subtree with a component that cannot answer
 * ([ComponentSchema.intrinsics] false, e.g. LazyColumn) would crash the page, so the stretch is dropped and reported.
 */
internal enum class Stretch { None, Fill, Intrinsic }

@Composable
internal fun ComponentRegistry.stretchOf(scope: NodeScope, cross: String): Stretch {
    if (scope.get<String>("align") != "stretch") return Stretch.None
    val own = scope.get<SizeValue>(cross)
    if (own is SizeValue.Fixed || own == SizeValue.Fill) return Stretch.Fill
    // walked in composition, not remembered: reading every child list subscribes this container to changes at any depth
    val blocker = firstWithoutIntrinsics(scope.node) ?: return Stretch.Intrinsic
    LaunchedEffect(blocker.id) {
        scope.reportProblem("align=\"stretch\" sizes this ${scope.node.type} from its children, which ${blocker.type} (node ${blocker.id}) cannot answer; give the ${scope.node.type} a fixed $cross or take the ${blocker.type} out. Not stretched.")
    }
    return Stretch.None
}

/**
 * Only nodes that take room are measured with their parent; a popup or a sheet lives in a window of its own. A node
 * with both width and height fixed answers from those (Compose's size modifier never asks the content), so nothing
 * under it is ever asked: a lazy list in a fixed box is fine. One fixed axis is not enough — a nested Row asks its
 * children's intrinsic width to share out the space even when the Row is only being asked for its height.
 */
private fun ComponentRegistry.firstWithoutIntrinsics(node: UINode): UINode? {
    for (each in node.children) {
        val child = each.inFlow() ?: continue
        val schema = schema(child.type) ?: continue
        if (!schema.layout) continue
        if (child.props["width"] is SizeValue.Fixed && child.props["height"] is SizeValue.Fixed) continue
        if (!schema.intrinsics) return child
        firstWithoutIntrinsics(child)?.let { return it }
    }
    return null
}

/** A child that takes room and has no size of its own on [cross]; one that set it, `wrap` included, keeps it. */
internal fun ComponentRegistry.stretches(child: UINode, cross: String): Boolean =
    takesRoom(child) && child.inFlow()?.props?.get(cross) == null

/**
 * The children of a Row / Column laid out along [axis], with the `gap` between them drawn as a node of its own. Every child that
 * takes room gets one ahead of it, except the first of them. A child whose schema has no layout (a popup, a sheet, an
 * `Option`, a `BackHandler`) takes no room — a popup still sits in the parent's composition, Compose's `Popup` anchors
 * through a zero-size node there — so it gets no gap and does not count as first; `Arrangement.spacedBy` would space
 * that node too, and the parent would grow by one gap while the popup is open and shrink back when it closes. Not a
 * padding on the child either: that sits inside the slot `weight` hands out, so every weighted child but the first
 * would come out one gap smaller.
 *
 * The gap goes with an `AnimatedShow`: it is as wide as the child after it is present, times the most present one before
 * it, so nothing jumps when the content is taken away, be it first, in the middle or last (docs/animation.md §6).
 */
@Composable
internal fun ComponentRegistry.SpacedChildren(scope: NodeScope, axis: ShowAxis, childModifier: (UINode) -> Modifier) {
    val gap = scope.get<Dp>("gap")?.takeIf { it > 0.dp }
    var first = true
    // how present each child so far is, while all of them are `AnimatedShow`s; null once there is one that is simply there
    var before: List<State<Float>>? = emptyList()
    for (child in scope.node.children) {
        val takesRoom = takesRoom(child)
        val spaced = gap != null && takesRoom && !first
        if (takesRoom) first = false
        key(child.id) {
            val showing = if (child.isAnimatedShow) rememberShowing(child, axis) else null
            if (spaced) {
                val own = showing?.presence
                val others = before
                val fixed = if (axis == ShowAxis.Vertical) Modifier.height(gap) else Modifier.width(gap)
                Spacer(if (own == null && others == null) fixed else Modifier.gapOf(gap, axis) { (own?.value ?: 1f) * (others?.maxOf { it.value } ?: 1f) })
            }
            if (takesRoom) before = if (showing == null) null else before?.plus(showing.presence)
            if (showing == null) scope.RenderChild(child, childModifier(child))
            else CompositionLocalProvider(LocalShowing provides showing) { scope.RenderChild(child, childModifier(child)) }
        }
    }
}

/** [gap] of space along [axis], times [share]; read while measuring, so a frame composes nothing. */
private fun Modifier.gapOf(gap: Dp, axis: ShowAxis, share: () -> Float): Modifier = layout { measurable, _ ->
    val px = (gap.roundToPx() * share().coerceIn(0f, 1f)).roundToInt()
    val placeable = measurable.measure(if (axis == ShowAxis.Vertical) Constraints.fixed(0, px) else Constraints.fixed(px, 0))
    layout(placeable.width, placeable.height) { placeable.place(0, 0) }
}

/** Whether [child] has a box in its parent; a popup, a sheet, an `Option` or a `BackHandler` does not, nor does an `AnimatedShow` with nothing to show. */
private fun ComponentRegistry.takesRoom(child: UINode): Boolean = child.inFlow()?.let { schema(it.type)?.layout != false } == true

/** `justify="spaceBetween"` for the nodes [SpacedChildren] puts in the container: the children that take room and the gaps between them. */
internal fun ComponentRegistry.spaceBetween(scope: NodeScope): Arrangement.HorizontalOrVertical {
    val spaced = (scope.get<Dp>("gap") ?: 0.dp) > 0.dp
    var inFlow = 0
    val popupsAt = HashSet<Int>()
    for (child in scope.node.children) {
        if (!takesRoom(child)) popupsAt += inFlow else inFlow += if (spaced && inFlow > 0) 2 else 1
    }
    return SpaceBetweenInFlow(inFlow, popupsAt)
}

/**
 * [Arrangement.SpaceBetween] that leaves open popups out. An open popup adds a zero-size node to the parent (see
 * [SpacedChildren]), which Compose's own would hand a share of the free space, pulling the last child off the end for as
 * long as the popup is open. An arrangement is told sizes only, not which child they belong to: nodes beyond the
 * [inFlow] expected ones are the popups', and they are the zero-size ones found where a popup is written, [popupsAt]
 * (how many expected nodes come before it). With no popup open this is Compose's own, an empty child (a `Text` with no
 * text) included. A node left out goes right after the one before it.
 */
internal data class SpaceBetweenInFlow(private val inFlow: Int, private val popupsAt: Set<Int>) : Arrangement.HorizontalOrVertical {
    override fun Density.arrange(totalSize: Int, sizes: IntArray, layoutDirection: LayoutDirection, outPositions: IntArray) =
        leavingOut(totalSize, sizes, outPositions, mirrored = layoutDirection == LayoutDirection.Rtl) { kept, positions ->
            with(Arrangement.SpaceBetween) { arrange(totalSize, kept, layoutDirection, positions) }
        }

    override fun Density.arrange(totalSize: Int, sizes: IntArray, outPositions: IntArray) =
        leavingOut(totalSize, sizes, outPositions, mirrored = false) { kept, positions ->
            with(Arrangement.SpaceBetween) { arrange(totalSize, kept, positions) }
        }

    private inline fun leavingOut(totalSize: Int, sizes: IntArray, outPositions: IntArray, mirrored: Boolean, arrange: (IntArray, IntArray) -> Unit) {
        var extra = sizes.size - inFlow
        if (extra <= 0) return arrange(sizes, outPositions)
        val kept = ArrayList<Int>(sizes.size)
        for (i in sizes.indices) if (extra > 0 && sizes[i] == 0 && kept.size in popupsAt) extra-- else kept += i
        val positions = IntArray(kept.size)
        arrange(IntArray(kept.size) { sizes[kept[it]] }, positions)
        var next = 0
        var end = if (mirrored) totalSize else 0
        for (i in sizes.indices) {
            if (kept.getOrNull(next) != i) { outPositions[i] = end; continue }
            outPositions[i] = positions[next++]
            end = if (mirrored) outPositions[i] else outPositions[i] + sizes[i]
        }
    }
}
