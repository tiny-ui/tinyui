# `tinyui-native` 与宿主接口

- 状态：已定（2026-09-16）；2026-12-17 加 `WebSocket`（§18）；2026-11-13 加 `i18n.setLocale`、`TinyUIHost.locale` 改为 `LocaleSource`（§8，破坏性）、`device.info` 加 `region`（§17）；2026-11-12 加 `navigation.replace` 与 `replace` / `pop` 的 `since`（§3，破坏性：宿主的 `Navigator` 接口多一个方法、`pop` 多一个参数），`BottomSheet` 开着时 toast 浮在弹层上方（§10）；2026-11-11 加 `device.info` 的 JS 封装（§17）；2026-10-28 加 `http` 请求 `tags`（§6）与 `crypto.rsaEncrypt`（§16），同日 `Navigator` 带调用方 `from`、`pop` 定为关闭调用方（§3）；2026-09-25 按 [ADR-007](./adr-007-host-boundary.md) 重写：框架自己实现网络、存储、i18n、toast / 对话框、打开链接、埋点门面与会话，宿主只提供标准接口的实现；删 `HostServices`、`config.get`、宿主 `I18n` / `Config` / `HttpClient`
- 来源：ADR-002 §3.1（J2 白名单、J3 / J4）、[app-model.md](./app-model.md)（路由、store、会话、事件）、ADR-004 §3.1（连续事件阈值）、ADR-007（职责边界）
- 两侧：JS 的 `tinyui-native` 是 `__host_*` 的类型化封装；Kotlin 侧宿主给页面的东西只有 App 级的 `TinyUIHost`（§1），启动时建一次，交给每个 `TinyUIPage`

## 1. `TinyUIHost`

```kotlin
val host = TinyUIHost(
    components = ComponentRegistry().registerBuiltins(),   // + 宿主组件
    sink = pageSink,
    dataDir = filesDir / "tinyui-data",                    // storage 落盘目录（§7）
    channels = mapOf("app" to KtorChannel(appHttpClient)), // §6
    locale = LocaleSource(uiLanguage) { setLanguage(it) }, // 当前语言（StateFlow<String>，BCP 47）与页面怎么改它；缺省跟系统、只读（§8）
    timeZone = displayZone,                                // StateFlow<String>，IANA；缺省跟系统（§8）
    session = SessionSource(state, signIn),                // §9
    analytics = AnalyticsSink { name, props, page -> … },  // §12
    links = LinkOpener { url, page -> … },                 // §11，缺省 LinkOpener.System
    navigator = appNavigator,                              // §3
    routes = listOf(NativeRoute("account/choose", serializer<ChooseAccountParams>().descriptor)),   // §3：页面可以按名字去的原生页
    capabilities = CapabilityRegistry().apply { … },       // §13，兜底
)

TinyUIPage(module, host, propsJson = "{}", locals = emptyList(), modifier = …)
```

除 `components`、`sink` 外都可缺省，缺省行为见各节（没有 `dataDir` 时 `storage` 答 `E_UNSUPPORTED`）。标准接口（通道之外）的形状由框架定，不进宿主快照；进快照的只有宿主组件、`capabilities` 的名字、`channels` 的名字、`routes`（原生路由的名字与参数形状，§3），以及是否提供会话（记作能力 `session.signIn`，§9）、是否让页面改语言（记作能力 `i18n.setLocale`，§8）（updates.md §6.4）。`host.store`、`host.events` 是框架建的 App 级实例，宿主经它们与页面交换状态和事件（§4、§5）。

`locals` 是这一次挂载交给宿主自己代码的对象：`Navigator`（§3）、`LinkOpener`（§11）与 `host.call` 的能力（§13）都从 `page[local]` 取回，最常见的用途是让导航找到调用方自己的导航条目。

## 2. J2 白名单

框架固定，业务不能加；同步返回 JSON 文本，没有就是 `null`。实现全部在框架内、只读内存：

| 名字 | 返回 |
|---|---|
| `device.info` | 对象：`os`、`osVersion`、`model`、`region`（§17） |
| `store.get` | 任意（§4） |
| `storage.get` | 任意（§7） |
| `storage.set` | `null`，或错误码 `"E_QUOTA"`；`tinyui-native` 收到错误码即抛 `HostError`（§7） |
| `i18n.t` | 字符串（§8） |
| `i18n.locale` | 字符串（§8） |
| `i18n.locales` | 字符串数组：App 可以切换到的语言（§8） |
| `i18n.timeZone` | 字符串，IANA 时区 id（§8） |
| `i18n.zoneOffset` | 数字：当前时区在参数 `ms` 那一刻领先 UTC 的分钟数，含夏令时（§8） |
| `session.get` | `{ loggedIn, userId }`（§9） |

`storage.set` 是白名单里唯一的写：它只改内存、写盘另行合并，所以能在调用线程立即返回；放 J2 是为了让超额在调用处同步报出。

## 3. `navigation`

```ts
navigation.push("subscription/detail", { id: 42 });   // J4 → Navigator.push(page, paramsJson, from)；页面名含包名
navigation.replace("subscription/done", { id: 42 });  // J4 → Navigator.replace(page, paramsJson, since, from)：关闭本页，在原位置打开新页
navigation.pop({ saved: true });                // J4 → Navigator.pop(resultJson, since, from)：关闭本页
navigation.onResult("subscription/detail", (result) => …);   // 渲染期调用；K5 topic navigation.result。result 是那一页的 Result 或 null
navigation.onResult((result, from) => …);       // 不点名：从这里打开的任何页面关了都收到

// 多步流程：since 是这个流程的第一页，从它到本页的这一段一起关
navigation.replace("signup/activate", { id }, { since: "signup/account" });   // 丢掉走完的步骤再往前
navigation.pop({ done: true }, { since: "signup/account" });                  // 整个流程退出，结果交给发起它的那一页
```

