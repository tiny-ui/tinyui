# 构建链：TSX → ESM 模块字节码

- 状态：已完成（2026-09-16，PR #2；2026-09-17 加 §7 错误上报与 source map）；2026-11-12 加 §10 路由类型；2026-11-26 加 §12 图片；2026-11-22 `tinyui.config.json` 加 `app` / `hostVersion` / `updatesUrl`（§2.1），`routes --host` 去掉、改读 `tinyui-host/<hostVersion>.txt`（§10）；2026-09-19 修订模块名规则——加包名前缀、去 `pages/` 段，引入 `tinyui.config.json`（[ADR-006](./adr-006-hot-updates.md) §2.10），随热下发 M1 实施，sample 与 TrendingAI 的现有模块名一并改；2026-09-24 按 ADR-006 §2.11 修订：运行时模块改由库构建、随库发布，`tinyui build` 只编页面；2026-09-25 按 [ADR-007](./adr-007-host-boundary.md) 加包内 i18n 资源（§8）、SVG 图标（§9）与网络通道名的静态识别（§5.1）；2026-12-17 npm 依赖按 `module`、`main` 解析（§3）；2026-12-19 加 §13 `tinyui check`，取代 `tinyui i18n` / `tinyui routes`，生成物位置固定为 `src/generated/`；同日加 §13.1 `AGENTS.md` 的 TinyUI 块
- 来源：[ADR-005](./adr-005-engine.md) §4 "语言目标 / 模块" 两行的展开；roadmap A 组"构建链打通"
- 范围：`tinyui-cli` 的 `tinyui build`、`compose/` 的 K0 加载序列、sample 的接线与 CI。自动 thunk 已随 M1 做进 CLI（[jsx-transform.md](./jsx-transform.md)），`qjsc-kmp` 二进制分发已于 2026-09-23 随热下发 M5.2 做完（§5）；字节码行号回映射见 §7

## 1. 目标与验收

`tinyui build` 把每个页面的 TSX 编成一个 ESM 模块字节码；`tinyui-core` / `tinyui-native` 各编成一个运行时模块字节码，由库构建时编好、随库发布（ADR-006 §2.11）。每页一个 Runtime 按 ADR-002 K0 的顺序加载。

验收：sample（包名 `sample`）的 `src/pages/counter.tsx` 经 CLI 产出 `pages/counter.jsb`，Android / iOS 上 App 启动后渲染出这一页，它的 `import.meta.url` 是 `tinyui:sample/counter`——模块名、external、注册顺序三件事一次验完。CI 的 gradle 与 pnpm 两条 job 都经过这条链。

## 2. 管线

```
src/pages/home.tsx ──esbuild──▶ dist/pages/home.js + .map ──qjsc-kmp -m -n <pkg>/home──▶ dist/pages/home.jsb
tinyui-core 包入口 ──esbuild──▶ runtime/core.js ──qjsc-kmp -m -n tinyui-core──▶ runtime/core.jsb   （`pnpm runtime` 生成 compose 的 RuntimeBytecode.kt，随库发布）
tinyui-native 同上（对它而言 tinyui-core 是 external）
```

| 步骤 | 做什么 | 不做什么 |
|---|---|---|
| esbuild | TS 类型擦除；JSX → `h()`（`jsxFactory: "h"`，`inject` 一个内存模块自动引入 `h` / `Fragment`，页面不手写）；业务内部相对 import 合并进页面模块；`tinyui-core` / `tinyui-native` 在插件 `onResolve` 里标 `external` + `sideEffects: false`，保持裸说明符且未用到时整条 import 被去掉；`format: "esm"`，`target: "esnext"`；输出 source map | 任何语法降级；对运行时模块的解析 |
| qjsc-kmp | 源码模块 → 字节码，`-n` 给定模块名，`--strip-source` 保留行号去源码 | 校验模块图（引擎加载时查表） |

