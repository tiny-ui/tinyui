# JS 运行时 API：`tinyui-core` v1

- 状态：已定（2026-09-16；2026-09-17 加 §2.6 `observable`、§1 命名规则，`createResource` 改名 `resource`、`host()` 改名 `manifest()`；2026-09-24 加 §11 兼容承诺，§9 删去 `version` 入口与 K0 版本核对，见 ADR-006 §2.11）；M1 的实现依据。系统说明见 [js-runtime.html](./js-runtime.html)，本文只放定义
- 来源：ADR-001（Signal、所有权）、ADR-002（桥入口、事务、错误）、ADR-004（ref + cmd、事件 payload）、ADR-005（组件函数必须同步、`resource`、原生 Promise）
- 范围：业务可见的 API、它们的精确语义、页面模块契约、以及运行时与 Kotlin 之间的桥入口（内部契约）。JSX 写法如何变成对这些 API 的调用见 [jsx-transform.md](./jsx-transform.md)；产出的 patch 形态见 [patch-protocol.md](./patch-protocol.md)

## 1. 一览

| 类别 | 导出 | 一句话 |
|---|---|---|
| 响应式 | `signal(init)` → `[get, set]` | 状态单元，`===` 判等，整体替换 |
| | `memo(fn)` → `get` | 派生值，读取时按需重算 |
| | `effect(fn)` | 副作用，依赖变化后在 flush 时重跑 |
| | `onCleanup(fn)` | 登记清理，随最近的 effect 或结构作用域执行 |
| | `untrack(fn)` | 读取但不订阅 |
| | `observable(init)` → 代理对象 | 对象 / 数组的属性级响应式，直接赋值 |
| | `unwrap(store)` | 取回代理背后的原始数据 |
| 节点 | `h(type, props, ...children)` → `Node` | 建节点 / 调组件，JSX 的目标 |
| | `Fragment` | 多个兄弟节点 |
| | `thunk(fn)` | 编译器包动态 prop 用；业务一般不手写 |
| 结构 | `For` | keyed 列表 |
| | `Show` | 条件分支 |
| | `Keyed` | 值一换就整块重建 |
| | `AnimatedShow` | 出现、消失带动画的 `Show`（§4.5） |
| | `BottomSheet`、`Dialog` | 弹层与居中的对话框：内容每次打开重建 |
| | `PullToRefresh` | 下拉刷新：`onRefresh` 返回的 Promise 落定时收起指示器（[pull-to-refresh.md](./pull-to-refresh.md)） |
| 命令 | `ref()` → `Ref`，`ref.cmd(name, args?)` | 对节点发一次性动作 |
| 异步 | `resource(fetcher)` / `resource(source, fetcher)` | 同步期建 signal，异步期写；`load()` 可等待 |
| | `action(fn)` → `[run, running]` | 不会和自己重叠的操作：在途时再调用直接丢弃 |
| | `actionLock()` | 几个 `action` 共用的一把锁 |
| | `setTimeout` / `clearTimeout`、`setInterval` / `clearInterval` | 全局，经宿主定时器实现（§7） |
| 页面 | `pageVisible()` | 页面是否可见（K1 `visible`） |
| | `manifest()` | Kotlin 下发的组件 / 能力清单 |
| 错误 | `HostError` | 宿主调用失败时 Promise 以它 reject，带 `code`（native-api.md §14），`http` 的还带 `status` / `headers` / `body`；也从 `tinyui-native` 导出 |
| 版本 | `VERSION` | 包版本 |
| 内部 | `internal.{call, query, send, onEmit, listen}` | core 与 `tinyui-native` 之间的桥契约（§9），业务不用 |

不在 v1：`createContext`、`ErrorBoundary`、`Suspense`、`Switch/Match`、`Index`、`Portal`、`lazy`。页内跨组件共享状态直接用模块顶层的 `signal` / `observable`（每页一个引擎，模块作用域就是页面作用域）。

**命名规则**（2026-09-17 定）：状态与异步原语一律无前缀小写（`signal` / `memo` / `effect` / `resource` / `observable`），不用 `create*`、`use*` 前缀——`use*` 会被读成 React hooks 的"每次渲染重跑"，而组件只跑一次；组件与结构原语首字母大写。`observable` 原拟名 `createStore`（Solid），改名因 "store" 留给 `tinyui-native` 的跨页 KV（业界 store 的主流含义）。

## 2. 响应式原语

### 2.1 `signal`