宿主实现 `Navigator` 接口，交给 `TinyUIHost`。三个方法都带 `from: PageContext`，即发起调用的那次挂载：留在返回栈里的页面照常运行（[app-model.md](./app-model.md) §5），页面也可能分在几个栈里（各 tab、弹层），所以宿主**按调用方操作，不按栈顶**。宿主挂载页面时经 `locals` 给它一个指向自己导航条目的句柄，在这里用 `from[local]` 取回。**要在调用里同步取**：`locals` 跟着页面最近一次组合走，切线程之后再取，可能已是别的值：

```kotlin
class NavEntry(val page: String, val stack: MutableList<NavEntry>) { var pageHost: PageHost? = null }   // 宿主自己的类型
val NavEntryLocal = PageLocal<NavEntry>()

TinyUIPage(page, host, props, locals = listOf(NavEntryLocal provides entry), onHost = { entry.pageHost = it })

override fun pop(resultJson: String?, since: String?, from: PageContext) {
    val entry = from[NavEntryLocal] ?: return       // 同步取，再切到主线程动栈
    mainScope.launch {
        val index = entry.stack.indexOf(entry)
        // since：调用方自己或它下面最近的同名页；找不到就只关调用方（并上报）
        val first = since?.let { name -> (index downTo 0).firstOrNull { entry.stack[it].page == name } } ?: index
        if (first <= 0) return@launch               // 已出栈，或这一段连着栈底
        val below = entry.stack[first - 1]
        entry.stack.subList(first, index + 1).clear()   // 关的是调用方这一段，哪怕它不在栈顶
        below.pageHost?.emit("navigation.result", """{"result":${resultJson ?: "null"},"from":"${from.name}"}""")   // 没带结果也通知
    }
}
```

- `pop` = 关闭调用方自己（同 Android `finish()`、SwiftUI `dismiss`），并通知它下面那一页：宿主持有那一页的 `PageHost`（`TinyUIPage` 的 `onHost` 回调拿到），调 `emit("navigation.result", json)`，`json` 形如 `{ "result": …, "from": "subscription/detail" }`。那一页还在挂载时，结果等它挂载完再送达
- **每次关闭都通知，没带结果时 `result` 是 `null`**（2026-11-21 改；此前不带结果的关闭不通知）：`pop()` 不带结果时 `resultJson` 为 null，宿主照发；用户自己关掉页面（系统返回、下拉弹层、点遮罩）时宿主同样发一次 `result: null`。等结果的页面因此总能知道这一轮结束了，「用户取消」不用每个页面和宿主各约定一个假结果——同 Android 的 `RESULT_CANCELED`。已有的 `onResult` 处理函数要能接受 `null`
- 结果的类型（2026-11-21 加）：会带结果的页面导出名为 `Result` 的类型（`export type Result = …`），`tinyui check` 把它记进生成物（build-chain.md §10），接收方写 `onResult("<页面名>", fn)` 时 `result` 就是 `Result | null`，同时只收这一页的结果。`pop(result)` 的签名不变，页面自己写 `const close = (result: Result) => navigation.pop(result)` 把两头对上。流程中途 `replace` 过的，结果记在最后关闭的那一页名下
- 页面名与参数的类型：页面工程跑过 `tinyui check` 之后（[build-chain.md](./build-chain.md) §10），本包的页面名必须存在、`params` 必须是目标页面的 props，都在编译期检查；`tinyui.config.json` 写了 `hostVersion` 时宿主的原生路由同样检查；别的包的页面照原样放行，参数是任意 JSON 对象
- **原生路由**（2026-11-21 加）：页面去原生页和去另一个 TinyUI 页是同一种写法，`navigation.push("account/choose", { … })` / `replace(…, { since })`，到 `Navigator` 时就是一个页面名，宿主认出来后开自己的页面。宿主把这些名字连同参数类型登记在 `TinyUIHost.routes`：

    ```kotlin
    @Serializable class ChooseAccountParams(val accessToken: String, val user: User)
    NativeRoute("account/choose", serializer<ChooseAccountParams>().descriptor)   // 参数形状从描述符读，宿主解码用的就是这个类
    ```

    - 登记了就是宿主契约：进快照的 `routes` 段（[updates.md](./updates.md) §6.4），增删路由或改参数要加 `hostVersion`。ADR-007 §3.9 当时留了「原生路由名第一批不进快照，需要时再议」，这里补上
    - 名字由宿主起，不设保留前缀（2026-10-28 曾拟保留包名 `host`，因是潜规则撤销）；唯一的要求是不以本 App 任何一个包的名字开头，那些名字归包里的页面
    - 页面工程在 `tinyui.config.json` 写 `hostVersion`，`tinyui check` 就从 `tinyui-host/<hostVersion>.txt` 把它们生成进类型（build-chain.md §10），名字和参数在编译期检查；快照文件由 `tinyui hosts download` 取来，或从宿主仓拷
    - `tinyui build` 把页面跳到包外的、字面量写出的页面名记进 manifest 的 `requires.routes`。宿主对内置包的检查 `PackageCheck.problems(manifest, host, others)` 要求每个名字要么是宿主的原生路由、要么是 App 里另一个包的页面；`publish` 手里没有 App 的包列表，对不在快照 `routes` 里的名字只给警告
    - 它不取代 `host.call`：要原生页把结果交回页面、或失败要让页面知道的，仍走 `host.call`（J3，有返回）；`push` / `replace` 是 J4，发出去就不管了
