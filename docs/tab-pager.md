# 标签页：`TabPager`

- 状态：已定并实现（2026-12-03）；2026-12-07 加 `scrollable`（第一个栏数由服务端下发的页面触发）。组件清单在 [components.md](./components.md) §3，本文讲写法、约定与取舍
- 来源：[components.md](./components.md) §3 的 `Tabs` 明确不做标签内容区；[ADR-004](./adr-004-events-and-input-ownership.md) §3.1 事件三分与状态归属；[app-model.md](./app-model.md) §5 保留存储
- 读者：要实现这个组件的人，和要用它写页面的人

## 1. 要解决什么

一个页面里，顶部一排标签，下面的内容区可以左右滑动切换，标签的指示条跟着手指走。也就是 Android View 体系里 `TabLayout` 加 `ViewPager` 的那一套，例子是订单页的「全部 / 待付款 / 已完成」。

现在做不到：

- `Tabs` 只是标签栏，切换后画什么由页面按 `value` 条件渲染
- 用 `Show` / `Keyed` 切内容不能滑动，切走的那一栏被销毁，列表滚动位置与已加载的数据都丢

这是页面内的一个组件，各栏共用一个引擎和页面状态。宿主界面里每个 tab 各嵌一个独立页面是另一回事，见 [page-hosting.md](./page-hosting.md)。

## 2. Compose 给了什么

以下对照的是本仓所用版本的源码（material3 1.12.0-alpha03、foundation 1.12.2）与官方文档。

| View 体系 | Compose | 说明 |
|---|---|---|
| `TabLayout`（fixed） | `PrimaryTabRow` / `SecondaryTabRow` | material3；`TabRow` 已废弃 |
| `TabLayout`（scrollable） | `PrimaryScrollableTabRow` / `SecondaryScrollableTabRow` | material3；`ScrollableTabRow` 已废弃 |
| `ViewPager2` | `HorizontalPager` + `PagerState` | 在 foundation，不是 M3 组件 |
| `TabLayoutMediator` | 没有 | 联动由应用自己接 |

- **官方没有标签加 Pager 的推荐写法**。Tabs 指南用 `NavHost` 切内容；Pager 指南只讲了自己画的圆点指示器；material3 与 foundation 自带的示例里两者没有同时出现过。让标签栏读 `PagerState`、点标签调 `animateScrollToPage` 是社区通行做法，与官方 API 相容
- **缺省指示条不跟手**。`tabIndicatorOffset(selectedTabIndex)` 在下标变化时按动画滑过去。跟手要用 `TabIndicatorScope.tabIndicatorLayout`，在测量阶段拿到各标签的位置，按 `currentPageOffsetFraction` 插值
- **`currentPageOffsetFraction` 标了 `@FrequentlyChangingValue`**，文档写明不要在组合里直接读
- **`PagerState` 的三个页码**：

| 属性 | 含义 |
|---|---|
| `currentPage` | 离吸附位置最近的页，滑过半页就变 |
| `settledPage` | 滚动期间不变，停稳后才更新 |
| `targetPage` | 滚动要去的页。`animateScrollToPage` 期间是目的页；手指拖动中过了阈值就变，往回拖又变回去 |

## 3. 写法

```tsx
const [tab, setTab] = signal("all");

<TabPager width="fill" weight={1} onChange={(e) => setTab(e.value)}>
    <Tab value="all" text="全部">
        <OrderList status="all" />
    </Tab>
    <Tab value="unpaid" text="待付款">
        <OrderList status="unpaid" />
    </Tab>
    <Tab value="done" text="已完成">
        <OrderList status="done" />
    </Tab>
</TabPager>
```

栏来自数据时：

```tsx
<TabPager width="fill" weight={1} onChange={(e) => setTab(e.value)}>
    <For each={statuses} key={(s) => s.value}>
        {(s) => <Tab value={s().value} text={s().text}><OrderList status={s().value} /></Tab>}
    </For>
</TabPager>
```

- **一栏一个 `Tab`**：标题和内容写在一起，增删、换序、按条件显示都只动一处
- **身份是 `value`，不是下标**：事件报 `value`，命令按 `value` 跳。中间某一栏用 `Show` 隐藏时，其余各栏不受影响
- **标签栏由 `TabPager` 画**，在内容上方，不随内容滑动
- **哪一栏是当前栏**由页面记在自己的 signal 里。它是模块顶层的状态，栏内的组件直接读，不用逐层传