```ts
function signal<T>(init: T): [get: () => T, set: (next: T | ((prev: T) => T)) => void]
```

- `get()` 在 effect / memo 执行期间被调用即建立订阅；在 handler、回调、`untrack` 里调用只取值
- `set(next)`：`next === 当前值` 时什么都不做；否则写入并把订阅者标记为待重算。**写入立即可见**（紧接着 `get()` 返回新值），但订阅者不立即重跑
- `set(fn)`：`fn(prev)` 的返回值作为新值。signal 的值本身不能是函数
- 数组 / 对象按引用判等：`set([...list(), x])` 触发，`list().push(x)` 不触发

### 2.2 `memo`

```ts
function memo<T>(fn: () => T): () => T
```

- 惰性：创建时不算；第一次读取时算并缓存；依赖变化后标记为脏，下一次读取时重算。同一事务里 `setCount(1)` 之后立刻读 `double()` 得到 2
- 重算结果 `===` 缓存值时下游不重跑（2026-11-13 起属实；此前 memo 一变脏下游就重跑）：依赖变化只把 memo 与读它的 effect 标成「可能变了」，flush 时先重算 memo，值没变就到此为止——读它的 effect 不跑，下一层 memo 也不重算
- effect 同时直接读了一个被写的 signal 时照常重跑，与 memo 的结果无关

### 2.3 `effect`

```ts
function effect(fn: () => void): void
```

- 创建时**立即同步跑一次**（收集依赖）；此后每当任一依赖变化，在本事务的 flush 阶段重跑
- 重跑前先解绑全部旧依赖、执行本 effect 登记的 `onCleanup`，再重新收集。条件分支切换后不残留过期订阅
- 调度：待重跑的 effect 进 FIFO 队列，flush 按入队顺序跑；跑的过程中新入队的在同一次 flush 内继续跑；已被 dispose 的跳过。同一个 effect 在一次 flush 里被重跑超过 100 次视为更新环，抛 E2
- **必须在同步渲染期内创建**：即在 `mount`、`For` 建行、`Show` 切分支、`Keyed` / `AnimatedShow` / `BottomSheet` / `Dialog` 建内容、或另一个 effect 的执行期间。此外（异步回调、handler、`.then`）调用直接抛错（ADR-001 §3.7）
- 归属：创建时登记到当前 owner（根 / 行 / 分支）；在另一个 effect 执行期间创建的 effect 归属同一个 owner，不归属外层 effect（effect 不拥有 effect）

### 2.4 `onCleanup`

```ts
function onCleanup(fn: () => void): void
```

- 在 effect 执行期间调用：登记到该 effect，于它下次重跑前和 dispose 时执行
- 其余同步渲染期内调用：登记到当前 owner，于 owner dispose 时执行。写在页面组件函数体里就是"页面卸载"钩子，写在行组件里就是"行被删"钩子
- 渲染期外调用抛错

### 2.5 `untrack`

```ts
function untrack<T>(fn: () => T): T
```

执行 `fn` 期间不建立任何订阅。用于 effect 里"读一下但不想因它重跑"。

### 2.6 `observable`

```ts
function observable<T extends object>(init: T): T
function unwrap<T>(value: T): T
```

- `init` 必须是纯对象或数组，返回它的 Proxy；传入已是 observable 的对象原样返回。可在任何地方创建，不要求渲染期
- **读即订阅，按属性**：effect 里读 `state.user.name` 只订阅 `user` 对象上的 `name`；`Object.keys` / `for…in` / `JSON.stringify` 订阅键集合；`"k" in state` 订阅 `k` 这个键（增删它时重跑）
- **写即通知，直接赋值**：`state.user.name = "x"`、`state.list.push(x)`、`splice` / `sort` / `length = 0` / `delete` 都触发；`===` 同值写入不触发。写入时机与 `signal` 相同，在 flush 统一重跑，受同一个更新环检测
- 嵌套的纯对象 / 数组在第一次读到时才被代理，代理按原对象缓存：`state.list[0] === state.list[0]`。class 实例、`Map` / `Set` / `Date` 按值存放，不深追踪，只有替换引用才触发；冻结对象同样按值
- 存进去的对象被直接持有（不拷贝）：绕过 Proxy 改原对象不会触发
- 与 `For` 的配合：`each={state.list}` 时行 accessor `item()` 返回缓存的代理，行内绑定落到属性级——改一行的一个字段只重跑读了它的绑定，`For` 不重算；`push` / `splice` 触发一次 reconcile
- `unwrap(value)`：返回代理背后的原对象，并把嵌套的代理原地换回原对象；发请求体、打日志时用。非代理原样返回
- 分工：原始值用 `signal`；有独立变化字段的对象 / 数组用 `observable`；跨页共享走 `tinyui-native` 的 `store`（native-api.md §3）；`signal<T[]>` 整体替换仍合法。不做 `reconcile` / `produce` / 只读视图（roadmap D 组）