- `replace` = 关闭调用方并在它的位置打开新页，作为栈的一次变化（2026-11-12 加）。不能拆成先 `pop` 再 `push`：`pop` 之后调用方已经关了，后一步发不出来
- `since`（`replace` 与 `pop` 都有，2026-11-12 加）把「关闭调用方」扩成关闭一段：从调用方所在的栈里、调用方自己或它下面最近的那个同名页面起，到调用方为止，含两端。用在多步流程——注册提交成功后往前走时丢掉已经走完的步骤（返回不该回到它们，它们各占一个引擎），或流程走完整体退出。页面写的是**自己流程的第一页**，不是流程从哪里进来的：流程可能从别的包、从原生页进来，下面是谁它不该知道（[app-model.md](./app-model.md) §1），`pop` 的结果自然交给发起方。所以不做「回到某一页」的 `popTo(目标)`（React Navigation `popTo`、Flutter `popUntil`、Android `popBackStack(route)` 的写法）：那要求页面认识它下面的页面。`since` 的名字在栈里找不到时，宿主只关调用方，并记一条日志
- 呈现方式（2026-11-21 加）：页面用 `export const presentation = "sheet"` 说自己是底部弹层（build-chain.md §11），不说就是普通的一页。宿主打开页面前用 `updates.pageInfo(page)`（不用 `Updates` 的宿主读 `bundle.manifest.pageInfo(page)`）拿到它，据此决定导航条目怎么展示；返回 null 说明 App 里没有这一页，不打开并经 `PageSink` 上报。这样页面名不用在宿主里逐个登记：能不能开、怎么开都从清单来，新加的页面热下发后旧宿主也能打开
- 参数校验（2026-11-21 加）：包带了契约（manifest 的 `contracts`，build-chain.md §10）时，页面挂载前框架拿 props 对一遍形状。缺必填字段、类型不对就**不挂载**（可选字段要么不传、要么符合它的类型：页面类型里没有 `null` 的字段传 `null` 也算不对，Kotlin 调用方用 `explicitNulls = false` 编码），按页面失败处理（错误页 + `PageSink`，错误类别 E8），报错只说哪个字段、该是什么，不带值——props 里有 token。多出来的字段放行。页面是照着某个形状写的，形状不对时让它跑起来只会在里面某处报一个看不出原因的错；宿主的原生代码打开页面、而内置包落后于宿主时就是这种情况。E8 不触发 `Updates` 的回退：错的可能是调用方，换回内置包不一定更对
    - 宿主想在发版前就知道：`updates.pageInfo(page)?.contract?.problems(paramsJson)` 返回同一份问题清单，放进宿主的测试里校验自己构造的参数；页面带回的结果用 `resultProblems(resultJson)`
- `push` 从不在栈顶的页面发起时由宿主定，通常忽略并记一条日志：被盖住的页面不该把用户带去别处
- 缺省 `Navigator.None`（调用无效果）。`push` 是 J4，页面拿不到结果，宿主认不出的页面名由它忽略

## 4. `store`

```ts
store.get<T>(key)             // J2，快照
store.set(key, value)         // J4，value 会被 JSON.stringify
const cart = store.watch(key) // 渲染期调用，返回 accessor；K5 topic store:<key> 到达时更新
```

App 级内存键值，真值在框架的 `host.store`，全 App 一份、跨包共享、进程结束即失。宿主写入用带类型的方法：

```kotlin
host.store.set("trendingai.flag", true)            // 按 kotlinx.serialization 编码；原始 JSON 用 setJson / getJson
host.store.bind("trendingai.flag", flow, scope)    // 把一个 Flow 持续写入
```

`watch` 经 J4 `store.subscribe` 登记，只有登记过的页面收到该 key 的变更。宿主不能替换 store 的实现；要落盘用 §7。

## 5. `events`

```ts
events.emit("trendingai.checkout.opened", { plan })   // J4 → host.events
events.on("network", (p) => …)                        // 渲染期调用；J4 events.subscribe + K5
```

`host.events` 是 App 级 `EventBus`，宿主原生代码用同一个实例 `emit` 网络状态、主题等，也用它 `subscribe` 页面发来的业务事件。订阅随页面 owner 结束，页面关闭时 Kotlin 侧的监听一并注销。页面发给宿主的事件不进快照：宿主没监听，页面照常工作；改名后宿主静默收不到，这类事件要尽量少。

## 6. `http`

```ts
const { status, headers, body } = await http.get<Todo[]>("https://api.example.com/todos", { timeout: 5000 });
await http.post(url, { title }, { headers: { "X-Trace": id } });

const api = http.client("app");      // 宿主注册的通道
await api.post("/api/billing/checkout", { plan });
```

J3 `http.request`，参数 `{ channel, method, url, headers?, body?, timeout?, tags? }`；`http.get` / `post` / `request` 走 `channel: "default"`。

| 通道 | 实现 | 用途 |
|---|---|---|
| `default` | 框架内置 ktor client，不带任何身份 | 公开接口、第三方接口 |
| 宿主注册的名字（`app` 等） | `TinyUIHost.channels`，宿主接自己的 HTTP 栈 | 需要以当前用户身份发出的请求 |

哪个请求走哪条通道由页面决定：token 只在宿主通道里，页面看不到；把第三方请求交给身份通道就会发出 token，靠审查，被篡改的包过不了签名（ADR-007 §3.1）。

```kotlin
fun interface HttpChannel {
    suspend fun request(request: HttpRequest, body: BufferedSink): HttpResponse   // 响应体边收边写进 body（okio）
}
class HttpRequest(val method: String, val url: String, val headers: Map<String, String>, val body: String?, val timeoutMs: Long?, val tags: Map<String, String> = emptyMap())
class HttpResponse(val status: Int, val headers: Map<String, String>)

KtorChannel(client: io.ktor.client.HttpClient)   // 把宿主已有的 client 包成通道
```