**页面名即模块名即路由键**：`<pkg>/<src/pages 下的相对路径>`——包 `subscription` 的 `src/pages/home.tsx` → `subscription/home`，`src/pages/plans/detail.tsx` → `subscription/plans/detail`，无后缀。包名来自工程根的 `tinyui.config.json`（`{ "name", "publicKey", "pages": "src/pages", "defaultLocale", "i18n": "i18n" }`，后两个见 §8，`name` 匹配 `[a-z0-9-]+`，`publicKey` 见 updates.md §7），是命名空间，所以没有 `pages/` 段；一个 App 挂几个包（ADR-006 §2.10），路由键就靠这个前缀不撞。页面路径的每一段限定 `[A-Za-z0-9._-]+`（`tinyui build` 拒绝其余的，含中文文件名）：它随产物路径进热下发的投递 URL，而 percent-encoding 要在 CLI、服务端、Kotlin 客户端三处各对称实现一次，任一处偏差就是客户端收不到更新且只能发 App 修（updates.md §6.1、§7 同一类风险）。页面内容与组件文案不受影响，只有文件名受限；日后若要放开，改 build 一处把模块名与输出路径解耦即可（`files` 本就是映射），协议与另外两端不动。运行时模块名固定 `tinyui-core`、`tinyui-native`，由库构建并随库发布，不进 `tinyui build` 的产物。产物目录 `pages/**/*.jsb`、`manifest.json`（页面模块清单、每个模块的产物路径 `files` 与 `buildIds`，包身份 `name` / `publicKey` 与热下发用的 `version` / `createdAt` / `engine` / `tinyui` / `hashes` 见 [updates.md](./updates.md) §1.1；Kotlin 侧路由表的来源，宿主用 `BuildManifest.file(name)` 定位 `.jsb` / `.js.map`，见 [app-model.md](./app-model.md)）。

业务工程的 tsconfig 用 `jsx: "react-jsx"` + `jsxImportSource: "tinyui-core"` 做类型检查（[jsx-transform.md](./jsx-transform.md) §4），而 esbuild 会读到这份 tsconfig 并按它产出 `import { jsx } from "tinyui-core/jsx-runtime"`，即使 `build()` 显式传了 `jsx: "transform"`；引擎里没有这个模块，加载报 `module 'tinyui-core/jsx-runtime' is not registered`（2026-09-16 CI 实测）。页面构建要传 `tsconfigRaw` 覆盖 tsconfig 的 jsx 三项。

`inject` 的 import 不能只写 `external` 配置项：esbuild 对 `external` 列表里的模块一律保留 import（当作有副作用），无 JSX 的页面也会 `import { h } from "tinyui-core"`，引擎链接模块时因 core 没有该导出而报 `SyntaxError`（2026-09-16 Android 模拟器实测）。走插件 `onResolve` 返回 `sideEffects: false` 才会被摇掉。

### 2.1 包发布到哪：`app`、`hostVersion`、`updatesUrl`

定于 2026-11-22。`tinyui.config.json` 另有三个可选字段，说的是这个包发布到哪里，联网与发布命令从它取默认值：

| 字段 | 内容 | 谁读 |
|---|---|---|
| `app` | 宿主 App 在热下发服务上的 id | `--app` 的默认值，排在 `$TINYUI_APP` 之后 |
| `hostVersion` | 这个包是按哪个宿主版本写的（[updates.md](./updates.md) §4.1），正整数的字符串如 `"3"` | `bundle`、`releases`、`hosts download` 的 `--host-version` 的默认值；`check` 据此读 `tinyui-host/<hostVersion>.txt`（§10） |
| `updatesUrl` | 热下发服务的地址，私有化部署时写 | `--url` 的默认值，排在 `$TINYUI_UPDATES_URL` 之后 |

**宿主的 `hostVersion` 加 1 之后，页面工程跟进只改 `hostVersion` 这一个数**，再 `tinyui hosts download` 取来新快照、重新 `tinyui check`。此前它散在 CI 变量、脚本里的快照路径与手工拷贝的快照文件几处，改漏一处要到发布被拒（或类型对不上）才发现。命令行参数仍在，用于偶尔要对别的宿主版本操作的时候（给旧宿主版本晋级、查它的 release）。

## 3. 页面即构建单元

一个页面 = 一个路由单元 = 一个 Runtime（ADR-002）= 一份模块字节码；分发单元是包（一次 build 的全部页面，运行时随宿主，ADR-006）。构建产物按页自包含：页面 import 的业务内部代码（工具函数、业务组件）全部合并进该页模块，两个页面共用的代码在两份字节码里各有一份。

这样定的理由：每页一个 Runtime 且模块缓存挂在 JSContext 上（quickjs-kmp `docs/decisions.md`"Runtime / Context"条），跨页共享代码在引擎层本来就不存在——即使拆出共享 chunk，每页仍要各注册、各编译一遍，运行时的时间与内存一分不省。重复只花安装包体积，而字节码模块的加载路径（注册 → import 命中表）对页面数是线性的，不需要 chunk 清单这层东西。

实现上"一页一次 build()"是对产物形态的描述，不是对 esbuild 调用次数的要求：所有页面作为 `entryPoints` 放进一次 `build()`、`splitting: false`，每个入口的输出仍各自自包含，且共享解析缓存。

