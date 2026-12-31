# JS 桥接 UI 框架 · 设计文档

基于 QuickJS（经 quickjs-kmp 接入）与 Compose Multiplatform 的 UI 框架：业务页面用 JS 写声明式组件，Android / iOS 双端由 Compose 渲染。热下发见 [ADR-006](./adr-006-hot-updates.md)。本目录是各项关键技术选型的决策记录（ADR），一项决策一个文件；本文只放各决策共享的背景，不重复写进单项 ADR。

要把 TinyUI 接进自己的 App，先读 [接入指南](./integration.md)：它按操作顺序写，细节再链回这里的各篇。

## 框架定位

- **逻辑和 UI 描述都在 JS**：JS 侧维护组件树与状态，产出节点树 / patch；Kotlin 侧只负责把 patch 映射到 Compose 原生组件（Text / Column / LazyColumn …）
- **业务感知是声明式组件**：写法接近 React / Solid 的组件函数 + JSX，语言目标 ES2025，构建期只做 TS 擦除与 JSX → `h()`，预编译成 ES 模块字节码内置在 App 里
- **渲染不自己画**：直接映射到 Compose 组件，双端一致性由 CMP 保证

## 引擎约束（所有选型的前提）

引擎为 QuickJS（bellard/quickjs，版本 2026-06-04，ES2025），经 quickjs-kmp 接入。2026-09-15 由 MicroQuickJS 切换而来（[ADR-005](./adr-005-engine.md)）；ADR-001～004 中提到的 ES5 / 无 Proxy / 固定堆等约束均为切换前的历史背景，已在各处标注。

| 约束 | 对设计的直接影响 |
|---|---|
| ES2025，无 JIT，纯解释 | 业务 TS 零降级；性能量级见 ADR-005 §3.1（单次更新 + flush 约 3 µs，1000 行挂载约 15 ms） |
| 有微任务队列，但没有事件循环；JS 的每次执行都是宿主调进来的 | 宿主调用返回前排空微任务再 flush，"一次 K 入口 = 一个事务"的边界不变 |
| malloc 分配 + 引用计数 + 环检测 GC；`JS_SetMemoryLimit` 限额；一个 Runtime 基线约 4～8 MB（含 1000 行页面） | 每页一 Runtime，返回栈深页要有回收策略 |
| 原生 ESM，loader 回调 | 运行时与页面都是模块字节码，引擎侧只解析预注册的裸说明符 |
| 没有 `Intl`、DOM、`fetch` | 格式化、网络、存储走 `tinyui-native` |
| 值跨界只走原始类型 / 字符串 / JSON，Kotlin 永不持有 JSValue（句柄表） | JS 侧节点就是整数 id；树 / patch 以 JSON 字符串过桥 |

## 总体运行模型

```
JS                                   桥                          Kotlin
组件函数只跑一次，建出节点表          __host.apply(json)   →       NodeTree.apply：patch 写入
状态变化 → 只重算受影响的绑定                                     SnapshotStateMap / List
→ 攒 patch，本次宿主调用返回前 flush   ←  __dispatch(id, event)     Compose 重组做最小刷新
```

- JS 不做整树 diff，Kotlin 不做任何比对：两边都只处理"真正变了的那几个属性"（详见 [ADR-001](./adr-001-reactivity-model.md)）
- 每次 K 入口结束前先排空微任务（Promise 回调在同一次宿主调用内跑完），再 flush
- 结构变化只发生在 `For`（keyed reconcile，限于单个父节点的子列表）、`Show`、`Keyed`（值一换就重建）、`AnimatedShow`（播完退场才拆）和 `BottomSheet`、`Dialog` 的内容（每次打开重建）里
- 文本输入、滚动位置等高频交互状态**默认留在 Kotlin 侧自治**，JS 只收 `onChange` 通知，需要改时发命令（`x` op）而非回写 prop——避免受控组件跨桥往返造成的输入卡顿（详见 [ADR-004](./adr-004-events-and-input-ownership.md)）

## 决策索引

