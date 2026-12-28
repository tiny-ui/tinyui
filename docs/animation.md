# 动画

- 状态：已定并实现（2026-12-28，同日加 §6 `AnimatedShow`）。prop 清单在 [components.md](./components.md) §2、§3，本文讲分类、约定与取舍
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
| 一块内容出现、消失 | 容器组件 `AnimatedShow` | `AnimatedVisibility` | 已有（§6） |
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

`opacity` 的语义不变：到 0 之后仍然占位、仍然能点；读屏会跳过它，这是 Compose 对全透明节点的处理，两端相同。能点而读屏找不到的东西不要留在页面上：淡出后不该再点的，同时去掉 `onClick`。要让它让出位置，那是「出现、消失」，用 §6 的 `AnimatedShow`。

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

## 6. 出现、消失：`AnimatedShow`

### 6.1 写法

```tsx
// 金额刚才变了多少；null 就是没有要显示的
const [change, setChange] = signal<{ text: string; up: boolean } | null>(null);

<AnimatedShow when={change()}>
    {(c) => <Text text={c().text} color={c().up ? "primary" : "error"} />}
</AnimatedShow>
```

`setChange({ text: "+1.27", up: true })` 时标签出现，`setChange(null)` 时标签消失。`c()` 是 `change()` 最后一个真值，标签淡出时它还是 `+1.27`。

`when` 为真时内容淡入并展开，为假时淡出并收起，播完后内容真的拆掉、不再占位。没有别的 prop：没有动画种类，没有时长，没有「播完了」的回调（约定 2、3）。

`when` 和 children 的写法与 `Show` 相同，所以要加动画时一般把 `Show` 换成 `AnimatedShow` 就行，注意 §6.2 末尾那条和 §6.4 的限制。`Show`、`Keyed` 本身不加动画参数：它们的语义是条件一变旧内容立即拆掉，effect 和定时器同时停；加了动画，拆的时机就要看参数。

### 6.2 行为

| 情况 | 行为 |
|---|---|
| 页面刚打开时 `when` 就为真 | 直接显示，不播（约定 4）。`LazyColumn` 的行滚出去再滚回来也不播 |
| 为真期间值变了 | 内容不重建，`c()` 跟着变，与 `Show` 相同 |
| 退场期间 | 内容还在，`c()` 停在最后一个真值；effect 和定时器继续跑，播完才停 |
| 退场中途又变为真 | 从当前位置转回来（约定 5），内容不重建，里面的状态还在，`c()` 换成新值 |
| 退场播完后再变为真 | 内容重新建，状态从头开始 |
| 正在退场的内容 | 读屏读不到（约定 7），也点不到，免得正在消失的按钮被点第二次 |
| 系统关掉了动画 | 直接出现、直接拆掉 |

**内容里要读参数 `c()`，不要读外面的 `change()`。** 这是和 `Show` 唯一不同、需要页面注意的地方：退场时内容还活着，而 `change()` 已经是空的，`change()!.text` 会抛错。`BottomSheet` 有同样的要求。

### 6.3 动画

按父容器定方向，与 Compose 的缺省相同，页面不选：

| 父容器 | 进场 | 退场 |
|---|---|---|
| `Column` | 淡入 + 纵向展开 | 淡出 + 纵向收起 |
| `Row` | 淡入 + 横向展开 | 淡出 + 横向收起 |
| 其他 | 淡入 + 两个方向展开 | 淡出 + 两个方向收起 |

尺寸用 `slowSpatialSpec`，透明度用 `slowEffectsSpec`（约定 2）。

### 6.4 布局

目标是页面感觉不到多了一层节点：

- **`gap` 跟着内容一起展开、收起。** Compose 的 `spacedBy` 在这里有个老问题：内容收没了，它两边的间距还在，拆掉的那一刻下面的东西跳一下。我们的 `gap` 是自己画的（`SpacedChildren`），可以按内容露出的比例缩放：每段间距乘以后面那个子节点露出的比例，再乘以它前面露出最多的那个子节点的比例。内容在开头、中间、结尾，沿排列方向都不跳
- **内容的 `weight` 照常生效**，父容器对齐设成 `stretch` 时也照常拉伸：`Row` / `Column` 越过 `AnimatedShow` 去读里面那个节点。`AnimatedShow` 自己不接受布局 prop，要设就设在内容上，和 `Show` 一样只有一处能写

