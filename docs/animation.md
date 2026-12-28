# 动画

- 状态：已定并实现（2026-12-28）。prop 清单在 [components.md](./components.md) §2、§3，本文讲分类、约定与取舍
- 来源：[ADR-004](./adr-004-events-and-input-ownership.md)（逐帧状态留 Kotlin）、[ADR-003](./adr-003-kotlin-node-tree-and-registry.md)（节点即重组单元）、[components.md](./components.md) §6（主题的具体值不过桥）
- 读者：要给组件加动画的人，和要在页面里用动画的人

## 1. 要解决什么

第一个需要的业务页面触发：金额由旧值变成新值时，变了的数位上下滚动，旁边的差额标签过一会儿淡出。

现在框架里的动画只有 `animateSize` 和几个组件自带的（`BottomSheet`、`Popover`、`TabPager`），都是逐个加的，没有统一的规则。再加两个之前先把规则定下来：以后每来一种动画，知道该加在哪、长什么样。

## 2. 分类

先看一件事：**变化前后，节点还在不在**。

- **节点还在，只是 prop 变了**：Kotlin 手里同时有旧值和新值，自己就能过渡。写法是节点上的一个 prop
- **节点增删**：`Show`、`Keyed`、`For` 去掉一个节点时发 `["r", id]`，Kotlin 立即删掉整棵子树，没有东西可以播退场。必须有人让旧的一份先留着，所以写法是一个容器组件

| 变化 | 写法 | 内部用的 Compose API | 状态 |
|---|---|---|---|
| 尺寸 | `animateSize` | `animateContentSize` | 已有 |
| 透明度 | `animateOpacity` | `animateFloatAsState` | **这次加** |
| 颜色、位移、旋转等其他数值 prop | 各自的 `animateXxx` | `animate*AsState` | 等第一个需要的页面 |
| 节点自己显示的内容：`Text` 的文字 | `contentTransition` | `AnimatedContent` | **这次加** |
| 同上：`Icon` 的图标等 | `contentTransition` | `AnimatedContent` | 等第一个需要的页面 |
| 一块内容出现、消失 | 容器组件 | `AnimatedVisibility` | 等第一个需要的页面 |
| 一块内容换成另一块 | 容器组件 | `AnimatedContent` | 等第一个需要的页面 |
| 列表行增删、换位 | `LazyColumn` 的 prop | `Modifier.animateItem` | 等第一个需要的页面 |
| 跟手、多段编排 | 专门的 Kotlin 组件 | `Animatable` | 先例 `IndexBar` |

`Text` 为什么是 prop 而 Compose 要套一层 `AnimatedContent`：在 Compose 里新旧文字是两段组合，要有一个容器让旧的那段多留一会儿。TinyUI 里改文字是同一个节点的 prop 变了，这个容器可以放在 `Text` 的实现里，页面不用写。`animateSize` 与 `animateContentSize()` 也是这个关系。

## 3. 约定

1. **页面只说变成什么、用哪种过渡，不给每一帧的值。** 每帧过桥是 ADR-004 排除的；用定时器一点点改 `opacity` 也属于这一类，不要这样写
2. **不设时长和曲线。** 它们取自宿主 `MaterialTheme.motionScheme`（M3 的动效档位，缺省 `standard`），与颜色、字体同一条规则：主题的具体值不过桥，宿主换一套动效时页面不用改。哪种动画用哪一档由框架定：位置、尺寸用 `slowSpatialSpec`，透明度用 `slowEffectsSpec`，`animateSize` 和 `Popover` 的淡入淡出也是这样。M3 组件自带的动画（`BottomSheet` 等）由 M3 自己定
3. **业务节奏归页面。** 停留多久、先滚后淡，由页面用定时器改 prop。框架不提供延迟、序列，也不回报动画播完：页面的定时器不要去对齐动画的时长
4. **缺省不动。** 不写动画 prop 就是直接变。节点第一次出现不播，`LazyColumn` 的行滚出去再滚回来也不播
5. **中途又变了就转向新值**，不排队
6. **尊重系统设置。** Android 关掉动画、iOS 打开「减弱动态效果」时直接到终值。Compose 在两端都已处理（`MotionDurationScale`），组件不用自己判断，前提是动画都走 Compose 的动画 API
7. **读屏只读新值**，不读正在退场的旧内容