目前产物不拆页面间或包间的共享模块：包自包含是多包模型的前提（ADR-006 §2.10），拆出来会多一条独立的分发链，而运行时一分不省（见上）。共用代码（含 npm 依赖）会编进每个引用它的页面。安装包体积成问题时先考虑拆包。

npm 依赖怎么解析：先看包的 `exports`，没有就依次看 `package.json` 的 `module`、`main`（2026-12-17 加，第一个要用老式 npm 包的页面触发；此前这两个字段都不看，入口只写在 `main` 里的包解析不到）。只发 CommonJS 的包由 esbuild 包成 ES 模块合进页面。两点要知道：

- 能打进来不等于能跑。引擎里没有 Node 和浏览器的环境，只有 ES 标准库和运行时给的全局（runtime-api.md §7 的定时器等），依赖用到别的就在运行时出错，要先实测。
- CommonJS 的包摇不掉没用到的代码，它 `require` 的依赖也按 CommonJS 那份整包进来。实测一个 CommonJS 的库连同它依赖的一个大库，页面字节码约 300 KB；同一份代码按 ES 模块引入是约 90 KB。体积要紧时，让依赖发一份 ES 模块（`module` 字段），或直接引它的源码。

## 4. 工具选型：esbuild

### 4.1 硬要求

1. TS 擦除，不做任何降级：顶层 `await`、`import.meta.url` 原样保留
2. JSX → `h()`，工厂名可指定
3. 打包：合并业务内部 import；运行时模块不解析
4. ESM 单文件输出 + source map
5. 以库形式被 CLI 调用

### 4.2 候选

| 候选 | 擦 TS | JSX → `h()` | 打包 + external | 结论 |
|---|---|---|---|---|
| tsc 单独用 | 是 | 是 | 否，不合并模块图 | 仍需打包器 |
| Babel + Rollup | 插件 | 插件 | 是 | 三四个包加配置层，JS 实现，慢 |
| SWC / oxc 单独用 | 是 | 是 | 否，只是转译器 | 同 tsc |
| Vite | 内部 esbuild + Rollup / rolldown | 是 | 是 | 面向 dev server 与浏览器，对库式逐页调用多一层 |
| rolldown | 是（内置 oxc） | 是 | 是 | 能力对等，Rollup 同形 API；仍在向 1.0 收敛，插件生态迁移期 |
| Bun bundler | 是 | 是 | 是 | 绑定 Bun 运行时，CLI 是 Node 生态的 npm 包 |
| **esbuild** | 是 | 是 | 是，`external` 支持通配 | 单一依赖、Go 二进制、API 长期稳定 |

### 4.3 选 esbuild 的理由

- 打包、擦除、JSX → `h()` 都在内置能力里：`bundle` / `external` / `format` / `target` / `jsxFactory` / `sourcemap`。其余靠一个自己的插件接进来：自动 thunk、`.svg` 加载器、把运行时模块留作外部依赖
- 不降级是默认行为：它的定位就是擦除与打包，`esnext` 下不碰语法，与 ADR-005 "CLI 只做 TS 擦除与 JSX 变换"一致；以转换为核心的工具反而要花精力确认它没改写语法
- 依赖树小：CLI 是业务 App 要安装的包。现在的运行时依赖是 esbuild、JSX 变换用的 `oxc-parser` 与 `magic-string`、`qjsc-kmp`、联网命令用的 `undici`
- 速度：单页毫秒级，watch 与几十页全量构建不需要额外优化

### 4.4 局限与出口

esbuild 的 JSX 变换是内置固定逻辑、不可编程，自动 thunk 要对 JSX 属性表达式判断后包成 getter，它做不到。所以 `onLoad` 插件拦截 `.tsx`，先跑自己的变换（oxc 解析、只改属性表达式），再把仍是 JSX 的源码交回 esbuild 变成 `h()` 调用并合并。

rolldown 是真正的备选（Rollup 同形 API、oxc 转译）。CLI 只包一次 `build()` 调用，切换成本在一个文件内，不需要现在锁定。

## 5. 字节码由 CLI 生成，宿主工具从 quickjs-kmp 来

字节码编译放 CLI 而不放 Gradle：业务 App 不会有本仓的 build-logic，`tinyui build` 必须自己出最终产物。`qjsc-kmp` 二进制查找顺序：`--qjsc` 参数 → `TINYUI_QJSC` 环境变量 → npm 包 `qjsc-kmp` 的预编译版 → PATH。

