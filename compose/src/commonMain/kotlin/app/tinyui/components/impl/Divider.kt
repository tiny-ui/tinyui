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
 * so that one is drawn here, the way [HorizontalDivider] draws its own line (a stroke across the middle of a
 * full-width box as tall as the line is thick). `dashGap` 0 is as long as the dash, as SwiftUI's one-number `dash`.
 */
@Composable
internal fun DividerComponent(scope: NodeScope) {
    val thickness = scope.get<Dp>("thickness") ?: DividerDefaults.Thickness
    val color = scope.color("color") ?: DividerDefaults.color
    val dash = scope.get<Dp>("dash") ?: 0.dp
    if (dash <= 0.dp) return HorizontalDivider(modifier = scope.modifier(), thickness = thickness, color = color)
    val gap = (scope.get<Dp>("dashGap") ?: 0.dp).takeIf { it > 0.dp } ?: dash
    Canvas(scope.modifier().fillMaxWidth().height(thickness)) {
        val y = size.height / 2
        drawLine(
            color = color,
            start = Offset(0f, y),
            end = Offset(size.width, y),
            strokeWidth = size.height,
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(dash.toPx(), gap.toPx())),
        )
    }
}