- 请求体：对象按 JSON 编码并设 `Content-Type: application/json`，字符串原样发送
- 响应体：`Content-Type` 为 JSON 时解析成对象，否则为文本
- 2xx resolve `{ status, headers, body }`；非 2xx 以 `E_HTTP` reject，`HostError` 带 `status`、`headers`、`body`（解析规则同上）
- 通道把响应体写进框架给的 `body`，不自己攒成字符串（2026-12-25 改，#165）：`http.request` 从里面读文本，`http.download`（§19）让它直接落盘，通道不用知道是哪一种，所以只有这一个方法。**只写最终那个响应的**：通道自己处理掉的响应（401 后刷新再重发）不能把内容留在里面。`body` 由框架关闭。`KtorChannel` 下载时边收边写，响应体只能读一次：宿主的 client 若有插件先读了它（如 `HttpResponseValidator` 里 `bodyAsText()` 查业务码），下载以 `E_NET` 失败，要让这类插件跳过下载的请求，或给下载另用一个 client；`http.request` 不受影响。自写通道从旧写法改过来：`return HttpResponse(status, headers, text)` → `body.writeUtf8(text); return HttpResponse(status, headers)`；包着 `KtorChannel` 的，把 `body` 原样传下去
- `tags`：页面写给宿主通道的备注，**任何通道都不把它发上网**（2026-10-28 加，注册流程触发：页面经通道发的验证码请求要告诉宿主"这个要过人机验证、场景是哪个"）。值只能是字符串，否则 `E_INVALID`；含义由页面与那个宿主的通道约定，框架不定义任何键，`default` 与 `KtorChannel` 忽略它；不进 manifest（不是宿主契约，宿主不认识的键照常发请求）。HTTP 本身没有这个概念，这是客户端库的惯例：OkHttp `Request.tag()`、Retrofit `@Tag`、Ktor `attributes`。`KtorChannel` 暂不把它转成 ktor `attributes`（宿主插件读不到）：现有宿主都自写通道，等第一个需要的再加，不破坏接口
- 通道名 `default` 保留，宿主不能注册；页面用了宿主没注册的名字 → `E_UNSUPPORTED`。`http.client` 的参数必须是字符串字面量（build-chain.md §5.1），通道名随 `requires` 进 manifest、发布前对照快照核对

```ts
await api.post("/api/v1/auth/send-code", { phone }, { tags: { captchaScene: "signup" } });
```

```kotlin
class AppChannel(…) : HttpChannel {
    override suspend fun request(request: HttpRequest, body: BufferedSink): HttpResponse {
        val scene = request.tags["captchaScene"]   // 交给宿主自己的人机验证拦截，标签本身不上网
        …
    }
}
```

`setTimeout` / `clearTimeout` 是 core 提供的全局，经 J3 `timer.schedule` / J4 `timer.cancel`，宿主侧由 `PageHost` 实现，随页面关闭取消；`setInterval` / `clearInterval` 在它们之上（runtime-api.md §7）。

## 7. `storage`

```ts
storage.get<T>(key)          // J2，同步
storage.set(key, value)      // J2，超额抛 HostError E_QUOTA
storage.remove(key)          // J4
storage.clear()              // J4，清本包全部

const [paywall] = cached("paywall.v1", () => api.get("/api/app-config").then((r) => r.body.pro_paywall));
```

- 按包隔离：键空间是 `<包名>`，同一包的页面共享，别的包与宿主不读
- 包的第一个页面挂载时，框架把 `<dataDir>/storage/<包名>.json`（`dataDir` 不要与 `Updates` 的目录相同，那里按包名分目录） 整体读进内存；读写都在内存，写盘在最后一次写入后合并进行（写临时文件再原子替换）。进程被杀可能丢失最后约 200 毫秒的写入
- 每包总量上限由框架常量定，100 万个字符（key 与序列化后的 value 都算），约 1 MB；超出时 `set` 不生效并抛 `E_QUOTA`
- 按设备存，不区分用户：用户相关数据 key 带 `session.state().userId`，或在其变化时自行清理
- 不加密，不存敏感信息；框架不做格式迁移，跨版本与回滚的兼容由页面负责（换 key 或读取时容错）

`cached(key, fetcher, { lazy? })` 是纯 JS 工具（先旧后新）：渲染期调用，返回 `[data, { loading, error, load, refetch }]`。它就是 `resource`（runtime-api.md §6）加两样：`data` 初值是 `storage.get(key)`，每次取到新结果就 `storage.set`；失败保留旧值并置 `error`，存不进去（`E_QUOTA`）同样进 `error`。`lazy`、`load()`、只认最新一次都随 `resource`（2026-11-13 起建在它上面，此前是另一份实现）。

## 8. `i18n`

```ts
i18n.t("subscription.title")
i18n.t("subscription.savings", { percent: "43%" })
i18n.locale()   // accessor，如 "zh"
i18n.locales()  // App 可以切换到的语言，如 ["en", "zh"]
await i18n.setLocale("zh")   // 请求宿主切换 App 的语言
i18n.timeZone() // accessor，如 "Asia/Shanghai"
i18n.formatDate(1767225600000, "yyyy-MM-dd HH:mm:ss")   // 当前时区下的 "2026-01-01 08:00:00"
i18n.parseDate("2026-01-01", "yyyy-MM-dd")              // 当前时区下这一天 0 点的毫秒数
```

- 字典在包里：`i18n/<locale>.json`，扁平的 key → 字符串，包的默认语言写在 `tinyui.config.json`（build-chain.md §8）
- 包第一次挂页面时，各语言的字典全部读进内存（manifest 的 `i18n`，与字节码同一来源）
- 当前语言：`TinyUIHost.locale`（`LocaleSource`）的 `state`，缺省为系统语言；变化时经 K5 topic `i18n.locale` 通知活页面，`t()` 与 `locale()` 的绑定重算，页面不重建
- 改语言（2026-11-13 加）：`i18n.setLocale(tag)` 是 J3，交给 `LocaleSource.set`（在主线程调用）。语言的真值在宿主，页面只是请求：宿主改了 `state`，页面经上一条跟上，`setLocale` 自己不改任何东西。宿主不认识的语言由 `set` 抛 `HostException("E_INVALID")`；没给 `set`（只读，或根本没给 `locale`）时以 `E_UNSUPPORTED` reject。此前页面里的语言切换只能靠宿主自定一个 `host.call` 能力，每个有这个入口的宿主都要造一遍

- 有哪些语言可选（2026-11-21 加）：`i18n.locales()` 是 J2，返回 `LocaleSource.available`，顺序即宿主给的顺序；宿主没给就是空数组。给了清单的宿主（`available` 不是 null，空清单也算给了），`setLocale` 只放行清单里的语言，别的不调 `set` 直接答 `E_INVALID`——菜单上有的和能切的是同一份。没给清单（null）时页面读到空数组，放不放行由 `set` 自己定。App 支持哪些语言只有宿主知道，页面里的语言菜单从它来，不自己再写一份清单——否则页面可以先于宿主热下发一种宿主不认的语言，点了被 `E_INVALID` 拒绝。页面只留各语言的显示名：菜单项是 `locales()` 里页面有显示名的那些。这份清单在 App 的一次运行里不变，所以不是 accessor