## 3. 节点与组件

### 3.1 `h`

```ts
type Node = /* 不透明句柄 */
function h(type: string | Component, props: Props | null, ...children: Child[]): Node
type Child = Node | null | undefined | false | Child[]
type Children = Node | undefined | Children[]    // 组件收到的 props.children
```

`type` 为字符串时是内置 / 宿主组件（`"Text"`、`"acme.ProductCard"`），为函数时是业务组件。

**内置节点**（`type` 为字符串）：分配 id，发 `c`；逐个 prop：

| prop | 处理 |
|---|---|
| `ref` | 把节点 id 填进 `Ref`，不过桥 |
| `on[A-Z]…` | 值是函数：存进 handler 表，发 `["p", id, name, true]`。`undefined` / `null`：没有 handler，不登记也不发。其他值抛 E2。`thunk` 包过的跟着变（§3.2） |
| `thunk(fn)` 包过的 | 建 effect 绑定：跑 `fn`，结果与上次 `!==` 时发 `p`（第一次总发）；结果是函数 / 对象 / 数组抛 E2 |
| 其余 | 静态值，发一次 `p`。允许 string / number / boolean / null / undefined（后两者都发 `null`，恢复默认）；函数、对象、数组抛 E2（prop 摊平，ADR-002），典型是 `text={fmt}` 忘了调用 |

内置 / 宿主节点的 prop 类型集是封闭的，因为它们全部要变成 patch、函数不过桥；这个限制**只在这里**。

children 展平（数组、`Fragment`、`null` / `false` 忽略）后按顺序发 `i`。**children 在创建后不可变**：结构变化只经 `For` / `Show` / `Keyed`，以及 `BottomSheet`、`Dialog`（§4.4）与 `AnimatedShow`（§4.5）的内容。

**业务组件**（`type` 为函数）：把 props 里 `thunk` 包过的项转成 getter 属性、其余原样复制（**任何值都合法，含函数、对象、数组**：render prop、格式化函数都是普通用法，它们不过桥）、children 放进 `props.children`，调用一次 `type(props)`，返回值原样作为本节点。组件函数：

- 只跑一次，函数体就是挂载逻辑；没有 `useEffect`，需要副作用用 `effect`
- 读 `props.title` 拿到的是实时值（getter），在 effect 里读会订阅；组件不该把它解构成常量再用
- 必须同步返回一个 `Node`。返回 Promise（`async` 组件）、数组、`null` 抛 E2；多根用 `Fragment` 时只能作为 children，不能作为组件 / 行 / 分支的根。返回的 JSX 写得出来的那几种（`async`、根是 `<Show>` / `<For>` / `<Keyed>` / `<>`）在构建期就报（[jsx-transform.md](./jsx-transform.md) §3）
- 不开作用域：组件本身在运行时不留任何东西
- 收到的 children 可以原样转交给内置节点：`<Column>{props.children}</Column>`，类型写 `children: Children`。这些节点在组件函数运行之前已经建好，转交只决定它们放在哪，不会再建一遍；所以同一份 children 只能放一处，要按条件显示就在外面包 `Show`

### 3.2 事件

handler 签名 `(payload: P) => void`，`P` 是该事件 schema 声明的扁平对象（ADR-004 §3.4），没有字段时为 `{}`。K2 到达时查 `handlers[nodeId + ":" + event]`，查不到静默忽略（节点已删的合法竞态）。handler 抛错走 E1：上报、不回滚、照常 flush。

一个节点同一事件只能有一个 handler。handler 可以按条件有无，写成普通的条件表达式（2026-12-24 加，#164）：

```tsx
<Row onClick={p.value === "" ? undefined : () => copy(p.value)}>
<Row onClick={p.onClick}>    // 组件把可选的 handler 往下传，调用方没给就不可点
```