## 4. 这次加的两个 prop

### 4.1 `Text` 的 `contentTransition`

```tsx
<Text text={count()} contentTransition={up() ? "rollUp" : "rollDown"} />
```

| 值 | 效果 |
|---|---|
| 不设 | 直接换成新文字 |
| `rollUp` | 新文字从下方滑入，旧文字向上滑出，同时淡入淡出 |
| `rollDown` | 方向相反 |

- `text` 变化时才播，按那一刻的 `contentTransition` 决定方向；同一批更新里先后改两个 prop 没有区别（一条消息原子生效，[patch-protocol.md](./patch-protocol.md) §5）。只改 `contentTransition` 不播
- 要一直写着，与 `animateOpacity` 相同（§4.2）：和 `text` 在同一批更新里才设上，那一次直接换成新文字，下一次才播
- 只看字符：文字没变，`markup` 链接的颜色随宿主主题变了，直接显示新颜色
- 对**整段文字**生效，滑出的部分按节点自己的边界裁掉
- 新旧文字宽度不同时，节点宽度跟着过渡
- `color`、`style` 等作用于新旧两份文字；它们自己变化时没有过渡
- 位移用 `slowSpatialSpec`，淡入淡出用 `slowEffectsSpec`

方向由页面给，框架不从文字里判断涨跌：`"1,234.50"` 与 `"1.234,50"` 哪个是小数点要看地区，而页面手里本来就有数值。SwiftUI 的 `.numericText(countsDown:)` 也是由调用方给方向。

### 4.2 `animateOpacity`

```tsx
<Text text={delta()} opacity={shown() ? 1 : 0} animateOpacity />
```

公共布局 prop，与 `animateSize` 同类：`opacity` 变化时渐变到新值，用 `slowEffectsSpec`。

要一直写着，不要和 `opacity` 在同一批更新里才打开，那一次会直接跳过去。

动画的状态由节点持有（`NodeRenderer.Render`），不在组件调用的 `modifier()` 里：组件在不同分支里各调一次 `modifier()` 也不会打断渐变，宿主注册的组件同样如此。

`opacity` 的语义不变：到 0 之后仍然占位、仍然能点；读屏会跳过它，这是 Compose 对全透明节点的处理，两端相同。能点而读屏找不到的东西不要留在页面上：淡出后不该再点的，同时去掉 `onClick`。要让它让出位置，那是「出现、消失」，等 §2 的容器组件；在那之前用 `Show` 直接去掉。

## 5. 例子：只滚变了的数位

框架只管一段文字怎么滚，「只滚变了的几位、涨绿跌红」由页面拼出来：一个字符一个 `Text`，没变的字符文字没变，自然不动。

```tsx
/** 一段数字，变了的数位滚动。changed 从右往左数，个位是 1。 */
function RollingNumber(props: { text: string; up: boolean; changed: Set<number>; tint: string }) {
    const place = (i: number) => props.text.length - i;
    return (
        <Row label={props.text}>
            <For each={[...props.text]} key={(_, i) => place(i)}>
                {(char, i) => (
                    <Text
                        text={char()}
                        style="headlineSmall"
                        tabularNums
                        contentTransition={props.up ? "rollUp" : "rollDown"}
                        color={props.changed.has(place(i())) ? props.tint : "onSurface"}
                    />
                )}
            </For>
        </Row>
    );
}
```

- **key 从右往左数**：`999.99` 变成 `1,000.10` 时个位仍然对着个位
- 停留一段时间后恢复常规颜色：页面用定时器清空 `changed`
- 位数变多时，新出现的字符是新节点，直接出现，不滚
- **`tabularNums` 让数字等宽**：不设的话，`1` 比较窄的字体里，一位数字变了，后面的字符会左右移动
- **`label` 让读屏念整个数**，不设会一个字符一个字符地念

没有把它做成框架组件：哪些位算变了、用什么颜色、颜色留多久都是业务规则，放在页面里能随热下发改。第二个页面也要时再考虑收进来。

## 6. 以后加容器组件时

现在不做，先记下约束，免得到时走偏：

