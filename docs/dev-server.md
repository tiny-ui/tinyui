# 开发服务：改页面不重打 App

已定并实现（2026-12-08）。接进宿主的操作步骤在 [integration.md](./integration.md) §4「本地联调」，这里写它是什么、协议、行为和取舍。

## 0. 要解决的问题

本地联调原来只有一条路（[updates.md](./updates.md) §1.4）：宿主的 `local.properties` 写 `tinyui.<包名>.dir`，每次构建从页面源码现编内置包。于是改一行 TSX 也要走完宿主的构建、安装、冷启动，再重新走到那个页面。

实测一个 4 页的包整包编译（含字节码）约 0.2 秒，时间全花在宿主那半段。页面的字节与宿主的安装包没有绑定关系：`Bundle` 只认 `BundleFiles`，不关心字节从哪来（内置包来自资源，下发包来自磁盘）。开发时让它来自开发机即可。

## 1. 回路

```
页面工程                                    设备上的 debug 包
tinyui dev ── 监听源码                       DevPage ── 每 0.5 秒 GET /current
   │  改动 → 生成 i18n / routes → 整包重编       │  build 变了 → 取 manifest、取变了的页面
   └─ HTTP 127.0.0.1:<端口> ◄── adb reverse ────┘  → 过 PackageCheck → 原地重挂
```

保存到上屏约 1 秒：重编 0.1～0.5 秒，轮询最多 0.5 秒，重挂是新建一个引擎。

仍然要重打 App 的改动：宿主的 Kotlin、框架本身、`hostVersion` 与三包版本。这些本来就是安装包的内容。

## 2. `tinyui dev` 与协议

```sh
tinyui dev [--port 8790] [--host 127.0.0.1] [--i18n-ts <file>] [--routes-ts <file>]
```

**每次改动。** 监听工程根下除 `node_modules`、`dist`、`.git`、`.idea`、`.local` 以外的一切，去抖 50 ms，然后：

1. 给了 `--i18n-ts` / `--routes-ts` 时，按 `tinyui i18n` / `tinyui routes` 的内容更新这两个文件，以及 `tinyui.config.json` 的 `contracts` 指向的契约文件。契约会并进 manifest，props 改了而契约没跟上，页面挂载时会被 E8 拒掉，所以开发服务顺带维护它
2. `build()` 整包重编。不做增量：整包本来就在 0.5 秒以内

不查类型。那是编辑器与 `tsc` 的事，发布前的 `check` 照旧。

**一次构建是一份不变的快照。** 编到 `dist/dev/` 下的独立目录，按内容起名：manifest 去掉 `version`、`createdAt` 后的 sha256 前 12 位。于是：

- 宿主不会读到一半新一半旧
- 内容没变就不是新的一版：改注释、改了又改回去，设备上什么都不发生
- 开发服务重启后同样的源码还是同一个名字，宿主不会把正在跑的页面重载一遍

保留最近 3 份，给还在加载上一版的页面留着文件。

**接口**（一个服务一个包，只有 GET）：

| 路径 | 内容 |
|---|---|
| `/current` | `{ "protocol": 1, "package": "<包名>", "build": "<版>" \| null, "error": "<原因>" \| null }` |
| `/builds/<版>/manifest.json` | 这一版的 manifest，与 `tinyui build` 写的相同，`version` 为 `dev` |
| `/builds/<版>/<路径>` | 这一版的文件：`<files[页]>.jsb`、`<files[页]>.js.map`、文案、图片。只给 manifest 列出的，别的一律 404 |

- 源码编不过时 `build` 停在上一次成功的那一版，`error` 是原因（文件按工程根的相对路径写）；一次都没编过时 `build` 为 `null`
- `protocol` 不认识就不往下读：页面工程的 `tinyui-cli` 与宿主的 tinyui 差得太远时直接说出来，而不是加载出一个解释不了的错误

默认只听 `127.0.0.1`。它发 source map，里面是页面源码，要让局域网里的真机访问得显式写 `--host 0.0.0.0`。

