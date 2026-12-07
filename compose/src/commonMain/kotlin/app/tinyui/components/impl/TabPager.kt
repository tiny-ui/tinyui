package app.tinyui.components.impl

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.TabIndicatorScope
import androidx.compose.material3.TabRowDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.retain.retain
import androidx.compose.runtime.setValue
import androidx.compose.runtime.retain.retainRetainedValuesStoreRegistry
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.lerp
import app.tinyui.components.Commands
import app.tinyui.components.LocalTinyUIDefaults
import app.tinyui.components.NodeScope
import app.tinyui.components.UINode
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

internal const val TAB = "Tab"

/** Drawn by the TabPager it is a direct child of, never through here: anywhere else it has no tab row and no room to show in. */
@Composable
internal fun TabComponent(scope: NodeScope) {
    LaunchedEffect(Unit) { scope.reportProblem("Tab only works as a direct child of TabPager") }
}

/**
 * What a TabPager makes of its children (docs/tab-pager.md §4): the [tabs], each one a page, in order. A child that is
 * not a Tab ([strays]) and a Tab whose `value` an earlier one already has ([repeats]) are left out.
 */
private class PagerShape(val tabs: List<UINode>, val strays: Int, val repeats: Int) {
    fun indexOf(value: String?): Int = if (value == null) -1 else tabs.indexOfFirst { it.props["value"] == value }
}

private fun shapeOf(node: UINode): PagerShape {
    // the persistent list under the state list: iterating the state list itself reads snapshot state at every step
    val children = node.children.toList()
    val tabs = ArrayList<UINode>(children.size)
    val values = HashSet<Any?>()
    var strays = 0
    var repeats = 0
    for (child in children) {
        if (child.type != TAB) strays++
        else if (!values.add(child.props["value"])) repeats++
        else tabs += child
    }
    return PagerShape(tabs, strays, repeats)
}

/**
 * Which tab is showing and how far a swipe has moved it; kept while the component is out of composition, like a list's
 * scroll position. The pager asks for its page count from the layout pass, so [shape] is read there, not captured.
 */
private class PagerHolder(node: UINode, initialValue: String?) {
    val shape = derivedStateOf { shapeOf(node) }
    val state = PagerState(currentPage = shape.value.indexOf(initialValue).coerceAtLeast(0)) { shape.value.tabs.size }

    /** The tab a tap or a command is scrolling to; null when nothing is, and once a finger takes over. */
    var heading by mutableStateOf<UINode?>(null)
        private set

    /**
     * Scrolls to [tab], not to the page it has now: the pager animates to a page number, and a tab that comes or goes
     * on the way leaves that number naming another tab. Where it stops is checked against the tab, and corrected.
     */
    suspend fun scrollTo(tab: UINode) {
        heading = tab
        try {
            repeat(3) {
                // a command runs before the pager has laid out the tabs its flush brought: until then the pager's
                // current page is a number among the old tabs, and may be the very one this tab has among the new
                snapshotFlow { state.inStepWith(shape.value) }.first { it }
                val page = shape.value.tabs.indexOf(tab)
                if (page < 0) return
                state.animateScrollToPage(page)
                if (state.restingTab(shape.value) === tab) return
            }
        } finally {
            if (heading === tab) heading = null
        }
    }
}

/** Whether the page the pager calls current is, in [shape], the one it last laid out as current; true before any layout. */
private fun PagerState.inStepWith(shape: PagerShape): Boolean {
    val page = currentPage
    val key = layoutInfo.visiblePagesInfo.firstOrNull { it.index == page }?.key ?: return true
    return shape.tabs.getOrNull(page)?.id == key
}

/**
 * The tab the pager has come to rest on; null while it scrolls, and until it is laid out. Found by the key the pager
 * laid that page out with, not by looking the page number up in [shape]: when tabs come or go, the page number only
 * follows at the pager's next layout pass, and until then it would name a neighbour.
 */