- 条件里读到的状态变了会重新求值，派发时调用的总是最新的那个函数
- 只有「有 ↔ 无」变化时才发 `["p", id, name, true / false]`，换一个函数不过桥。标记为 `false` 的节点与从没有过 handler 的一样：不响应触摸、没有按压反馈、读屏不报可点
- 内置的 `BottomSheet`、`Dialog`、`PullToRefresh` 的 `onDismiss` / `onRefresh` 同样跟着变

### 3.3 `Fragment`

`h(Fragment, null, ...children)` 返回 `Node[]`，只允许出现在 children 位置。

## 4. 结构原语

### 4.1 `For`

```tsx
<For each={items()} key={(it) => it.id}>
    {(item, index) => <Row title={item().title} />}
</For>
```

```ts
interface ForProps<T> {
    each: T[]                                     // 编译器包成 thunk
    key: (item: T, index: number) => string | number
    children: (item: () => T, index: () => number) => Node
}
```

- `For` 自己不是节点，没有 Kotlin 侧对应：它是父节点 children 里的一个**可变长槽位**，行节点直接插进父节点。运行时给每个内置节点维护槽位表（静态 child 长度 1，`For` 长度 = 行数，`Show` 长度 0 / 1），`i` / `m` 的 index = 前面槽位长度之和 + 槽内位置，所以 `For` / `Show` 可以和普通兄弟节点混排、一个父节点可以有多个
- 因此 `For` / `Show` / `Keyed` **只能直接写在内置节点的 children 里**：不能作为组件的返回值、行根、分支根或页面根（这些位置要求恰好一个节点）。需要时外面包一层 `Box` / `Column`；违反时 `h()` 抛 E2
- 在一个 effect 里读 `each`，对新旧 key 序列做 keyed reconcile，只产出 `i` / `m` / `r`（算法与 bench `reconcileKeys` 一致）
- 建行：新建行 owner，在其中调 `children(item, index)`，返回值必须是一个 `Node`，插到对应 index。行 owner 由 `For` 持有，不挂在 `For` 的 effect 之下
- 删行：dispose 行 owner（解绑该行全部 effect、跑 cleanups、删 handler），发一条 `["r", 行id]`
- `item()` 是行内的 accessor：同一 key 的元素引用变了（`!==`）就更新，读它的绑定随之重算，行不重建。`index()` 同理。这是不用 `observable`、"整体替换数组"时仍能做到行级更新的机制
- key 重复抛 E2

### 4.2 `Show`

```tsx
<Show when={user()} fallback={() => <Text text="loading" />}>
    {(u) => <Text text={u().name} />}
</Show>
```

```ts
interface ShowProps<T> {
    when: T                                       // 编译器包成 thunk
    children: (value: () => Truthy<T>) => Node    // Truthy<T>：T 去掉假值
    fallback?: () => Node
}
```

- 同 `For`，`Show` 是父节点 children 里长度为 0 / 1 的槽位，分支根节点直接插进父节点
- 只在 `when` 的**真值性**变化时切分支：`user()` 从一个对象换成另一个对象不重建；从对象变 `null` 才切到 fallback
- 切换 = dispose 旧分支 owner + 发 `r`，再在新分支 owner 里调分支函数 + 发 `i`。再显示是全新的一套节点与 effect，不复用
- 没有 fallback 且条件为假时该位置为空
- `children` 收到 `when` 的 accessor（2026-11-12 加），与 `For` 的 `item()` 同理：分支在的时候它跟着 `when` 走，读它的绑定随之重算；类型已去掉假值，不用在分支里再读一遍 signal 加 `!`。`when` 变假的那一刻分支被拆，accessor 停在最后一个真值上，分支里的绑定与 `onCleanup` 读不到假值。用不到值时照旧写 `() => …`

### 4.3 `Keyed`

```tsx
<Keyed by={method()}>
    {(m) => <CodeInput method={m} />}
</Keyed>
```

```ts
interface KeyedProps<T> {
    by: T                                         // 编译器包成 thunk
    children: (value: T) => Node
}
```

- 同 `Show`，是父节点 children 里的一个槽位，长度恒为 1
- `by` 与上一次 `!==` 就重建：dispose 旧 owner + 发 `r`，在新 owner 里调 `children(by)` + 发 `i`。**任何值都算一个值**，`0`、`""`、`false`、`null` 也照建——它不看真假，只看换没换
- `children` 收到的是值本身，不是 accessor：这一份内容的寿命内它不会变
- 用在「东西一直在，换了一个就要从头来」：切标签换一个空输入框、换一个用户换一份表单。里面的 `signal`、输入框里的字、滚动位置都随之重来，不用页面逐个清