字节码绑定引擎构建（文件头记上游 commit，quickjs-kmp `docs/native-build.md`"字节码与宿主工具"），CLI 用的 `qjsc-kmp` 必须与 App 链接的 quickjs-kmp 同一上游 commit。`tinyui-cli` 依赖的 `qjsc-kmp` 通常与 catalog 的 `quickjsKmp` 同版本，但校验的是上游 commit 而不是版本号：内置运行时由 CLI 的 `qjsc-kmp` 编出（`pnpm runtime:check` 保证入库的与现编一致），`RuntimeBytecodeTest` 核对它的文件头与链接引擎的 `QuickJs.upstreamCommit` 相等，两边 commit 不同 CI 即失败。所以上游 commit 不变的 quickjs-kmp 版本两边可以不同步：0.10.1 起 catalog 为 0.1.4，`qjsc-kmp` 曾停在 0.1.2（0.1.3、0.1.4 只把 Android `.so` 改成 16 KB 页面对齐，编译器源码未动），npm 补发 0.1.4 后两边又回到同版本；0.1.3 npm 上没有。JS 工程的 `tinyui-cli` 与 App 的 `tinyui` 之间，只要两边的上游 commit 相同，引擎就对得上；JS 工程的 `tinyui-cli` 须与目标宿主的 tinyui 下限兼容：同 major 且不高于它（updates.md §1.1、§1.3）。某个 tinyui 版本升级了 `quickjsKmp` 且上游 commit 随之改变（即 `manifest.engine` 变了）时，宿主升到它就是换引擎，按 updates.md §4.1 加 `hostVersion`，下限随之抬到这个版本；只改构建参数或绑定层、上游 commit 不变的升级（如 0.10.1 的 quickjs-kmp 0.1.4）不算换引擎，旧字节码照常被接受，不加。

| 场景 | 来源 |
|---|---|
| 默认 | npm 包 `qjsc-kmp`：入口包加 `@qjsc-kmp/{darwin-arm64,darwin-x64,linux-x64,linux-arm64}` 平台包（esbuild 模式，Linux 为 musl 全静态），npm 只装与本机匹配的那个；由 quickjs-kmp 随 tag 经 OIDC 发布 |
| 本地联调 | `local.properties` 有 `quickjs-kmp.dir` 时，Gradle 把 `<dir>/library/build/native/host-tools/bin/qjsc-kmp` 经 `--qjsc` 传给 CLI，用的是本地源码编出的那份 |
| 其他平台 | Windows 等没有预编译版的平台用 `--qjsc` / `TINYUI_QJSC` 指向自己编的那份 |

### 5.1 页面对宿主的使用必须能静态识别

热下发发布前要核对"这个包用到的宿主能力、网络通道与宿主组件，目标宿主版本都提供"（updates.md §1.3），所以 `tinyui build` 必须能从页面代码里找全这些名字，下面几条硬规则，违反即构建失败：

- **`host.call` 的第一个参数是字符串字面量**：`host.call("billing.prices")` 可以，`host.call(`analytics.${kind}`)` 或把名字放进变量都不行，要改写成若干个明确的字面量调用。`host` 也只能以 `host.call(…)` 的形式使用，不能赋给别的变量或传出去；整体导入时（`import * as native`）只能写 `native.host.call(…)` 这类按成员的用法
- **`session.signIn` 按成员调用**：`session.signIn(…)` 记作能力 `session.signIn` 进 `requires`；`session` 同样不能赋给别的变量或传出去
- **`i18n` 只按成员使用**：`i18n.t(…)`、`const t = i18n.t` 都可以；用到 `i18n.setLocale` 即记作能力 `i18n.setLocale` 进 `requires`（2026-11-13）。`i18n` 同样不能解构、赋给别的变量或传出去：那样 `setLocale` 可能藏着不被看见，包会被发到切不了语言的宿主上
- **`http.client` 的参数是字符串字面量**：`http.client("app")` 可以，变量或模板串不行；`http` 的其他用法（`http.get` 等，走 `default` 通道）不受限。`http.client` 同样只能按成员调用，不能赋给别的变量或传出去（2026-09-25）
- **宿主组件的类型能静态解析**：直接写 `<ta.Icon>` 这类标签（`tinyui schema` 生成的 `ta` 对象），或字符串字面量类型；条件选择（`cond ? ta.Icon : ta.Loading`）可以。先赋给变量再用（`const C = ta.Icon; <C />`）、来自函数参数、运行时计算的类型都不行；`ta` 这类组件对象不能被改写、删属性或整个传出去
- 页面里不要再声明名叫 `host`、`http`、`session`、`i18n`、`h` 的局部变量或参数：解析按名字进行，重名会让所有用法都无法确定

内置组件不受限（随 tinyui 版本走，发布前核对目标宿主的下限与包的 tinyui 兼容即可（updates.md §1.1））。放宽的出口是在 `tinyui.config.json` 里手工声明额外用到的能力与组件，现在不开，有真实需求再加。

## 6. 各处职责