| 编号 | 主题 | 状态 | 结论 |
|---|---|---|---|
| [ADR-001](./adr-001-reactivity-model.md) | 状态管理与更新模型 | 已定（2026-09-14，所有权 / 清理 2026-09-15 补定） | 运行时 Signal（细粒度绑定），不做 vdom diff，不走编译期静态依赖；作用域只开在结构边界，同步渲染期外创建 effect 抛错 |
| [ADR-002](./adr-002-bridge-communication.md) | JS 与 Kotlin 通信机制（含序列化） | 已定（2026-09-15） | 双向入口 5 + 5；JS 专用线程、K 入口不等待；一次 K 入口一个事务；每页一个引擎；错误八类一个 sink；JSON 文本载荷 |
| [ADR-003](./adr-003-kotlin-node-tree-and-registry.md) | Kotlin 侧节点表与组件注册 | 已定（2026-09-15） | 节点即重组单元；JS 线程直接写快照状态、主线程只重组；App 级注册表 + 清单下发；prop / event schema 写入时转换 |
| [ADR-004](./adr-004-events-and-input-ownership.md) | 事件与输入状态归属 | 已定（2026-09-15） | 事件三分（离散 / 流式输入 / 连续），60 fps 状态留 Kotlin；新增 `x` 命令 op（ref + cmd）；文本框 initial prop + 命令 + 事件，不受控回写 |
| [ADR-005](./adr-005-engine.md) | JS 引擎选型 | 已定（2026-09-15） | MicroQuickJS → QuickJS（ES2025，经 quickjs-kmp）；原生 ESM 必选；不降级 ES5；热下发不在本期（2026-09-18 起见 ADR-006） |
| [ADR-006](./adr-006-hot-updates.md) | 热下发 | 已定（2026-09-18，2026-09-19 补服务端与签名、改多包模型，2026-09-24 运行时随宿主） | App 由 N≥1 个包组成，包名进模块名与 URL，各包独立发布回退；整包原子、下次启动生效；运行时随宿主、包只含页面，包的 tinyui 与宿主同 major 且不高于宿主即可跑；宿主 `hostVersion`（宿主对页面承诺的版本，不是 tinyui 版本）为兼容键；内置包是地板，下发页失败即回退并拉黑；`tinyui-updates` 独立 artifact，核心不绑定网络与调度（宿主给 `fetch`、决定何时检查），另带可选的 `ktorFetch`、`UpdatesScheduler` 与 `UpdatesPage`；投递两次 GET、发布 PUT；manifest 签名 ECDSA P-256，密钥按包、公钥随包进 manifest；服务端 `tinyui-updates-server` 独立开源仓、CF 为主可私有化，托管 `updates.tinyui.app`；契约见 [updates.md](./updates.md)，实施计划见 [updates-plan.md](./updates-plan.md) |
| [ADR-007](./adr-007-host-boundary.md) | 框架职责边界 | 已定（2026-09-25） | 判据"改它要不要宿主发版"：能随包变的都进包；框架自己实现网络、存储、包内 i18n、toast / 对话框、打开链接、`Icon` / `Loading`、埋点门面与会话；宿主只提供标准接口的实现（网络通道、语言、会话、埋点出口、链接打开器），`host.call` 与宿主组件兜底；页面按请求选网络通道；删 `HostServices`；core 库放开零 I/O |

## 命名

框架名 **TinyUI**（2026-09-15 定，接续 2021 年同名项目的方向）。三种拼写各有固定位置，不随手混用：

| 拼写 | 用在哪 | 理由 |
|---|---|---|
| **TinyUI** | 品牌与行文：文档标题、README 首行、日志前缀、对外提及 | 大小写体现 Tiny + UI 两个词 |
| **tinyui** | 所有机器标识符：GitHub 仓 `tiny-ui/tinyui`、Maven `app.tinyui:tinyui`、Kotlin 包 `app.tinyui`、CLI 命令、环境变量前缀 `TINYUI_`、目录名 | 无连字符是唯一在每种标识符里都合法的形态；避开 npm 上他人的 `tiny-ui` React 库 |
| **tiny-ui** | 仅 GitHub 组织名 `github.com/tiny-ui` | 2021 年同名项目建的组织沿用（2026-09-20 仓库转入），组织名不再改；仓名仍是 `tinyui` |
| **app.tinyui** | Maven group 与 Kotlin 根包（2026-09-20 起，此前 `wang.harlon`） | 反转域名 tinyui.app，Central 命名空间按域名验证；先例 `app.cash.*` |
| **tinyui-core / tinyui-native / tinyui-cli** | 仅 npm 包名（也是引擎里的运行时模块名） | 无 scope；`tinyui-` 前缀粘连、功能词用连字符接 |

