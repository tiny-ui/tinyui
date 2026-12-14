package app.tinyui.components.impl

import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.LoadingIndicatorDefaults
import androidx.compose.material3.ProgressIndicatorDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.tinyui.components.LoadingIndicatorKind
import app.tinyui.components.NodeScope
import app.tinyui.components.circularStrokeWidth
import app.tinyui.components.loadingIndicatorKind

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun LoadingComponent(scope: NodeScope) {
    val size = scope.get<Dp>("size") ?: 24.dp
    val modifier = scope.modifier().size(size)
    when (loadingIndicatorKind()) {
        LoadingIndicatorKind.Expressive -> LoadingIndicator(
            modifier = modifier,
            color = scope.color("color") ?: LoadingIndicatorDefaults.indicatorColor,
        )
        LoadingIndicatorKind.Circular -> {
            // `width` / `height` may draw it smaller than `size`; the stroke follows the size it is actually drawn at
            val density = LocalDensity.current
            var diameter by remember(size) { mutableStateOf(size) }
            CircularProgressIndicator(
                modifier = modifier.onSizeChanged { diameter = with(density) { minOf(it.width, it.height).toDp() } },
                color = scope.color("color") ?: ProgressIndicatorDefaults.circularColor,
                strokeWidth = circularStrokeWidth(diameter),
            )
        }
    }
}