| 位置 | 做什么 |
|---|---|
| `packages/cli` | `tinyui build`：读工程根 `tinyui.config.json`（包名、公钥、页面目录），每页打成一个模块、编成字节码、写 `manifest.json`；`tinyui embed` 再写成内置包（updates.md §1.4）。测试：夹具 TSX 打包后断言 `h(` 调用、裸说明符保留、相对 import 已合并、`.map` 存在；找不到 `qjsc-kmp` 的机器上跳过字节码那一步 |
| `packages/core` / `native` | 运行时模块，随库内置（`pnpm runtime` 生成字节码），不进页面包 |
| `compose/` | K0 加载序列：注册 core → 注册 native → 运行页面模块 → 取 `default` 导出挂载 |
| `sample/js`、`sample/js-extra` | 两个示例包（pnpm workspace 成员），演示多包 |
| `sample/shared` | Gradle：`pnpm run build` → `tinyui embed`（挑哪些文件归 CLI）→ `Sync` 原样收进资源目录 → `compose.resources.customDirectory`，`Res.readBytes("files/tinyui/…")` 读入后走 K0 |
| `settings.gradle.kts` | 有 `quickjs-kmp.dir` 时把 `qjsc-kmp` 路径传给 Exec 任务 |
| CI | gradle job 装 node 与 pnpm；Android host 测试要加载宿主 JNI 库（Maven 包里没有），clone quickjs-kmp 对应版本编 `buildNativeHostJni`，经 `TINYUI_QUICKJS_HOST_JNI` 传入；`qjsc-kmp` 来自 npm 包 |

## 7. 错误上报与 source map

定于 2026-09-17。七类错误（ADR-002 §3.5，E1～E7）统一成一个 `PageError`（kind、页面模块名、buildId、message、E1 的入口名、原始 JS 栈、解析 / 映射后的帧、E5 的 op 原文）经 `PageSink.error()` 交给宿主；`console.*` 与引擎日志仍走 `PageSink.log()`。E2 / E6 同时置 `PageHost.failure`，错误页由 Kotlin 渲染，`TinyUI.debug` 为 true 时显示映射后的栈；E1 / E7 只上报不叠层，页面继续。

**栈的形态**：QuickJS 打印 `at fn (模块名:行:列)`，`--strip-source` 保留行与列（宿主测试断言）。J3 的 `HostError` 在 K3 `reject` 处创建，它自己的栈只会指向 core 的入口，所以 `call()` 时先记下调用点的栈（约 1 µs），rejection 带着它——`await http.get` 无人 catch 的 E7 因此指向业务的 `await` 那一行。

**回映射在哪做**：dev 构建把 `.js.map` 一起打进 App，Kotlin 侧 `SourceMaps` 按模块名惰性解析（source map v3 的 VLQ，约百行，无依赖），只解析栈里出现的行；release 不进包，sink 拿到的是原始栈 + `buildId`。否掉 JS 侧运行时映射：字节码与内存都涨，出错时还要跑 JS。

**buildId**：CLI 对每个模块的 `.js` 取 sha256 前 8 位写进 `manifest.json` 的 `buildIds`（运行时模块不进包，栈帧按 tinyui 版本对回，ADR-006 §2.11），`BuildManifest.parse` 读出，`PageModule(name, bytecode, buildId)` 交给 `PageHost`。

**map 的路径**：thunk pass 的内联 map 以绝对路径作 `source`（相对路径会被 esbuild 再按文件目录解析一次，出现 `src/pages/src/pages/` 的重复，2026-09-17 修），esbuild 输出后 CLI 把 `sources` 改写为相对项目根（`src/pages/todos.tsx`、`../../packages/core/src/host.ts`），运行时以此显示。

**sample 的接线**：`collectTinyUIResources` 默认连 `.js.map` 一起进资源，`-Ptinyui.maps=false` 不带；`App.kt` 读 manifest，能读到的 map 交给 `SourceMaps`，读不到就按原始栈上报。真实 App 按构建变体决定要不要带 map，库不替宿主决定。

## 8. 包内 i18n 资源

定于 2026-09-25（ADR-007 §3.2，运行时契约见 native-api.md §8）。