与 `Show` 的分工：`Show` 管有没有，值换了内容跟着更新、不重建；`Keyed` 管是不是同一个，不管有没有。两件事分开，是因为合在一起（按真假显示、又按值重建）时 key 恰好是假值就什么都不显示。业界同样分开的有 Svelte 的 `{#key}` 与 Compose 的 `key()`；React / Vue 的 `key` 属性靠整树比对，这里没有那一层。

### 4.4 `BottomSheet` 与 `Dialog`

```tsx
<BottomSheet open={account()} onDismiss={() => setAccount(null)}>
    {(a) => <AccountDetail account={a} />}
</BottomSheet>
```

```ts
interface BottomSheetProps<T = boolean> {
    open: T                                       // 编译器包成 thunk；真值即打开
    onDismiss?: () => void
    maxHeightFraction?: number                    // 高度上限占窗口的比例，(0, 1]；不设用宿主的（components.md §6）
    children: (value: Truthy<T>) => Node
}

interface DialogProps<T = boolean> {              // 2026-12-31 加
    open: T
    onDismiss?: () => void
    children: (value: Truthy<T>) => Node
}
```

两者只有外观不同，内容怎么建、怎么拆是同一份代码，下面以 `BottomSheet` 说：

- 它是一个组件，返回同名的内置节点（外观与收起行为见 [components.md](./components.md) §3）；节点的 `open` 是 `!!props.open`，children 是一个长度 0 / 1 的槽位
- `open` 变成一个真值、且与上一次读到的值 `!==` 时建内容：dispose 上一份的 owner + 发 `r`，在新 owner 里调 `children(value)` + 发 `i`，`value` 是这一刻的 `open`。由假变真、由一份数据换成另一份都算；`true` 到 `true`、同一个对象不算
- `open` 变假时什么都不拆：内容留给收起动画，到下一次打开或所在 owner dispose 时才拆
- 挂载时 `open` 为假就不调 `children`
- `children` 不是函数时抛 E2

这是 `For` / `Show` / `Keyed` 之外又一处开作用域的地方（ADR-001「作用域只开在结构边界」）。放在运行时而不是让页面用 `Show` 拼：「条件为假时留着、下次为真时换新」不是 `Show` 的语义，而每个弹层都需要它。

### 4.5 `AnimatedShow`

```tsx
<AnimatedShow when={notice()}>
    {(n) => <Text text={n().text} />}
</AnimatedShow>
```

```ts
interface AnimatedShowProps<T> {
    when: T                                       // 编译器包成 thunk；真值即显示
    children: (value: () => Truthy<T>) => Node
}
```

- 它是一个组件，返回同名的内置节点（动画与布局见 [animation.md](./animation.md) §6），所以能写在任何要一个节点的位置，不像 `Show` 只能放在内置节点的 children 里。节点的 `visible` 是 `!!props.when`，children 是一个长度 0 / 1 的槽位
- `when` 由假变真时，没有内容就在新 owner 里调 `children(value)` + 发 `i`；上一份还没拆就接着用它
- `value()` 是最后一个真值：`when` 换成另一个真值时它跟着变、内容不重建，变假时它不变
- `when` 变假时什么都不拆。节点播完退场发 `onHidden`，这时 `when` 仍为假才 dispose 内容的 owner + 发 `r`；所在 owner dispose 时同样拆
- `children` 不是函数时抛 E2

## 5. `ref` + `cmd`

```ts
function ref(): Ref
interface Ref { cmd(name: string, args?: Record<string, string | number | boolean | null>): void }
```

`<LazyColumn ref={list} />` 后 `list.cmd("scrollTo", { index: 0 })` 往本事务的 patch 推 `["x", id, "scrollTo", {"index":0}]`。语义见 ADR-004 §3.2：一次性、晚于组合、无回执。未绑定节点时调用抛错。

## 6. `resource`

```ts
function resource<T>(fetcher: () => Promise<T>, options?: ResourceOptions<T>): [data, actions]
function resource<S, T>(source: () => S, fetcher: (source: S) => Promise<T>, options?: ResourceOptions<T>): [data, actions]

type data = () => T | undefined
interface ResourceActions<T> {
    loading: () => boolean
    error: () => unknown
    load: () => Promise<T>
    refetch: () => Promise<T>
}
interface ResourceOptions<T> { lazy?: boolean; initial?: T }
```

