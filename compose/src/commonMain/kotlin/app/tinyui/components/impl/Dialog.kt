package app.tinyui.components.impl

import androidx.compose.material3.AlertDialogDefaults
import androidx.compose.material3.BasicAlertDialog
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import app.tinyui.components.LocalToastLayer
import app.tinyui.components.NodeScope

/**
 * M3's `BasicAlertDialog` (Compose's own `Dialog`: window, scrim, back and screen reader pane) with the container M3
 * gives an `AlertDialog`, so it looks like `ui.alert`; the content is the page's, room around it included. `open` is
 * the page's. A user dismissal (scrim, back) takes it away before `onDismiss` fires: it stays away until `open` goes
 * false and true again, as with a `BottomSheet`. While it is up the page's toasts are drawn over it.
 */
@Composable
internal fun DialogComponent(scope: NodeScope) {
    val open = scope.get<Boolean>("open") == true
    var dismissed by remember(open) { mutableStateOf(false) }
    if (!open || dismissed) return
    BasicAlertDialog(onDismissRequest = { dismissed = true; if (scope.has("onDismiss")) scope.dispatch("onDismiss") }) {
        Surface(
            shape = AlertDialogDefaults.shape,
            color = AlertDialogDefaults.containerColor,
            tonalElevation = AlertDialogDefaults.TonalElevation,
        ) {
            scope.Children()
            // a toast of the page would be under this window: drawn from here it is above, where it is on a page
            LocalToastLayer.current?.let { toasts ->
                val gap = with(LocalDensity.current) { ToastGap.roundToPx() }
                Popup(popupPositionProvider = remember(gap) { WindowBottom(gap) }) { toasts.Host(Modifier) }
            }
        }
    }
}

private val ToastGap = 8.dp

/** Centred, [gap] above the bottom of the window. */
private class WindowBottom(private val gap: Int) : PopupPositionProvider {
    override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize): IntOffset =
        IntOffset((windowSize.width - popupContentSize.width) / 2, (windowSize.height - gap - popupContentSize.height).coerceAtLeast(0))
}