## 3. 宿主侧

在核心库的 `app.tinyui.dev` 包里，不在 `tinyui-updates`：它只回答「包的字节从哪来」，不依赖热下发，没接热下发的宿主（以及本仓的 sample）一样用。

| | |
|---|---|
| `DevPackages(servers, fetch, check)` | 这次构建跟随的包：包名 → 开发服务地址。按包轮询 `/current`、取 manifest、用 `check`（`PackageCheck.problems`）核对能不能在本宿主上跑。`fetch` 由宿主给，框架不为它多一个 HTTP 依赖 |
| `DevPage(dev, name, host, …, fallback)` | 包着宿主原来的页面。开发服务有能跑的一版时页面从它来，否则就是 `fallback` |
| `DevStatusLine(dev, pkg)` | 一行状态：跑的是哪一版，以及源码和屏幕之间隔着什么 |
| `DevPackages.bundle(pkg)` | 宿主在组合页面之前要问包的事（页面怎么呈现）时用；顺带向开发服务问一次，页面打开时就是最新的一版 |

```kotlin
val dev = if (TinyUIBuild.DEV_SERVERS.isEmpty() || !debuggable) null
    else DevPackages(TinyUIBuild.DEV_SERVERS, fetch = { url -> http.get(url).readRawBytes() }, check = { PackageCheck.problems(it, host) })

// 页面
if (dev == null) UpdatesPage(updates, name, host)
else DevPage(dev, name, host) { UpdatesPage(updates, name, host) }

// 宿主的导航在打开页面前问呈现方式
val info = dev?.bundle(pkg)?.manifest?.pageInfo(name) ?: updates.pageInfo(name)
```

只在有东西收集某个包的状态（屏幕上有它的 `DevPage` 或 `DevStatusLine`，且 App 在前台）时才问这个包的开发服务：间隔 0.5 秒，连不上时放宽到 2 秒。

## 4. 接进宿主的构建

宿主的 `local.properties`，与 `tinyui.<包名>.dir` 是一套约定：

```properties
tinyui.login.dev=http://127.0.0.1:8790
```

Gradle 插件 `app.tinyui` 把它生成进 `TinyUIBuild.DEV_SERVERS`（包名 → 地址），没有这一行时是空表。地址只能是协议、主机、端口。通道是 `production` 的构建带着这一行直接失败，命令行传 `-P` 也一样：开发服务给的东西没有签名，发给用户的包不能跟。

两行可以各用各的：只写 `.dev` 时内置包取自通道，页面跟开发服务走，宿主的 Gradle 那边不需要 Node；两行都写时，开发服务没起就跑从同一份源码现编的内置包。

地址在构建时定，不做成 App 里能填的设置（取舍见 §7）。

## 5. 重载时的行为

按页重载：一版新的构建只重挂它**改到的**页面。判定是逐页比较 manifest 里到得了这一页的东西——页面字节码的哈希、文案文件的哈希、这一页的契约、`presentation`，外加 `engine` 与 `tinyui`。包是这样构建的：每页一份自包含的字节码，共用代码打进每个用到它的页面，图片的路径带内容哈希写在字节码里。所以共用代码或图片一改，用到它的页面哈希都会变；哈希没变的页面在新的一版里与正在跑的逐字节相同，重挂它只是白白丢状态。

| | |
|---|---|
| 导航位置、props | 不变。重挂就是换一个 `PageModule`，与 `UpdatesPage` 回退内置包是同一条路 |
| 页面里的状态（输入、滚动、取到的数据） | 丢，页面重新挂载、重新取数 |
| 会话、App 级 store、`storage` | 不变 |
| 没被改到的页面 | 原样，连状态 |
| 被盖住的页面 | 不在组合中，回到它时才换成最新的一版 |
| 新旧之间 | 新的一页读到之前旧的一页留在屏幕上，没有空白帧 |
| 源码编不过 | 页面停在上一版，状态行说原因的第一行，全文在开发服务的终端里 |
| 开发服务没起、连不上 | 没跑过它的页面走 `fallback`；跑过的留在最后一版。起来之后自动接上 |
| 这一版不能在本宿主上跑 | 页面的位置显示 `PackageCheck` 逐条的原因（走页面的 `error`，E6）。不拿上一版或内置包顶上：开发机上的源码已经不是那个了 |
| 地址上是别的包、别的协议 | 同上 |