- 位置：工程根 `i18n/`（`tinyui.config.json` 的 `i18n` 可改），一个语言一个文件 `<locale>.json`，文件名是 BCP 47 标签（`en`、`zh`、`zh-Hant`）；内容是扁平对象，key → 字符串，key 限 `[A-Za-z0-9._-]+`
- 默认语言：`tinyui.config.json` 的 `defaultLocale`，必须有对应文件；运行时回退链的终点
- `tinyui build` 校验，失败即构建失败：每个语言的 key 集合与默认语言相同（缺的、多的都报）；同一 key 在各语言里的 `{name}` 占位符集合相同；值都是字符串
- 产物：文件原样复制到输出目录的 `i18n/`，进 manifest 的 `i18n`（`{ "default": "en", "files": { "en": "i18n/en.json", … } }`）与 `hashes`，随包签名（updates.md §1.1）
- 类型：`tinyui check`（§13）把对 `tinyui-native` 的模块扩充（每个 key 及其占位符名）写到 `src/generated/i18n.ts`，`i18n.t` 的 key 与参数因此在编译期检查；与 `tinyui schema` 一样把生成物提交进仓
- 页面没有用到 i18n 的包可以没有 `i18n/` 目录，此时不写 `defaultLocale`

## 9. SVG 图标

定于 2026-09-25（ADR-007 §3.7，组件契约见 components.md §3）。页面 `import icon from "….svg"` 得到 `Icon` 要的字符串：`tinyui build` 在 esbuild 里给 `.svg` 挂加载器，构建期转换，设备上不解析 SVG。

- 填充图标：`<svg viewBox>` 下的 `path` / `circle` / `ellipse` / `rect`（含圆角）/ `line` / `polyline` / `polygon` 合并成一个 path，得 `"<viewBox>|<d>"`；`fill` 只能缺省或 `currentColor`；每个 `path` 开头的相对 `m` 改写成绝对 `M`（SVG 规定首个移动本就是绝对的，合并后不改会相对上一个形状的终点漂移；iconfont 导出常这么写）
- 描边图标：根元素 `fill="none"` 且有 `stroke`（Lucide 的写法），得 `"<viewBox>|<d>|<stroke-width>"`
- 加粗图标：根元素有 `stroke` 但不写 `fill="none"`，形状照填充图标合并，得 `"<viewBox>|<d>|+<stroke-width>"`（2026-11-02 加；设计系统图标的「加粗档」由此表达，`stroke-width` 按 viewBox 单位写）
- 构建失败：渐变、`image`、`text`、`use`、`mask`、`transform`、`style`、透明度、另一种颜色的 `fill`、没有 `viewBox`（且没有 `width` / `height`）
- 类型：页面工程的 tsconfig 加 `"types": ["tinyui-core/assets"]`，`*.svg` 的默认导出是 `string`

## 10. 路由类型

定于 2026-11-12（运行时契约见 native-api.md §3）。页面名就是文件路径（§2），页面的参数就是它默认导出的 props，这两样本来都在源码里，不该再手写一张表。

- `tinyui check`（§13）扫描页面目录，把对 `tinyui-native` 的模块扩充写到 `src/generated/routes.ts`：`RoutePackage`（包名）与 `Routes`（每个页面名 → 它的 props）。props 不靠解析源码，写成 `PageProps<typeof import("<页面文件>")>`，由类型检查器从默认导出上读，页面用 `interface` 还是 `type` 声明都行
- 页面导出了名为 `Result` 的类型时（它 `pop` 带回的东西，§11），再生成一张 `RouteResults`（页面名 → `import("<页面文件>").Result`），`navigation.onResult("<页面名>", fn)` 的 `result` 据此有类型。有没有这个导出是用 `oxc-parser` 从源文件看的：类型导出不存在时，类型层面没有办法探测而不报错
- 契约（2026-11-21 加）：`tinyui.config.json` 写了 `contracts`（如 `"src/generated/routes.json"`）时，`check` 再往这个文件导出一份 JSON：每个页面的 props 形状（`params`），导出了 `Result` 的再加 `result`。它是给**页面工程之外**的一方用的——宿主的原生代码打开页面、收它的结果，两边不在一次编译里，TS 类型帮不上。`tinyui build` 把它原样并进 manifest 的 `contracts`（[updates.md](./updates.md) §1.1），页面挂载时框架据此校验 props（native-api.md §3）
    - 形状是 JSON Schema 的一个小子集：`{type: "string" | "number" | "boolean" | "null"}`、`{const}`、`{enum}`（全是字面量的联合）、`{type: "array", items}`、`{type: "object", properties, required}`、`{type: "object", additionalProperties}`（`Record<string, T>`）、`{anyOf}`。既有具名字段又有索引签名的对象两样都写。没有索引签名的对象，没列出的字段一律放行，调用方可以比页面新；可选字段与可能是 `undefined` 的字段都不进 `required`
    - JSON 带不过去、或宿主没法校验的类型直接报错，指出页面和字段：函数、`unknown` / `any`、元组、`bigint`、引用自己的递归类型。props 里有这些的页面先把类型收紧
    - 读类型要类型检查器，用的是**页面工程自己装的 TypeScript**（7 及以上，它的 `typescript/unstable/sync`）和工程自己的 `tsconfig.json`，所以一个类型在这里的含义和 `tsc` 看到的一致。`typescript` 是 `tinyui-cli` 的可选 peer 依赖，只有契约与 `check` 的类型检查用到；`tinyui build` 仍然只用 esbuild，不碰类型，它只核对这份文件说的是不是当前这些页面，props 改了没重新生成由 CI 里 `check` 之后的 diff 拦（§13）。这个 API 上游标的是 unstable：升 TypeScript 后生成契约报错，先看这里
    - 联合类型的成员按文本排序后写出，检查器给的顺序不稳定，否则每次 `check` 都会无故改写文件
