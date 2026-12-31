# 内置组件：schema、布局 prop、首批清单

- 状态：已定（2026-09-16）；M2 的实现依据；2026-09-25 按 [ADR-007](./adr-007-host-boundary.md) 加 `Icon`、`Loading` 与公共 prop `role` / `selected`；2026-10-28 为注册流程加 `Checkbox`、`CodeField`、`Select` / `Option`、`TextField` 外观与焦点、`Text` 内联链接；2026-11-03 为登录流程加 `Tabs`；2026-11-05 为登录流程加 `LazyColumn` 的分组（`SectionHeader`、`IndexBar`）；2026-11-12 `BottomSheet` 的内容改为每次打开重建（破坏性：children 只收函数），`TextField` / `CodeField` 加 `autoFocus`；2026-12-03 加 `TabPager` / `Tab`（[tab-pager.md](./tab-pager.md)），2026-12-07 加它的 `scrollable`；2026-12-07 加 `PullToRefresh`（[pull-to-refresh.md](./pull-to-refresh.md)）
- 来源：ADR-003 §3.3 / §3.4（注册表、schema、公共布局 prop）、ADR-004（事件三分、命令、文本框）；roadmap C 组
- 相关：[runtime-api.md](./runtime-api.md) §3（`h()` 怎么处理 prop）、[patch-protocol.md](./patch-protocol.md) §4（值类型）

## 1. schema 是唯一真值

组件的 prop / 事件 / 命令声明只写一处：顶层 `schema/` 目录，TS 写的声明式 DSL，一个组件一个文件，`schema/index.ts` 汇总。`pnpm schema`（即 `tinyui schema`）执行它，生成四份产物并提交进仓，CI 用 `pnpm schema:check` 保证没有手改：

| 产物 | 内容 | 谁用 |
|---|---|---|
| `packages/core/src/generated/components.ts` | `XxxProps`（JSX 属性类型）、`XxxYyyPayload`（事件 payload）、`XxxCommands`（命令参数表，配 `ref<XxxCommands>()`）、`IntrinsicElements`、组件名常量 | 业务的类型检查 |
| `compose/.../components/generated/BuiltinSchemas.kt` | 每个组件一个 `ComponentSchema`，prop 的类型 / 默认值 / `required` / `initial`，事件与命令的字段表 | Kotlin 注册表：写入时转换、E5 校验、清单下发 |
| `packages/core/docs/components.md` | 组件参考：每个组件一节，说明、prop 表（类型、默认值、说明）、事件、命令、示例；另有公共布局 prop 与主题 token | 写页面的人和编码 Agent。随 `tinyui-core` 发布，页面工程里是 `node_modules/tinyui-core/docs/components.md`，与装的版本一致 |
| `packages/core/docs/components.json` | 同一份参考的数据形态：`layoutProps`、`colorTokens`、`textStyles`、`components`（schema 原样，加 `example`） | 要查询或校验组件契约的工具 |

`XxxProps` 的注释带着类型表达不了的三样：`doc`、默认值（`@default`）、`initial`（「只在创建时读一次」），公共布局 prop 同样。编辑器悬停和类型报错处看到的就是它。

**示例**在 `schema/examples/<组件名>.tsx`，一个组件一个文件，是完整的 TSX 模块（带 import），原样嵌进上面两份参考。它们是真代码而不是字符串：`schema/` 的 `tsc` 查类型，`tinyui schema` 按页面的 JSX 规则（[jsx-transform.md](./jsx-transform.md) §3）查写法，所以参考里的示例不会悄悄过期。给了 `--examples` 时每个组件都要有一个，多出来的文件（组件已删）同样报错。

Kotlin 侧的 composable 仍手写，与 schema 一样一个组件一个文件。`compose/.../components/` 的包根是组件的公开契约（`ComponentSchema`、`ComponentRegistry`、`NodeScope`、`UINode`、`Theme`、`TinyUIDefaults`）和内置组件的入口 `Builtins.kt`：后者是注册表，一行一个 `register(BuiltinSchemas.Text) { scope -> TextComponent(scope) }`，不放实现。`NodeScope` 只有一个实现，在 `NodeRenderer.kt`：它只认注册表和两个出口（节点的事件、组件绕过去的页面错误），不认页面，所以组件测试直接用它渲染节点，和线上走同一套 props 默认值、布局 modifier 与子节点渲染。实现在子包 `components/impl/`，里面的声明全是 `internal`：`<组件名>.kt` 里是 `XxxComponent(scope)` 和只为它服务的辅助代码，几个组件共用的进独立文件（`RowColumn.kt`：`Row` / `Column` 的 `gap`、`weight`、`stretch`；`Payload.kt`：事件 payload）。宿主扩展组件（`acme.ProductCard`）用同一套 DSL（`import … from "tinyui-cli/schema"`）生成到宿主自己的包里，本仓不含；`--md` / `--json` / `--examples` 对它们同样可用，示例文件名即组件全名（`acme.ProductCard.tsx`）。

DSL：

```ts
defineComponent("TextField", {
    props: {
        initialText: string({ initial: true, default: "" }),
        keyboard: enumOf(["text", "number", "email", "phone", "password"], { default: "text" }),
    },
    events: { onChange: { text: field.string() } },
    commands: { setText: { text: field.string() }, focus: {} },
    children: false,   // 是否接受 children
    layout: true,      // 是否接受公共布局 prop，默认 true；false 即不占父容器版面（Menu / Popover / BottomSheet / Dialog / Option / BackHandler / IndexBar），Row / Column 的 gap 不计它。AnimatedShow 也是 false，但占不占、占多少看它的内容
});
```

prop 类型：`string` / `number` / `boolean` / `dp` / `sp` / `color`（`#RRGGBB` / `#AARRGGBB`，或 §6 的主题 token 名）/ `enumOf([...])` / `size`（数字 dp，或 `"fill"` / `"wrap"`）/ `icon`（`"<viewBox>|<d>"` 字符串，§3）。选项：`required`、`default`、`initial`（只认创建时的值，之后的写入按 E5 跳过并上报）、`doc`。事件 payload 与命令参数的字段只有 `field.string / number / boolean`，扁平。

## 2. 公共布局 prop 与 Modifier 顺序

`layout: true` 的组件都接受这些，运行时按下面的顺序合成 `Modifier`，从外到内：

| 顺序 | prop | 类型 | Modifier |
|---|---|---|---|
| 0 | `weight` | number | `weight(f)`，由父 `Row` / `Column` 施加（2026-09-17 加） |
| 0 | `weightFill` | boolean | `weight(f, fill = …)`，缺省 true；false 时分到的那一份只是上限（2026-12-31 加，见下） |
| 0.5 | `animateSize` | boolean | `animateContentSize()`：内容变多变少时自身尺寸做过渡动画，典型是展开收起的分组（2026-11-26 加）。快慢取宿主主题（[animation.md](./animation.md) §3）。在尺寸之前，动画的是最终尺寸 |
| 1 | `width` / `height` | size | `width(dp)` / `fillMaxWidth()` / `wrapContentWidth()` |
| 1.5 | `invisible` | boolean | Compose 的 `Modifier.visible(false)`：照常测量、占位，但不放置，整棵子树因此不画、不被命中（触摸穿过去）；再清空子树语义（2026-11-02 加） |
| 1.6 | `opacity` | number（0–1） | `alpha(f)`：节点连同子树按该透明度绘制，在 clip / background / border 之外，背景与边框一起变淡（CSS `opacity`）；仍占位、仍可点，置灰的不可用项要禁用点击请自己不挂 `onClick`（`onClick={ok() ? tap : undefined}`）；越界按 0–1 截断（2026-11-26 加） |
| 1.7 | `animateOpacity` | boolean | `opacity` 变化时渐变到新值（2026-12-28 加，[animation.md](./animation.md) §4.2） |
| 2 | `cornerRadius` | dp | `clip(RoundedCornerShape)`；输入框（`TextField`、`Select`）不裁剪，改作框自己的描边形状（2026-11-24 改） |
| 3 | `background` | color | `background(color)` |
| 3.5 | `borderWidth` / `borderColor` | dp / color | `border(width, color, 同一个 shape)`；宽 0 即无边框（Compose 的 0.dp 是一像素 hairline，这里不沿用）；色缺省 `outline` token（2026-09-17 加） |
| 4 | （有 `onClick` handler 时）`role` / `selected` | enum / boolean | 设了 `selected` 为 `selectable(selected, role)`，否则 `clickable(role)`，都 `dispatch("onClick")`（2026-09-25 加 `role` / `selected`） |
| 4.1 | （同上）`pressEffect` | enum：`none` | 不设即 M3 的水波纹；`none` 时上面两个都传 `interactionSource = null, indication = null`，按下不画任何东西，点击、选中与读屏语义不变（2026-11-24 加，登录流程触发：设计系统的标签切换没有点击效果，选中态本身就是反馈。与 RN `Pressable`、Flutter `GestureDetector`、SwiftUI `.buttonStyle(.plain)` 一样按元素选择，不做宿主全局开关） |
| 4.2 | （有 `onLongPress` handler 时） | | 与 `onClick` 都有时是 `combinedClickable(role)`，设了 `selected` 再补选中语义；只有 `onLongPress` 时是一个自己的长按手势（`LongPress.kt`）。都 `dispatch("onLongPress")`（2026-12-24 加，#163，见下） |
| 5 | `padding` / `paddingHorizontal` / `paddingVertical` | dp | 一个 `padding(start, top, end, bottom)`：轴向值覆盖该轴，缺的轴用 `padding`（React Native 式级联；2026-09-18 加轴向） |

`role` 取 `button` / `checkbox` / `switch` / `radio` / `tab`，对应 Compose 的 `Role`，只给读屏用；`selected` 让容器成为一个可选中节点，读屏报"已选中 / 未选中"。可点击容器会合并子节点的语义，所以放在它里面的 `RadioButton` 不要再给 `onClick`（给了就是第二个焦点）：

