package app.tinyui.components.impl

import androidx.compose.foundation.layout.size
import androidx.compose.foundation.progressSemantics
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.LoadingIndicatorDefaults
import androidx.compose.material3.ProgressIndicatorDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.constrainWidth
import androidx.compose.ui.unit.dp
import app.tinyui.components.LoadingIndicatorKind
import app.tinyui.components.NodeScope
import app.tinyui.components.loadingIndicatorKind

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun LoadingComponent(scope: NodeScope) {
    val modifier = scope.modifier().size(scope.get<Dp>("size") ?: 24.dp)
    when (loadingIndicatorKind()) {
        LoadingIndicatorKind.Expressive -> LoadingIndicator(
            modifier = modifier,
            color = scope.color("color") ?: LoadingIndicatorDefaults.indicatorColor,
        )
        LoadingIndicatorKind.Circular -> ScaledCircularIndicator(
            modifier = modifier,
            color = scope.color("color") ?: ProgressIndicatorDefaults.circularColor,
        )
    }
}

/** M3's circular indicator is 40dp across; its stroke, [ProgressIndicatorDefaults.CircularStrokeWidth], is 4dp. */
private val M3CircularDiameter = 40.dp

/**
 * M3's circular indicator drawn at its own 40dp and 4dp stroke, then scaled to the size the node is laid out at, so the
 * ring keeps M3's proportion at any size — `width` / `height` drawing it smaller than `size` included. Scaling in the
 * layer keeps it a vector drawing; the progress semantics are the outer node's, at the size it is laid out at. Nothing is measured and fed back through state for a later frame.
 */
@Composable
private fun ScaledCircularIndicator(modifier: Modifier, color: Color) {
    Layout(
        // the progress semantics sit on the scaled-down node, not on the 40dp ring inside, so assistive tech gets its bounds
        content = { CircularProgressIndicator(Modifier.clearAndSetSemantics {}, color = color, strokeWidth = ProgressIndicatorDefaults.CircularStrokeWidth) },
        modifier = modifier.progressSemantics(),
    ) { measurables, constraints ->
        val reference = M3CircularDiameter.roundToPx()
        val ring = measurables.single().measure(Constraints.fixed(reference, reference))
        val width = constraints.constrainWidth(reference)
        val height = constraints.constrainHeight(reference)
        val scale = minOf(width, height).toFloat() / reference
        layout(width, height) {
            ring.placeWithLayer((width - reference) / 2, (height - reference) / 2) {
                scaleX = scale
                scaleY = scale
            }
        }
    }
}
