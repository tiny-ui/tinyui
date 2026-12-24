package app.tinyui.components

import androidx.compose.foundation.layout.visible
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics

/**
 * The `invisible` layout prop (docs/components.md §2): CSS `visibility: hidden`, Android `View.INVISIBLE`. The node keeps
 * its room but is not drawn, not read, and is transparent to touch: neither it nor anything under it is hit, the touch
 * goes on to whatever is around or behind it (the button a placeholder label sits in, say). Compose's own `visible`
 * measures the node without placing it; its semantics stay in the tree (screen readers skip what is not placed, tests
 * and tools may not), so they are cleared too. Clipping the node to nothing would not do for touch: Compose gives a node
 * under 48dp a minimum touch target, which reaches past the clip.
 */
internal fun Modifier.invisible(): Modifier = clearAndSetSemantics {}.visible(false)