```tsx
<Row role="radio" selected={p.selected} onClick={p.onClick}>
    <RadioButton selected={p.selected} />
    <Text text={p.title} />
</Row>
```

`onLongPress`（2026-12-24 加，#163）按住到系统的长按时长时触发，没有 payload。典型用法是长按复制一行的值，或列表行点击进详情、长按出菜单：

```tsx
<Row onClick={open} onLongPress={() => setMenu(true)}>
```

- 触发时有一次系统默认的长按触感反馈；触发后松手不再算点击，按住时滚动列表则取消
- 和 `onClick` 都有时按压反馈照 `onClick` 的（`pressEffect` 有效）；只有 `onLongPress` 时不画按压反馈，`role` / `selected` / `pressEffect` 也不起作用，同没有 `onClick` 时一样
- 只有 `onLongPress` 的节点不挡点击：可点的行里放一个长按复制的 `Text`，点这段文字仍是点这一行。这是它不用 `combinedClickable` 的原因：后者必须带 `onClick`，会吃掉点击，读屏也会把节点误报成可点
- 父子节点不要都挂 `onLongPress`：子节点只有长按时，两个都会触发
- 按在 `Text` 的链接上归链接，不触发这个 `Text` 的 `onLongPress`
- 读屏：声明为节点的长按操作，Android 的 TalkBack 可以直接执行。iOS 上 Compose 没有把它转给 VoiceOver，不会播报；需要时再加一个操作名的 prop，走 VoiceOver 的自定义操作

`invisible` 是 CSS `visibility: hidden`、Android `View.INVISIBLE`、Flutter `Visibility(maintainSize)`、SwiftUI `.hidden()` 的那个状态（2026-11-02 加，注册流程触发）：**占位但不画、对触摸透明、不进无障碍树**。「对触摸透明」和这些平台一致：隐形节点自己和它的子树都不被命中，触摸**穿过去**交给周围或后面的东西——按钮里叠一份隐形文案占位，按钮本身照样能点；它不是一块挡板。它在 clip / background 之外，所以背景与边框一起消失；节点自己的 `onClick` 不挂。「不占空间」不需要它：条件不渲染即可。不叫 `hidden`——HTML 的 `hidden` 属性等于 `display: none`，和 CSS `visibility: hidden` 正好相反，这个词在 Web 里本身有歧义；`invisible` 在 Android 与 Tailwind 里都明确指保留空间。典型用法是让会变的文案保持最宽状态的宽度，免得切换时整行跳动：

```tsx
<Button variant="outlined" enabled={seconds() === 0} onClick={resend}>
    <Box>
        <Text text={t("resend")} invisible />        {/* 最宽的一种文案占位 */}
        <Text text={seconds() > 0 ? `${seconds()}s` : t("resend")} />
    </Box>
</Button>
```

另一个用法是让圆点、小图标与旁边可能多行的文字的**首行**垂直居中：叠一个隐形的空格撑出一行高，圆点在里面居中。隐形文字的 `style`（以及设了的 `fontSize`）要和旁边的文字一致，系统字体放大时两边一起变高；写死高度的容器不会跟着变：

```tsx
<Row gap={8}>
    <Box align="center">
        <Text text=" " style="titleMedium" invisible />    {/* 一行高 */}
        <Box width={8} height={8} cornerRadius={4} background="primary" />
    </Box>
    <Text text={title()} style="titleMedium" weight={1} />
</Row>
```

顺序固定。`padding` 在最里面，所以它是内容内边距；背景、边框和点击区域包含它。

`weight` 需要父作用域：`Row` / `Column` 渲染 children 时按每个 child 的 `weight` 造 `Modifier.weight` 经 CompositionLocal 交给它，child 的 `modifier()` 把它放在最外层；其他容器把这个 local 重置为空，所以写在 `Box` / `LazyColumn` 的直接 child 上不生效、也不报错；`scroll` 开着的 `Column` / `Row` 主轴无界、没有剩余空间可分，其 child 的 `weight` 同样忽略（否则 Compose 会把它压成 0）。

