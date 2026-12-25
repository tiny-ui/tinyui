package app.tinyui.components

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitLongPressOrCancellation
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics

/**
 * A long press on a node that has no tap of its own (docs/components.md §2). Not `combinedClickable`: that one needs an
 * `onClick`, so a screen reader would hear a clickable node, and a tap here would never reach a clickable ancestor.
 * The press is therefore left unconsumed until it has become a long one; from then on it is this node's to the end, so
 * letting go is not a tap on the ancestor.
 */
internal fun Modifier.longPress(key: Any, haptics: HapticFeedback, onLongPress: () -> Unit): Modifier =
    pointerInput(key, haptics) {
        awaitEachGesture {
            val down = awaitFirstDown()
            if (awaitLongPressOrCancellation(down.id) == null) return@awaitEachGesture
            onLongPress()
            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
            do {
                val event = awaitPointerEvent()
                event.changes.forEach { it.consume() }
            } while (event.changes.any { it.pressed })
        }
    }.semantics(mergeDescendants = true) { onLongClick { onLongPress(); true } }