private fun PagerState.restingTab(shape: PagerShape): UINode? {
    if (isScrollInProgress) return null
    val page = currentPage
    val key = layoutInfo.visiblePagesInfo.firstOrNull { it.index == page }?.key ?: return null
    return shape.tabs.firstOrNull { it.id == key }
}

/**
 * An M3 primary tab row over a pager, sharing one [PagerState] (docs/tab-pager.md §5): the indicator follows the
 * finger, a tap on a tab scrolls the pager, and nothing of that crosses the bridge. JS hears `onChange` once the pager
 * has come to rest on another tab, and moves it with the `select` command.
 */
@Composable
internal fun TabPagerComponent(scope: NodeScope) {
    val node = scope.node
    val holder = retain { PagerHolder(node, scope.get<String>("initialValue")) }
    val shape = holder.shape
    val state = holder.state
    // each scroll in a job of its own: a later tap or command takes over from the one still animating
    val scrolls = rememberCoroutineScope()
    scope.Commands { command ->
        if (command.name != "select") return@Commands
        val value = command.args["value"] as? String
        val tab = shape.value.tabs.getOrNull(shape.value.indexOf(value))
        if (tab == null) scope.reportProblem("select: this TabPager has no Tab with value \"$value\"")
        else scrolls.launch(start = CoroutineStart.UNDISPATCHED) { holder.scrollTo(tab) }
    }
    if (scope.has("onChange")) {
        // by value, not by page: a tab added or removed before the one showing moves its page but changes nothing.
        // The first value is where it starts, or where it was when it came back into composition: not a change
        LaunchedEffect(state) {
            snapshotFlow { state.restingTab(shape.value)?.props?.get("value") as? String }.filterNotNull().distinctUntilChanged().drop(1)
                .collect { scope.dispatch("onChange", payload("value", it)) }
        }
    }
    val strays by remember(node) { derivedStateOf { shape.value.strays } }
    val repeats by remember(node) { derivedStateOf { shape.value.repeats } }
    if (strays > 0) LaunchedEffect(Unit) { scope.reportProblem("a TabPager takes Tab children only; $strays other are not shown") }
    if (repeats > 0) LaunchedEffect(Unit) { scope.reportProblem("$repeats Tab of this TabPager repeat the value of an earlier one and are not shown") }

    // one store per tab, as a host gives one per slot (docs/page-hosting.md §3.6): what a tab's content retains (a
    // list's scroll position, a field's text) would otherwise go the moment the pager stops composing that tab
    val stores = retainRetainedValuesStoreRegistry()
    LaunchedEffect(stores, node) {
        snapshotFlow { shape.value.tabs.mapTo(HashSet()) { it.id } }.collect { ids -> stores.clearChildren { it !in ids } }
    }
    Column(scope.modifier(clickable = false)) {
        TabRow(shape.value.tabs, state, holder.heading, scope.get<Boolean>("scrollable") == true) { tab -> scrolls.launch { holder.scrollTo(tab) } }
        HorizontalPager(
            state = state,
            modifier = Modifier.fillMaxWidth().weight(1f),
            verticalAlignment = Alignment.Top,
            userScrollEnabled = scope.get<Boolean>("swipe") != false,
            // the pager asks for the count, then for each page, in one layout pass, while the engine thread may take
            // tabs away in between: a page that is no longer there has a key of its own and shows nothing
            key = { page -> shape.value.tabs.getOrNull(page)?.id ?: -1 - page },
        ) { page ->
            val tab = shape.value.tabs.getOrNull(page) ?: return@HorizontalPager
            stores.LocalRetainedValuesStoreProvider(tab.id) {
                Box(Modifier.fillMaxSize()) {
                    for (child in tab.children) key(child.id) { scope.RenderChild(child) }
                }
            }
        }
    }
}

/**
 * The tab row of a pager: the look of [TabsComponent], or with [scrollable] M3's scrolling row; the selection from [state]. The label that is lit is the tab
 * the pager is heading for, so a tap across several tabs lights its own at once and none of those in between; the
 * indicator is where the pager is, between two tabs while it slides.
 */
