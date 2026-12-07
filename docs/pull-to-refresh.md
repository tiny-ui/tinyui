# 下拉刷新：`PullToRefresh`

- 状态：已定并实现（2026-12-07）。组件清单在 [components.md](./components.md) §3，本文讲写法、约定与取舍
- 来源：[ADR-004](./adr-004-events-and-input-ownership.md) §3.1 事件三分与状态归属、§3.2 命令；[runtime-api.md](./runtime-api.md) §6.1 `action`（失败由处理函数自己接）
- 读者：要实现这个组件的人，和要用它写页面的人

## 1. 要解决什么

列表拉到顶再往下拉，出现一个转圈的指示器，松手后重新取数据，取完指示器收起。此前做不到：`LazyColumn` 与开了 `scroll` 的 `Column` 都不认这个手势，页面只能放一个刷新按钮。

## 2. 写法

```tsx
<PullToRefresh width="fill" weight={1} onRefresh={() => orders.reload()}>
    <LazyColumn width="fill" height="fill">
        <For each={orders()} key={(o) => o.id}>{(o) => <OrderRow order={o()} />}</For>
    </LazyColumn>
</PullToRefresh>
```

- **它是容器**，包住可以滚动的内容。指示器由它画，浮在内容上方正中
- **`onRefresh` 返回 Promise**，指示器一直显示到它落定，成功失败都一样。页面没有「刷新中」这个状态要管

## 3. 接口

| | 名字 | 说明 |
|---|---|---|
| prop | `enabled` | 缺省 true。false 时不响应下拉；正在进行的刷新照常走完 |
| 事件 | `onRefresh` | 下拉超过阈值后松手时触发。返回 Promise，落定时指示器收起；什么都不返回就立即收起 |
| children | | 滚动的内容，通常是一个 `LazyColumn` |

公共布局 prop 都认。children 放在撑满它的盒子里、靠左上，要铺满就自己写 `width="fill" height="fill"`（同 `Tab` 的内容）。

没有给 `onRefresh` 时不响应下拉。

## 4. 行为约定

### 4.1 「刷新中」归 Kotlin

指示器的位置是 ADR-004 的「连续」类状态，本来就在 Kotlin 侧。「是否在刷新」也放在这一侧：松手的那一刻由组件自己置为刷新中并报 `onRefresh`，结束由命令告知。

不做成受控（`refreshing` prop 由页面写回）：

- 松手到页面把 `refreshing` 写成 true 隔着一次过桥。M3 在松手时看到的还是 false，会先把指示器收回去，等 true 到了再弹出来
- 页面要自己在成功、失败、提前返回的每条路上把它置回 false，漏一处指示器就一直转

### 4.2 结束由 Promise 决定

`PullToRefresh` 在 `tinyui-core` 里是包着同名节点的一个组件（同 `BottomSheet`）：它调页面的 `onRefresh`，在返回的 Promise 落定时向节点发 `finish` 命令。节点的 `finish` 不对页面公开，`ref` 也不接。

- 失败由处理函数自己处理（提示、保留旧数据）。让它抛出来就是一个没人接的 rejection（E7），指示器照样收起，与 `action` 同一个规则
- 刷新途中节点被移除（页面关闭、`Show` 切走）：Promise 落定时不再发命令
- 刷新途中再次下拉不会再报 `onRefresh`（M3 的行为）

### 4.3 刷新期间屏幕上放什么

旧内容留着，由指示器表示正在取。页面不要在 `onRefresh` 里把列表换成整页的加载态：那样容器里的内容被换掉，用户看到的是列表闪成空白再回来。

### 4.4 内容必须能滚动

下拉手势经嵌套滚动传给容器：先由内容滚动，内容已经在顶部、用不掉的那一段才拉动指示器。所以：

- 列表滚到中间时下拉，是列表往回滚，不触发刷新
- 内容不能滚动（一个居中的「暂无数据」）时拉不动。空态也要能下拉刷新，就把它放进 `<Column scroll height="fill">`

### 4.5 离开组合

刷新中的组件离开组合（所在的 `Tab` 被滑走）再回来时不显示指示器，那次刷新的 `finish` 到达时什么都不做。「刷新中」不保留：回来时指示器若还在转，而对应的请求早已结束，反而是错的。

## 5. 没选的写法

| 写法 | 为什么不选 |
|---|---|
| `LazyColumn` 加 `onRefresh` | 内容在列表、空态、出错之间切换时，指示器跟着列表一起没了；开了 `scroll` 的 `Column` 要再加一遍 |
| 受控的 `refreshing` prop + `onRefresh` | §4.1 |
| 公开 `finish` 命令，页面自己在请求结束时发 | 与受控 prop 同一个毛病：每条路都要记得发 |

容器加 Promise 是 Flutter `RefreshIndicator(onRefresh: Future)` 与 SwiftUI `.refreshable { await … }` 的写法；Compose 的 `PullToRefreshBox`、ArkUI 的 `Refresh`、React Native 的 `RefreshControl` 是受控的布尔值，它们的状态与手势在同一个线程上，没有 §4.1 的过桥延迟。

## 6. 这一版不做

- 自定义指示器、阈值。外观是 M3 的，颜色跟宿主的 `MaterialTheme`；宿主需要偏离时按 components.md §6 加默认值
- 由页面发起、同时显示指示器的刷新（进页面自动转一圈）。页面自己取数据时用自己的加载态
- 上拉加载。那是 `LazyColumn` 的 `onReachEnd`

## 7. 验证情况

已验证（`PullToRefreshTest`，iOS 模拟器；`tinyui-core` 的 `control.test.ts`）：

- 在顶部下拉报一次 `onRefresh`；刷新中再拉不再报，`finish` 之后才会
- 列表滚到中间时下拉只是往回滚
- `enabled={false}`、没有 `onRefresh` 时不响应；`enabled` 改回 true 后响应
- Promise 成功或失败都发 `finish`；处理函数什么都不返回时立即发；节点已移除时不发

上机（2026-12-07，Android 模拟器，一个真实的列表页：`TabPager scrollable` 的每一栏里是 `PullToRefresh` 包着 `LazyColumn`）：

- 在顶部下拉出指示器、报一次 `onRefresh`，请求回来后收起；列表留在原处不闪
- 手势判定：斜着向下拉（竖向为主）只刷新、不换栏；斜着横滑（横向为主）只换栏、不刷新

还没验证：iOS 上的手感，尤其是列表自带的回弹与下拉指示器是否打架。

## 8. 参考

- [Pull to refresh](https://developer.android.com/develop/ui/compose/components/pull-to-refresh)
- 源码：material3 `pulltorefresh/PullToRefresh.kt`