改了一页的 props 形状时，宿主导航里存着的还是旧 props，重挂后契约对不上，页面报 E8。退回去重新进入即可；这由宿主持有 props 决定，与怎么重载无关。

## 6. 安全边界

开发来源不验签，所以它只该存在于开发者自己机器上打的调试包里。三层：

1. **地址来自构建**（`local.properties`），不是 App 里的设置。CI 没有这个文件，发给测试的包里 `DEV_SERVERS` 是空表，没有可填的入口
2. **production 构建拒绝**这一行（§4）
3. **宿主只在可调试的构建里创建 `DevPackages`**。开发者在自己机器上打一个非 production 通道的包再发出去时，前两层拦不住；包里会带着 `127.0.0.1:<端口>`，同一台设备上别的 App 可以在这个端口上应答。可调试的构建不会发出去，所以以它为界。框架拿不到这个标志，这一条由宿主写（§3 的 `debuggable`）

开发来源的字节只在内存里，不进热下发的安装目录：不影响已装版本，也没有东西留到下一次启动。

## 7. 取舍

**轮询，不用 WebSocket / SSE。** 取数走宿主给的 `fetch`，一次请求一个回应；长连接要框架自带客户端，或要求宿主的 HttpClient 装插件、不设请求超时。0.5 秒轮询多出的延迟平均 0.25 秒，请求走本机回环。React Native 的 Metro 用 WebSocket 推，那是因为它还要推模块级的热替换；这里只需要知道「有没有新的一版」。

**整包重编，按页重载。** 编译粒度是包（快，没必要拆），重载粒度是页（省状态）。两者不矛盾：§5 的判定只看产物。

**不做保留状态的热替换。** React Native 的 Fast Refresh 换模块、留组件状态，靠的是运行时知道组件边界和 hook 的顺序。这里组件函数只跑一次、状态在闭包里，换代码就是重跑。按页重挂保住了导航位置，这是重打 App 时丢得最疼的东西。

**不放进 `Updates`。** 热下发是发布机制：签名、落盘、只认更新的版本、失败拉黑、下次启动生效。开发回路每一条都相反。借它来做（本地起一个假的更新服务）要私钥，每次都得冷启动，还会被拉黑状态绊住。

**地址在构建时定。** 装上就连，自动化不用点界面，并且 §6 的第 1 层是结构上的而不是一个开关。代价是换端口要重新构建一次；真机走局域网、IP 常变时会烦，出现这个诉求再给宿主加运行时覆盖。

**一个服务一个包。** 包是各自的工程、各自的 `node_modules`。一个进程服务多个包要在工程之外再有一份「哪些包」的配置，没有地方放。

**不做独立的预览 App。** Expo Go、LynxExplorer 那样的通用壳扫码即跑，前提是页面只依赖框架。这里的页面依赖宿主的会话、网络通道、原生路由和设计系统的默认值，离开真实宿主跑不起来。

## 8. 没做的

| | 等什么 |
|---|---|
| App 里改开发服务地址 | 真机联调时地址常变成为负担 |
| `tinyui dev` 自己执行 `adb reverse` | 现在写在页面工程的脚本里（`adb reverse tcp:<端口> tcp:<端口>; tinyui dev --port <端口>`）；多数宿主都这么写时收进来 |
| 推送而不是轮询 | 半秒的延迟被人感觉到 |
| `DevPage` 的组合级测试 | 核心库目前没有挂真实页面的组合测试；`DevPackages` 的状态与逐页判定有单测，`DevPage` 在 sample 上验 |