```kotlin
class LocaleSource(
    val state: StateFlow<String>,
    val available: List<String>? = null,
    val set: (suspend (locale: String) -> Unit)? = null,
)
```

- 读写放在一个参数里（此前 `locale` 就是那个 `StateFlow`，2026-11-13 改，破坏性）：与 `SessionSource` 同形，也不会出现「能改却读不到」的组合。给了 `set` 的宿主，快照的能力段多一行 `i18n.setLocale`；调用了它的页面把它记进 `requires`，发布前照能力名核对，与 `session.signIn` 同理（§9）。`host.call` 注册同名能力在 `register` 时报错
- 查找回退：`zh-Hant-TW → zh-Hant → zh → 默认语言`；全部缺失返回 key 本身，并经 `PageSink` 每个 key 上报一次
- 插值只有 `{name}`，值按字符串替换；没有复数与数字格式化（引擎无 `Intl`）
- 当前时区：`TinyUIHost.timeZone` 的值（IANA id），缺省为系统时区；变化时经 K5 topic `i18n.timeZone` 通知活页面，`timeZone()` 与 `formatDate()` 的绑定重算。不给 `timeZone` 时跟系统时区：公共代码里没有系统时区的变化回调，页面每次回到前台（`pageVisible()` 变 true，用户可能刚在设置里改过）时重新读一次，变了才推 K5；iOS 每次读前清掉进程内的系统时区缓存。平台不认识的 id 按系统时区显示，并经 `PageSink` 每个 id 上报一次
- `formatDate(epochMs, pattern)`：Unicode 日期模式的纯数字子集——`yyyy MM M dd d HH H mm ss SSS`，字母之外原样输出，`'…'` 内是字面量，`''` 是一个单引号；其他字母（`MMM`、`yy`、`a`、`EEE`…）以及超出 JS `Date` 范围（±8.64e15 ms）的时间以 `E_INVALID` 抛出。2026-10-12 加（第一个需要的业务页面触发：后端给毫秒时间戳，按用户设置的时区显示）
- `parseDate(text, pattern)`（2026-12-07 加，与 `ui.pickDate` 一起）：`formatDate` 的反向，把按 `pattern` 写的时间读成当前时区下的时刻（毫秒）。字段与 `formatDate` 相同，模式里没写的字段取起点（只有日期就是那天 0 点）；`text` 与模式对不上、或不是一个真实的时间（`2026-02-30`、`24:00`）以 `E_INVALID` 抛出。夏令时切换处：出现两次的时间读成前一次，被跳过的时间按跳过的长度顺延（`02:30` 读成 `03:30`），与 java.time、Temporal 的缺省相同。实现在 JS 里，只用 J2 `i18n.zoneOffset`：先问那一刻前后各一天的偏移，两者相同就是它，不同再逐个核对
- 分工：JS 唯一拿不到的是时区规则，所以原生只答 J2 `i18n.zoneOffset`（那一刻的偏移，夏令时随日期走），模式在 JS 里格式化——全是数字字段，不需要语言数据，同步、可在 node 测试。月份名、星期、上下午这类随语言变的文字字段，以及复数与数字格式化，都不支持
- key 的 TS 类型由 CLI 生成（build-chain.md §8），写错的 key 编译期报

## 9. `session`

```ts
session.state()                // accessor：{ loggedIn: boolean, userId: string | null }
await session.signIn("paywall") // 拉起宿主的登录流程，流程结束时 resolve（成功与否看 state()）
```

```kotlin
class Session(val loggedIn: Boolean, val userId: String?)
class SessionSource(val state: StateFlow<Session>, val signIn: suspend (source: String) -> Unit)
```

- J2 `session.get` 取初值，K5 topic `session` 推送变化；框架订阅 `state`，推给所有活页面，页面不重建
- `userId` 是稳定、非敏感的用户标识，不是 token；宿主登录态里还没有它时可以给 `null`
- 宿主没提供 `session` 时：`state()` 恒为 `{ loggedIn: false, userId: null }`，`signIn` 以 `E_UNSUPPORTED` reject
- 提供了 `session` 的宿主，快照的能力段多一行 `session.signIn`；调用了 `session.signIn` 的页面把它记进 `requires`，发布前照能力名核对（updates.md §1.3）。提供或撤掉会话都是宿主契约变化，`hostVersion` 加 1。`session.signIn` 是框架名，`host.call` 注册同名能力在 `register` 时报错（§13），所以快照里的这一行只可能来自会话

## 10. `ui`

```ts
const r = await ui.toast("已复制", { action: "撤销", duration: "short" })   // "action" | "dismissed"
await ui.alert({ title?, message, confirm? })
const ok = await ui.confirm({ title?, message, confirm?, cancel? })         // boolean
const day = await ui.pickDate({ value?, min?, max?, title?, confirm?, cancel? })   // "2026-12-07" | null
```

