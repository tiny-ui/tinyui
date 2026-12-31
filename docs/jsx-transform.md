# JSX 变换：CLI 把 TSX 编成 `h()` 调用的规则

- 状态：已定（2026-09-16）
- 来源：ADR-001 修订"thunk 写法改由编译器生成"、ADR-005 §4"CLI 只做 TS 擦除与 JSX → `h()`，source map"；运行时侧的接收形态见 [runtime-api.md](./runtime-api.md) §3
- 位置：`tinyui-cli` 在 esbuild 的 `onLoad` 里对每个 `.tsx` 先跑本文的 pass，再交给 esbuild 做 JSX → `h()`、TS 擦除与合并（[build-chain.md](./build-chain.md) §4.4 预留的出口）

## 1. 目标形态

业务写的是普通值，运行时收到的是可识别的动态包装：

```tsx
<Text text={"Count: " + count()} color={theme.primary} onClick={() => inc()} />
```

```js
h(Text, { text: thunk(() => ("Count: " + count())), color: thunk(() => (theme.primary)), onClick: () => inc() })
```

箭头函数体一律加括号：对象字面量 `style={{ padding: gap() }}` 不加括号会被当成语句块。

`thunk` 与 `h` / `Fragment` 一样由 CLI 注入 import（`tinyui-core`），业务文件里不出现。类型层面 `thunk<T>(fn: () => T): T`，所以 `.d.ts` 里 prop 类型按值声明（`text: string`），业务与组件作者都看不到包装。

## 2. 属性表达式的包裹规则

对 JSX 属性 `name={expr}` 逐个判定。先看属性名，再看表达式。

**按属性名，永不包裹**：`ref`、`key`、`children`。

**事件 handler**（匹配 `/^on[A-Z]/`）按下面的表达式规则走，这样 `onClick={ok() ? tap : undefined}`、`onClick={p.onClick}` 会跟着变（runtime-api.md §3.2；2026-12-24 改，此前永不包裹）。例外：整个表达式就是一次调用时不包（括号、`?.`、`as`、`satisfies`、`!` 不影响判定），只在建节点时求值一次。这种写法是在造 handler（`onClick={debounce(save)}`），包了以后组件每读一次 `p.onClick` 就重新造一个，防抖的计时也就丢了。同样的道理，条件里要用造出来的 handler，先在组件体里存成常量：`const tap = debounce(save)`，再写 `onClick={ok() ? tap : undefined}`。

**按表达式**（不进入函数体；对象 / 数组 / 模板字面量 / 条件 / 逻辑 / 二元表达式向内递归）：

| 表达式含有 | 结果 |
|---|---|
| 调用 `f()`、属性访问 `a.b` / `a[b]`、`new`、标签模板、可选链 | **包裹** |
| 只有字面量、标识符、运算符、箭头 / 函数表达式、JSX 元素 | 不包裹 |

判据同 Solid 的 `isDynamic`：signal 读取一定是调用或属性访问，纯标识符不可能是响应式的。误包（`Math.max(a, b)`）只多一个跑一次的 effect。

**字符串属性** `text="hi"` 与 `{...}` 里的字面量都是静态值。

判据看的是表达式的**形状**，不看值是不是函数：`format={(n) => n + "¥"}` 是函数表达式，不包，函数原样到达组件；`text={fmt(price)}` 是调用，包，哪怕 `fmt` 不是 signal（空跑一次的 effect 是唯一代价）。

| 写法 | 结果 |
|---|---|
| `text={label}` | 不包：标识符 |
| `text={"Count: " + count()}` | 包：含调用 |
| `text={`${a} / ${b}`}` | 不包：模板里只有标识符 |
| `text={cond ? a() : b()}` | 包：分支里有调用 |
| `style={{ padding: 8 }}` | 不包：对象里全是字面量 |
| `style={{ padding: gap() }}` | 包：整个对象包一层 |
| `text={props.title}` | 包：属性访问（`props` 上是 getter） |
| `text={Math.max(a, b)}` | 包：误包，一个空跑 effect |
| `onClick={() => save(p.id)}` | 不包：函数表达式 |
| `onClick={ok() ? tap : undefined}`、`onClick={p.onClick}` | 包：handler 跟着变 |
| `onClick={debounce(save)}` | 不包：整个表达式是一次调用，造 handler 只造一次 |
| `key={(t) => t.id}` | 不包：属性名在永不包列表 |

## 3. 编译期报错

以下写法在 `tinyui build` 时报错并指出位置，不产出：