npm 裸包 `tinyui` 不可用：npm 防仿冒规则判定其与已有的 `tiny-ui` 过于相似（2026-09-15 实测 E403）；scope `@tiny-ui` 是他人 2017 年起的用户 scope（`@tiny-ui/components`），`@tinyui` 是他人的空 org，2026-09-18 定为无 scope 的 `tinyui-*`。`tiny-ui` 本身是活跃维护的 React 组件库（2026-03 发 1.0，GitHub 233 star），转让与争议均无望，裸名不再追。同日在 npm 建了免费 org **tinyui-app**（与域名对齐，仅占位防蹭，暂不发包；账号 whlong 为 owner）。域名 **tinyui.app** 已于 2026-09-15 在 Cloudflare Registrar（个人账号）注册，自动续费 $14.20/年，DNS 在 Cloudflare。

业界对照（2026-09-16 核对 24 个带 UI 的库，仓名 / 包名取自 GitHub API 与各包管理器，品牌拼写取官网 `<title>`）：机器标识符粘连 13 个（headlessui、fluentui、onsenui、gioui、heroui、daisyui、tamagui、nicegui、imgui、egui、baseui、primeng、SwiftUI）、连字符 8 个（material-ui、chakra-ui、radix-ui、semantic-ui、jquery-ui、kendo-ui、element-plus、ant-design）、其余为 `nuxt/ui` 这类单词形。连字符一派集中在老项目，近几年新库几乎都粘连。"品牌分词 `Xxx UI`、标识符粘连 `xxxui`"与本项目完全相同的组合有 Headless UI、Fluent UI、Onsen UI、Gio UI 四例；品牌与标识符脱钩更是常态（Material UI ↔ `@mui`，Base Web ↔ `baseweb` 仓 ↔ `baseui` 包），所以 npm scope 单独带连字符不算异类。

## 仓库结构

单仓 `tiny-ui/tinyui`（2026-09-15 定）：两侧契约（patch 协议、schema → TS 类型）在一处，一次 PR 同时改两侧，示例 App 直接联调；代价是一个仓里同时有 Gradle 与 pnpm 两套工具链。

```
tinyui/
├── docs/               README、ADR、roadmap
├── packages/           所有 npm 包，目录名 = 包名去掉 `tinyui-` 前缀（pnpm workspace）
│   ├── core/           tinyui-core    JS 运行时（signal / effect / owner / h / For / Show / ref + cmd）+ 内置组件的 TS 类型（由 schema/ 生成，无运行时代码）；作为 ES 模块字节码内置
│   ├── native/         tinyui-native  业务调用的宿主能力 API（http / storage / toast / navigation / i18n …，即 ADR-002 的 J2 / J3）
│   └── cli/            tinyui-cli     构建工具：TSX → h()（ES2025）→ 每页一个 ESM 模块字节码，`tinyui build`；`tinyui bundle` 产签名后的热下发目录，`tinyui keys generate` 产签名密钥对
├── compose/            app.tinyui:tinyui  KMP 库（Compose Multiplatform 侧）：节点表、注册表、桥、内置组件；依赖 quickjs-kmp
├── updates/            app.tinyui:tinyui-updates  KMP 库：热下发的校验、落盘、选择、回退（ADR-006 §2.4），依赖 compose/
├── schema/             内置组件 schema 的唯一真值（TS DSL）→ `pnpm schema` 生成 packages/core 的类型与组件参考（`docs/`，随包发布）、compose/ 的注册 schema；`examples/` 是每个组件的示例
├── sample/             示例 App，M1 Counter / M2 列表页在这里跑
│   ├── js/             包 `sample` 的页面源码（pnpm workspace 成员），shared 的 Gradle 任务调 CLI 编成字节码打进 Compose 资源
│   ├── js-extra/       包 `sample-extra`：第二个包，演示多包热下发（docs/updates.md §0）
│   ├── shared/         KMP 模块：App() 与 iOS 入口，出静态 framework（AGP 9 不允许 application 与 KMP 插件同模块）
│   ├── androidApp/     Android 壳（纯 com.android.application）
│   └── iosApp/         Xcode 壳
├── evals/              Agent 评测集：给编码 Agent 一个页面工程和一句需求，无头挂载它写出的页面并判分（见 evals/README.md）
├── bench/              响应式模型与引擎 benchmark（引擎现场编译进 .engine*/，见 bench/README.md）
└── build-logic/        Gradle convention plugins
```