- toast 由 `TinyUIPage` 自带的 SnackbarHost 显示为 M3 Snackbar，位于页面区域底部；`BottomSheet` 开着时改为浮在最上面那个弹层的上沿之外（2026-11-12 改：弹层是盖住整页的独立窗口，此前提示被压在它下面，页面只能在弹层里自己放一行错误文字），页面的写法不变。显示时长按 `duration` 从弹出起算（short 4 秒、long 10 秒，系统无障碍设置会再延长），在页面和弹层、对话框之间挪动不重新计时（2026-12-14 修：此前每次开关弹层都从头算，开关得勤时提示一直不消失）；`Dialog` 开着时提示同样画在它的窗口里，位于屏幕底部（2026-12-31 加）；对话框为 M3 AlertDialog，只有纯文本，自定义内容用组件 `Dialog`（[components.md](./components.md) §3）。样式经 `MaterialTheme` 跟随宿主主题
- 按钮文字缺省用框架内置的文案（随 §8 的当前语言，内置中英文，其余回退英文）
- 页面关闭时未结束的 toast 与对话框随之消失，Promise 以 `E_CANCELLED` reject
- 选日期（2026-12-07 加，第一个需要自选起止日期的业务页面触发）：`ui.pickDate` 弹出 M3 的模态日期选择器，只有日历一种形态。选一天、点确定返回这一天，取消、点遮罩或按返回是 `null`；没选中任何一天时确定按钮不可点。与 `ui.confirm` 同一类东西（弹一次、问一件事、有结果、可取消），所以是命令式的；对话框与选择器共用一个队列，一次只显示一个
    - **日期是日历日期，写成 `yyyy-MM-dd`**（同 Web `<input type="date">` 的值）：`value` 是打开时选中的那天，`min` / `max` 是可选范围的首尾两天（含），返回值同样写法。它不带时区，不是一个时刻：要时间戳时用 `i18n.parseDate(day, "yyyy-MM-dd")` 换成这一天在当前时区的 0 点（§8）。三个参数写得不是这个格式、不是日历上有的一天（`2026-02-30`），或 `min` 晚于 `max`，以 `E_INVALID` reject
    - 只给一头时另一头是开放的，但年份列表总有尽头：开放的一侧列到 M3 自己的边界（1900、2100），离给出的那一头不足一百年时列到它之外一百年（`min` 是 2200 年就列到 2300 年）；两头都不给是 1900–2100；无论哪种都不出 0001–9999，选出的日子总能写成 `yyyy-MM-dd`
    - `value` 不在可选范围内时不选中；没有选中的日子时，日历打开在离今天（当前时区）最近、有日子可选的那个月
    - 月份与星期的名字跟当前语言（§8），不跟系统语言；标题缺省是框架内置的「选择日期」，按钮文字同对话框
    - 不做：一次选起止两天的范围选择（M3 的 `DateRangePicker` 是全屏的另一个界面，页面现在用两次 `pickDate`）、选时间、键盘输入日期的形态、声明式的内嵌日历组件

## 11. `linking`

```ts
await linking.openUrl(url)
```

```kotlin
fun interface LinkOpener {
    suspend fun open(url: String, page: PageContext)
    companion object { val System: LinkOpener }   // Android ACTION_VIEW、iOS UIApplication.open
}
```

- 链接交给系统或宿主后 resolve，不等用户回来；回来与否看 `pageVisible()`（runtime-api.md §8）
- URL 不合法 → `E_INVALID`；没有应用能打开 → `E_UNSUPPORTED`
- scheme 不限；宿主提供 `links` 即接管全部打开行为，可在其中对部分 URL 调 `LinkOpener.System`

## 12. `analytics`

```ts
analytics.track("checkout_step", { step: "plan_selected", plan: "annual" })   // J4，无返回
```

```kotlin
fun interface AnalyticsSink {
    fun track(name: String, props: Map<String, Any?>, page: PageContext)
}
```

- `props` 只允许一层，值为字符串、数字、布尔或 `null`；其他形状在 JS 侧抛 `E_INVALID`
- 框架不往 `props` 里加任何东西，页面身份经 `page` 单独给出；没有 `analytics` 时丢弃，只在 debug 日志打印
- 事件名与字段由包定义，框架不校验

## 13. 宿主自定义能力：`host.call`（兜底）

```ts
const r = await host.call<{ ok: boolean }>("trendingai.coupon.apply", { code });
```

J3，一个名字一个能力，在 App 级注册一次，与宿主组件同属宿主契约。先用 §3–§12；只有 App 专属、需要返回值、框架不打算标准化的动作才用它（ADR-007 §3.9）。

```kotlin
val Coupon = PageLocal<CouponViewModel>()

TinyUIHost(…, capabilities = CapabilityRegistry().apply {
    register("trendingai.coupon.apply") { argsJson, page ->
        val vm = page[Coupon] ?: throw HostException("E_UNSUPPORTED", "no coupon on ${page.name}")
        …
    }
})

TinyUIPage(module, host, locals = listOf(Coupon provides viewModel))
```

- `HostCapability.call(argsJson, page)`：suspend，收 JS 传的对象（JSON 文本），返回 JSON 文本（`null` 即 `undefined`）；抛 `HostException` 走 E3 码，其他异常按 `E_NET`。没注册的名字拒绝 `E_UNSUPPORTED`
- 能力只依赖 App 级对象；依赖某一屏的东西由挂载方经 `locals` 以 `PageLocal` 为键传入，能力从 `page[local]` 取
- 注册表启动时建好即不可变，放进 `TinyUIHost` 后再 `register` 直接报错。名字不强制前缀，但不能与框架名（§2–§12 用到的 J2 / J3 / J4 名字）重合，不能含空白，也不能重复注册，都在 `register` 时报错
- 挂载清单的 `capabilities` 列出框架名 + 注册表里的全部名字，页面可据此判断宿主是否提供某能力

能力的类型声明由宿主的 JS 工程自己封装，框架不生成。

## 14. E3 错误码与阈值

| code | 含义 |
|---|---|
| `E_UNSUPPORTED` | 能力、通道或标准接口宿主没有提供，或名字未知 |
| `E_INVALID` | 参数不合法 |
| `E_NET` | 网络层失败，或宿主实现抛了非 `HostException` 的异常 |
| `E_HTTP` | 非 2xx；`HostError` 带 `status` / `headers` / `body` |
| `E_TIMEOUT` | 超时 |
| `E_CANCELLED` | 页面关闭或宿主取消 |
| `E_QUOTA` | `storage` 超出本包上限，或下载的文件写不进设备（§19） |
| `E_BAD_JSON` | 载荷不是合法 JSON（JS 侧生成） |

阈值（可调，写在代码常量里）：

| 项 | 值 | 位置 |
|---|---|---|
| K 入口超时 | 5 s，超时 interrupt 判 E6 页面失败 | `PageHost.entryTimeoutMs` |
| `onReachEnd` | 最后一行进入可见区时触发一次；列表长度变化后再武装 | `LazyColumnComponent` |
| `onScrollEnd` | 滚动停止时触发，带首个可见行 index | 同上 |
| `storage` 每包上限 | 约 1 MB | `Storage` |