## 4. 接口

### 4.1 `TabPager`

| | 名字 | 说明 |
|---|---|---|
| prop | `initialValue` | 起始栏的 `value`，只在挂载时读；不设或对不上就是第一栏 |
| prop | `scrollable` | 缺省 false：各标签等分宽度。true 时标签按文字定宽、标签栏可以横向滚动，用在栏数多或不固定、等分放不下的时候（§5.2） |
| prop | `swipe` | 缺省 true。false 时内容区不响应横滑，只能点标签或发命令切换 |
| 事件 | `onChange{value}` | 换到另一栏并停稳后报一次（§5.3） |
| 命令 | `select{value}` | 带动画切到某一栏；`value` 对不上时不动，按 E5 上报 |
| children | `Tab` | 可以是 `For` / `Show`；别的子节点不渲染，按 E5 上报 |

公共布局 prop 都认。它回答不了固有尺寸（内部是惰性布局），schema 标 `intrinsics: false`。

### 4.2 `Tab`

| | 名字 | 说明 |
|---|---|---|
| prop | `value` | 必填，这一栏的身份；同一个 `TabPager` 里重复时后一个不渲染，按 E5 上报 |
| prop | `text` | 必填，标签上的文字 |
| children | | 这一栏的内容。放在撑满内容区的盒子里、靠左上；要铺满就自己写 `width="fill" height="fill"` |

不接受布局 prop。只在 `TabPager` 的直接 children 里起作用，放在别处不渲染并按 E5 上报。

## 5. 行为约定

### 5.1 当前栏归 Kotlin

当前栏与滑动偏移是 ADR-004 的「连续」类状态，由 Kotlin 侧的 `PagerState` 持有，用 `retain` 保留。JS 给起始值、收事件、发命令，不回写。

不做成受控（`value` prop 加回写）：用户连续快滑时，前一次事件的回写在路上，到达时会把已经滑走的内容拉回去。`TextField` 的文本不受控是同一个理由。

### 5.2 标签栏与内容区的联动

两者在同一个组件里，直接共用 `PagerState`，不过桥。

- 指示条跟手：用 `tabIndicatorLayout` 在测量阶段读 `currentPage` 与 `currentPageOffsetFraction`，在相邻两个标签的位置之间插值
- 标签的选中色取 `targetPage`：点标签跨多栏时它直接是目的栏，中间的栏不会依次亮起
- 点标签调 `animateScrollToPage`

外观沿用 `Tabs`：`PrimaryTabRow`、标签等分宽度、未选中 `onSurfaceVariant`，与设计系统的偏离按 components.md §6 的宿主默认值规则处理。

`scrollable` 时换成 `PrimaryScrollableTabRow`，其余不变（指示条跟手、选中色取目的栏、点标签滚动内容区）：

- 标签按文字定宽，不少于 M3 的最小宽度（90dp）；第一个标签离左边 52dp，这是 M3 给滚动标签栏定的，让用户看出左边没有更多、右边被截断的那个后面还有。这两个值宿主可以改（2026-12-07 加，components.md §6 `TinyUIDefaults.tabPager`）：设计系统的标签从页面边距起排、按文字宽度排开时，两个都设 0——M3 的标签在文字两侧各留 16dp，第一个标签的文字正好落在 16dp 的页面边距上。页面不能改，和等分标签栏没有页面级的排法一样
- 标签栏自己跟着当前栏滚：换到一个在屏幕外的栏（滑动内容区、`select`），它的标签被带进视野
- 标签文字变了（运行中切换语言）、当前栏没变时也跟：M3 的滚动标签栏只在选中序号变化时才看当前标签在不在视野里，所以文字一变就重建这一排，滚动位置留在外面，新的一排从原位置滚到当前标签；宿主运行中改了上面的边距或最小宽度（换主题）同理
- 手指横滑标签栏只滚动标签，不换栏

等分还是滚动由页面按内容定，不由框架按栏数自动切：同一个页面的标签栏在两种排法之间跳，比哪一种都差。

### 5.3 `onChange` 的时机