命名依据：
- `packages/`：npm 生态惯例，`pnpm -r` 零配置；目录名与包名一一对应
- `core`：主包，业务 `import from "tinyui-core"`；内置组件类型并入而不单独成包（只有 `.d.ts`，不值得多一个依赖；宿主 App 自己扩展的组件类型由它自己的 schema 生成到它自己的包里，不经过本仓）
- `native`：回答业务的问题"怎么调原生"；与 `core` 互补——core 是 JS 世界里的东西，native 是伸到 JS 外面的手。否掉 `host`（与运行时视角的"宿主"一词混）、`platform`（泛）、`capabilities`（长）
- `compose/`：直说它是 Compose Multiplatform 那一侧，将来若有第二渲染端可并列扩展；否掉 `host/`（运行时视角的词不适合做目录）、`library/`（多生态仓里"library of what"不清）、`container/`（国内直觉好但海外联想 Docker）、`kmp/`（说构建方式不说职责）
- `schema/`：两侧共同真值，独立顶层目录以体现"契约在中间"
- `sample/`：Gradle 工程按 Android / KMP 惯例叫；`bench/`、`build-logic/` 沿用现有

本地联调 quickjs-kmp：`local.properties` 写 `quickjs-kmp.dir=<仓路径>` 即 composite build 从源码构建，坐标映射由该仓 `gradle/composite-substitutions` 声明；CI 无 `local.properties`，解析 Maven 版本（catalog `quickjsKmp`）。

约定：顶层的源码目录就是上面这八个（另有 Gradle 自己的 `gradle/`）；新 npm 包进 `packages/`；Kotlin 侧只有独立发 artifact 的库才占顶层目录（`updates/`，ADR-006 §2.4）。ADR 文本中的"宿主"仍指 Kotlin 侧这一运行时角色，与目录名 `compose/` 不冲突。

### `compose/` 的 Kotlin 包

公开声明按「读它的人在做哪件事」分四个包，每件事对应一份文档（2026-11-06 定；`dev` 2026-12-08 加）：

```
app.tinyui              接入页面（native-api.md）：TinyUI、TinyUIHost、TinyUIPage，宿主接口，页面的运行与错误，
                        页面的契约 PageContract（挂载时要用，所以在这一层）
app.tinyui.components   写组件（components.md）：schema、注册表、NodeScope、节点表、主题 token、TinyUIDefaults；
                        内置组件的入口 registerBuiltins()，实现在 components/impl
app.tinyui.bundle       发包（updates.md）：Bundle、BuildManifest，以及兼容性检查 PackageCheck、HostSnapshot
app.tinyui.dev          开发服务的宿主侧（dev-server.md）：DevPackages、DevPage、DevStatusLine
```

- 放置规则只有一条：一个声明是哪件事要用的，就进哪个包；两件事都用的，进靠下的那个。依赖方向是 `components` ← `app.tinyui` ← `bundle` ← `dev`（`bundle` 也用 `components`，`dev` 也用 `app.tinyui`），不成环。
- 「宿主实现的」和「跑页面的」不再分包。试过 `host` / `page` 两个包（#83 的前半段），撤回了：宿主接口的签名带着 `PageContext`，`PageSink` 的参数是 `PageError`，这条线从同一个读者的同一批签名中间穿过，分开之后每个类型都要单独讨论归属。同理，`schema` 与 `node` 并入了 `components`：读者是同一个人。
- 不设 `internal` 子包：内部实现和它服务的公开类型放在同一个包里，靠 `internal` 修饰符区分。唯一的例外是 `components/impl`，二十几个内置组件的实现放在一起会把组件的公开契约淹掉；里面的顶层声明全是 `internal` 或 `private`。
- 公开的只有文档里交给读者用的入口。框架自己驱动页面用的那些是 `internal`：`PageHost` 的构造、生命周期与 K 入口（宿主只从 `TinyUIPage` 的 `onHost` 拿到它，用 `emit` 和 `failure`）、节点表 `NodeTree`、`ComponentRegistry` 的 `Render` 与 `manifest`。宿主自己填进去的数据仍然能读，如 `ComponentRegistry.schema(type)`。
- 包只管归类，不解决耦合：一个类型身兼两职、一个类拿了整个对象却只用其中一个函数，这类问题搬文件解决不了，要改代码。

## 实现期文档

不需要 ADR 但实现前必须定的方案，一项一个文件：