这几种情况做不到平滑，内容出现或拆掉时会跳一下：

- **内容是 `Row` 里最高的，或 `Column` 里最宽的**。`Row` 里只横向收起，高度一直保持到拆掉，容器的高度那一刻才变小；`Column` 的宽度同理。Compose 的缺省也是这样。要避开就给容器设固定的高度（宽度），或者把它放到 `Column` 里纵向收起
- 内容设了 `weight`：它的尺寸由父容器分配，收不起来，只有淡入淡出
- 父容器是 `justify="spaceBetween"`，而消失的是第一个或最后一个

父组件要认子节点类型的地方不能用，仍然用 `Show`：`Select` / `Menu` / `Tabs` / `IndexBar` 的 `Option`、`TabPager` 的 `Tab`、`LazyColumn` 的 `SectionHeader` 与 `IndexBar`。它们只看直接子节点，隔着 `AnimatedShow` 认不出来；`Show` 不是节点，所以没有这个问题。

`AnimatedShow` 不能直接当 `LazyColumn` 的行：收没了的行仍然是一行，两边的间距也在。行的增删归 `LazyColumn` 自己的 prop（§2，还没做）；用在行的里面没有问题。直接放在 `LazyColumn` 下时按 E5 上报，内容照常显示。

### 6.5 实现

`AnimatedShow` 与 `BottomSheet`、`PullToRefresh` 同类：`tinyui-core` 里的一个组件，包着一个同名节点。桥协议不变，每次出现、消失各多一两条消息，动画的每一帧都在 Kotlin。

1. `when` 变为真：JS 建内容、插进节点，节点的 `visible` 设为 true。退场中途变回来时内容还在，只改 `visible`
2. `when` 变为假：JS 只把 `visible` 设为 false，内容留着
3. Kotlin 播完退场，发事件 `onHidden`
4. JS 收到后，**`when` 仍为假才拆内容**；这时又变为真了就忽略这条事件

`onHidden` 按状态发，不按「动画刚结束」这个时刻发：只要 `visible` 为 false、没有动画在播、内容还在，就发。这样两种情况不会漏拆：为真又立刻变假，还没来得及画第一帧；退场时页面切到了后台标签，不在组合里，回来时补发。

有一种极少见的情况不处理：`onHidden` 在路上时，`when` 变为真又变为假，JS 会拿旧事件拆掉内容，第二次退场被截短。最后的状态是对的，只是少播半秒不到的动画，不值得为它给事件加编号。

节点组件用 `AnimatedVisibility` 和 `MutableTransitionState`，初始值取第一次组合时的 `visible`，所以刚打开和滚回来都不播。在 `Row` / `Column` 里，这份状态由容器建、交给子节点用，间距和内容因此是同一段动画。

### 6.6 没做的

| 不做 | 原因 |
|---|---|
| `fallback` | 一块换成另一块是另一种动画（`AnimatedContent`），等第一个需要的页面 |
| 选动画种类（滑入、缩放）、只淡入淡出不收起 | 等第一个需要的页面。只要淡出、不让出位置，用 `opacity` + `animateOpacity` |
| 列表行的增删 | `LazyColumn` 的 prop，见 §2 |

### 6.7 已验证

`AnimatedShowTest`（iOS 模拟器）：内容在开头、中间、结尾，以及两个连着、全是 `AnimatedShow` 时，容器沿排列方向的尺寸逐帧变化，拆掉前后一样大；刚打开时不播；退场中途反向从原位转回；为真又立刻变假、退场时离开组合再回来、系统关掉动画，都会报 `onHidden`；退场期间点不到、读屏读不到；叠在 `Box` 里时不挡后面的点击；内容的 `weight`、`stretch` 照常生效；看不见之后几帧内就拆。

上机看过（Android 模拟器，示例 App 里的临时页面）：`Column` 和 `Row` 里进出时，后面的内容平滑移动，拆掉时不跳；连点几下中途反向，内容没有重建。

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