停稳后才报（`PagerState` 的 `settledPage` 语义）：一次切换只报一次，报了就不会撤回。

没有取 `targetPage`：它在手指拖动中过阈值就变，手指往回拖又变回去，页面会收到一来一回两次事件。代价是事件比手指松开晚一个吸附动画的时间，新一栏的请求也晚这么多（§10）。

挂载时不报，起始栏页面自己知道。

### 5.4 各栏内容何时建

- JS 一侧：所有栏的节点在挂载时建好。`Tab` 的 children 是普通节点，没有新的结构原语
- Kotlin 一侧：只组合屏幕上的那一栏，滑动时才组合相邻栏。与 `LazyColumn`「虚拟化只在组合层」（ADR-003 §3.6）一致

贵的是数据，不是节点。各栏的数据用 `resource({ lazy: true })`，在自己成为当前栏时再取：

```tsx
const [orders, { load }] = resource(() => api.orders(props.status), { lazy: true });
effect(() => { if (tab() === props.status && pageVisible()) load(); });
```

### 5.5 离屏栏的状态

滑走的栏离开组合，节点仍在节点表里。栏内组件用 `retain` 保存的状态（列表滚动位置、输入框的文本）要另外保住：`retain` 的值在离开组合时，所在的存储若不处于保留状态就立即丢弃。

所以 `TabPager` 给每一栏一个保留存储，按 `Tab` 的节点 id 取，做法与宿主给每个槽位一个存储相同（page-hosting.md §3.6）。`Tab` 节点被删掉时放手它的存储。`HorizontalPager` 的 `key` 同样用节点 id，`For` 换序后状态跟着栏走。

### 5.6 栏级可见性

不加新 API。`pageVisible()` 仍是页面级的；某一栏是否正在显示，由页面的 `tab()` 与 `pageVisible()` 组合得出。

### 5.7 嵌套手势

内容区横向滑动，栏内的纵向列表不冲突。栏内有横向手势的内容（横滑列表、地图）时设 `swipe={false}`，M3 规范也不建议在这种内容上开滑动切换。

## 6. 没选的写法

| 写法 | 为什么不选 |
|---|---|
| `Pager` 的 children 是各栏内容，再放一个 `Tabs` 子节点当标签栏，按顺序对应 | 一栏的标题、内容、是否当前栏分在三处，靠下标对齐。按条件隐藏一栏时后面的下标全变；栏来自数据时要写两个 `For` |
| `Tabs` 与 `Pager` 各自独立，页面用 signal 把两边接起来 | 不需要新机制，但指示条不跟手，每个页面要重复写接线，点标签跨多栏时中间的栏会闪过 |
| `Tabs` 与 `Pager` 各自独立，用 ref 联动（`<Tabs pager={ref}>`） | 标签栏位置自由，但现在没有「prop 的值是另一个节点」这种类型，要为它扩协议 |
| 扩展现有 `Tabs`，让它既收 `Option` 也收带内容的 `Tab` | 一个组件两种子节点、两套选中规则（一个受控，一个不受控） |
| 栏内容第一次滑到才建 | 要新增结构原语和一条 Kotlin 到 JS 的通知，滑动途中会露出还没建好的空栏；省下的只是几棵空列表的节点 |

标题与内容写在一起是声明式框架的主流：ArkUI 的 `TabContent().tabBar()`、Vant 的 `<van-tab title>`、Ant Design Mobile 的 `Tabs.Tab`、SwiftUI 的 `Tab("标题") { }`。分两处写的 Flutter（`TabBar` 与 `TabBarView`）和 View 体系靠运行时断言或 Mediator 保证数量一致。

接受的代价：标签栏固定在内容上方，栏与内容之间插不了别的东西，要放只能放进每一栏的内容里。

## 7. 与 `Tabs` 的分工

| | `Tabs` | `TabPager` |
|---|---|---|
| 是什么 | 一排标签，一个选择器 | 标签加可滑动的内容区 |
| 子节点 | `Option` | `Tab`，带内容 |
| 选中归谁 | 页面：`value` 加 `onSelect`，页面写回 | Kotlin：`initialValue`、`onChange`、命令 |
| 用在哪 | 切换同一块内容的形态，如登录页的「手机号 / 邮箱」 | 几栏并列的内容，各自保留状态，可以滑动切换 |

