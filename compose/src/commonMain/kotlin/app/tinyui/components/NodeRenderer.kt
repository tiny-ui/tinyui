package app.tinyui.components

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.State
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Renders nodes through [registry], and is what gives each component its [NodeScope]. What a component raises leaves through
 * the two functions: [onEvent] takes an event of a node (K2), [onProblem] a page mistake the component worked around.
 */
internal class NodeRenderer(
    private val registry: ComponentRegistry,
    private val onEvent: (nodeId: Int, event: String, payload: String) -> Unit,
    private val onProblem: (node: UINode, reason: String) -> Unit = { _, _ -> },
) {
    @Composable
    fun Render(node: UINode) {
        val fade = fadeOf(node)
        // the same scope for as long as the node is here: a new one would have the component walk its children again
        registry.Render(node.type, remember(node, fade) { Scope(node, fade) })
    }

    /**
     * The opacity on screen with `animateOpacity`, null without it. Held here, by the node, and not in `modifier()`: a
     * component may call that from more than one branch, and going from one to the other must not cut the fade short.
     */
    @Composable
    private fun fadeOf(node: UINode): State<Float>? {
        if (node.props["animateOpacity"] != true) return null
        return animateFloatAsState(opacityOf(node), MaterialTheme.motionScheme.slowEffectsSpec(), label = "opacity")
    }

    private fun opacityOf(node: UINode): Float = (node.props["opacity"] as? Double)?.toFloat()?.coerceIn(0f, 1f) ?: 1f

    private inner class Scope(override val node: UINode, private val fade: State<Float>?) : NodeScope {
        @Suppress("UNCHECKED_CAST")
        override fun <T> get(key: String): T? = (node.props[key] ?: registry.schema(node.type)?.prop(key)?.default) as T?
        override fun has(event: String): Boolean = node.events[event] == true
        override fun dispatch(event: String, payload: String) = onEvent(node.id, event, payload)

        /** docs/components.md §2: parent-scoped (weight) → size → clip → background → border → gesture → padding. */
        @Composable
        override fun modifier(clickable: Boolean, clip: Boolean): Modifier {
            var m: Modifier = LocalChildModifier.current
            // before the size: it animates the size the node ends up with, a fixed size included
            if (get<Boolean>("animateSize") == true) m = m.animateContentSize(MaterialTheme.motionScheme.slowSpatialSpec())
            when (val w = get<SizeValue>("width")) { is SizeValue.Fixed -> m = m.width(w.dp); SizeValue.Fill -> m = m.fillMaxWidth(); SizeValue.Wrap -> m = m.wrapContentWidth(); null -> {} }
            when (val h = get<SizeValue>("height")) { is SizeValue.Fixed -> m = m.height(h.dp); SizeValue.Fill -> m = m.fillMaxHeight(); SizeValue.Wrap -> m = m.wrapContentHeight(); null -> {} }
            // outside clip / background / border so those vanish too; the gesture below is skipped as well
            val invisible = get<Boolean>("invisible") == true
            if (invisible) m = m.invisible()
            // outside clip / background / border, so they fade with the content (CSS opacity); taps are unaffected
            if (fade != null) {
                // read in the layer block: a frame redraws the layer, nothing recomposes. Clipped when faded, as Modifier.alpha does
                m = m.graphicsLayer { alpha = fade.value; this.clip = fade.value < 1f }
            } else {
                val opacity = opacityOf(node)
                if (opacity < 1f) m = m.alpha(opacity)
            }
            val shape = get<Dp>("cornerRadius")?.let { RoundedCornerShape(it) } ?: RectangleShape
            if (clip && shape != RectangleShape) m = m.clip(shape)
            // the shape as well as the clip: a component that draws cornerRadius itself is not clipped (clip = false)
            color("background")?.let { m = m.background(it, shape) }
            // 0.dp is Compose's hairline (one pixel), not "no border"
            get<Dp>("borderWidth")?.takeIf { it > 0.dp }?.let { m = m.border(it, color("borderColor") ?: MaterialTheme.colorScheme.outline, shape) }
            if (clickable && !invisible) m = m.then(gesture())
            val all = get<Dp>("padding")
            val h = get<Dp>("paddingHorizontal") ?: all
            val v = get<Dp>("paddingVertical") ?: all
            if (h != null || v != null) m = m.padding(start = h ?: 0.dp, top = v ?: 0.dp, end = h ?: 0.dp, bottom = v ?: 0.dp)
            return m
        }

        /** The tap and the long press the page listens for (docs/components.md §2). */
        @Composable
        private fun gesture(): Modifier {
            val onLongPress = if (has("onLongPress")) ({ dispatch("onLongPress") }) else null
            if (!has("onClick")) return if (onLongPress == null) Modifier else Modifier.longPress(node, LocalHapticFeedback.current, onLongPress)
            val onClick = { dispatch("onClick") }
            val role = roleOf(get<String>("role"))
            val selected = get<Boolean>("selected")
            // pressEffect="none": no indication at all, so no ripple (Compose's own way: interactionSource and indication null)
            val plain = get<String>("pressEffect") == "none"
            if (onLongPress != null) {
                val both = if (plain) Modifier.combinedClickable(interactionSource = null, indication = null, role = role, onLongClick = onLongPress, onClick = onClick)
                else Modifier.combinedClickable(role = role, onLongClick = onLongPress, interactionSource = null, onClick = onClick)
                // Compose has no selectable with a long press: `selectable` is a clickable that also says this
                return if (selected != null) both.semantics { this.selected = selected } else both
            }
            return when {
                selected != null && plain -> Modifier.selectable(selected, interactionSource = null, indication = null, role = role, onClick = onClick)
                selected != null -> Modifier.selectable(selected, role = role, onClick = onClick)
                plain -> Modifier.clickable(interactionSource = null, indication = null, role = role, onClick = onClick)
                else -> Modifier.clickable(role = role, onClick = onClick)
            }
        }

        @Composable
        override fun Children() = Children { Modifier }

        @Composable
        override fun Children(childModifier: (UINode) -> Modifier) {
            for (child in node.children) key(child.id) { RenderChild(child, childModifier(child)) }
        }

        @Composable
        override fun RenderChild(child: UINode) = RenderChild(child, Modifier)

        @Composable
        override fun RenderChild(child: UINode, childModifier: Modifier) =
            CompositionLocalProvider(LocalChildModifier provides childModifier) { Render(child) }

        override fun reportProblem(reason: String) {
            onProblem(node, reason)
        }
    }
}

private fun roleOf(name: String?): Role? = when (name) {
    "button" -> Role.Button
    "checkbox" -> Role.Checkbox
    "switch" -> Role.Switch
    "radio" -> Role.RadioButton
    "tab" -> Role.Tab
    else -> null
}
