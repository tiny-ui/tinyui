# 页面按可用宽度安排布局：讨论稿

- 状态：**讨论中，未定**（2026-12-30 起）。本文只记讨论过的思路、业界调研和评估，不改变任何行为，也不含倾向；现状以 [components.md](./components.md) 为准
- 来源：[#177](https://github.com/tiny-ui/tinyui/issues/177)
- 评估的依据是读代码和已有的 bench，各个思路都没有实现，也没有实测

## 1. 起因

组件的宽度只能写固定 dp、`fill`、`wrap`，或按 `weight` 分。页面读不到窗口或容器的宽度；`scroll` 开着的 `Row` / `Column` 主轴无界，`weight` 在那里被忽略（components.md §2）。

场景：首页的一排快捷入口，4 个以内均分；超过 4 个时横向滚动，不管屏幕多宽，一屏都正好露出 4 个半。均分用 `weight` 能做到，露出 4 个半做不到。目前由宿主量出宽度传给页面，没传到之前先用一个固定值。

这里有两类需求，下面的思路各管一部分：

- **尺寸**：某个节点的宽度跟容器成比例
- **结构**：页面按宽度画不同的东西，例如宽屏改成双栏

## 2. 讨论过的思路

这些思路可以组合，不是四选一。

| | 尺寸 | 结构 | 首帧就对 | 之后宽度变化 | 过桥 |
|---|---|---|---|---|---|
| A. `Row` 加「一屏露几个」的 prop | 只管这一类 | 否 | 是 | 同一帧 | 不增加 |
| B. `width` / `height` 支持份数 | 是 | 否 | 是 | 同一帧 | 不增加 |
| C. 页面级 `viewport()` | 能算，要自己扣内边距与间距 | 是 | 是（挂载要等首次布局） | 晚一两帧 | 每次变化一次 |
| D. 读任意容器的宽度 | 同上 | 是 | 晚一帧，或让 UI 线程等 JS | 同左 | 每次变化一次 |

### 2.1 A：`Row` 加「一屏露几个」的 prop

```tsx
<Row scroll itemsPerView={4.5} gap={12} width="fill">…</Row>
```

子节点数不到这个数就均分，超过就按这个数露出。计算全在 Kotlin 的布局里。

### 2.2 B：`width` / `height` 支持份数 `"a/b"`

```tsx
<Entry width={`1/${Math.min(entries().length, 4.5)}`} />
```

把容器分成 b 份、占 a 份，并扣掉 `gap`：

```
一份 = (容器 − gap × (ceil(b) − 1)) / b
尺寸 = 一份 × a + gap × (a − 1)
```

`weight` 分的是剩余空间，份数分的是整个容器，所以主轴滚动时也有效。`1/3` 配 `2/3` 能铺满一行。

### 2.3 C：页面级 `viewport()`

```tsx
const wide = memo(() => viewport().width >= 600);
<Show when={wide()} fallback={<OnePane />}><TwoPane /></Show>
```

给的是 `TinyUIPage` 拿到的最大宽度约束，不是屏幕宽度，也不是内容撑出的宽度，宿主只嵌一小块时也对。弹层里拿到的仍是页面的宽度，不是弹层的。

高度要不要给是单独的问题：它可能随键盘动画逐帧变化，会频繁过桥。

### 2.4 D：读任意容器的宽度

即 Flutter `LayoutBuilder`、Compose `BoxWithConstraints` 那种能力。JS 在独立线程，K 入口不等待（[ADR-002](./adr-002-bridge-communication.md)），所以只有两种做法：量完发给 JS，晚一帧再改；或让 UI 线程等 JS，与 ADR-002 冲突。

## 3. 业界怎么做

2026-12-30 查，依据是官方文档或源码，链接在 §3.4。只写查到的，没写的不代表没有。

### 3.1 按比例定尺寸

| | 做法 |
|---|---|
| CSS | 容器查询单位，`cqw` 是查询容器宽度的 1%；没有合适的容器时退回小视口单位 |
| SwiftUI | `containerRelativeFrame(_:count:span:spacing:)`，公式扣间距；`count` / `span` 是整数，另有传闭包自己算的版本。「容器」指窗口、`ScrollView`、`NavigationStack` 等，不是任意父视图，并扣掉安全区 |
| Compose | 惰性列表的 `fillParentMaxWidth(fraction)`：列表把可视尺寸写进 state，子项测量时读；不扣间距 |
| Lynx | `rpx`（屏幕宽度定为 750rpx）与 `vw`（视口宽度的 1%） |
| DivKit（JSON 下发 UI） | `pager` 的 `layout_mode` 三选一：页宽占百分比、相邻页露出固定宽度、按内容 |
| Epoxy `Carousel` | `setNumViewsToShowOnScreen(float)`，支持小数 |
| Swiper | `slidesPerView`，支持小数 |

小数个数的间距各家扣法不同。容器 360、间距 12、一屏 4.5 个时：

| 扣几个间距 | 谁这样做 | 每项宽 | 第 5 个露出 |
|---|---|---:|---:|
| `n − 1` = 3.5 | Swiper | 70.7 | 约 41% |
| `n` = 4.5 | Epoxy | 68.0 | 约 59% |
| `ceil(n) − 1` = 4 | §2.2 的公式 | 69.3 | 50% |

n 为整数时，第一种和第三种相同，也与 SwiftUI 的公式一致。

### 3.2 读宽度、切换结构

| | 做法 |
|---|---|
| CSS | 容器查询 |
| Flutter | `MediaQuery.sizeOf` 给整个窗口的尺寸，`LayoutBuilder` 给所在位置的父约束 |
| Compose | `BoxWithConstraints` 按约束组合不同内容；官方文档写明代价是组合推迟到布局阶段，布局时要做更多工作 |
| React Native | `onLayout` 里更新状态可能晚于上一次渲染的绘制，用户会看到中间状态或跳动；新架构改为在 `useLayoutEffect` 里测量，同一帧生效 |
| Lynx | 生命周期 hook 都在后台线程异步执行，不支持 `useLayoutEffect`；用 `bindlayoutchange`，要同步则用主线程脚本版本 `main-thread:bindlayoutchange` |
| Redwood（Kotlin） | 宿主下发 `UiConfiguration.viewportSize`：渲染所在区域的尺寸，可能是整屏，也可能是原生页里的一小块；`null` 表示还没有量到 |

### 3.3 与本框架相关的几点

- 同时覆盖两类需求的（CSS、Compose）用的是两套机制，没有用一套兼顾
- React Native 与 Lynx 都遇到「量完再回到 JS 会晚」，解法都是让这段逻辑能在布局所在的线程同步执行；本框架的 JS 没有这条路
- Redwood 的 `viewportSize` 与思路 C 最像，差别是它把「还没量到」交给页面处理，C 是等量到再挂载

### 3.4 出处

- CSS：[MDN 容器查询](https://developer.mozilla.org/en-US/docs/Web/CSS/CSS_containment/Container_queries)
- SwiftUI：[containerRelativeFrame(_:count:span:spacing:alignment:)](https://developer.apple.com/documentation/swiftui/view/containerrelativeframe(_:count:span:spacing:alignment:))
- Compose：[LazyItemScopeImpl.kt](https://github.com/androidx/androidx/blob/androidx-main/compose/foundation/foundation/src/commonMain/kotlin/androidx/compose/foundation/lazy/LazyItemScopeImpl.kt)、[支持不同显示尺寸](https://developer.android.com/develop/adaptive-apps/guides/support-different-display-sizes)
- Flutter：[自适应布局的一般做法](https://docs.flutter.dev/ui/adaptive-responsive/general)
- React Native：[新架构](https://reactnative.dev/architecture/landing-page)、[布局测量](https://reactnative.dev/docs/the-new-architecture/layout-measurements)
- Lynx：[长度单位](https://lynxjs.org/api/css/data-type/length)、[生命周期](https://lynxjs.org/react/lifecycle)
- Redwood：[UiConfiguration.kt](https://github.com/cashapp/redwood/blob/trunk/redwood-runtime/src/commonMain/kotlin/app/cash/redwood/ui/UiConfiguration.kt)
- DivKit：[div-pager-layout-mode.json](https://github.com/divkit/divkit/blob/main/schema/div-pager-layout-mode.json)
- Epoxy：[Carousel.java](https://github.com/airbnb/epoxy/blob/master/epoxy-adapter/src/main/java/com/airbnb/epoxy/Carousel.java)
- Swiper：[updateSlides.mjs（v11.2.0）](https://github.com/nolimits4web/swiper/blob/v11.2.0/src/core/update/updateSlides.mjs)

## 4. 实现复杂度与性能

只细评了 B 和 C。A 与 B 的主轴部分做法相同，范围更小。

| | B：份数 | C：`viewport()` |
|---|---|---|
| 代码量（含测试、文档，粗估） | 300–400 行 | 200–300 行 |
| 主要改动 | CLI 的 `size` 类型、`SizeValue`、`Row` / `Column` 布局 | 页面启动时序、桥、`tinyui-native` |
| 不用它的页面 | 基本没有影响 | 挂载前多等一次布局 |
| 出错的后果 | 某个组件尺寸不对 | 页面空白，或误触发热下发回滚 |

### 4.1 B：份数

性能：

- **过桥**：不增加往返，prop 从数字变成短字符串。`bindProp` 跳过没变的值，入口从 5 个变 8 个时份数仍是 `1/4.5`，已有的项不发 patch
- **布局**：容器多一个 layout modifier，用份数的子节点各多一个；仍是一次测量，没有子组合
- **容器变宽**：只重新测量，不重组，不经过 JS

要处理的：

- **主轴与交叉轴算法不同**：主轴用容器总宽并扣 `gap`，要在滚动的 modifier 之外取到；交叉轴与 `Box` 里直接用父约束。现在宽度统一在 `NodeRenderer` 里算，它不知道自己在哪个轴上，处理不好会缩两次
- **`AnimatedShow`**：宽度要加在内容上，加在外层动画容器上会让横向收起失效
- **`align="stretch"`**：它先做 intrinsic 测量，那时容器宽度要已有值或有退路
- **取整**：向下取整，否则均分时可能多出 1px 变得可以滚动
- **容器无界**：没有可分的宽度，要定退路并上报

### 4.2 C：`viewport()`

性能：

- **首屏**：约束在首帧布局时就有，预计最多等这一帧剩下的时间
- **宽度连续变化**：小事务过桥加解析实测约 1 µs；两次线程切换没测过，ADR-004 §1 按百微秒量级预留。每帧一次时约占 16.7 ms 的 1%
- **没跨断点**：`memo` 的值不变，不发 patch，不重组
- **跨断点**：重建切换的那部分，与内容多少成正比。参考值：挂载 1000 行，JS 侧约 11 ms，过桥加解析约 4.4 ms（[bench](../bench/results/2026-09-16-quickjs-kmp.md)，release 二进制，不是手机上的数）

要处理的：

- **等待不能算进挂载的 5 秒超时**：超时报 `E6`，`UpdatesPage` 遇到 `E6` 会回滚并拉黑热下发的包（[updates.md](./updates.md) §4.5）。宿主晚一点布局，就可能误伤一个正常的包
- **一直没有布局**：宿主把页面放在不测量的容器里时，现在能挂载，改后会一直等
- **宽度无界**：要定给页面什么值
- **过期值**：`i18n.timeZone` 那条路径每次变化都排队，连续变化要像 `storeChanged` 那样丢弃过期值
- **测试**：`PageHostTest` 等直接调用 `start()`，没有布局，等待要放在 `TinyUIPage` 这一侧
- **页面预载**（roadmap D 组）：在布局之前挂载，与「等首次布局」冲突，要由宿主先给宽度

## 5. 待讨论

1. 两类需求要不要都做，用哪些思路组合
2. 半个入口在屏幕边缘切断，还是在页面边距处切断。`Row` 的 `padding` 在滚动区域之外，现在只能是后者；要滑到屏幕边缘，需要另加滚动内容的内边距，比例按扣掉它之后的宽度算
3. 小数个数的间距怎么扣（§3.1）
4. `viewport()` 要不要给高度，拿不到宽度时怎么办