| 文件 | 主题 | 状态 |
|---|---|---|
| [build-chain.md](./build-chain.md) | 构建链：TSX → ESM 模块字节码，esbuild 选型，字节码由 CLI 经 `qjsc-kmp` 生成；§7 错误上报与 source map 回映射 | 已完成（2026-09-16；§7 2026-09-17） |
| [dev-server.md](./dev-server.md) | 开发服务 `tinyui dev`：改页面不重打 App，保存后设备上的页面原地重挂；协议、`DevPackages` / `DevPage`、按页重载的判定、安全边界 | 已定并实现（2026-12-08） |
| [app-model.md](./app-model.md) | 应用模型：路由、生命周期、跨页状态在 Kotlin；页面之间经 Kotlin 中转的四种通信 | 已对齐（2026-09-16），API 面归 C 组 |
| [page-hosting.md](./page-hosting.md) | 页面的三种用法：整页、弹层、嵌入；各自什么时候用、宿主与页面各做什么；嵌入（tab 内容区等）的约定 | 已对齐（2026-12-01） |
| [tab-pager.md](./tab-pager.md) | 标签页 `TabPager`：标签栏加可滑动的内容区（`TabLayout` + `ViewPager` 那一套）；写法、接口、状态归属，与 `Tabs` 的分工，以后的纯 `Pager` | 已定并实现（2026-12-03） |
| [pull-to-refresh.md](./pull-to-refresh.md) | 下拉刷新 `PullToRefresh`：包住滚动内容的容器，`onRefresh` 返回 Promise；「刷新中」为什么不做成受控 prop | 已定并实现（2026-12-07） |
| [animation.md](./animation.md) | 动画：按「节点还在不在」分成 prop 与容器组件两类，时长取宿主主题的动效档位；`Text` 的 `contentTransition`、公共 prop `animateOpacity`、出现与消失的 `AnimatedShow` | 已定并实现（2026-12-28） |
| [js-runtime.html](./js-runtime.html) | **JS 层总览**：七样运行时对象、四个时期、响应式闭环、一个页面的一生、规则表。先读这份（浏览器打开） | 已定（2026-09-16） |
| [runtime-api.md](./runtime-api.md) | `tinyui-core` v1 的 API 定义、页面模块契约、桥入口 | 已定（2026-09-16） |
| [jsx-transform.md](./jsx-transform.md) | CLI 的 JSX 变换：thunk 包裹规则、编译期报错、source map | 已定（2026-09-16） |
| [patch-protocol.md](./patch-protocol.md) | patch 协议 v1：六种 op、id、值、顺序保证、版本、E5 | 已定（2026-09-16） |
| [components.md](./components.md) | 内置组件：schema 真值与生成链、公共布局 prop 与 Modifier 顺序、首批八个组件、命令消费、Placeholder | 已定（2026-09-16） |
| [native-api.md](./native-api.md) | `tinyui-native` 与 `TinyUIHost`：J2 白名单、navigation / store / events / http / storage / i18n / session / ui / linking / analytics / files、`host.call` 兜底、E3 错误码与阈值 | 已定（2026-09-16；2026-09-25 按 ADR-007 重写） |
| [updates-activation.md](./updates-activation.md) | 热下发的生效时机：下次启动之外的候选（启动时等待、只对新开页面、装好即切并重挂）与代价 | 讨论中，未定（2026-11-23） |
| [updates-compatibility.md](./updates-compatibility.md) | 宿主加版本后页面包怎么跟：精确匹配的成本与根因，多版本发布、服务端推导、客户端协商、微信小程序方向四个候选；已定并已做的一条：测试包不再回落；§7 另记加 1 的次数为什么偏多、把快照冻结点挪到首次晋级 production 的建议 | 讨论中，未定（2026-11-27；2026-12-09 补 §7） |
| [available-width.md](./available-width.md) | 页面按可用宽度安排布局：讨论过的四个思路、业界调研、实现复杂度与性能评估 | 讨论中，未定（2026-12-30） |

## 下一阶段

各 ADR 遗留项的汇总、分组与建议顺序见 [roadmap.md](./roadmap.md)，状态在那里更新。

## ADR 写法

每份固定五段：**背景**（要解决什么、受哪些约束，引用本文不重复）→ **候选方案**（机制、代价、前提，一张对比表）→ **依据**（推理 + 实测数据、复现路径）→ **决策**（选什么、为什么；事先判据与实际偏离要写明）→ **后果与遗留**（接受的代价、待验证项、派生出的下游决策）。
