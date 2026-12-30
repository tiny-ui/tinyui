package app.tinyui.components.impl

import androidx.compose.material3.DropdownMenu
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import app.tinyui.components.IconValue
import app.tinyui.components.NodeScope

/**
 * M3 dropdown menu anchored to the parent node, like [PopoverComponent]; the items are the `Option` children, read as
 * data. `open` is the page's, but a pick or a tap outside closes it here at once and is then reported, as
 * [BottomSheetComponent] does: it stays closed until `open` goes false and true again. `onDismiss` says that it closed
 * itself, for whichever reason; a pick says which first, with `onSelect`.
 */
@Composable
internal fun MenuComponent(scope: NodeScope) {
    val open = scope.get<Boolean>("open") == true
    var showing by remember { mutableStateOf(false) }
    LaunchedEffect(open) { showing = open }
    val options = scope.node.options()
    val value = scope.get<String>("value")
    // the menu is still there, and can be tapped, while it fades out: it has been reported once by then
    fun dismiss() {
        if (!showing) return
        showing = false
        if (scope.has("onDismiss")) scope.dispatch("onDismiss")
    }
    DropdownMenu(expanded = showing, onDismissRequest = ::dismiss, shape = menuShape, containerColor = menuColor) {
        MenuOptions(options, selected = value?.let { v -> options.indexOfFirst { it.first == v } }, scope.get<IconValue>("selectedIcon")) { pick ->
            if (showing && scope.has("onSelect")) scope.dispatch("onSelect", payload("value", pick))
            dismiss()
        }
    }
}
