package app.tinyui.components.impl

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.Transition
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.rememberTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.expandIn
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.shrinkOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.PointerInputModifierNode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.IntSize
import app.tinyui.components.LocalChildModifier
import app.tinyui.components.NodeScope
import app.tinyui.components.UINode
import app.tinyui.components.generated.BuiltinSchemas

/** Which way the content grows: along the Row or Column it is in, both ways anywhere else. */
internal enum class ShowAxis { Horizontal, Vertical, Both }

/** The coming and going of one `AnimatedShow`. A Row or Column holds it for its child, to scale the `gap` next to it by [presence], 0 to 1. */
internal class Showing(val transition: Transition<Boolean>, val presence: State<Float>, val axis: ShowAxis)

/** Set by a Row or Column for an `AnimatedShow` child, for that child alone. */
internal val LocalShowing = compositionLocalOf<Showing?> { null }

internal val UINode.isAnimatedShow: Boolean get() = type == BuiltinSchemas.AnimatedShow.type

/**
 * What [this] child puts in its parent: itself, or for an `AnimatedShow` its content, whose layout props count as if it
 * stood there itself; null while there is none.
 */
internal fun UINode.inFlow(): UINode? = if (isAnimatedShow) children.firstOrNull()?.inFlow() else this

@Composable
internal fun rememberShowing(node: UINode, axis: ShowAxis): Showing {
    val visible = node.props["visible"] == true
    // starts where the node is: what is there when the page opens, or when a row scrolls back in, does not play
    val state = remember(node) { MutableTransitionState(visible) }
    state.targetState = visible
    val transition = rememberTransition(state, label = "show")
    val spec = MaterialTheme.motionScheme.slowSpatialSpec<Float>()
    val presence = transition.animateFloat({ spec }, label = "gap") { if (it) 1f else 0f }
    return remember(transition, presence, axis) { Showing(transition, presence, axis) }
}

/**
 * Content that fades and grows in, and out again (docs/animation.md §6). The page's side keeps the content while it goes
 * and takes it away on `onHidden`. That is reported as a state, not as the end of an animation: also when it was hidden
 * again before its first frame, or while this was out of composition.
 */
@Composable
internal fun AnimatedShowComponent(scope: NodeScope) {
    val showing = LocalShowing.current ?: rememberShowing(scope.node, ShowAxis.Both)
    val transition = showing.transition
    val content = scope.node.children.firstOrNull()
    val hidden = !transition.currentState && !transition.targetState && !transition.isRunning
    if (content != null && hidden) LaunchedEffect(content.id) { scope.dispatch("onHidden") }
    if (scope.node.parent?.type == BuiltinSchemas.LazyColumn.type) {
        LaunchedEffect(Unit) { scope.reportProblem("AnimatedShow is a row of this LazyColumn even while it shows nothing, gaps included; use it inside a row") }
    }

    val motion = MaterialTheme.motionScheme
    val fade = motion.slowEffectsSpec<Float>()
    // a theme's spring names no threshold and runs on to a hundredth of a pixel, the content staying as long again as it can be seen
    val size = motion.slowSpatialSpec<IntSize>().let { if (it is SpringSpec) spring(it.dampingRatio, it.stiffness, IntSize.VisibilityThreshold) else it }
    val leaving = !transition.targetState
    transition.AnimatedVisibility(
        visible = { it },
        modifier = LocalChildModifier.current.then(LeavingElement(leaving)).then(if (leaving) Modifier.clearAndSetSemantics {} else Modifier),
        enter = fadeIn(fade) + when (showing.axis) { ShowAxis.Horizontal -> expandHorizontally(size); ShowAxis.Vertical -> expandVertically(size); ShowAxis.Both -> expandIn(size) },
        exit = fadeOut(fade) + when (showing.axis) { ShowAxis.Horizontal -> shrinkHorizontally(size); ShowAxis.Vertical -> shrinkVertically(size); ShowAxis.Both -> shrinkOut(size) },
    ) {
        CompositionLocalProvider(LocalShowing provides null) { scope.Children() }
    }
}

/**
 * Takes every touch on content that is [leaving], so a button on its way out is not tapped a second time. Always there,
 * for a finger that is down when the leaving starts; it shares touches with what is behind it, as if it were not.
 */
private data class LeavingElement(val leaving: Boolean) : ModifierNodeElement<LeavingNode>() {
    override fun create() = LeavingNode(leaving)
    override fun update(node: LeavingNode) { node.leaving = leaving }
}

private class LeavingNode(var leaving: Boolean) : Modifier.Node(), PointerInputModifierNode {
    override fun onPointerEvent(pointerEvent: PointerEvent, pass: PointerEventPass, bounds: IntSize) {
        if (leaving && pass == PointerEventPass.Initial) pointerEvent.changes.forEach { it.consume() }
    }

    override fun onCancelPointerInput() {}
    override fun sharePointerInputWithSiblings() = true
}