- 宿主的原生路由（2026-11-21 加，2026-11-22 改为从配置定位快照，原 `--host <快照文件>` 去掉）：`tinyui.config.json` 写了 `hostVersion` 时，`check` 读工程里的 `tinyui-host/<hostVersion>.txt`，把目标宿主的原生路由生成进 `HostRoutes`（名字 → 参数类型，由快照 `routes` 段里的形状转成 TS 类型），去原生页的 `push` / `replace` 也有编译期检查（native-api.md §3）。快照文件入库：类型从它生成，CI 里的 diff 才是确定的；它由 `tinyui hosts download` 取来（默认就写到这个位置），或从宿主仓拷。写了 `hostVersion` 而文件不存在、或文件首行不是这个版本，`check` 报错：悄悄不生成的话，去原生页的调用会被当成去别的包的页面而放行。旧写法 `tinyui routes … --host tinyui-host/3.txt` 改为配置里写 `"hostVersion": "3"`，命令去掉 `--host`
- 生成之后 `navigation.push` / `replace` 在编译期检查：本包的页面名必须在表里（拼错即报，编辑器有补全），参数必须是那一页的 props，页面不收 props 时可省略；`since` 只收本包的页面名。没生成这张表时不检查，与 `i18n.t` 没生成 key 类型时一样
- 既不是本包页面、也不在 `HostRoutes` 里的名字（别的包的页面）照原样放行，参数是任意 JSON 对象 `Params`。跨包的参数是两个团队之间的接口（[app-model.md](./app-model.md) §7），它的类型怎么交付等第二个真实的跨包跳转出现再定
- 与 i18n 类型、`tinyui schema` 一样把生成物提交进仓。增删、改名了页面，或某一页的 props、`Result` 变了而没重新生成，由 CI 里 `check` 之后的 diff 拦（§13）
- 业界同类：Expo Router、TanStack Router、Next.js typed routes 按文件路径生成路由类型；React Navigation 是手写一份 `ParamList` 再全局声明合并，这里省掉手写的那一份

## 11. 页面声明

定于 2026-11-21。页面除了默认导出，还可以用具名导出说明自己；`tinyui build` 用 `oxc-parser` 从页面源文件读，不执行页面，写进 manifest（[updates.md](./updates.md) §1.1）。宿主在打开页面之前就要知道这些，所以它们不能等页面跑起来再问。

| 导出 | 写法 | 去向 |
|---|---|---|
| `presentation` | `export const presentation = "sheet";` | manifest `presentation`：宿主怎么呈现这一页（native-api.md §3） |
| `Result` | `export type Result = …;`（或 `interface`、`export type { Result }`） | 生成的 `RouteResults`：这一页 `pop` 带回什么（§10） |

- `presentation` 必须是页面文件里的 `const` 字符串字面量（可以带类型标注、`as const`、`satisfies`）：变量、模板字符串、从别处再导出的、解构出来的、同名的函数或类，构建时报错并指出文件，不猜。唯一跟不到的是 `export * from`：它导出了什么要解析别的模块才知道，所以不要这样导出 `presentation`
- 这些声明在清掉上一次的输出之前读：声明或契约文件被拒绝时，输出目录保持原样
- 取值 `"screen"`（缺省，不用写）、`"sheet"`；其他值构建失败。manifest 只列不是 `screen` 的页面
- 由页面自己声明而不是打开它的一方传：页面的内容是按某种呈现画的（弹层自带标题栏、高度随内容），从哪里打开都该是那个样子，原生代码打开它时也不用知道

## 12. 图片

定于 2026-11-26（组件契约见 [components.md](./components.md) §3 `Image`）。页面 `import hero from "./hero.png"`（`.png` / `.jpg` / `.jpeg` / `.webp`），`tinyui build` 在 esbuild 里给这几种扩展名挂加载器：

