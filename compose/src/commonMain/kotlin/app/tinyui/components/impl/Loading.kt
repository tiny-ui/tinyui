package app.tinyui.components.impl

import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.LoadingIndicatorDefaults
import androidx.compose.material3.ProgressIndicatorDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.tinyui.components.LoadingIndicatorKind
import app.tinyui.components.LocalTinyUIDefaults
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
        LoadingIndicatorKind.Circular -> CircularProgressIndicator(
            modifier = modifier,
            color = scope.color("color") ?: ProgressIndicatorDefaults.circularColor,
            strokeWidth = LocalTinyUIDefaults.current.loading?.strokeWidth ?: ProgressIndicatorDefaults.CircularStrokeWidth,
        )
    }
}
