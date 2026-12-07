package app.tinyui.components.impl

import androidx.compose.foundation.layout.Box
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.pullToRefresh
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import app.tinyui.components.Commands
import app.tinyui.components.NodeScope

/**
 * M3 pull-to-refresh around its children (docs/pull-to-refresh.md). Whether a refresh is running is kept here, not in
 * a prop: letting go past the threshold starts it and fires `onRefresh`, the `finish` command ends it. A prop the page
 * wrote back would arrive a bridge round trip after the finger lifted, and M3 would have hidden the indicator by then.
 *
 * Not retained: a refresh whose component left composition (its tab swiped away) shows no indicator on the way back,
 * and the `finish` that arrives for it ends nothing.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PullToRefreshComponent(scope: NodeScope) {
    var refreshing by remember { mutableStateOf(false) }
    scope.Commands { command -> if (command.name == "finish") refreshing = false }
    val state = rememberPullToRefreshState()
    Box(
        scope.modifier(clickable = false).pullToRefresh(
            isRefreshing = refreshing,
            state = state,
            // nobody to end a refresh that no handler hears of
            enabled = scope.get<Boolean>("enabled") != false && scope.has("onRefresh"),
        ) {
            refreshing = true
            scope.dispatch("onRefresh")
        },
    ) {
        scope.Children()
        PullToRefreshDefaults.Indicator(state = state, isRefreshing = refreshing, modifier = Modifier.align(Alignment.TopCenter))
    }
}