| 写法 | 原因 | 改法 |
|---|---|---|
| `{...props}` 展开属性 | 展开会立刻求值 getter，丢失响应式 | 显式列出属性 |
| children 里的表达式：`{cond && <A/>}`、`{cond ? <A/> : <B/>}`、`{list.map(...)}`、`{value}` | children 创建后不可变（runtime-api.md §3.1） | `<Show>` / `<For>`；文本走 `text` prop。三元与 `&&` 的分支是 JSX 时，报错直接给出对应的 `<Show>` 写法 |
| 非空白的 JSXText：`<Text>hi</Text>` | 同上 | `<Text text="hi" />` |
| 函数返回的 JSX 的根是 `<Show>` / `<For>` / `<Keyed>` / `<>…</>`（含 `?:`、`&&` 的各个分支） | 页面、组件和 `Show` / `For` / `Keyed` / `AnimatedShow` / `BottomSheet` / `Dialog` 的渲染函数都要返回恰好一个节点，这几样放进的是父节点的 children，自己不是节点（runtime-api.md §3.1） | 外面包一层容器，如 `<Column>` |
| 返回 JSX 的函数在别的路径上返回字面量（`null`、`false`、字符串…）、数组、`cond && <A />`，或裸 `return;` | 同上：这些都不是一个节点 | 条件用 `<Show>`，多个节点包进一个容器 |
| `async` 函数返回 JSX | 组件同步构建，`async` 组件返回的是 Promise | `resource()` 取数据，`<Show>` 显示 |
| `import { thunk } from "tinyui-core"`、`import * as ui` 后的 `ui.thunk(…)`（`import type` 不算） | `thunk` 由本 pass 插入，手写的会再被包一层 | 直接写表达式，`text={count()}` |

后四条 2026-12-19 加：此前它们在挂载时才报 `must return exactly one node`，类型检查和构建都放行，是评测里 Agent 失败的主要来源（`evals/`）。判定只看语法：返回值的根（穿过括号、`as`、`satisfies`、`!`、`await`、`?:`、`||` / `??` 和逗号表达式）是 JSX，就要求它是一个节点，同一个函数里确定不是节点的返回值一并报；`Show` 等认的是从 `tinyui-core` 引入的名字（含改名与 `import * as`），同名的本地组件不受影响。任何返回 JSX 的函数都按这条判：JSX 只能写在属性、children 和这些返回值里，返回值不会落到别处。返回变量、调用结果的写法跟不到，仍由运行时报；同名的局部变量遮蔽了引入的 `Show` 时会误判，要做作用域分析才分得清，真实代码里没有遇到过，先不做。

报错末尾带 `(see node_modules/tinyui-core/docs/guide.md#<章节>)`（2026-12-19 加）：指向随包的页面指南里讲这条规则的那一节，正例在那里。路径是页面工程里一定有的、与报错的构建同一版本；Agent 读 `node_modules` 比打开网站上的链接可靠（Next.js 评测的观察）。章节名在 `transform.ts` 的 `GUIDE_SECTIONS`，由测试核对它们都是指南里的标题。

例外：

- children 里恰好一个箭头 / 函数表达式（`For` / `Show` / `Keyed` / `AnimatedShow` / `BottomSheet` / `Dialog` 的渲染函数）合法，原样传为 `children`
- `{props.children}`（一个标识符上名为 `children` 的属性访问；`props["children"]`、`make().children`、`a.b.children` 和带运算的写法都不算）合法：组件把自己收到的 children 转交给内置节点（runtime-api.md §3.1）

## 4. 元素类型

- 小写标签 `<text>` 不支持（不是 DOM），首字母大写视为标识符：`<Text>` 变成 `h(Text, …)`，`Text` 由 `tinyui-core` 导出，是值为 `"Text"` 的字符串常量（TS 允许字符串字面量类型的标识符做元素名，prop 类型从 `JSX.IntrinsicElements["Text"]` 查，由 schema 生成，roadmap C 组第 4 项）；宿主扩展 `<acme.ProductCard>` 变成 `h(acme.ProductCard, …)`，`acme` 由宿主 App 自己的类型包导出
- 类型检查用 `"jsx": "react-jsx"` + `"jsxImportSource": "tinyui-core"`：TS 从 `tinyui-core/jsx-runtime` 取 `JSX` 命名空间，业务文件不用 import `h`；产物仍由 esbuild 按 `jsxFactory: "h"` 生成（TS 只管类型，不参与产出）
- `<>…</>` 变成 `h(Fragment, null, …)`
- 组件 `<Row title={x()} />` 与内置元素规则相同：属性照 §2 包裹，运行时把 thunk 转成 getter 交给组件

## 5. source map

本 pass 用字符串局部替换生成 map，以内联 `sourceMappingURL` 交给 esbuild；esbuild 与自己的 JSX / 合并 map 组合后输出 `pages/<name>.js.map`，`sources` 指向原 `.tsx`。字节码保留行列（`--strip-source`），E1 / E2 的栈里是 `.js` 的行列，经 `.js.map` 回到 `.tsx`（[build-chain.md](./build-chain.md) §7）。

## 6. 实现（非契约）

用 `oxc-parser`（含 TSX 的 ESTree AST，napi 二进制）+ `magic-string`（局部替换 + map），只改属性表达式与做 §3 检查，不做整文件代码生成；JSX → `h()` 仍交给 esbuild。实现在 `packages/cli/src/transform.ts` 一个文件里。
