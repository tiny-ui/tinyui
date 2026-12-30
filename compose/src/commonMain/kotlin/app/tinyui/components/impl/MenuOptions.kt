package app.tinyui.components.impl

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.SelectableDropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.dp
import app.tinyui.components.IconValue

/**
 * The items of a [MenuComponent] or a [SelectComponent] menu, in M3's look for a menu of one group; the container
 * around them takes [menuShape] and [menuColor]. A null [selected] is a menu of actions; otherwise it is a choice of
 * one, and [selected] the index of the current pick, -1 for none. [selectedIcon] marks that option, and the others keep
 * its room so that all the texts line up.
 */
@Composable
internal fun MenuOptions(options: List<Pair<String, String>>, selected: Int?, selectedIcon: IconValue?, enabled: Boolean = true, onPick: (String) -> Unit) {
    options.forEachIndexed { index, (value, text) ->
        val shapes = MenuDefaults.itemShape(index, options.size)
        if (selected == null) {
            // M3's overload with a shape tells screen readers that every action is "not selected" (1.13.0): the plain one, shaped here
            DropdownMenuItem(text = { Text(text) }, onClick = { onPick(value) }, modifier = Modifier.padding(horizontal = 4.dp).clip(shapes.shape), enabled = enabled)
        } else {
            SelectableDropdownMenuItem(
                selected = index == selected,
                onClick = { onPick(value) },
                text = { Text(text) },
                shapes = shapes,
                leadingIcon = selectedIcon?.let { { Spacer(Modifier.size(MenuDefaults.LeadingIconSize)) } },
                // the item already reads as selected
                selectedLeadingIcon = selectedIcon?.let { { Icon(it.vector, contentDescription = null, modifier = Modifier.size(MenuDefaults.LeadingIconSize)) } },
                enabled = enabled,
            )
        }
    }
}

internal val menuShape: Shape @Composable get() = MenuDefaults.standaloneGroupShape

internal val menuColor: Color @Composable get() = MenuDefaults.groupStandardContainerColor