```tsx
const [todos, { loading, error }] = resource(() => api.todos());                       // 进页就取
const [rules, rulesState] = resource(() => i18n.locale(), () => api.passwordRules());  // 语言变了重取
const [codes, codesState] = resource(() => api.callingCodes(), { lazy: true });        // 用到才取

const loaded = await rulesState.load();                                                // 提交时等结果
```

- 创建时（同步渲染期）建三个 signal 并**立即**调一次 `fetcher`，`loading` 为 true；`lazy` 时不调，等第一次 `load()` / `refetch()`
- Promise 落定时写 `data` / `error`、`loading` 置 false。落定发生在 K3 之后的微任务排空期，所以写入与随后的 flush 在同一事务
- **只认最新一次**（2026-11-13 改；此前按到达顺序覆盖）：更早的请求后到，结果丢弃，不写 signal
- `load()`：要数据、需要时才取。已经取到就直接给；有请求在途就并进去，不重复发；没取过或上次失败才发一次。失败以 `error()` 里的那个值 reject。用在 handler 里——点提交时数据可能还没到，`await` 它
- `refetch()`：不管有没有都重取；落定方式同 `load()`。此前返回 `void`
- 两者返回的 Promise 跟的是**最新**那次请求：新请求一发起，正在等旧请求的调用方就改跟新请求，拿到的是它的结果——旧请求迟迟不落定也不耽误他们
- `source`：在一个 effect 里读，值与上次 `!==` 就作废已取到的数据并重取，`fetcher` 收到这个值。`lazy` 且还没被要过数据时只作废、不取。它不看真假，「先不取」用 `lazy`
- `initial`：第一次结果到来之前 `data()` 的值。它不算取到过，`load()` 仍会去取（`cached` 用它放上一次存下的值）
- 所属 owner 已 dispose 后落定的结果不写 signal；`load()` 的 Promise 照常落定
- rejection 写进 `error()`；没人 `await` 的失败不进 E7

数据获取一律走它，不写 `async` 组件（§3.1）。业界同类：Solid `createResource(source, fetcher)`、TanStack Query 的 `enabled` 与 `refetch()` / `ensureQueryData()`、SWR 的条件 key、Vue `useAsyncData` 的 `immediate` 与 `execute()`——都有依赖、延迟发起、可等待的重取、只认最新结果这四样。

### 6.1 `action`

`resource` 管读，`action` 管写：按钮点下去做的那件事（提交、发验证码），同一时间只该有一次在跑。

```ts
function action<A extends unknown[], T>(fn: (...args: A) => Promise<T> | T, options?: { lock?: ActionLock }): [run, running]

type run = (...args: A) => Promise<T | undefined>
type running = () => boolean

function actionLock(): ActionLock
interface ActionLock { held: () => boolean }
```

```tsx
const [submit, submitting] = action(async () => {
    const r = await api.register(form());
    if (!r.ok) return toast(r);
    navigation.replace("signup/done");
});

<Button enabled={!submitting()} onClick={() => void submit()} />
```

- `run(...)` 调用时**同步**判断：没有在途的就调 `fn`，`running()` 置 true；有在途的，这次调用直接丢弃，不调 `fn`、不并入在途的那次，返回的 Promise 以 `undefined` 落定。连点两下第二下落空靠的是这个判断，不是按钮的 `enabled`（置灰要等下一次 flush 才到界面）
- `fn` 落定后复位，正常返回和抛错都一样；`fn` 的返回值是 `run` 的结果，抛出的错误原样交给 `run` 的调用方（同步抛出的也是）。不存 `error` 状态：失败怎么提示由 `fn` 自己定。事件 handler 里通常写 `void submit()`，不接返回的 Promise，所以**失败要在 `fn` 里处理掉**：让它抛出来就是一个没人接的 rejection（E7）
- 前置校验写在 `fn` 里靠前的位置即可，不通过就 `return`
- **共用一把锁**：几个操作不该同时进行时（登录页的三种登录方式），`const busy = actionLock()`，各自 `action(fn, { lock: busy })`。其中一个在跑时，另外几个的调用同样被丢弃；`busy.held()` 是「有任何一个在跑」，`running()` 仍只说自己。不给 `lock` 就是一个操作一把锁，互不影响
- 所属 owner 已 dispose 后落定：不再写 signal，`run` 的 Promise 照常落定；dispose 之后再调 `run` 什么都不做，返回 `undefined`。锁按它自己的 owner 算：页面建的锁被某个分支里的 action 持有，分支拆掉后操作落定，`held()` 照常复位
- `lock` 只收 `actionLock()` 的返回值，别的对象在创建 action 时报错
- 只能在同步渲染期创建，同 `resource`
- 不做重试、超时、乐观更新，也不和 `Button` 自动绑定