- **`Show`、`Keyed` 不加动画参数**。它们现在的语义是条件一变旧内容立即拆掉，effect 和定时器同时停；加了动画，拆的时机就要看参数
- 旧内容留到什么时候拆，照 `BottomSheet`：children 是函数，收到当时的值；退场期间保留，不会读到已经置空的数据
- 与 `BottomSheet` 不同的一点要另外定：出现、消失的一块占布局，退场播完必须真的移除，这需要 Kotlin 告诉 JS 播完了

## 7. 没选的写法

| 写法 | 为什么不选 |
|---|---|
| CSS 式的 `transition: opacity 200ms ease` | 要过桥一门小语言，时长散落在各页面，与「主题值不过桥」冲突。React Native Reanimated 4 走的是这条路，它的样式本来就是 CSS 写法 |
| 叫 `transition` | 与 CSS 的 `transition` 重名而意思不同，也容易和以后容器组件的进场、退场混在一起；SwiftUI 同样把这两件事分成 `contentTransition` 与 `transition` |
| 一个 `animate` 开关管所有 prop | 只想让透明度渐变时，背景色也跟着变慢；以后框架给更多 prop 加动画，老页面的表现会悄悄改变 |
| 开放 `duration`、`easing` | 约定 2。真有一档不合适时，加 `fast` / `slow` 这样的档位名，不加毫秒数 |
| 单独的 `RollingText` 组件 | `Text` 的字体、颜色、对齐、行数要再声明一遍，同一件事两种写法 |
| `Text` 加「只给变了的字符染色」的 prop | 只为一份设计稿存在；§5 用现有的 prop 就能拼出来 |
| 页面直接用 `AnimatedContent` 容器来换文字 | 每换一次文字重建一次节点，还要解决旧内容何时拆；改 prop 一条 op 就够 |

## 8. 待定、待验证

- **逐字符拼出来的字距**：一个字符一个 `Text` 没有字符间的字距调整，和整段文字切换时可能差一点。iOS 系统字体加 `tabularNums` 后量过，`1,234.50` 两种写法一样宽；宿主自带的字体没有量过
- iOS 开「减弱动态效果」时直接到终值：Compose 源码如此，没有上机看过

**滚动的快慢已定**：跟主题档位，不改成固定时长。M3 `standard` 的 `slowSpatialSpec` 约 0.3 秒走完 99%，触发这次需求的设计稿要的是 0.52 秒，会快一些；宿主想要更慢，换自己的 `motionScheme`。

已验证（`TextTransitionTest`，iOS 模拟器）：不设时直接换；设了逐帧滚动、停在原位；第一次出现不播；只改 `contentTransition` 不播；和文字一起才设上的那一次不播；中途再变停在最新值；滚到一半反向时按新方向退场；链接颜色变化不播；播放期间读屏只有新文字；播放期间改颜色生效；`align="end"` 在固定宽度里靠右；`animateOpacity` 逐帧渐变，中途设置或清除 `contentTransition` 不打断。Android 模拟器上把动画时长缩放设为 0，两者都直接到终值。

上机看过（Android 模拟器，示例 App 里的临时页面）：`rollUp`、`rollDown` 方向正确，§5 的写法只滚变了的数位；一行与多行互换、`maxLines={2}` 时宽高跟着过渡，停下后换行和省略号正常；`opacity` 到 0 后 TalkBack 的焦点跳过这个节点，触摸仍然点得到。iOS 上读屏跳过全透明节点是看 Compose 源码得出的，没有用 VoiceOver 试过。

## 9. 参考

- [Choose an animation API](https://developer.android.com/develop/ui/compose/animation/choose-api)：Compose 官方的选型图，§2 的分类与它对应
- [Animation modifiers and composables](https://developer.android.com/develop/ui/compose/animation/composables-modifiers)：`AnimatedContent` 的计数器示例，`rollUp` / `rollDown` 就是它
- [SwiftUI `contentTransition`](https://developer.apple.com/documentation/swiftui/view/contenttransition(_:))：同样把「内容变了怎么过渡」写成 `Text` 上的一个修饰
- [Reanimated CSS transitions](https://docs.swmansion.com/react-native-reanimated/docs/category/css-transitions)、[Entering/Exiting](https://docs.swmansion.com/react-native-reanimated/docs/layout-animations/entering-exiting-animations)：也分「prop 变化」与「节点增删」两套
- 源码：material3 `MotionScheme.kt`、`tokens/StandardMotionTokens.kt`；animation `AnimatedContent.kt`；ui `MotionDurationScale.kt`