- 文件按内容 sha256 的前 16 位命名，拷到输出目录的 `assets/<hash>.<扩展名>`（`.jpeg` 统一写 `.jpg`）；同一个文件被几处 import 只有一份，改了文件就是新名字，设备上不会读到旧缓存
- import 的默认导出是字符串 `"asset:assets/<hash>.png"`，就是 `Image` 的 `src`。类型声明在 `tinyui-core/assets`
- manifest 写 `assets`（包内路径列表，排序），每个路径进 `hashes`；包的文件就是 `hashes` 的键，所以图片和页面字节码一样被各端搬运、校验，受签名保护（[updates.md](./updates.md) §1、§1.1、§7）
- 单张超过 200 KB 照样构建，打一条警告：图片随包，每次热下发都要重新下载
- 构建前清掉上一次的 `assets/`，不留已经不用的图

## 13. 检查：`tinyui check`

定于 2026-12-19（取代 `tinyui i18n`、`tinyui routes` 两条命令）。改了页面之后只跑这一条，不用记先生成什么再查什么；编码 Agent 写页面时也只需要知道它（评测见 `evals/`）。

1. 把生成物写到最新：`src/generated/i18n.ts`（有文案时，§8；文案删光了就删掉它，否则已经不存在的 key 仍能通过类型检查）、`src/generated/routes.ts`（§10）、`contracts` 指向的契约文件（配置了时，§10），以及工程根的 `AGENTS.md` 里的 TinyUI 块（§13.1）。位置固定，命令不带参数，`tinyui dev` 也按同样的内容维护这几个文件。生成失败（例如 `hostVersion` 对应的快照不在）就报这一条，后面两步不跑
2. 两件事同时跑，都跑完再报：
    - 构建：同 `tinyui build --js-only`，输出到临时目录、跑完删掉，不碰 `dist/`。JSX 规则（[jsx-transform.md](./jsx-transform.md) §3）、文案、图标、页面声明的校验都在这一步
    - 类型：工程自己的 TypeScript 跑 `tsc --noEmit -p tsconfig.json`，与编辑器看到的一致；工程没装 `typescript` 时报错
3. 写了哪些生成物逐行打 `wrote <文件>`，删了的打 `removed <文件>`；每个失败的步骤打 `<步骤> failed:` 加原始输出；全部通过打 `ok`。退出码 0 表示通过

CI 里写 `tinyui check && git diff --exit-code`：生成物改了而没提交，diff 非空即失败，取代原来的 `--check`。`check` 不提供只读模式：本地总是要写，CI 看 diff 就够，同一件事只留一种写法。

旧写法的改法：`package.json` 里的 `tinyui i18n --ts src/generated/i18n.ts`、`tinyui routes --ts src/generated/routes.ts --schema src/generated/routes.json` 与它们的 `--check` 都换成 `tinyui check`（类型检查已包含在内，原来串在后面的 `tsc --noEmit` 可以去掉）；生成物原本不在 `src/generated/` 的，挪过去并改 `contracts`；`tinyui dev` 去掉 `--i18n-ts` / `--routes-ts`。写了 `hostVersion` 却从没跑过 `routes` 的工程，要先 `tinyui hosts download` 取来快照。

### 13.1 `AGENTS.md` 的 TinyUI 块

编码 Agent 开工前会读工程根的 `AGENTS.md`，而 TinyUI 不在模型的训练数据里：Agent 按 React / Solid 的先验写，类型检查常常放行、页面却不对。评测里约四分之一的运行没读到 `tinyui-core` 的 README，随包的指南（`docs/guide.md`）要有一个每次都会被读到的入口。

- 块的正文是随 `tinyui-core` 发布的 `docs/agents.md`，约 1.6 KB：一句「别信 React / Solid 的先验，先读指南」，七条最常错的规则（每条一个正例，并链到指南的对应章节），一句「改完跑 `tinyui check`」，再加组件参考与宿主 API 的位置。从工程装的 `tinyui-core` 读，块因此与装的版本一致；升级 tinyui 后 `check` 改写它，由 CI 的 diff 提醒提交
- 写在 `<!-- BEGIN:tinyui-agent-rules -->` 与 `<!-- END:tinyui-agent-rules -->` 之间，标记外归工程自己；没有这个文件就新建，有文件没有标记就追加在末尾。标记不成对（只有一个、顺序反了、出现两次）报错，不猜该替换哪一段
- 不写项目概述，也不放 React 对照表和错误示例：常驻的上下文每次会话都付成本，相似而错误的写法放在里面可能反把模型带偏；这些在指南里
- 不碰 `CLAUDE.md`，也不提供关掉它的配置：需要时再加
- 链接与指南的章节由 cli 的测试核对；`tinyui dev` 写它不触发重编（它不进任何构建）