业界同类：TanStack Query `useMutation` 的 `isPending`、React `useTransition` / `useActionState` 的 pending、Solid Router `action` + `useSubmission`、VueUse `useAsyncState`。它们多数允许并发调用、只报告状态；这里把「在途时丢弃」做成默认，因为页面上要的几乎总是它。

## 7. 定时器

`setTimeout(fn, ms)` / `clearTimeout(id)` 为全局函数，由运行时经 J3 `timer.schedule` 实现，id 与 J3 的 cbId 同一空间。回调在 K3 到达的那次事务里执行；回调里创建 effect 抛错（§2.3）。页面卸载即引擎关闭，未触发的定时器随之消失。

`setInterval(fn, ms)` / `clearInterval(id)` 同为全局函数（2026-12-17 加，第一个需要的页面触发：按浏览器环境写的第三方库直接调用它），是 `setTimeout` 的一条链，不占新的桥名字：

- 每次触发是一次独立的事务，规则同 `setTimeout` 的回调
- 先排下一次、再调回调：回调抛错不会让它停下，回调里 `clearInterval` 立刻生效
- 间隔不补偿：实际周期是 `ms` 加一次过桥和回调的时间，不能拿它计时，计时看 `Date.now()`
- id 与 `setTimeout` 同一空间，`clearTimeout` 与 `clearInterval` 可以互换，与 web 一致

## 8. 页面模块

```ts
// pages/home.tsx
export default function Home(props: HomeProps): Node { … }
```

- `default` 导出是一个组件函数，K1 `mount` 时在根 owner 里调用一次；返回的节点作为页面根挂到 Kotlin 侧的根容器（id 0）
- `props` 是 `navigation.push` 传来的 JSON 对象，静态，不响应式
- 顶层 `await` 只允许等同步就绪的东西（ADR-005），模块求值时仍 pending 由 K0 拒绝
- `pageVisible()` 是一个 accessor，K1 `visible(bool)` 更新它，可在 effect 里订阅；Kotlin 侧由 `TinyUIPage` 跟随 Lifecycle 的 START / STOP 发 `visible`（前后台切换、被其他页面覆盖都算，app-model.md §2）
- 卸载：根 owner dispose（跑业务的 `onCleanup`），不产出 patch，随后引擎关闭

## 9. 桥入口（运行时 ↔ Kotlin 的内部契约）

业务不可见，是 `tinyui-core` 与 `compose/` 之间的接口；改动两侧同一 PR。

**Kotlin → JS**：运行时模块求值时挂 `globalThis.__tinyui`，Kotlin 在 K0 之后取它一次并持有。

| 入口 | 签名 | 说明 |
|---|---|---|
| K1 | `mount(page: Function, propsJson: string, hostJson: string)` | `page` 是页面模块的 `default` 导出（Kotlin 以 `JsRef` 传入）；`hostJson` 为 ADR-003 的类型 / 能力清单 `{ components: { [type]: { props: string[], events: string[], commands: string[] } }, capabilities: string[] }` |
| K1 | `unmount()` / `visible(v: boolean)` | |
| K2 | `dispatch(nodeId: number, event: string, payloadJson: string)` | |
| K3 | `resolve(cbId: number, resultJson: string)` / `reject(cbId: number, errorJson: string)` | `errorJson` 为 `{ code: string, message: string }` |
| K5 | `emit(topic: string, payloadJson: string)` | |

每个 K 入口在 Kotlin 侧是同一次 `withEngine` 里的**两次调用**：先调入口函数，再调 `flush()`（理由见 [js-runtime.html](./js-runtime.html) §2）。

| 入口 | 签名 | 说明 |
|---|---|---|
| — | `flush()` | 每个 K 入口之后调一次；`mount` 之后也要调（首帧 patch 在这里发出） |

**JS → Kotlin**：Kotlin 在 K0 之前用 `registerFunction` 注册全局函数（quickjs-kmp 只注册平坦的全局名）。

