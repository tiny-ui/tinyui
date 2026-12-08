package app.tinyui.components.impl

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.DividerDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.runtime.Composable
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.tinyui.components.NodeScope

/**
 * M3's [HorizontalDivider], or with `dash` a dashed line of the same thickness and color: M3 has no dashed divider,
 * so that one is drawn here the way [HorizontalDivider] draws its own line (a full-width stroke `thickness` thick
 * along the top of the node, so a layout `height` makes the node taller, not the line thicker). `dashGap` 0 is as
 * long as the dash, as SwiftUI's one-number `dash`. A dash or gap shorter than a pixel cannot be drawn: the line is
 * solid then.
 */
@Composable
internal fun DividerComponent(scope: NodeScope) {
    val thickness = scope.get<Dp>("thickness") ?: DividerDefaults.Thickness
    val color = scope.color("color") ?: DividerDefaults.color
    val dash = scope.get<Dp>("dash") ?: 0.dp
    if (dash <= 0.dp) return HorizontalDivider(modifier = scope.modifier(), thickness = thickness, color = color)
    val gap = (scope.get<Dp>("dashGap") ?: 0.dp).takeIf { it > 0.dp } ?: dash
    Canvas(scope.modifier().fillMaxWidth().height(thickness)) {
        val stroke = thickness.toPx()
        val on = dash.toPx()
        val off = gap.toPx()
        drawLine(
            color = color,
            start = Offset(0f, stroke / 2),
            end = Offset(size.width, stroke / 2),
            strokeWidth = stroke,
            // written so that NaN, too, is "cannot be drawn"
            pathEffect = if (on >= 1f && off >= 1f) PathEffect.dashPathEffect(floatArrayOf(on, off)) else null,
        )
    }
}