## 15. `clipboard`

```ts
await clipboard.setText("ORD-20261012-0001")
await ui.toast(i18n.t("copied"))   // 要不要提示由页面决定
```

- J3 `clipboard.setText`，纯文本写入系统剪贴板后 resolve；框架实现（Compose `Clipboard`，Android `ClipData`、iOS `UIPasteboard`），宿主不接管
- 只写不读：读剪贴板在 iOS 会弹"粘贴自…"的系统提示，也会让页面看到别处复制的内容
- 没给 `text` → `E_INVALID`；页面不在屏幕上（`TinyUIPage` 不在组合里）→ `E_UNSUPPORTED`
- Android 13 起系统会自己弹"已复制"浮层，页面再 toast 会重复；这是平台行为，框架不判断
- 2026-10-12 加（第一个需要的业务页面触发：复制订单号）

## 16. `crypto`

```ts
const cipher = await crypto.rsaEncrypt(password, { publicKey })   // base64 进，base64 出
await api.post("/api/v1/auth/register", { email, password: cipher })
```

- J3 `crypto.rsaEncrypt`，参数 `{ text, publicKey }`：RSA 公钥加密，PKCS#1 v1.5 填充，`text` 按 UTF-8 编码；resolve 密文的 base64。框架实现（Android `Cipher("RSA/ECB/PKCS1Padding")`，iOS `SecKeyCreateEncryptedData`），宿主不参与
- `publicKey` 是 X.509 SubjectPublicKeyInfo 的 DER 的 base64，即 `-----BEGIN PUBLIC KEY-----` 里那段（换行可留）；裸 PKCS#1 `RSAPublicKey` 不收。iOS 只认 PKCS#1，框架从 X.509 里取出来再交给系统，两端同一个入参
- `text` 最多「密钥字节数 − 11」字节（2048 位密钥 245 字节），超长、公钥读不出或不是 RSA → `E_INVALID`；两端在同一处检查，报错一致
- 填充带随机数：同一输入每次密文都不同，不能拿密文比对是否相等；验证只能用私钥解回来
- 公钥须是完整合法的 X.509（各层无多余字节、带指数），且不少于 1024 位（512 / 768 位已被分解）；不合格一律 `E_INVALID`，不交给平台再报别的码
- 选 PKCS#1 v1.5 是为了兼容仍在用它的后端。它的已知风险在解密端：服务端若让人分辨出「填充错误」与其他错误，就可能被 Bleichenbacher 式选择密文攻击；解密接口要对所有失败回同一个响应
- 为什么是框架能力而不是 `host.call`：加密是通用原生能力，第二个宿主一样要；在 QuickJS 里跑 JS 的 RSA 库既慢，又把加密实现放进了可热下发的包里。公钥由页面经自己的通道取、页内缓存，换钥只改页面
- 只做 RSA 公钥加密（PKCS#1 v1.5）一项
- 2026-10-28 加（注册流程触发：密码在第一步就转成密文，明文不离开那一页）

## 17. `device`

```ts
const scene = device.info().os === "ios" ? SCENES.ios : SCENES.android
```

- J2 `device.info`（§2），同步返回 `{ os, osVersion, model, region }`：`os` 是 `"android"` 或 `"ios"`，`osVersion` 与 `model` 是系统报的原值。`region` 是设备地区设置的 ISO 3166-1 两位国家码（`"US"`、`"CN"`，大写；Android 取系统配置 `Resources.getSystem().configuration.locales[0].country`，iOS `NSLocale.currentLocale.countryCode`）。Android 不读 `Locale.getDefault()`：App 自己切界面语言时会 `Locale.setDefault` 成只有语言的 locale，整个进程的地区就被抹成空的了，系统没给、或给的不是国家（地区设置可以是 `419` 这样的区域码）时是空字符串（2026-11-13 加：按设备地区预选手机区号，原生要给的只有这一个值，字典在页面自己手里）。它是设备的地区，不是 App 的语言（§8），也不是用户实际所在地。框架实现，宿主不参与；原生两侧早已实现，这里只补 JS 封装。封装在随宿主内置的运行时里，用到它的页面要求宿主内置的是带 `device` 的框架版本，与其他新 API 一样由版本检查把关
- 只给「按平台取不同值」这类少数场合用：同一个配置在两个平台各有一套值，页面按 `os` 取。界面差异交给组件，不要按平台分支画界面
- 2026-11-11 加（第一个需要的页面触发：人机验证的场景配置按平台各有一套）

## 18. `WebSocket`

```ts
import { WebSocket } from "tinyui-native";

const ws = new WebSocket("wss://stream.example.com/feed", ["v1"]);
ws.onopen = () => ws.send(JSON.stringify({ subscribe: "ticker" }));
ws.onmessage = (e) => setPrice(JSON.parse(e.data).price);
ws.onclose = (e) => { if (!e.wasClean) retryLater(); };
```

形状照 web 的 `WebSocket`，取它最小的一圈：

| 成员 | 说明 |
|---|---|
| `new WebSocket(url, protocols?)` | `url` 必须是 `ws://` 或 `wss://`，否则抛 `SyntaxError`；`protocols` 是一个子协议名或一组 |
| `readyState` | `CONNECTING` 0、`OPEN` 1、`CLOSING` 2、`CLOSED` 3，类上和实例上都有这四个常量 |
| `protocol` | 服务端选中的子协议，没选是 `""` |
| `onopen` / `onmessage` / `onerror` / `onclose` | 事件是普通对象：`{ type }`、`{ type, data }`、`{ type, message }`、`{ type, code, reason, wasClean }` |
| `send(text)` | 发一个文本帧；还没连上时调用抛错，正在关闭或已关闭时丢弃 |
| `close(code?, reason?)` | `code` 只能是 1000 或 3000–4999 的整数，否则抛 `RangeError`；`reason` 按 UTF-8 最多 123 字节，超了抛 `SyntaxError`；`onopen` 之前调用就是放弃这次连接（`onclose` 的 `code` 是 1006） |