| 入口 | 全局名 | 签名 | 说明 |
|---|---|---|---|
| J1 | `__host_apply` | `(patchJson: string) => void` | 每次 flush 至多一次；patch 为空时不调 |
| J2 | `__host_query` | `(name: string, argsJson: string) => string` | 白名单同步查询；结果一律是 JSON 文本，JS 侧 `JSON.parse` |
| J3 | `__host_call` | `(name: string, cbId: number, argsJson: string) => void` | 结果经 K3 |
| J4 | `__host_send` | `(name: string, argsJson: string) => void` | 即发即忘 |
| J5 | `__host_report` | `(kind: "E1", detailJson: string) => void` | 运行时捕获但不中断事务的业务错误 `{ entry, message, stack }`；`console.*` 走引擎 logger |

`tinyui-native` 是这五个全局的类型化封装（`http.get` = `__host_call("http.get", …)` 包成 Promise），经 core 的 `internal.{call, query, send, onEmit, listen}` 调用；业务不直接碰 `__host_*` 也不碰 `internal`。`internal` 留在主入口而不是子路径 `tinyui-core/internal`：运行时模块按名字注册进引擎的模块表，子路径会成为第三个模块名，要么再注册一个模块、要么被打进 native 的字节码而复制一份 core 的模块状态（pending 表分裂）。

错误分类的运行时侧行为（ADR-002 §3.5）：

| | 运行时做什么 |
|---|---|
| E1 handler / 回调抛错 | `dispatch` / `resolve` / `reject` / `emit` 内 catch → `__host_report("E1")` → 入口正常返回，Kotlin 照常调 `flush()` |
| E2 渲染期抛错 | `mount()` 或 `flush()` **直接抛出**（`JsException` 带 JS 栈），运行时先清空 patch 缓冲；Kotlin 不再调 `flush()`，判页面失败。宿主收到的 kind 分两种：页面挂载完成之后（事件、回送、推送引起的 flush）是 `E2`；挂载期间抛的与加载失败归在一起，是 `E6`。本文各处说「抛 E2」指的是这类渲染期错误，首帧发生时宿主看到的是 `E6` |
| E3 `reject` 到达 | 对应 Promise reject 为 `HostError`，其 `stack` 是 J3 调用点（`call()` 时记下），不是 `reject` 到达处；无人 catch 走 E7（引擎的 unhandled rejection 回调，Kotlin 侧接） |
| E4 `__host_query` 抛错 | 在 JS 里是普通异常，落入 E1 |
| E7 未处理 rejection | quickjs-kmp `onUnhandledRejection` → Kotlin `PageError("E7")`，页面继续 |

Kotlin 侧的统一上报对象 `PageError` 与栈回映射见 [build-chain.md](./build-chain.md) §7。

## 10. 与 ADR 的差异说明

- ADR-001 §5 写"动态 prop 写成 `() => …` thunk"，本文改为编译器生成 `thunk(fn)` 包装、组件侧以 getter 读取；运行时接口仍是"函数型动态 prop"，只是多了一层可识别的包装（区分动态 prop 与 `For` / `Show` 的 children 函数）
- ADR-002 J 入口写成 `__host.apply` 等方法，本文改为平坦全局名，原因是 quickjs-kmp 的 `registerFunction` 只注册全局函数
- ADR-004 的 `argsJson` 在 patch 里是内嵌 JSON 对象，不是字符串（整条消息本来就是 JSON）

## 11. 兼容承诺

运行时随宿主（ADR-006 §2.11）：页面用构建时的 tinyui 版本编出，在这个版本及以上的宿主上都要能跑。所以：

**运行时公开面只增不删、不改语义。**（2026-11-12：`BottomSheet` 的 children 由静态节点改为函数，是一次有意的破坏，见 [components.md](./components.md) §3；本节的承诺是否改写另议。） 公开面 = 编译器注入的 `h` / `Fragment` / `thunk`（[jsx-transform.md](./jsx-transform.md)）、§1 列出的 API、内置组件的 schema（[components.md](./components.md)）。破坏性修改只能加新名字，或升 major；1.0 之前不允许破坏，真要破坏即发 1.0。升 major 后旧 major 构建的页面被客户端判不兼容（updates.md §1.1），宿主须加 `hostVersion`。

挡住的改动：内置组件 prop 改名或改义；删除已公开的 API；改编译器注入函数的调用约定。§9 的桥入口是运行时与 Kotlin 之间的内部契约，两侧同一 PR 改、随同一个库版本发，不在此列。
