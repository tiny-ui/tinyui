package app.tinyui.components.impl

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import app.tinyui.components.ComponentRegistry
import app.tinyui.components.NodeScope

@Composable
internal fun ComponentRegistry.RowComponent(scope: NodeScope) {
    val scroll = scope.get<Boolean>("scroll") == true
    val stretch = stretchOf(scope, cross = "height")
    val label = scope.get<String>("label")
    Row(
        modifier = scope.modifier().then(if (scroll) Modifier.horizontalScroll(retainScrollState()) else Modifier)
            .then(if (stretch == Stretch.Intrinsic) Modifier.height(IntrinsicSize.Min) else Modifier)
            // innermost: it clears what is inside it, and the tap and the scroll above are to stay
            .then(if (label != null) Modifier.clearAndSetSemantics { contentDescription = label } else Modifier),
        horizontalArrangement = if (scope.get<String>("justify") == "spaceBetween") spaceBetween(scope) else horizontalArrangement(scope["justify"]),
        verticalAlignment = when (scope.get<String>("align")) { "center" -> Alignment.CenterVertically; "end" -> Alignment.Bottom; else -> Alignment.Top },
    ) {
        SpacedChildren(scope, spacer = { Spacer(Modifier.width(it)) }) { child ->
            val weight = if (scroll) Modifier else weightOf(child)?.let { Modifier.weight(it) } ?: Modifier
            if (stretch != Stretch.None && stretches(child, "height")) weight.fillMaxHeight() else weight
        }
    }
}

private fun horizontalArrangement(justify: String?): Arrangement.Horizontal = when (justify) {
    "center" -> Arrangement.Center
    "end" -> Arrangement.End
    else -> Arrangement.Start
}