- 实现：J4 `socket.open` `{ id, url, protocols }`、`socket.send` `{ id, data }`、`socket.close` `{ id, code, reason, opened }`（`opened` 是页面是否已收到 `open`：握手可能已经完成而信号还在路上，放弃还是发关闭帧以页面看到的为准），`id` 由 JS 分配；连接上发生的事经 K5 发回，主题是这条连接自己的 `socket:<id>`，只到发起它的那一页。每个事件是一次事务，顺序与到达顺序一致，`close` 总是最后一个、只有一次
- 连不上、中途断开、有帧发不出去：先 `onerror`、再 `onclose`（`code` 1006、`wasClean: false`）。对端没发关闭帧就断开也是 1006。`error` 事件的 `message` 是给日志看的，web 上没有这个字段，两边都跑的代码不要依赖它
- 连接走框架内置的 ktor client，与 `http` 的 `default` 通道是同一个：**不带宿主的任何身份**。协议要鉴权的，由页面在连接上自己发（多数推送协议的鉴权本来就是连上后的一条消息）；凭据从哪来是页面与宿主之间的事（§13）
- 生命周期：连接属于创建它的页面，页面关闭即断开，不发关闭帧。页面不可见时照常收发（app-model.md §5），要不要在后台断开由页面看 `pageVisible()` 决定
- 框架不重连、不发心跳、不排队：这些是协议的事，各家不同，留给页面或它用的库。接受自定义 WebSocket 构造器的库可以直接把这个类传进去；按浏览器环境写的库多半还要 `setInterval`（runtime-api.md §7）

与 web 的差别：

| | web | 这里 |
|---|---|---|
| 二进制帧 | `Blob` / `ArrayBuffer` | 不支持：`send` 只收字符串，收到的二进制帧丢弃；`binaryType` 可以赋值但不起作用 |
| 事件监听 | `on…` 与 `addEventListener` | 只有 `on…` |
| `bufferedAmount`、`extensions` | 有 | 没有 |
| 全局 | `globalThis.WebSocket` | 从 `tinyui-native` 导入 |

不做，等第一个需要的页面：二进制帧；握手请求带自定义请求头或宿主身份（那时按 `http` 的做法加宿主通道）；跨页面共用一条连接（连接是页面级的，app-model.md §5）。

业界同类：React Native 的 `WebSocket`（同样照 web 的形状在原生实现）、小程序的 `SocketTask`。照 web 的形状而不是自己起一套，是因为已有的客户端库都按它写。

2026-12-17 加（第一个需要订阅服务端推送的页面触发）。ADR-007 §5.3 把「流式响应 / SSE」列为推迟项，SSE 仍未做。

## 19. 下载与 `files`

```ts
import { files, http } from "tinyui-native";

const { file } = await http.client("app").download("/voucher", { method: "POST", body: { type, lang }, fileName: "voucher.pdf" });
if (file.type !== "application/pdf") return ui.toast(t("voucher.failed"));
await files.open(file);
```

2026-12-25 加（#165，第一个要下载 PDF 凭证的页面触发）。

**`download(url, options?)`**：同一条通道、同样的请求选项（`headers`、`body`、`timeout`、`tags`），另加两个：`method`（缺省 `GET`）与 `fileName`。resolve `{ status, headers, file }`。

- `file` 是一个引用：`{ id, name, type, size }`。页面拿不到路径，也读不到内容；只在下载它的那一页里有效，不要存起来或传给别的页面
- `type` 是响应的 `Content-Type`（小写、去掉参数），没有就是 `application/octet-stream`。**2xx 不等于拿到了想要的文件**：有的网关出错也答 200 加一段 JSON，打开前先看 `type`
- 非 2xx 与 `http.request` 一样以 `E_HTTP` reject，带 `status`、`headers`、`body`，不留文件；写不进设备 → `E_QUOTA`
- 文件名依次取：`fileName`、响应的 `Content-Disposition`（`filename*` 先于 `filename`）、URL 最后一段、`download`。去掉路径、控制字符与改变显示方向的字符，最长 200 字节；没有扩展名、或「扩展名」系统不认识（`Statement 2026.12`、`export.do`）时按 `type` 补，因为 iOS 只靠扩展名认类型。认识的扩展名与 `type` 不一致时以扩展名为准（服务端常把 xlsx 标成 `application/vnd.ms-excel`）；URL 末段是 `export.php` 这类脚本名、服务端又不给文件名的，由页面传 `fileName`
- 边收边写盘，不占内存，不设大小上限；没有进度，也没有手动取消（等第一个需要的页面）。页面关闭即取消并删掉没下完的

**`files.open(file)`**：交给系统打开。Android 由能处理这个类型的 App 打开，iOS 用系统预览（`QLPreviewController`），都带系统自己的分享与保存。交出去就 resolve，不等用户回来。

- 设备上没有能打开它的 → `E_UNSUPPORTED`；页面不在屏幕上 → `E_UNSUPPORTED`；不是这一页下载的、或已被系统清掉 → `E_INVALID`

**存放与清理**：在 App 自己的缓存目录 `tinyui-files/` 下，每个文件一个随机名字的目录。别的 App 不能直接访问；`files.open` 时只临时授权给打开它的那个 App 读取。

- 进程里第一个页面显示时，删掉超过 24 小时的。不是定时器：App 一直不重启就不会删；空间不足时系统也可能提前清掉
- 页面关闭时不删：打开它的 App 可能还在读。要长期保留的，由用户在系统的预览或阅读器里另存
- 与 `storage`（§7）一样按设备存，不区分用户，框架不看登录状态。新打开的页面拿不到之前下载的文件；退出登录时还开着的页面由宿主关掉

宿主不用配置：Android 的 `FileProvider` 由框架的 manifest 带入，authority 是 `<applicationId>.tinyui.files`，只共享这一个目录，与宿主自己的 `FileProvider` 不冲突。自写的 `HttpChannel` 要按 §6 的形状写响应体。