事件名不同是因为含义不同：`onSelect` 是「用户点了，请页面写回」，`onChange` 是「已经换过去了，通知一声」，后者与 `TextField` 的 `onChange` 同一种关系。

## 8. 以后的纯 `Pager`

没有标签的翻页（引导页、图片浏览、banner）不并进 `TabPager`，到有页面需要时另开 `Pager` 组件，`Pager` 这个名字为它留着。两类场景翻页机制相同，要配的东西不同：

| | `TabPager` | `Pager` |
|---|---|---|
| 每一页的身份 | 有名字，用 `value` | 只有位置，用下标 |
| 每一页带的信息 | 标题 | 没有，所以页不用套，每个子节点就是一页 |
| 指示器 | 标签栏，可点 | `indicator="dots"` 或不要 |
| 事件与命令 | `onChange{value}`、`select{value}` | `onChange{index}`、`scrollTo{index}` |

预期的样子：

```tsx
<Pager width="fill" height={180} indicator="dots" onChange={(e) => setIndex(e.index)}>
    <For each={banners()} key={(b) => b.id}>
        {(b) => <Image src={b().image} />}
    </For>
</Pager>
```

到时候把翻页、每页的保留存储、事件这部分抽成两者共用的内部实现；这一版不提前抽。M3 没有圆点指示器的规范，它的外观届时走宿主默认值。自动播放加循环的轮播是第三件事（`HorizontalPager` 本身不支持循环，M3 另有 Carousel 组件），不在这里定。

## 9. 这一版不做

- 头部折叠、标签吸顶的嵌套滚动。foundation 的示例里有 Pager 配 `NestedScrollConnection` 收起顶栏的写法，可行；将来做成 `TabPager` 的能力
- 次级标签栏、图标或角标标签
- 纵向翻页

## 10. 验证情况

已验证：

- 离屏栏的状态：切到隔一栏之外（原栏离开组合）再切回，列表滚动位置还在（`TabPagerTest`；Android 模拟器上 sample 的 `tabs` 页同样）
- 滑动、点标签、`select` 命令三种切换各报一次 `onChange`；点标签跨多栏时不报中间的栏
- 增删栏：在当前栏之前加一栏不报 `onChange`、当前栏不变；删掉当前栏后落到相邻栏并报一次；同一次 flush 里加栏并 `select` 它能到达
- 指示条跟手：Android 模拟器上慢速横拖，指示条停在两个标签之间，位置与内容区的偏移一致
- `scrollable`：八栏时标签不再等分、末尾的在屏幕外；`select` 到末栏、连续滑动内容区后，当前栏的标签都在视野内并点亮；横滑标签栏不换栏、不报 `onChange`；当前栏之前的标签文字变长后，当前标签仍在视野内

增删栏时页码与栏的对应有一个时间差：页码要到 Pager 下一次布局才跟上。`onChange` 因此按 Pager 布局时用的 key（`Tab` 的节点 id）找当前栏，不拿页码去查；标签栏的选中与指示条同样按这个 key 在新的栏里找位置，补上页码落后的那一帧（逐帧测试：在当前栏之前加一栏，每一帧选中的都是原来那一栏）；点标签和 `select` 滚向的是栏而不是页码，停下后不在那一栏就再滚过去（测试：滚动途中在当前栏与目的栏之间加一栏，仍停在目的栏，`onChange` 只报一次）；Pager 向组件要某一页时该页已不在，就给它一个空页。

还没验证：

1. `onChange` 的延迟：新一栏的请求要等吸附动画结束才发，体感是否可接受。不行就改成手指松开时报目的栏
2. iOS 真机或模拟器上的手感：内容区套纵向 `LazyColumn` 的手势判定、跟手指示条。iOS 上目前只跑了组件测试

## 11. 参考

- [Pager in Compose](https://developer.android.com/develop/ui/compose/layouts/pager)
- [Tabs](https://developer.android.com/develop/ui/compose/components/tabs)
- [PrimaryTabRow](https://developer.android.com/reference/kotlin/androidx/compose/material3/PrimaryTabRow.composable)
- 源码：material3 `TabRow.kt`（`TabIndicatorScope`）、foundation `pager/PagerState.kt`、runtime-retain `Retain.kt`