`weightFill={false}`（2026-12-31 加，[#173](https://github.com/tiny-ui/tinyui/issues/173) 触发：余额后面紧跟币种）让分到的那一份从「就这么大」变成「最多这么大」：内容短就只占内容的大小，后面的节点紧跟着它；内容长就停在上限，后面的节点照样有位置。长名字后面跟一个标签也是这样写：

```tsx
<Row gap={8} align="center">
    <Text text={name()} maxLines={1} weight={1} weightFill={false} />
    <Badge />
</Row>
```

- 两个都不写时，`Row` 按顺序量子节点，前面的长文字会占满整行，**后面的节点被挤没**。内容短时看不出来，所以可能很长的文字要写上
- 没用完的那一份不会让给别的节点（Compose 的规则）：同一行里再放一个 `weight={1}` 的占位，这段文字最多只有一半宽
- 没写 `weight` 时不起作用

没有用 `weight` 加 `width="wrap"` 表示这个意思：两个 prop 凑出第三种含义，读代码的人猜不到。也没有叫 `shrink`：CSS 的 `flex-shrink` 会先用掉空白再压缩内容，上面第二条说明它不是。

不在首批的：`margin`（Compose 没有对应，用父容器的 `gap` / `padding`）、`alignSelf`、单边 `paddingTop` 等。

## 3. 内置组件

容器 `Box` / `Column` / `Row` / `SectionHeader` 与 `Text` 都有 `onClick` 与 `onLongPress`；`Select` 的 `onClick` 是另一回事：给了就由页面接管点击、菜单不展开（§3）；`LazyColumn`、`TopAppBar`、`Tabs` 没有。事件的 payload 字段、命令的参数字段见 `schema/components/*.ts`，这里只列名字。

| 组件 | prop | 事件 | 命令 | children |
|---|---|---|---|---|
| `Column` / `Row` | `gap`（只隔开占版面的子节点，schema `layout: false` 的 `Menu` / `Popover` / `BottomSheet` / `Dialog` / `Option` / `BackHandler` / `IndexBar` 不计；先扣掉全部 `gap`，剩下的空间才按 `weight` 分）、`align`（交叉轴 start / center / end / stretch）、`justify`（主轴 start / center / end / spaceBetween；spaceBetween 同样不计浮层）、`scroll`（沿主轴滚动；`padding` 在滚动内容之外，不随内容滚）；`Row` 另有 `label`（读屏念它，不念里面的内容，见下） | `onClick`、`onLongPress` | | 是 |
| `Box` | `align`（九宫格） | `onClick`、`onLongPress` | | 是 |
| `Text` | `text`（必填）、`style`（M3 文字样式名，§6）、`color`、`fontSize`、`fontWeight`（normal / medium / semibold / bold，即 400 / 500 / 600 / 700，2026-11-26 加 semibold；设了就覆盖 `style` 的对应字段，不设则跟 `style`）、`minFontSize`（一行放不下时字号缩小，最小到这个值，见下）、`tabularNums`（数字等宽，见下）、`maxLines`（0 = 不限，超出省略号；设了 `minFontSize` 时缺省为 1）、`align`、`contentTransition`（rollUp / rollDown，`text` 变化时新旧文字上下滑动，[animation.md](./animation.md) §4.1）、`markup`（设了才读 `text` 里的行内标记：`**文案**` 粗体、`[文案](id)` 链接；缺省照原样显示） | `onClick`、`onLongPress`、`onLinkClick{id}`（点了 `[文案](id)` 链接；链接只在设了 `markup` 时才有） | | |
| `Button` | `text`、`enabled`、`variant`（filled / outlined / text） | `onClick` | | 可选：有 children 就当标签渲染、忽略 `text`（按钮内放加载指示或图标；2026-09-17 加） |
| `RadioButton` | `selected`（必填）、`enabled` | `onClick` | | |
| `Checkbox` | `checked`（必填）、`enabled` | `onClick` | | |
| `TextField` | `initialText`、`autoFocus`（initial）、`placeholder`、`singleLine`、`variant`（outlined / plain）、`style`（同 `Text`）、`size`（`small`，见 §6）、`keyboard`、`grouping`、`secure`（缺省跟 `keyboard="password"`）、`error`、`supportingText`、`prefixText`、`prefixIcon`（`icon` 类型）、`trailingIconSize`（dp，同 `prefixIconSize`）、`prefixIconSize`（dp，不设用图标自带的 24dp）、`prefixBackground`（颜色）、`trailingIcon`（`icon` 类型）、`imeAction`（done / next）、`maxLength`（0 = 不限）、`autofill`（oneTimeCode；不设交给系统） | `onChange{text}`、`onCommit{text}`（IME 动作或失焦）、`onFocusChange{focused}`、`onTrailingClick`、`onPrefixClick` | `setText{text}`、`focus`、`blur` | |
| `CodeField` | `autoFocus`（只认创建时的值）、`length`（1–12，默认 6）、`secure`、`enabled`、`error`、`autofill`（none / oneTimeCode） | `onChange{text}`、`onComplete{text}`（填满最后一格） | `setText{text}`、`focus`、`clear` | |
| `Select` | `value`、`selectedIcon`（`icon` 类型，见 `Menu`）、`placeholder`、`label`、`enabled`、`size`（`small`，见 §6） | `onSelect{value}`、`onClick` | | 是：`Option` |
| `Option` | `value`（必填）、`text`（必填）；不接受布局 prop；`Select`、`Menu`、`Tabs` 与 `IndexBar` 读它 | | | |
| `Image` | `src`（必填：页面 import 的图片，或 https 地址）、`contentScale`（fit / crop / fill，默认 fit）、`label`（读屏文字；不设是装饰图）；宽高用布局 prop，必须给 | | | |
| `LazyColumn` | `gap` | `onReachEnd`、`onScrollEnd{index}` | `scrollTo{index}` | 是，通常是一个 `<For>`；`SectionHeader` 是吸顶的行，`IndexBar` 不是行 |
| `SectionHeader` | `index`（这一组在 `IndexBar` 上的标签值，不设就不进索引）、`sticky`（默认 true）、`align`（同 `Box`） | `onClick`、`onLongPress` | | 是：标题的内容 |
| `IndexBar` | `label`（读屏念的名字）；不接受布局 prop；只在 `LazyColumn` 的直接 children 里起作用 | | | 是：`Option`，不写就取各 `SectionHeader` 的 `index` |
| `Spacer` | （只有布局 prop） | | | |
| `Icon` | `icon`（必填，`icon` 类型）、`size`（dp，默认 24）、`tint`（color，缺省跟随内容色）、`label`（读屏念的名字；紧挨文字的装饰图标不设） | `onClick` | | |
| `Loading` | `size`（dp，默认 24）、`color`（缺省 `primary`） | | | |
| `BottomSheet` | `open`（必填，真值即打开）、`maxHeightFraction`（number，(0, 1]，见 §6）；不接受布局 prop | `onDismiss` | | 一个函数：每次打开调用一次，返回弹层的内容 |
| `Dialog` | `open`（必填，真值即打开）；不接受布局 prop | `onDismiss` | | 一个函数：每次打开调用一次，返回对话框的内容 |
| `Popover` | `open`（必填）、`placement`（above / below，默认 below）、`matchAnchorWidth`；不接受布局 prop | `onDismiss`（点了弹层外面） | | 是：卡片的内容 |
| `TopAppBar` | `title`、`backIcon`（`icon` 类型，设了才有返回按钮）、`backLabel`（返回按钮的读屏名）、`backIconSize`（dp，返回图标的尺寸；不设用图标自带的 24dp） | | | 是：右侧的操作 |
| `BackHandler` | `enabled`（默认 true）；不接受布局 prop | `onBack` | | |
| `Menu` | `open`（必填）、`value`（当前选中的 `Option` 的 value；不设就是动作菜单）、`selectedIcon`（`icon` 类型，选中项前的图标）；不接受布局 prop | `onSelect{value}`、`onDismiss`（菜单已自己关上：选中了一项或点了外面） | | 是：`Option` |
| `Tabs` | `value`（选中的 `Option` 的 value；不设或对不上就一个都不选） | `onSelect{value}` | | 是：`Option` |
| `TabPager` | `initialValue`（起始栏的 `value`，只在挂载时读）、`scrollable`（缺省 false：标签等分；true 时标签按文字定宽、标签栏可横向滚动）、`swipe`（缺省 true） | `onChange{value}` | `select{value}` | 是：`Tab` |
| `Tab` | `value`（必填）、`text`（必填）；不接受布局 prop；只在 `TabPager` 的直接 children 里起作用 | | | 是：这一栏的内容 |
| `PullToRefresh` | `enabled`（缺省 true） | `onRefresh`（处理函数返回 Promise，落定时指示器收起） | | 是：滚动的内容 |
| `AnimatedShow` | `when`（必填，真值即显示）；不接受布局 prop，内容的 `weight` 等照常对外面的 `Row` / `Column` 生效；播放与限制见 [animation.md](./animation.md) §6 | | | 一个函数：返回要显示的内容，参数同 `Show` |
| `Divider` | `thickness`（dp，默认 1）、`color`（默认 `outlineVariant`）、`dash`（dp，虚线每段的长度；0 = 实线）、`dashGap`（dp，段间距；0 = 与 `dash` 等长） | | | |

`align="stretch"`（2026-11-02 加，注册流程触发：验证码输入框与「重新发送」等高）与 CSS `align-items: stretch`、Flutter `CrossAxisAlignment.stretch` 同义：占版面、且没设交叉轴尺寸的子节点撑满容器的交叉轴（Row 撑高、Column 撑宽）；设了 `height` / `width` 的子节点（含 `wrap`）保持自己的，和 CSS 一样。**一个 M3 的边角**（2026-11-03 记，2026-11-21 修）：stretch 靠 intrinsic 测量问子节点「最矮多矮」，M3 `OutlinedTextField` 内部的 `defaultMinSize(56dp)` 在 intrinsic 里无条件答 56，宿主经 `TinyUIDefaults.textField.minHeight` 给的更矮高度盖不过它（正常测量盖得过）。单行输入框（含 `Select`）的框高是一行字加上下内边距，这个值框架算得出来：它低于 56 时，M3 答的就是它自己的下限，框架在 intrinsic 的回答里扣掉多出来的那一截，所以 `TextField` 所在的行可以用 stretch 让旁边的按钮和它等高。多行输入框的高度随内容长，M3 的回答原样保留；带 `supportingText` 的也原样保留（2026-11-24 修：框加下面一行提示已经高过 56，M3 答的就是真实高度，再扣会把提示文字裁掉 8dp）。容器的交叉轴是固定值或 `fill` 时只是撑满；否则容器先按子节点定自己的尺寸——Row 取最高的子节点（Compose `IntrinsicSize.Min`），Column 取最宽的（`IntrinsicSize.Max`）——这要对整棵子树做固有尺寸测量，多测一遍，所以缺省仍是 `start`，不像 CSS 那样默认拉伸。回答不了固有尺寸的组件（schema `intrinsics: false`，内置是 `LazyColumn` 与 `TabPager`；宿主组件基于 `SubcomposeLayout` 的也要这样声明）在子树里时，问它会让整页崩溃，所以框架放弃拉伸、按 E5 上报（`NodeScope.reportProblem`），页面仍画出来；给容器一个固定交叉轴尺寸就不需要测量。宽高都固定的节点由尺寸直接作答、内容不会被问，所以放在这样的盒子里的 `LazyColumn` 不算（只固定一个轴不够：嵌套的 Row 分配空间时会问子节点的固有宽度）。子树是逐层读的，任何一层后来插进这样的组件，容器都会重新检查。

`RadioButton` 的选中态是普通 prop（2026-09-17 加）：它只报点击，选中哪个由 JS 决定——单选组的真值本来就在页面状态里，不属于 ADR-004 的"高频交互状态"。`TextField` 的文本与光标永远在 Kotlin 侧（ADR-004 §3.3）：`onChange` 报的是文本的每一次变化，不问是谁改的——用户敲的、`setText` 设的、`maxLength` 调低裁掉的都报，同样的文本再设一次不报（2026-11-03 改；此前 `setText` 无条件报一次，`CodeField.setText` 仍是无条件）。顺序有保证：`onCommit` 之前一定先报完 `onChange`，`setText` 当场报；用户连续敲的字经 state 观察送达，同一次调度里的多次变化只报最后一次——`onChange` 说的是「现在是什么」，不是每一次按键。`LazyColumn` 的行就是它的 children（`IndexBar` 除外，见下），虚拟化只在组合层（ADR-003 §3.6）。列表每次测量拿一份不可变的行，不读活的 children：惰性列表一次测量先取行数、再按下标逐行要，测量不在快照里，引擎线程此时应用下一批 patch（搜索框一边输入一边筛掉大半行）会让下标越界。这一份在行变了之后的下一次测量就换新，不等重组——同一 flush 里「加行并滚过去」的命令早于重组执行（§4），那时列表已经认得新行。

`Text` 的行内标记（2026-11-03 加 `**粗体**`，注册流程触发：协议句里的链接半粗、激活提示里的邮箱与分钟数加粗）：设了 `markup` 的 `Text` 读 `[文案](id)` 链接与 `**文案**` 粗体，就是 SwiftUI `Text` 读的那个 Markdown 子集，扁平、不嵌套，落单的标记按字面显示；粗体标记是恰好两个星号，更长的一串（脱敏数据 `135 **** 4263`）是内容，整串按字面显示，也可以出现在粗体里面（`**135 **** 4263**`）。选字符串内标记而不是拆成多个节点，是为了翻译：译者拿整句，加粗位置随语序走。渲染走 Compose 的 `AnnotatedString`：粗体是 `SpanStyle(fontWeight)`，链接是 `LinkAnnotation` + `TextLinkStyles`。链接长什么样归宿主（§6 `TinyUIDefaults.textLinks`），页面只写语义；文案里字面量 `**` 目前不支持转义，需要时再加。

`markup` 缺省是关的（2026-11-10 改，登录流程触发：脱敏邮箱 `ab********cd@x.io` 里成对的星号被读成粗体标记，显示时少了一半）：页面上大部分文字是**数据**（姓名、脱敏的邮箱或手机号、用户输入过的内容），里面的 `**` 与 `[…](…)` 是内容；带标记的**文案**只是少数几句，由它们声明。缺省读标记的话，漏掉声明是静默的，只在数据恰好带成对星号时才错；缺省不读，漏掉声明是文案里露出 `**`，开发时就看得到。读不读只由 `markup` 决定，不看绑了哪些事件：只给 `onLinkClick` 不设 `markup`，方括号按字面显示、事件不会来；设了 `markup` 没给 `onLinkClick`，链接照样渲染，点了没有反应，同没绑 `onClick` 的按钮。此前粗体不用声明、链接看有没有 `onLinkClick`，两种标记两套规则，也都没有随正式版本发布过。它是整个 `Text` 的开关，不是转义：一句带标记的文案里插进数据（`**{email}**`）时，数据里的标记仍会被读。

`Text` 的 `tabularNums`（2026-12-28 加，数字滚动触发）让每个数字一样宽：不少字体的 `1` 比别的数字窄，数值一变后面的字符就左右移动，上下几行的数字也对不齐。名字取自 CSS 的 `font-variant-numeric: tabular-nums`（React Native 同名，SwiftUI 叫 `monospacedDigit()`，Flutter 叫 `FontFeature.tabularFigures()`）。实现是给文字样式加上 OpenType 的 `tnum`，宿主样式里已有的字体特性保留；字体没有这个特性时不起作用。缺省关：正文里的数字按字体原样排更好看。

`Text` 的 `minFontSize`（2026-12-31 加，[#173](https://github.com/tiny-ui/tinyui/issues/173) 触发：首页的余额要在一行里完整显示，金额大时字号变小）：一行放不下时缩小字号，最小到这个值；不设就不缩。底层是 Compose 的 `TextAutoSize.StepBased`，`minFontSize` 就是它的同名参数，`maxFontSize` 是这段文字本来的字号，步长用它的缺省值 0.25sp。

```tsx
<Row gap={4} align="end">
    <Text text={balance()} fontSize={28} minFontSize={14} weight={1} weightFill={false} />
    <Text text="CNY" />
</Row>
```

- **上限是 `fontSize`**，没设就是 `style` 的字号；只缩小，不放大。想要「尽量大」的字（计算器、倒计时），把 `fontSize` 写成想要的最大值。因此没有 `maxFontSize`：两个上限还得规定谁说了算
- **`maxLines` 缺省变成 1**：不限行数的文字会换行，没有「放不下」。写了 `maxLines={2}` 就是两行放不下才缩
- **下限不小于原来的字号时不会缩，但仍是一行**，放不下就以省略号结尾。行数只看页面写了什么，不看字号比较的结果：`style` 的字号由宿主定，否则宿主把它调小，页面上的一行会突然变成两行。0 与负数当作没写
- **缩到最小仍放不下，以省略号结尾**，不直接裁掉：少了几位的金额看起来仍像一个正常的金额。要保证金额完整，把下限设得够小
- 行高不变（仍是 `style` 的），字变小时下面的内容不会移动
- 旁边还有别的节点时要配 `weight={1} weightFill={false}`，否则长金额先占满整行，币种被挤没（§2）
- 上下限都是 sp，跟着系统字体大小一起放大

不用比例（SwiftUI 的 `minimumScaleFactor`、React Native 的 `minimumFontScale`）：设计稿给的是字号。

`Row` 的 `label`（2026-12-28 加，同上）是读屏念的整行文字，设了就不再念里面的内容，用在一段文字由几个节点拼成的时候：逐字符拼的金额，不设会被一个字符一个字符地念。行上的 `onClick`、`role`、`selected` 照常。里面的内容读屏够不着了，所以这样的行里不要放按钮、链接。只加在 `Row` 上，`Column`、`Box` 等有页面需要再加。

`Checkbox` 与 `RadioButton` 同一模式（2026-10-28 加）：只报点击，勾没勾是页面状态。勾选框的颜色与边线粗细归宿主（§6 `TinyUIDefaults.checkbox`），尺寸是 M3 定的。勾选框带一句文案时，把两者包进 `<Row role="checkbox" selected={…} onClick={…}>`，整行一个读屏节点，`Checkbox` 本身不给 `onClick`。

`TextField` 的外观与通知（2026-10-28 加，注册流程触发）：`error` 把描边、`supportingText` 染成错误色，`supportingText` 是字段下方一行提示或错误文案；`secure` 不设时跟 `keyboard="password"`，显隐切换就是页面翻转它，配 `trailingIcon` + `onTrailingClick`（设了 `secure` 或 `keyboard="password"` 的字段是 M3 的 secure 输入框 `OutlinedSecureTextField`，翻转只换遮罩方式，焦点与键盘不丢；遮罩按 M3 默认，刚输入的那个字短暂可见，与各平台自带的密码框一致；M3 的 secure 输入框只有单行，这类字段上 `singleLine=false` 无效；2026-11-03 改，此前是 `PasswordVisualTransformation` 全遮）（清除按钮同理：`trailingIcon` + `setText("")`，不另加组件）。`prefixText` 是输入前的固定文字（区号），画在 leading 槽而不是 M3 `prefix`——后者在空且未聚焦时隐藏、也不能点；`onPrefixClick` 让它可点（打开区号选择）。前缀的文字与 `prefixIcon`（如下拉箭头，跟在文字后 4dp）用 M3 的 prefix 颜色（`TextFieldColors.prefixColor`，宿主可经 `TinyUIDefaults.textField.colors` 改），虽然借的是 leading 槽，语义上仍是前缀。`trailingIconSize`（2026-11-03 加，注册流程触发：设计稿密码框的眼睛是 20dp，打包图标是 24）同 `prefixIconSize`：只缩字形，M3 尾槽与 48dp 触控区不变，未设用图标自身尺寸——槽里放多大的图标是页面的事，M3 只管槽外。`prefixBackground`（2026-11-02 加，注册流程触发）把前缀画成一块填充：距边框起始侧 4dp，高度取输入框最小高度减上下各 4dp（M3 的 56dp 即 48dp；宿主经 `TinyUIDefaults.textField.minHeight` 改矮时跟着变）、在框内垂直居中，左右内边距 12dp，到输入文字 12dp（M3 在 leading 槽与输入之间已留 4dp，块右侧补 8dp）；圆角与输入框同心，即输入框圆角减 4dp，跟着主题的 `shapes.extraSmall` 走。整块是点击区。`cornerRadius`（2026-11-24 改，登录流程触发：设计稿的搜索框是全圆角）在 `TextField` 与 `Select` 上是框自己的形状（M3 `OutlinedTextField` 的 `shape`），描边、聚焦态、`prefixBackground` 的同心圆角都跟着它；不再像其他组件那样裁剪整个节点——`supportingText` 挂在框下、属于同一个节点，裁剪会把框的下圆角留成方的、还会切到提示文字。不设时是 M3 的 `shapes.extraSmall`。`imeAction="next"` 时键盘动作先 `onCommit` 再把焦点移到下一个可聚焦项。`maxLength` 超长截断而不是拒绝。`autofill` 告诉系统这一栏装的是什么、好给出建议（2026-11-02 加，注册流程触发：设计稿的验证码是一个输入框）：`oneTimeCode` 让系统建议刚收到的短信验证码，平台实现同 `CodeField`（iOS 走 `PlatformImeOptions` 的内容类型，Android 走 semantics 的 `SmsOtpCode`）。这是各平台通用文本框的同一类属性（Web `autocomplete`、iOS `textContentType`、Android `autofillHints`、Flutter `autofillHints`），取值按需再加（如 `email`、`newPassword`），名字对齐 Web / iOS 的词。不设时交给系统的启发式，所以 `TextField` 没有 `CodeField` 那样的 `none`：`CodeField` 用 `NumberPassword` 键盘，iOS 不设内容类型会当密码框弹钥匙串，要显式清掉；普通文本框没有这个问题，而各平台的「关闭自动填充」本来也不可靠。验证码用一个 `TextField`（`keyboard="number"` + `maxLength` + `autofill="oneTimeCode"`）还是 `CodeField` 的格子，按设计定；单框对粘贴、自动填充与读屏都更友好。`onFocusChange` 只在焦点真的变化时发，首次组合的"未聚焦"不算，所以 `onCommit` 也不会在首帧被误发（此前会）。文本仍归 Kotlin（ADR-004），这些都只是外观与通知。实现是 M3 `TextFieldState` 版的 `OutlinedTextField`（2026-11-03 起）：文本、光标、组合区都在 state 里，页面重载或所在弹层重组都不会把光标打回 0；高度不归页面，归宿主（§6 `TinyUIDefaults.textField`）。

`TextField` 当金额输入用（2026-12-23 加，换汇页触发：设计稿的金额是卡片里一行 24sp 的大字，没有框）。四样各管一件事，可以单独用：`variant="plain"` 去掉描边、底色和内边距，最小高度是一行字，框由页面自己画；仍是同一个 M3 `OutlinedTextField`，只换颜色、`contentPadding` 和最小高度，没有第二套实现。没有描边可染，`error` 就染文字。`supportingText` 与前缀仍在 M3 的位置（各有 16dp 缩进），无框的输入框要提示时页面自己在下面放一行 `Text`。`style` 是输入文字和占位的字体，取值同 `Text` 的 `style`。`keyboard="decimal"` 是带小数点的数字键盘（iOS 的 `number` 没有小数点）：键盘上的小数点跟系统地区走，写 `1,5` 的地区给的是逗号键，页面若把逗号当千分位去掉就成了 15，所以文字里的小数点在 Kotlin 侧统一成 `.`，粘贴进来的 `1,234.50`、`1.234,50` 也按同一规则读。`grouping` 在整数部分显示千分位逗号，只改显示（`OutputTransformation`）：光标、编辑和 `onChange` / `setText` 的文字都没有逗号。补足小数位不归框架：补几位是业务的事，页面在 `onCommit` 里 `setText`。

`CodeField` 是一排数字格画在一个看不见的输入框之上（2026-10-28 加）。叫 Code 而不是 Pin / Otp：短信验证码与交易密码是同一个组件，`secure` 与 `autofill` 区分两者，名字不偏向任何一种。Compose 与 M3 都没有对应组件，它是框架自绘的（`BasicTextField` + 自画格子），格子尺寸由框架定、颜色跟主题。焦点与 IME 归 Kotlin，只接受数字、到 `length` 为止；不能用多个 `TextField` 拼，焦点逐格跳要跨桥往返（ADR-004 的反例）。`autofill="oneTimeCode"` 让系统把刚收到的短信验证码作为建议（Android 自动填充 `SmsOtpCode`、iOS 键盘上方「来自信息」）；缺省 `none` 时明确告诉系统什么都别建议——iOS 不设内容类型会按 `NumberPassword` 键盘把它当密码框、弹钥匙串，交易密码不该这样。iOS 只从 `PlatformImeOptions` 读内容类型、不看 semantics，所以两端各走各的路，平台差异在框架里消化。`onComplete` 每次填满最后一格时发，`clear` / `setText` 会触发 `onChange`（文本没变也触发，这一点与 `TextField.setText` 不同）——所以"输错 → 清空并标红"时，清错误态要放在有输入的 `onChange` 里，否则 `clear` 带来的空 `onChange` 会立刻把红色抹掉：

```tsx
const pin = ref<CodeFieldCommands>();
<CodeField secure error={wrong()} ref={pin}
    onChange={(e) => { if (e.text) setWrong(false) }}
    onComplete={(e) => verify(e.text).catch(() => { setWrong(true); pin.cmd("clear", {}) })} />
```

`Select` 是 M3 `ExposedDropdownMenuBox`（2026-10-28 加）。选项不能做成数组 prop（prop 只过标量，patch-protocol.md §4），所以是 `Option` children：`Select` 像 `Row` 读 child 的 `weight` 一样读 `Option` 的 `value` / `text`，`Option` 自己什么都不画。选中值叫 `value` 而不是 `selected`，因为后者是公共布局 prop（可选中容器）。给了 `onClick`（2026-11-21 加，验证流程触发：选项多时设计稿点开的是底部弹层而不是菜单）点击就归页面：菜单不展开，页面用自己的方式列出选项（如 `BottomSheet`），选完写回 `value`，框里照常显示选中项的文字。这样「长得像下拉框、点开是别的」不用页面拿 `Row` 手画一个，外观（高度、圆角、描边、箭头）仍跟宿主给输入框的那一套。选中态归页面：`onSelect` 报选了哪个，页面把它写回 `value`。

`Text` 内联链接（2026-10-28 加）：设了 `markup`，`text` 里的 `[文案](id)` 渲染成 primary 色链接，点击报 `onLinkClick{id}`。协议句"我同意 [隐私政策](privacy) 及 [服务协议](terms)"要行内折行，`Row` 拼几个 `Text` 做不到；markdown 链接子集是最小够用的标记，i18n 文案里直接写。只认 `[` `]` `(` `)` 紧挨、id 不含空白的形式，其余方括号原样显示；不支持嵌套与转义。

`Icon` 不内置任何图标，图标数据随包（2026-09-25，ADR-007 §3.7）。一个图标是一个字符串：填充图标 `"<viewBox>|<d>"`，描边图标 `"<viewBox>|<d>|<线宽>"`（圆头圆角），加粗图标 `"<viewBox>|<d>|+<线宽>"`（先填充再用同一颜色沿轮廓描一道，形状每边长出半个线宽；设计系统把一份几何按描边分「常规 / 加粗」两档时用它，线宽是 viewBox 单位的常数，与渲染尺寸无关，2026-11-02 加）。`viewBox` 是四个数（`0 -960 960 960`），`d` 是 SVG path 数据，多个形状合并成一个 `d`，按 `tint` 着色；用字符串是因为 prop 不过桥对象（patch-protocol.md §4）。schema 里是 prop 类型 `icon()`，Kotlin 写入时解析成 `ImageVector` 并按字符串缓存，格式不对按 E5 跳过。字符串由 `tinyui build` 的 `.svg` 加载器从 SVG 文件生成（build-chain.md §9），页面直接 import SVG：Material Symbols 用 npm 包 `@material-symbols/svg-400`，品牌图标放一个 `.svg` 进工程；类型声明见 `tinyui-core/assets`。多色图标与位图归 `Image`（见下）。

```tsx
import bolt from "@material-symbols/svg-400/outlined/bolt.svg";
import checkCircle from "@material-symbols/svg-400/outlined/check_circle.svg";
const ICONS: Record<string, string> = { quota: bolt };
<Icon icon={ICONS[key] ?? checkCircle} tint="primary" />
```

`Loading` 是 M3 的不定进度指示器，缺省是 M3 Expressive 的 `LoadingIndicator`，宿主可以统一换成 M3 的圆环 `CircularProgressIndicator`（§6 `TinyUIDefaults.loading`）；有进度的进度条等需求。`LoadingIndicator` 只在 CMP material3 的 alpha 线上有，库因此依赖与 CMP 同代的 material3 alpha（catalog `composeMaterial3`）。

`BottomSheet` 是 M3 `ModalBottomSheet`，浮在页面之上，不占父容器的布局（2026-10-12 加，第一个需要的业务页面触发）。`open` 由页面掌握：变 true 滑入，变 false 播完收起动画再离开组合；用户下滑、点遮罩或按返回时，弹层已经自己收起，再报 `onDismiss`，页面在里面把 `open` 置回 false——不置的话它保持收起，直到 `open` 先 false 再 true。只有展开一档（内容多高就多高，不停在半屏）；宿主可以给弹层设一个占窗口高度的上限（§6 `TinyUIDefaults.bottomSheet.maxHeightFraction`），撑满的内容（`height="fill"`、长列表）让弹层停在上限处、露出上面的遮罩，比上限矮的弹层不受影响。内容的布局（内边距、标题、关闭按钮）由页面用 children 自己写。容器色与内容色归宿主（§6 `TinyUIDefaults.bottomSheet`），缺省是 M3 的。居中的对话框见下面的 `Dialog`。

```tsx
const [open, setOpen] = signal(false);
<Button text="查看收款账户" onClick={() => setOpen(true)} />
<BottomSheet open={open()} onDismiss={() => setOpen(false)}>
    {() => <Column paddingHorizontal={24} paddingVertical={16} gap={12}>…</Column>}
</BottomSheet>
```

**内容每次打开重建**（2026-11-12 改，破坏性：此前 children 是静态节点，页面挂载时建一次）。children 是一个函数，`open` 由假变真时在新的作用域里调用它，上一次的内容这时才拆掉：

- 每次打开都是全新的一份：内容里的 `signal`、输入框里的字、滚动位置都从头开始，页面不用在打开前逐个清。改之前两侧寿命不一致——JS 的节点与状态一直活着，Kotlin 侧的内容却只在弹层显示期间参与组合——再打开时界面是空的而 JS 里还是上次的值，要页面自己对齐
- 收起时不拆：收起动画期间内容还在，留到下一次打开或页面卸载。这期间它的 effect、定时器照常运行
- 从没打开过就不建：页面挂载不为弹层的内容花时间
- 要跨多次打开留着的东西（拉过一次的字典、上次选中的项）放在函数外面，即页面或包着弹层的组件里
- 写成静态 children 在类型检查时报错，运行时挂载即抛错、页面失败

**弹层要展示一份数据时，把数据本身交给 `open`**：它是真值即打开，函数收到打开那一刻的值。收起动画期间页面的数据已经置空，内容里读的是这份快照，不会读到 `null`；数据换成另一份（`!==`）时内容也重建。

```tsx
const [account, setAccount] = signal<Account | null>(null);
<BottomSheet open={account()} onDismiss={() => setAccount(null)}>
    {(a) => <AccountDetail account={a} />}
</BottomSheet>
```

弹层开着时页面的 `ui.toast` 浮在弹层上沿之外的遮罩区，不占弹层的内容（2026-11-12 加）：弹层的底部是按钮、下面还可能贴着键盘，画在里面会挡住它们。叠了几个弹层时归最上面那个；弹层收起，还在显示的提示回到页面底部。弹层高到顶住状态栏时提示贴着状态栏下沿、压在弹层顶部。同一份 Snackbar 状态，只是换了谁来画，`ui.toast` 的返回值与时长不变。

弹层一打开就要输入时，给输入框写 `autoFocus`（`TextField`、`CodeField` 都有，2026-11-12 加）：内容每次打开都是新建的，所以每次打开都会聚焦、拉起键盘，页面不用等弹层进场再发 `focus` 命令。它只认创建时的值，只在输入框第一次出现时生效一次——页面从返回栈回来不会再拉一次键盘；之后要挪焦点仍用 `focus` 命令。各家都是这两样并存：HTML `autofocus`、React Native `autoFocus`、Flutter `autofocus` 管「一出现就聚焦」，命令式的 `focus()` 管之后。

内容里不要再响应式地读 `account()`，读参数 `a`。过桥的 `open` 仍是布尔，Kotlin 侧不变；`BottomSheet` 在 `tinyui-core` 里是包着同名节点的一个组件（runtime-api.md §4.4）。

`Dialog` 是居中的对话框，内容由页面写（2026-12-31 加，[#175](https://github.com/tiny-ui/tinyui/issues/175) 触发：首页的「联系客服」，里面有可点的邮箱、复制按钮和跳转）。底层是 M3 `BasicAlertDialog`，也就是 Compose 官方的 `Dialog`：独立窗口、遮罩、返回键、读屏的对话框语义都是它的；框架只在里面放一层 M3 `Surface`，圆角与底色取 `AlertDialogDefaults`，所以与 `ui.alert` 长得一样、跟着宿主主题走。

```tsx
const [open, setOpen] = signal(false);
<Dialog open={open()} onDismiss={() => setOpen(false)}>
    {() => <Column width="fill" padding={24} gap={16} scroll>…</Column>}
</Dialog>
```

- **与 `ui.alert` / `ui.confirm` 的分工**：一段纯文本加一两个按钮、要一个结果，用后者；内容里有别的东西才用 `Dialog`。底部滑出、内容较长的用 `BottomSheet`
- 内容每次打开重建、数据交给 `open`、关闭后内容留到下次打开，都与 `BottomSheet` 相同（上文）
- 点遮罩或按返回时，对话框先自己消失，再报 `onDismiss`，页面在里面把 `open` 置回 false；不置的话它不会再出现，直到 `open` 先 false 再 true。页面自己把 `open` 置回 false 不报
- 宽度由 M3 限在 280–560dp，内容写 `width="fill"` 即撑满它；高度随内容，最高到屏幕的安全区。内容可能超过一屏时（小屏、横屏、大字号）给最外层的 `Column` 写 `scroll`，否则超出的部分看不到
- **内边距由页面写**，M3 对话框是 24dp。框架不代加，是因为可点的行要铺满整个宽度，按下的水波纹才不会缩在中间
- 开着时页面的 `ui.toast` 画在遮罩之上、窗口底部，关掉后还在显示的提示回到页面
- 出现与消失的动画是系统的（Android 的窗口动画、iOS 侧 Compose 自带的），页面和宿主都不设
- 不做：禁止点遮罩关闭、全屏对话框、标题与按钮的插槽、宿主级的 `DialogStyle`，等第一个需要的页面

`Popover` 是锚在父节点上的浮动卡片（2026-10-29 加，注册流程触发：密码框聚焦时在它上方浮出规则清单，盖住上面的内容而不推开布局）。锚点就是父节点，不另设 ref：Compose `Popup` 本来就锚在调用处的父布局上，内置组件渲染 children 也不加包装。所以写法是用 `Box` 把锚元素和它包在一起；直接放进带 `gap` 的 `Column` 会锚到整列。它在组合里占一个零尺寸的位置，`Column` / `Row` 的 `gap` 与 `justify="spaceBetween"` 都不计它，开合时其他子节点不动。`placement` 是首选的一侧，那一侧放不下就翻到另一侧，两侧都放不下取空间大的一侧；水平方向与锚点起始边对齐，两个方向都不出窗口，页面滚动时跟着锚点走。`matchAnchorWidth` 让卡片与锚点同宽（输入框下的说明），不设就按内容宽（图标按钮旁的提示）。

它**永不获取焦点**：锚在聚焦输入框上的提示不能把键盘收走。显隐完全跟 `open`（淡入淡出）；点卡片外面只报 `onDismiss`、不自己收起，因为用户刚点的那个输入框也算"外面"——要不要关由页面决定，密码规则这种场景只跟焦点走、不监听它。外观归框架：`surface` 底、`onSurface` 字（显式给出，不靠 `contentColorFor` 从容器色推）、medium 圆角、3dp 阴影；内边距与内容由页面用 children 写。不做：箭头、背景色 prop、左右两侧弹出。

```tsx
const [focused, setFocused] = signal(false);
<Box width="fill">
    <TextField width="fill" keyboard="password" onFocusChange={(e) => setFocused(e.focused)} … />
    <Popover open={focused()} placement="above" matchAnchorWidth>
        <Column width="fill" padding={16} gap={8}>…</Column>
    </Popover>
</Box>
```

叫 `Popover` 而不叫 `Tooltip`：M3 里最接近的是 rich tooltip，但 M3 的 tooltip 由框架在长按、悬停时自己触发，偏短文字，宽度上限 320dp；这里是页面掌握开关、内容不限的锚定浮层，与 Web（Radix、MUI 的 `Popover` / `Tooltip` 并存）和 iOS 的 popover 同义。

`TopAppBar` 是 M3 小顶栏（2026-10-29 加，注册流程触发：每一步的返回、帮助入口与语言切换不一样，放在页面里才能随页面热下发）。children 进右侧操作槽，用现有组件拼（文字按钮、`Row` + `Icon` + `Text` 的语言触发器）；`title` 可选，标题写在内容区大字里的页面不设。它自己让出状态栏：状态栏的内边距在公共 modifier 之外，所以 `height` 是栏本身的高度（缺省取宿主的 `TinyUIDefaults.topAppBar.height`，宿主没设是 M3 的 64dp），宿主已经消费过的 inset（如 `Scaffold` 的 innerPadding 配 `consumeWindowInsets`）不会再加一遍。底色缺省 `surface`，`background` 同时染状态栏那一段。

返回按钮只有设了 `backIcon` 才出现（流程第一页不设），图标照常由页面从包里引入。`backIconSize` 只改图标的尺寸（2026-11-02 加，注册流程触发：设计系统的返回图标是 32dp），按钮仍是 M3 的 48dp 触控区；不设时先取宿主的 `TinyUIDefaults.topAppBar.backIconSize`，宿主也没设就用图标自带的尺寸，包里的图标统一是 24dp（`parseIcon` 一处定义）。以后其他组件里的图标要调尺寸，同样叫「`<图标 prop>Size`」，如 `TextField` 的 `trailingIconSize`。

这组 prop 叫 `back*` 而不叫 M3 / Compose 插槽名 `navigationIcon`：Compose 的 `navigationIcon`（以及 Android `Toolbar` 的 `navigationIcon`）是放任意内容、点击自己写的插槽，而这里的按钮没有自己的事件，固定是一次系统返回，语义同 iOS 的返回按钮、Flutter 的 `BackButton`。换成 ✕ 图标关闭流程页也还是返回。

它**没有自己的事件**：点它就是往系统返回的 dispatcher 注入一次返回，同 Android 工具栏调 `onBackPressedDispatcher.onBackPressed()`——启用着的 `BackHandler` 先收到，没有就到宿主的导航（Navigation 3 弹出栈顶；宿主没接返回时 Android 结束 Activity，与按返回键一样）。要改返回行为只在 `BackHandler` 一处写，顶栏与系统返回是同一条路，优先级只有 dispatcher 那一份。宿主没提供 dispatcher 时没有系统返回，按钮也不起作用，与 `BackHandler` 一致；这种宿主（不是 `ComponentActivity` 的 Android 宿主、测试）要么补上 dispatcher，要么页面自己放一个调 `navigation.pop()` 的按钮。

`BackHandler` 是返回的拦截声明（2026-10-29 加）：不画任何东西，`enabled` 时把系统返回（Android 返回键与预测性返回手势、iOS 侧滑，经 `navigationevent` 的 dispatcher，与 Navigation 3 同一个；顶栏返回按钮也注入到这里）交给 `onBack`，页面在里面决定做什么，比如先确认再 `navigation.pop()`。按 ADR-002，拦不拦必须作为 prop 预先声明，宿主没法在手势发生时同步问 JS。多个启用着的以最后组合的为准（dispatcher 的规则）；打开着的 `BottomSheet` 先于它收到返回（M3 弹层自带）。宿主没提供 dispatcher 时它不起作用。

```tsx
import chevronLeft from "../icons/chevron-left.svg";
const [leaving, setLeaving] = signal(false);
<TopAppBar backIcon={chevronLeft} backLabel={t("common.back")} height={48}>
    <Button variant="text" text={t("help")} onClick={openHelp} />
</TopAppBar>
<BackHandler enabled={dirty()} onBack={async () => { if (await ui.confirm({ message: t("leave") })) navigation.pop(); }} />
```

`Menu` 是锚在父节点上的 M3 下拉菜单（2026-10-29 加，注册流程的语言切换触发）。锚点规则同 `Popover`：放进触发它的那个节点里，触发器带 `gap` 也不会因它多出一份间距。菜单项是 `Option` children，与 `Select` 同一份数据写法；`Select` 是表单字段（输入框外观、显示选中值），`Menu` 是点了才出现的一组动作或选项，触发器长什么样由页面写。开关归页面，但选中一项或点外面时菜单当场收起再上报，与 `BottomSheet` 同一模式：之后要 `open` 先变 false 再变 true 才会再打开。两种收起都报 `onDismiss`，`open` 只在那里置回 false；选中时先报 `onSelect`（2026-12-30 改，原来选中不报 `onDismiss`，页面在 `onSelect` 里漏写就再也打不开）。页面自己把 `open` 置回 false 不报。

设了 `value` 就是单选菜单（2026-12-30 加，首页余额的币种切换触发）：对上的那项由 M3 高亮，读屏念「已选中」，页面在 `onSelect` 里写回；对不上任何 `Option` 就一个都不选，比如还没选时的 `""`；`""` 不特殊，有 `Option` 的 value 是 `""`（如「全部」）时照样选中它。不设 `value` 是动作菜单，没有选中态。框架不内置对勾：要的话页面用 `selectedIcon` 传图标，画在选中项前面，其他项留出同样的空位，文字保持对齐。图标是整个菜单一个，不放在 `Option` 上：选中了谁已经由 `value` 说了。`Select` 展开的列表同样高亮当前项，也有 `selectedIcon`。不做：每项各自的图标、分组、子菜单。

```tsx
const [open, setOpen] = signal(false);
<Row role="button" onClick={() => setOpen(true)} align="center" gap={4}>
    <Icon icon={globe} size={20} />
    <Text text={languageName()} />
    <Menu open={open()} value={language()} selectedIcon={check} onDismiss={() => setOpen(false)} onSelect={(e) => setLanguage(e.value)}>
        <Option value="en" text="English" />
        <Option value="zh" text="简体中文" />
    </Menu>
</Row>
```

`Tabs` 是 M3 的主级标签栏 `PrimaryTabRow`（2026-11-03 加，登录流程的「手机号 / 邮箱」切换触发）。标签是 `Option` children，与 `Select` / `Menu` 同一份数据写法；选中态归页面，与 `RadioButton` 同一模式：`onSelect` 只报点了哪个，页面写回 `value`，不写回就不动。`value` 不设或对不上任何 `Option` 时一个都不选、不画指示条，页面挂载时没有默认选中。尺寸与形态全是 M3 的：标签等分宽度、文字 `titleSmall`、选中 `primary` 未选 `onSurfaceVariant`、指示条 3dp 随文字宽、底下一条分隔线、48dp 触控区；设计系统与此有偏离时按 §6 的宿主默认值规则补槽位，不在页面上调。不做：图标标签、滚动标签栏（`PrimaryScrollableTabRow`）、次级标签栏（`SecondaryTabRow`）、标签内容区（切换后画什么由页面按 `value` 条件渲染；要可滑动、各栏保留状态的内容区，用 `TabPager`，见 [tab-pager.md](./tab-pager.md)）。

```tsx
const [method, setMethod] = signal("phone");
<Tabs width="fill" value={method()} onSelect={(e) => setMethod(e.value)}>
    <Option value="phone" text={t("phone")} />
    <Option value="email" text={t("email")} />
</Tabs>
<Show when={method() === "phone"}>{() => <PhoneField />}</Show>
```

`LazyColumn` 的分组（2026-11-05 加，登录流程的手机区号选择触发：按首字母分组的长列表，标题吸顶，右侧 A–Z 索引条点按或滑动跳到对应分组）。分组的知识在列表里，所以分组归列表，页面不接线：

- **`SectionHeader`** 是一组行的标题：在 `LazyColumn` 里它是吸顶的行（Compose 的 `stickyHeader`），这一组的行从它下面滚过，下一组的标题把它顶走；放在别处、或 `sticky={false}` 时就是一个 `Box`（`align` 与公共布局 prop 都认）。吸顶时行在它底下，页面要给它不透明的 `background`。children 仍是扁平的：标题与行是兄弟，不是标题包住行——`For` 的增删改、命令与事件里的下标都不用换算，页面本来也是把分组摊平成一个行数组（Compose `stickyHeader`、Vant 的 `IndexAnchor` 同此；SwiftUI / UIKit 是分组包住行）。
- **`IndexBar`** 是列表旁的索引条。它是独立组件而不是 `LazyColumn` 的 prop：Compose 与 M3 的列表都没有它，它有自己的外观、标签与读屏行为，做成 prop 会让一个通用列表永久背上一组只有少数页面用的属性。绑定靠位置，与 `Popover` / `Menu`「放进它依附的节点里」同一个习惯：**写成 `LazyColumn` 的直接子节点，它就是这个列表的索引条**，浮在列表末端一侧、垂直居中；放在别处不渲染并按 E5 上报；一个列表只认一个，多写的不渲染、同样上报。标签是 `Option` children（`value` 对应 `SectionHeader` 的 `index`），不写就按各标题的 `index` 依次生成；显隐用 `Show`。
- **`IndexBar` 不是行**：它不随内容滚动、不被虚拟化、不占 `gap`，`scrollTo` / `onScrollEnd` 的下标与 `onReachEnd` 的行数都不计它——页面行数组的第 i 项就是列表的第 i 行。其他不占版面的子节点（`BottomSheet` 等）在 `LazyColumn` 里仍按行算，与此前相同。

索引条的行为全在 Kotlin 里（ADR-004 §3.1 的「连续」类，一次桥都不过）：手指按下或滑到一个标签，列表当场跳到 `index` 等于它的那个标题；没有对应分组的标签落到标签表里排在它后面、最近的有分组的标签，后面没有就落到最后一组。亮着的标签是手指下面那个，手指抬起后是列表当前所在的分组，随滚动实时更新；用索引条跳到一组之后，亮的是那一组，直到列表再滚动——靠近末尾的分组到不了列表顶部，第一行可见的是更靠前的一组，不这样的话点 Z 亮起来的会是别的字母；所在分组的标题没有 `index`、或它的 `index` 不在标签表里时不亮。Compose 与 M3 都没有对应组件，它和 `CodeField` 一样是框架自绘的：标签 16dp 圆、`bodySmall` 字、`onSurfaceVariant` 色，高亮 `primary` 圆底 `onPrimary` 字，每标签 20dp 一格，触摸条宽 40dp；标签的字号不随系统字号缩放（取 `bodySmall` 在默认字号下的大小）——格子按 dp 定、一条里要放二十几个，跟着放大就会被格子裁掉或整条放不下，读屏不靠看清字母，列表本身照常滚动与搜索；条上的触摸全部消费，放在 `BottomSheet` 里滑动不会拖动弹层。放不下时（每格不足标签自身的 16dp，比如键盘弹起）整条不显示，不把标签挤到看不清。读屏把整条当一个可调节的元素（念 `label` 与当前分组，上下调节换组，没有分组的标签顺着调节的方向跳过），不是二十几个按钮；只有一个标签时是一个可激活的元素。不做：按压时的放大气泡、触感反馈、横向索引、分组变化的事件。

`scrollTo` 到一行、索引条跳到一个不吸顶的标题时，目标都紧贴在吸顶标题的下沿：不被它盖住，也不留空（列表已经到底、目标到不了顶部时除外，与没有标题的列表一样）。索引条出现过的列表外面多一层放它的容器，之后隐藏再显示（搜索时）不会重建行；从没有过索引条的列表与此前逐节点相同。

```tsx
<LazyColumn width="fill" weight={1}>
    <Show when={keyword() === ""}>
        {() => (
            <IndexBar label={t("index")}>
                <For each={LETTERS} key={(l) => l}>{(l) => <Option value={l()} text={l()} />}</For>
            </IndexBar>
        )}
    </Show>
    <For each={rows()} key={(row) => row.key}>
        {(row) => row().kind === "header"
            ? <SectionHeader index={row().title} height={36} paddingHorizontal={16} background="surfaceVariant" align="centerStart">
                  <Text text={row().title} style="bodySmall" />
              </SectionHeader>
            : <ContactRow contact={row().contact} />}
    </For>
</LazyColumn>
```

`Divider` 是 M3 `HorizontalDivider`：占满宽度的一条线，缩进用 `paddingHorizontal`（2026-10-12 加，与 Compose 组件对齐；像素上等同 `<Box width="fill" height={1} background="outlineVariant" />`，内置是为了写法与默认值跟 M3 走）。不做：竖线（`VerticalDivider`，还没有页面需要）与一像素 hairline（尺寸只按 dp 过桥）。`dash` / `dashGap`（2026-12-08 加，交易详情触发：设计稿的头部与字段之间是 10dp 一段、隔 5dp 的虚线）：M3 没有虚线分隔，设了 `dash` 时框架自己画——与 `HorizontalDivider` 同样沿节点顶部画满宽、`thickness` 粗的一笔，换成 Compose 的 `dashPathEffect`，粗细、颜色照旧，布局 `height` 只让节点变高、不让线变粗；段或间距不足一个像素画不出来，这时画实线；不设时仍是 `HorizontalDivider`。名字取 SwiftUI `StrokeStyle(dash:)` 的 `dash`；prop 只能是标量，所以不像 SwiftUI / SVG（`stroke-dasharray`）那样收一个数组，拆成段长与间距两个数，即 Figma 描边的 Dash / Gap、Android shape 的 `dashWidth` / `dashGap`。只给 `dash` 时间距与段等长，同 SwiftUI 只给一个数的约定。

`Image` 画一张图（2026-11-26 加，第一个需要的业务页面触发：随包的多色插画、CDN 上的国旗）。`src` 有两种来源：

- **随包图片**：页面 `import hero from "./hero.png"`（png / jpg / webp），`tinyui build` 把文件按内容 hash 拷进包的 `assets/`，import 拿到 `"asset:assets/<hash>.png"`（build-chain.md §12）。文件列在 manifest 的 `assets`，进 `hashes`，与页面字节码一起受签名保护、热下发时一起下载校验（updates.md §1.1）。设备上只从页面所属的包读，读不到清单以外的文件
- **网络图片**：`https://` 地址，经 core 自带的 ktor 客户端下载（与 `default` 通道同一个客户端、同一个连接池），不带宿主的公共头与会话（图片不认人，也就不经页面的 `http.client` 通道）；`http://` 不加载

加载交给 coil3，框架内置、宿主不接线（ADR-007 的判据：能随包变的进包，通用能力框架自己做）。一个进程一个 loader：内存缓存，网络图片另有磁盘缓存（系统临时目录下 `tinyui-images`，64 MB）；随包图片按「包名 + 路径」做缓存 key，路径里有内容 hash，换图即换 key。

- **尺寸**：宽高用公共布局 prop，必须给。图到之前就占好这块地方，到了不挤动别的东西；`background` 就是到之前的底色，`cornerRadius` 裁圆角（圆形国旗写宽高一半）
- **缩放**：`fit` 整张图放进框里（留白）；`crop` 铺满框、裁掉多出的边；`fill` 拉伸到框
- **失败**：`src` 两种都不是、读不到、解码失败，框留空，按页面问题上报（E5），不给页面事件。页面要兜底图就自己叠一层
- **不做**：动图、多色 SVG 转矢量（多色图标先导出成 png）、按屏幕密度挑 @2x / @3x（只放一张够大的图，按 dp 缩放）、页面事件 `onLoad` / `onError`。等第一个需要的页面

## 4. 命令怎么消费

命令进节点的 `commands` 队列（不是 props），组件用 `scope.Commands { command -> … }` 在组合后按到达顺序消费，一次性。`LazyColumn` 的 `scrollTo` 与新增行同一 flush 到达时，行先进 children，命令随后执行，index 已经有效。滚动命令不排队等前一个的动画：后到的接手，最后一条说了算。

**处理器要在执行时读 props**：命令在它那批 flush 提交后送达，但早于这批引起的重组。处理器若用组合期捕获的值（`val maxLength = scope.get(...)` 再闭包进去），同一批里改 prop 又发命令时就用了旧值。`TextField.setText` 裁剪、`CodeField.setText` 取位数都在处理器里现读 `scope.get`，自定义组件照此办。

## 5. `Placeholder`

未注册的类型渲染 `Placeholder`，同时 E5 上报。debug 构建（Android `FLAG_DEBUGGABLE`、iOS debug binary）画红框加类型名与 id；release 渲染零尺寸的空 `Box`。

## 6. 主题 token

定于 2026-09-17。**主题色与文字样式只能以 token 名过桥，Kotlin 在组合期从 `MaterialTheme` 解析；JS 永远拿不到主题的具体值。** 深浅切换、宿主换主题色时页面不发任何 patch 就跟着变——主题是宿主的运行时状态，不是页面的数据（与 ADR-004"高频状态留 Kotlin"同一原理）。需要派生色（如 primary 变浅作底）时用 M3 已有的角色，浅色底是 `primaryContainer` / `onPrimaryContainer`，深浅由宿主在主题里定，不在页面里算。

- `color` 类型的 prop 同时接受字面量（`#RRGGBB` / `#AARRGGBB`）与 token 名；生成器出联合类型（`` `#${string}` | ColorToken ``），拼错的 token 编译期报，Kotlin 侧按首字符 `#` 分流。字面量留给品牌色、图表色这类本来就不属于主题的颜色
- token 词表就是 Material 3 的字段名：颜色为 `ColorScheme` 的全部字段，文字样式为 `Typography` 的十五个名字（cli `schema/tokens.ts` 是词表真值，`compose/.../components/Theme.kt` 逐一解析，测试保证两边一致）
- 暂不做：宿主自定义 token，所以 M3 之外的语义色（成功绿、警告橙）目前只能写字面量，不随主题变（触发条件：某宿主出现 M3 之外的语义色要跨页复用，届时走清单下发 + 宿主类型包生成，与宿主组件同一条路）；间距 / 圆角 / 阴影的 token

**宿主覆盖组件默认值**（2026-11-02 加，注册流程触发：设计系统把输入框聚焦描边给 `onSurface`，M3 从 `primary` 推）。M3 有些组件颜色不是 token 而是从角色推出来的，`MaterialTheme` 表达不了；宿主在包 `TinyUIPage` 的主题层设一次 `LocalTinyUIDefaults`，每个字段可选，null 即 M3 默认，页面看不到它；值在宿主自己的 `MaterialTheme` 里构造，随主题重组。现有字段：`textField`，一份 `TextFieldStyle` 供 `TextField`、`Select` 与 `CodeField` 的格子共用——`colors`（`TextFieldColors`，格子取它的 focused / unfocused / error indicator 色）、`contentPadding` 与 `minHeight`（2026-11-03 加，注册流程触发：设计系统的输入框 48dp。M3 的 56dp 是浮动标签的算术——上下 8dp 内边距 + 12sp 收起标签一行 16 + 16sp 正文一行 24，标签在框外的表单用不上这 8dp；Compose 的 M3 不开放密度，但 `TextFieldState` 版 `OutlinedTextField` 开放 `contentPadding`，56dp 的最小高度是 `defaultMinSize`、外层 `heightIn` 即可盖过，所以是 M3 自己的能力，不用自己拼 `DecorationBox`——[#54](https://github.com/tiny-ui/tinyui/pull/54) 那条路走过又撤回。上下 12dp + 48dp 就是 Material 的紧凑密度；`supportingText` 挂在框下，不算在 `minHeight` 里）；`filledButton` / `outlinedButton` / `textButton`（2026-11-03 加，注册流程触发：设计系统的次级按钮是主色描边、圆角 8、内边距 16，M3 描边按钮是 `onSurfaceVariant` 字、`outline` 边、胶囊、内边距 24，而按钮形状根本不读 `MaterialTheme.shapes`），各一份 `ButtonStyle`——按 `Button` 的 `variant` 一槽一样式，就是设计系统的主 / 次 / 文字按钮；字段是 M3 `Button` 自己的参数类型（`colors` / `border` / `disabledBorder` / `shape` / `contentPadding`），每项可空、空回 M3，`disabledBorder` 空时回 M3 的禁用边而不是 `border`；`minHeight`（2026-11-21 加）是这个变体的按钮最矮多高，与 `textField.minHeight` 配对——设计系统的按钮和输入框同高时宿主两处设同一个值，页面不写数字，页面自己设了 `height` 的仍以页面为准。`checkbox`（2026-11-03 加，注册流程触发：设计系统的勾选框是 1dp 细边，M3 是 2dp），一份 `CheckboxStyle`——`colors`、`outlineStroke`、`checkmarkStroke`，后两者是 M3 1.12 `Checkbox` 新重载的参数，像素单位、宿主在组合里按 `LocalDensity` 造；方框尺寸 M3 没有参数（`ComposeMaterial3Flags.isCheckboxStylingFixEnabled` 开则 18dp，关则旧的 20dp，是宿主进程级的开关，不在这里），所以这里也没有。`textLinks`（2026-11-03 加，注册流程触发：设计系统的链接是半粗 + 主色，M3 只给主色），一份 Compose 的 `TextLinkStyles`，`Text` 里 `[文案](id)` 的颜色 / 字重 / 装饰按状态；空即主色、沿用正文字重。`bottomSheet`（2026-11-10 加，登录流程触发：设计系统的弹层是 `surface` 白底，M3 `ModalBottomSheet` 填 `surfaceContainerLow`，而这个角色在宿主主题里另有用途、不能改值），一份 `BottomSheetStyle`——`containerColor`、`contentColor`，都是 M3 `ModalBottomSheet` 自己的参数；`contentColor` 空时按 M3 的规则从所用的容器色推（`contentColorFor`），所以容器色给主题角色时一般只设它一个。`maxHeightFraction`（2026-11-23 加，登录流程触发：设计系统里撑满的弹层高约窗口的 90%，顶部露出遮罩；M3 的弹层按内容高度、最高到屏幕顶，没有这个参数）是弹层整体（含拖拽条与底部安全区）最高占窗口高度的比例，取值 (0, 1]，空即 M3；也就是弹层上方至少留出窗口高度的 (1 - 比例)，接近 1 时停在状态栏下。比例按页面所在窗口的高度算（`LocalWindowInfo`），不是页面自己的高度。它是上限不是高度：比它矮的弹层保持内容高度；键盘弹起时弹层顶部不动，内容缩到键盘上方。实现上限加在内容上而不是弹层外壳上——M3 把外壳收到的约束当作全屏来算停靠位置，限外壳会让弹层贴到顶部；内容的上限扣掉拖拽条与底部安全区，由内容收到的约束在布局时算出。设了它时内容不再让出状态栏（M3 缺省按弹层压住状态栏的多少给内容加顶部内边距，会随弹层位置变），弹层本来也到不了状态栏。宿主设的是缺省档；设计系统按场景分几档时（2026-11-24 加，登录流程触发：简单表单、选项列表 65%，复杂表单、多条件筛选 90%），页面在 `BottomSheet` 上写同名的 `maxHeightFraction`，含义相同、覆盖宿主值，各平台也都是每个弹层自己定档位（iOS 的 detent、Android `BottomSheetBehavior.maxHeight`、Flutter 的 `heightFactor`）。页面的值超出 (0, 1] 按 E5 上报并回落到宿主值；不认识它的旧宿主同样跳过这个 prop，弹层按宿主值显示。`dragHandle`（2026-11-24 加，登录流程触发：设计系统的弹层没有拖拽条）为 false 时不画 M3 的拖拽条，弹层仍可下滑、点遮罩、返回关闭；空或 true 即 M3。`contentPadding`（2026-11-24 加，同一件事的另一半）是弹层边缘到内容的留白，`PaddingValues`，空即不加。M3 的弹层是裸容器、不给内容留白，内容上方那 48dp 是拖拽条部件自己的高度（22 + 4 + 22），它同时充当了内容的顶部留白；去掉拖拽条，内容就从弹层上沿开始、落进上沿的大圆角里。留白是设计系统对所有弹层的规定，和去不去拖拽条是同一个决定，所以两者在宿主同一处写（如 `BottomSheetStyle(dragHandle = false, contentPadding = PaddingValues(top = 16.dp))`），页面不写：页面不知道宿主有没有拖拽条，自己留白换个宿主就错。它在高度上限之内——弹层停靠的位置不变，内容少掉这一段。`smallTextField`（2026-11-24 加，登录流程触发：设计系统的搜索框 40dp，表单输入框 48dp）是 `size="small"` 的 `TextField` / `Select` 用的那一档，字段同 `textField`、缺的取 `textField` 的；页面只写档位不写数字，与 MUI 的 `size`、Ant Design 的 small / middle / large、Material 的密度刻度同一个做法。M3 给前后图标槽至少 48dp（触控区），带图标的输入框因此到不了 40；小档的单行输入框所以封顶在「一行字高 + 上下内边距」与档位高度中较大的那个：图标槽被压到框高，24dp 的字形放得下，可点的尾部图标仍由 `IconButton` 向框外补足 48dp 触控区；字号放大时一行变高，上限跟着变，不裁字。常规档不封顶，多行输入框随内容长；带 `supportingText` 的也不封顶（它挂在框下、和框是同一个 M3 组件，封顶会把它挤掉），这样的小档输入框带图标时是 M3 的 48dp。`topAppBar`（2026-11-21 加，注册流程触发：设计系统的顶栏高 48、返回图标 32，每个页面都在重复写这两个数），一份 `TopAppBarStyle`——`height`、`backIconSize`，页面自己设了的以页面为准。`tabPager`（2026-12-07 加，交易列表触发：设计系统的类型标签从页面边距起、按文字宽度排开），一份 `TabPagerStyle`——`edgePadding`（第一个标签前的距离，M3 52dp）、`minTabWidth`（标签最小宽度，M3 90dp），只对 `scrollable` 的标签栏生效，等分标签栏没有这两项。`loading`（2026-12-14 加，宿主统一加载样式触发：宿主原生页面一律是 M3 圆环，页面里的 `Loading` 是 Expressive 的变形纹路，同一个 App 里两种转圈），一份 `LoadingStyle`——`indicator` 是枚举 `LoadingIndicatorKind`，在 M3 的两种不定进度指示器里选一种：`Expressive`（`LoadingIndicator`，空即它）或 `Circular`（`CircularProgressIndicator`）。选哪种是宿主设计系统的决定、和页面无关，所以宿主写一次，页面照旧只写 `<Loading>`，不加 prop；Flutter 的 `ProgressIndicatorThemeData.year2023` 也是在主题层切换指示器的新旧样式，调用处不动。`strokeWidth` 是圆环的线宽，即 M3 `CircularProgressIndicator` 自己的 `strokeWidth` 参数，空即 M3 的 4dp；M3 的 4dp 是按 40dp 的圆环定的，页面的 `Loading` 多在 14～24dp，宿主的小号圆环用更细的线时在这里设同一个值，两边就一样粗。线宽是固定值，不随尺寸变，与原生调用处的写法相同；Expressive 是实心形状，没有线宽。颜色仍取页面的 `color`。这些默认值**不进宿主快照**，页面不能依赖它们存在，只是外观。规则：一个组件变体一个槽位、用 M3 自己的类型、空即 M3；这条表会随组件变长（Flutter 的 `ThemeData` 有四十多个组件主题），长不可怕，规则乱才可怕。新字段的触发条件同上：设计系统与 M3 默认值的一处具体偏离，不是页面级定制。

```kotlin
CompositionLocalProvider(LocalTinyUIDefaults provides TinyUIDefaults(textField = TextFieldStyle(colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = MaterialTheme.colorScheme.onSurface)))) {
    TinyUIPage(…)
}
```

**最佳实践**：

- 页面按角色取色和文字样式（主色、错误色、次级文字、标题），不按具体色值；值是什么由宿主的主题决定
- 字面量留给本来就不随主题变的颜色（品牌色、图表色）；一个颜色如果将来要跟着深浅或宿主变，就值得成为主题的一部分
- 同一个角色在各页面用同一个 token，页面之间的一致性由主题保证，不靠各页面对色值