@Composable
private fun TabRow(tabs: List<UINode>, state: PagerState, heading: UINode?, scrollable: Boolean, onTap: (UINode) -> Unit) {
    // how far the pager's page numbers are behind [tabs]: when tabs come or go before the one showing, the row is
    // composed and laid out from the new tabs a frame before the pager counts its pages again. The page it last laid
    // out as current is found in the new tabs by its key; derived, as the layout changes every frame of a swipe
    val behind by remember(tabs, state) {
        derivedStateOf {
            val page = state.currentPage
            val key = state.layoutInfo.visiblePagesInfo.firstOrNull { it.index == page }?.key
            val now = tabs.indexOfFirst { it.id == key }
            if (now < 0) 0 else now - page
        }
    }
    // a scroll to a tab lights that tab, wherever its page is by now; a swipe lights the page it will settle on
    val target = tabs.indexOf(heading).takeIf { it >= 0 } ?: (state.targetPage + behind).coerceIn(0, maxOf(0, tabs.size - 1))
    val indicator: @Composable TabIndicatorScope.() -> Unit = {
        TabRowDefaults.PrimaryIndicator(
            // read in the layout pass: the offset changes every frame of a swipe, and only this is laid out again
            Modifier.tabIndicatorLayout { measurable, constraints, positions ->
                if (positions.isEmpty()) return@tabIndicatorLayout layout(0, 0) {}
                val last = positions.size - 1
                val at = (state.currentPage + behind + state.currentPageOffsetFraction).coerceIn(0f, last.toFloat())
                val from = at.toInt()
                val to = minOf(from + 1, last)
                val fraction = at - from
                val width = lerp(positions[from].contentWidth, positions[to].contentWidth, fraction).roundToPx()
                val left = lerp(positions[from].left, positions[to].left, fraction).roundToPx()
                // as wide as the label and centred in its tab: the row measures the indicator a tab wide, and
                // centres what comes back narrower (M3's own indicator, with matchContentSize, does the same)
                val placeable = measurable.measure(constraints.copy(minWidth = width, maxWidth = width))
                layout(placeable.width, placeable.height) { placeable.place(if (layoutDirection == LayoutDirection.Ltr) left else -left, 0) }
            },
            width = Dp.Unspecified,
        )
    }
    val labels: @Composable () -> Unit = {
        for ((page, tab) in tabs.withIndex()) key(tab.id) {
            Tab(
                selected = page == target,
                onClick = { onTap(tab) },
                text = { Text(tab.props["text"] as? String ?: "") },
                // M3's inactive label is onSurfaceVariant (primary-navigation-tab tokens); Compose's Tab defaults it to the active color
                unselectedContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
    if (!scrollable) return PrimaryTabRow(selectedTabIndex = target, indicator = indicator, tabs = labels)
    // the scrolling row keeps the lit tab in view by itself, but only looks when `selectedTabIndex` changes: labels
    // that change width under the same index (the App's language switched) can push the lit tab out. A row made anew
    // looks again, and with the scroll kept outside it starts from where the old one was. Its edge padding and least
    // tab width are M3's unless the host says otherwise (TinyUIDefaults.tabPager); a host that changes them while the
    // page runs moves the tabs the same way, so they are part of the key too
    val style = LocalTinyUIDefaults.current.tabPager
    val edgePadding = style?.edgePadding ?: TabRowDefaults.ScrollableTabRowEdgeStartPadding
    val minTabWidth = style?.minTabWidth ?: TabRowDefaults.ScrollableTabRowMinTabWidth
    val scroll = rememberScrollState()
    key(tabs.map { it.props["text"] }, edgePadding, minTabWidth) {
        PrimaryScrollableTabRow(
            selectedTabIndex = target,
            scrollState = scroll,
            edgePadding = edgePadding,
            indicator = indicator,
            minTabWidth = minTabWidth,
            tabs = labels,
        )
    }
}
