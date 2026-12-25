package app.tinyui

import kotlinx.serialization.json.Json
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import wang.harlon.quickjs.JsBytecode
import app.tinyui.components.registerBuiltins
import app.tinyui.components.ComponentRegistry
import kotlin.concurrent.Volatile
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.async
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.flow.MutableStateFlow
import okio.FileSystem
import okio.Path
import okio.Path.Companion.toPath

/** Drives PageHost with a hand-written stand-in for `tinyui-core`: the K/J entry shapes, not the real runtime. */
class PageHostTest {
    private val log = mutableListOf<String>()
    private val errors = mutableListOf<PageError>()
    private val sink = object : PageSink {
        override fun error(error: PageError) { errors += error; log += error.toString() }
        override fun log(line: String) { log += line }
    }

    private val zoneFlow = MutableStateFlow("America/New_York")
    private val localeFlow = MutableStateFlow("en")

    private val core = module("tinyui-core", """
        let patches = [], seq = [], count = 0, handler = null, page = null, emits = 0, settled = []; const settle = (line) => { settled.push(line); patches.push(["p",1,"text", settled.slice().sort().join(";")]); };
        globalThis.__tinyui = {
            mount(p, props, host) {
                page = p; const name = JSON.parse(props).name ?? "world";
                patches.push(["c",1,"Text"],["p",1,"text","hello " + name + " / " + Object.keys(JSON.parse(host).components).length],
                             ["c",2,"Button"],["p",2,"text","+1"],["p",2,"onClick",true],["c",3,"Column"],["i",3,1,0],["i",3,2,1],["i",0,3,0]);
                handler = () => { count++; patches.push(["p",1,"text","count " + count]); };
            },
            unmount() {}, visible() {},
            resolve(cbId, json) { if (cbId === 51) __host_call("files.open", 54, JSON.stringify({ id: JSON.parse(json).file.id })); if (cbId >= 11) settle("ok " + cbId + " " + json); else patches.push(["p",1,"text", cbId === 9 ? "http " + json : "timer " + cbId]); },
            reject(cbId, json) { if (cbId >= 11) settle("rejected " + cbId + " " + json); else patches.push(["p",1,"text","rejected " + json]); },
            dispatch(id, event, payloadJson) {
                if (id === 2 && event === "onClick") handler();
                if (event === "onDownload") { __host_call("http.download", 51, JSON.stringify({ channel: "app", method: "POST", url: "/voucher", body: { lang: "en" }, fileName: "v.pdf" })); __host_call("http.download", 52, JSON.stringify({ channel: "app", method: "GET", url: "/gone" })); __host_call("files.open", 53, JSON.stringify({ id: "not-mine" })); } if (event === "onTimer") __host_call("timer.schedule", 7, JSON.stringify({ ms: 10 }));
                if (event === "onBoom") { try { throw new Error("boom"); } catch (e) { __host_report("E1", JSON.stringify({ entry: "dispatch", message: e.message, stack: e.stack })); } }
                if (event === "onReject") Promise.reject(new Error("nobody catches"));
                if (event === "onSetLocale") { __host_call("i18n.setLocale", 31, JSON.stringify({ locale: "zh" })); __host_call("i18n.setLocale", 32, JSON.stringify({ locale: "fr" })); __host_call("i18n.setLocale", 33, "{}"); }
                if (event === "onQuery") patches.push(["p",1,"text", __host_query("store.get", JSON.stringify({ key: "cart" })) + "|" + __host_query("i18n.t", JSON.stringify({ key: "hi" })) + "|" + JSON.parse(__host_query("device.info", "{}")).os]);
                if (event === "onHttp") __host_call("http.request", 9, JSON.stringify({ channel: "app", method: "GET", url: "/todos" }));
                if (event === "onCapability") { __host_call("checkout.start", 11, JSON.stringify({ plan: "annual" })); __host_call("checkout.start", 12, JSON.stringify({ plan: "weekly" })); __host_call("nobody.home", 13, "{}"); }
                if (event === "onSubscribe") { __host_send("store.subscribe", JSON.stringify({ key: "cart" })); __host_send("store.subscribe", JSON.stringify({ key: "cart" })); __host_send("events.subscribe", JSON.stringify({ topic: "net" })); __host_send("events.subscribe", JSON.stringify({ topic: "net" })); patches.push(["p",1,"text","subscribed"]); }
                if (event === "onSet") __host_send("store.set", JSON.stringify({ key: "cart", value: payloadJson }));
                if (event === "onQueries") patches.push(["p",1,"text", [__host_query("i18n.locale", "{}"), __host_query("i18n.locales", "{}"), __host_query("i18n.t", JSON.stringify({ key: "missing" })), __host_query("session.get", "{}"), __host_query("storage.set", JSON.stringify({ key: "k", value: "1" }))].join("|")]);
                if (event === "onFramework") {
                    __host_send("analytics.track", JSON.stringify({ name: "tap", props: { n: 2, ok: true, s: "x" } }));
                    __host_call("http.request", 14, JSON.stringify({ channel: "app", method: "GET", url: "/gone" }));
                    __host_call("http.request", 15, JSON.stringify({ channel: "nope", method: "GET", url: "/x" }));
                    __host_call("session.signIn", 16, "{}");
                    __host_call("clipboard.setText", 17, "{}");
                    __host_call("clipboard.setText", 18, JSON.stringify({ text: "ORD-1024" }));
                }
                // 2026-01-01 and 2026-07-01 UTC: either side of daylight saving
                if (event === "onZone") patches.push(["p",1,"text", [__host_query("i18n.timeZone", "{}"), __host_query("i18n.zoneOffset", JSON.stringify({ ms: 1767225600000 })), __host_query("i18n.zoneOffset", JSON.stringify({ ms: 1782864000000 }))].join("|")]);
                if (event === "onI18nSubscribe") { __host_send("i18n.subscribe", "{}"); patches.push(["p",1,"text","subscribed"]); }
                if (event === "onTagged") { __host_call("http.request", 21, JSON.stringify({ channel: "app", method: "POST", url: "/code", body: {}, tags: { captchaScene: "signup" } })); __host_call("http.request", 22, JSON.stringify({ channel: "app", method: "GET", url: "/code", tags: { n: 1 } })); }
                if (event === "onEncrypt") { __host_call("crypto.rsaEncrypt", 23, JSON.stringify({ text: "s3cret", publicKey: payloadJson })); __host_call("crypto.rsaEncrypt", 24, JSON.stringify({ text: "s3cret", publicKey: "bm9wZQ==" })); }
                if (event === "onPickDate") { __host_call("ui.pickDate", 41, JSON.stringify({ value: "2026-2-30" })); __host_call("ui.pickDate", 42, JSON.stringify({ min: "2026-12-08", max: "2026-12-07" })); __host_call("ui.pickDate", 43, JSON.stringify({ value: "2026-12-07", max: "2026-12-20" })); __host_call("ui.pickDate", 44, "{}"); }
                if (event === "onNavigate") { __host_send("navigation.push", JSON.stringify({ page: "pages/detail", params: { id: 42 } })); __host_send("navigation.pop", JSON.stringify({ result: { saved: true } })); __host_send("navigation.replace", JSON.stringify({ page: "pages/next", params: {}, since: "pages/first" })); __host_send("navigation.pop", JSON.stringify({ result: null, since: "pages/first" })); patches.push(["p",1,"text","navigated"]); }
                if (event === "onStall") patches.push(["p",999,"text","stall"]);
                if (event === "onSeq") { seq.push(JSON.parse(payloadJson).i); patches.push(["p",1,"text","seq " + seq.length + " " + (seq.every((v, i) => v === i) ? "ordered" : "shuffled")]); }
            },
            emit(topic, json) { if (topic === "probe") __host_send("navigation.pop", JSON.stringify({ result: "probe" })); emits++; patches.push(["p",1,"text", topic + " " + json + " #" + emits]); },
            flush() { if (count > 2) throw new Error("render exploded"); if (patches.length) { __host_apply(JSON.stringify(patches)); patches = []; } },
        };
        export const VERSION = "stub";
    """)
    private val native = module("tinyui-native", "export const NATIVE = 1;")
    private val page = PageModule(
        "pages/counter", module("pages/counter", "export default function Counter() { return 'page'; }"), "abcd1234",
        PackageI18n("en", mapOf("en" to mapOf("hi" to "hello-hi"))),
    )

    private val tinyui = TinyUIHost(
        ComponentRegistry().registerBuiltins(), sink,
        CapabilityRegistry().apply {
            register("checkout.start") { args, page ->
                if (args.contains("annual")) """{"url":"https://pay/${page[Merchant]}/${page.name}"}""" else throw HostException("E_INVALID", "no such plan")
            }
        },
        channels = mapOf("app" to HttpChannel { request, body ->
            when (request.url) {
                "/code" -> { body.writeUtf8("\"${request.tags["captchaScene"]}\""); HttpResponse(200, emptyMap()) }
                "/voucher" -> { body.writeUtf8("%PDF ${request.method} ${request.body}"); HttpResponse(200, mapOf("content-type" to "application/pdf")) }
                "/todos" -> { body.writeUtf8("""[{"id":1}]"""); HttpResponse(200, mapOf("content-type" to "application/json")) }
                else -> { body.writeUtf8("""{"gone":true}"""); HttpResponse(404, emptyMap()) }
            }
        }),
        locale = LocaleSource(localeFlow) { if (it == "en" || it == "zh") localeFlow.value = it else throw HostException("E_INVALID", "no $it") },
        timeZone = zoneFlow,
        analytics = AnalyticsSink { name, props, page -> tracked += "${page.name} $name $props" },
        navigator = object : Navigator {
            override fun push(page: String, paramsJson: String, from: PageContext) { navigated += "push $page $paramsJson from ${from.name}/${from[Merchant]}" }
            override fun replace(page: String, paramsJson: String, since: String?, from: PageContext) { navigated += "replace $page $paramsJson since $since from ${from.name}/${from[Merchant]}" }
            override fun pop(resultJson: String?, since: String?, from: PageContext) { navigated += "pop $resultJson since $since from ${from.name}/${from[Merchant]}" }
        },
    ).apply { store.setJson("cart", """{"n":2}""") }
    private val tracked = mutableListOf<String>()
    private val navigated = mutableListOf<String>()
    private val store = tinyui.store

    private fun host(props: String = "{}", maps: SourceMaps = SourceMaps.EMPTY, app: TinyUIHost = tinyui) =
        PageHost(RuntimeBundle(core, native), page, app, props, listOf(Merchant provides "acme"), sourceMaps = maps)

    // runTest's virtual time never advances the real engine thread: wait on a real dispatcher
    private suspend fun PageHost.await(check: () -> Boolean) =
        withContext(Dispatchers.Default) {
            try {
                withTimeout(5_000) {
                    while (!check()) {
                        failure?.let { if (!check()) error("page failed: ${it.message}\n${log.joinToString("\n")}") }
                        delay(10)
                    }
                }
            } catch (e: TimeoutCancellationException) {
                error("timed out; text=${tree.node(1)?.props?.get("text")} log=${log.joinToString(" | ")}")
            }
        }

    @Test
    fun mountsThroughTheEngineAndRendersFromTheTree() = runTest {
        val host = host("""{"name":"tinyui"}""")
        host.start()
        host.await { host.tree.root.children.isNotEmpty() }
        assertEquals("hello tinyui / 28", host.tree.node(1)!!.props["text"])
        assertNull(host.failure)
        host.close()
    }

    @Test
    fun dispatchIsATransactionEndingInFlush() = runTest {
        val host = host()
        host.start()
        host.await { host.tree.root.children.isNotEmpty() }
        host.dispatch(2, "onClick", "{}")
        host.await { host.tree.node(1)!!.props["text"] == "count 1" }
        host.dispatch(2, "onClick", "{}")
        host.await { host.tree.node(1)!!.props["text"] == "count 2" }
        assertNull(host.failure)
        host.close()
    }

    @Test
    fun eventsReachThePageInTheOrderTheyWereDispatched() = runTest {
        val host = host()
        host.start()
        host.await { host.tree.root.children.isNotEmpty() }
        // onChange then onComplete from one keystroke: the page must never see them swapped
        withContext(Dispatchers.Default) { repeat(500) { host.dispatch(2, "onSeq", """{"i":$it}""") } }
        host.await { (host.tree.node(1)!!.props["text"] as String).startsWith("seq 500") }
        assertEquals("seq 500 ordered", host.tree.node(1)!!.props["text"])
        host.close()
    }

    @Test
    fun tagsReachTheChannelAndMustBeStrings() = runTest {
        val host = host()
        host.start()
        host.await { host.tree.root.children.isNotEmpty() }
        host.dispatch(2, "onTagged", "{}")
        host.await { (host.tree.node(1)!!.props["text"] as String).count { it == ';' } == 1 }
        val text = host.tree.node(1)!!.props["text"] as String
        assertTrue(text.contains("ok 21") && text.contains("signup"), text)
        assertTrue(text.contains("rejected 22") && text.contains("E_INVALID"), text)
        host.close()
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun aDownloadGivesThePageAReferenceItCanOpen() = runTest {
        Dispatchers.setMain(Dispatchers.Default)
        val cache = FileSystem.SYSTEM_TEMPORARY_DIRECTORY / "tinyui-test-${Random.nextLong().toULong()}"
        val opened = mutableListOf<String>()
        var opens = true
        tinyui.downloads = Downloads(sink, extensionOf = { null }, typeOf = { if (it == "pdf") "application/pdf" else null })
        val files = object : PlatformFiles {
            override val cacheDir: Path = cache
            override fun open(file: DownloadedFile): Boolean {
                opened += "${file.name} ${file.type} ${platformFileSystem.read(file.path) { readUtf8() }}"
                return opens
            }
        }
        try {
            for (possible in listOf(true, false)) {
                opens = possible
                val host = host()
                host.start()
                host.await { host.tree.root.children.isNotEmpty() }
                host.context.files = files
                tinyui.downloads.attach(cache)
                host.dispatch(2, "onDownload", "{}")
                host.await { (host.tree.node(1)!!.props["text"] as String).split(";").size == 4 }
                val text = host.tree.node(1)!!.props["text"] as String
                assertTrue(Regex("""ok 51 \{"status":200,"headers":\{"content-type":"application/pdf"},"file":\{"id":"[0-9a-f]+","name":"v.pdf","type":"application/pdf","size":23}}""").containsMatchIn(text), text)
                assertTrue("""rejected 52 {"status":404,"headers":{},"body":{"gone":true},"code":"E_HTTP"""" in text, text)
                assertTrue("""rejected 53 {"code":"E_INVALID"""" in text, text)
                assertTrue((if (possible) "ok 54" else """rejected 54 {"code":"E_UNSUPPORTED"""") in text, text)
                assertTrue(cache.toString() !in text, "the page never sees a path: $text")
                host.close()
            }
            assertEquals(List(2) { """v.pdf application/pdf %PDF POST {"lang":"en"}""" }, opened)
        } finally {
            platformFileSystem.deleteRecursively(cache)
            Dispatchers.resetMain()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun aPageThatLeavesBeforeItsFileIsShownOpensNothing() = runTest {
        val main = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(main)
        try {
            var opened = 0
            val context = host().context
            context.files = object : PlatformFiles {
                override val cacheDir: Path get() = error("unused")
                override fun open(file: DownloadedFile): Boolean { opened++; return true }
            }
            val file = DownloadedFile("1", "/x/a.pdf".toPath(), "application/pdf", 1)
            // called off the main thread, as the bridge does; the page leaves while the call waits for that thread
            val answer = async(UnconfinedTestDispatcher(testScheduler)) { runCatching { context.open(file) } }
            context.files = null
            assertEquals("E_UNSUPPORTED", (answer.await().exceptionOrNull() as? HostException)?.code)
            assertEquals(0, opened)
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    fun navigationTellsTheNavigatorWhichMountCalled() = runTest {
        val host = host()
        host.start()
        host.await { host.tree.root.children.isNotEmpty() }
        host.dispatch(2, "onNavigate", "{}")
        host.await { host.tree.node(1)!!.props["text"] == "navigated" }
        // the locals the page was mounted with come back: that is how a host finds the caller's own entry
        assertEquals(
            listOf(
                """push pages/detail {"id":42} from pages/counter/acme""",
                """pop {"saved":true} since null from pages/counter/acme""",
                """replace pages/next {} since pages/first from pages/counter/acme""",
                """pop null since pages/first from pages/counter/acme""",
            ),
            navigated,
        )
        host.close()
    }

    @Test
    fun closingAPageWithEntriesStillQueuedIsNotAFailure() = runTest {
        val host = host()
        host.start()
        host.await { host.tree.root.children.isNotEmpty() }
        // the host answers a call and closes the page in the same breath (a page that popped itself)
        withContext(Dispatchers.Default) { repeat(200) { host.dispatch(2, "onSeq", """{"i":$it}""") } }
        host.close()
        withContext(Dispatchers.Default) { delay(300) }
        assertEquals(emptyList(), errors.map { it.kind })
        assertNull(host.failure)
    }

    @Test
    fun closingLeavesTheTreeToTheEntryThatIsApplyingIt() = runTest {
        // the host closes from the main thread while the JS thread is inside apply (here: held in the E5 report it makes)
        val gate = Gate()
        val stalling = TinyUIHost(ComponentRegistry().registerBuiltins(), object : PageSink {
            override fun error(error: PageError) {
                if ("unknown node 999" !in error.message) return
                gate.entered = true
                while (!gate.open) { /* hold the JS thread inside apply until the test lets go */ }
            }
            override fun log(line: String) {}
        })
        val host = host(app = stalling)
        host.start()
        host.await { host.tree.root.children.isNotEmpty() }
        val mounted = host.tree.size
        host.dispatch(2, "onStall", "{}")
        try {
            host.await { gate.entered }
            host.close()
            assertEquals(mounted, host.tree.size, "close() must not touch the tree while an entry is in it")
        } finally {
            gate.open = true // a failing assertion must not strand the JS thread
        }
        host.await { host.tree.size == 1 }
        assertTrue(host.tree.root.children.isEmpty())
    }

    @Test
    fun closingAPageThatIsStillLoadingIsNotAFailure() = runTest {
        val host = host()
        host.start()
        host.close()
        withContext(Dispatchers.Default) { delay(300) }
        assertEquals(emptyList(), errors.map { it.kind })
        assertNull(host.failure)
    }

    @Test
    fun aResultEmittedBeforeTheMountArrivesAfterIt() = runTest {
        val host = host()
        // a page remounted from its props gets navigation.result while it is still loading
        host.emit("navigation.result", """{"result":{"saved":true},"from":"pages/detail"}""")
        host.start()
        host.await { host.tree.node(1)?.props?.get("text") == """navigation.result {"result":{"saved":true},"from":"pages/detail"} #1""" }
        host.close()
    }

    @Test
    fun propsThatDoNotFitThePagesContractNeverReachIt() = runTest {
        val contract = PageContract.parse(Json.parseToJsonElement("""{"params":{"type":"object","properties":{"id":{"type":"number"}},"required":["id"]}}"""))
        val typed = PageModule(page.name, page.bytecode, page.buildId, page.i18n, contract)
        val misfit = PageHost(RuntimeBundle(core, native), typed, tinyui, """{"id":"secret-42"}""", emptyList())
        misfit.emit("probe", "{}") // the stub answers it with navigation.pop: visible if the engine ever ran
        misfit.start()
        misfit.await { misfit.failure != null }
        assertEquals("E8", misfit.failure!!.kind)
        assertEquals("props do not fit pages/counter: $.id: expected a number", misfit.failure!!.message, "the path, not the value")
        assertEquals(emptyList(), navigated)
        misfit.close()

        val fits = PageHost(RuntimeBundle(core, native), typed, tinyui, """{"id":42}""", emptyList())
        fits.start()
        fits.await { fits.tree.root.children.isNotEmpty() }
        assertNull(fits.failure)
        fits.close()
    }

    @Test
    fun aPageWhoseMountFailedTakesNoWaitingEntry() = runTest {
        val host = host("not json") // the stub's mount parses props: it throws once entries are already set
        host.emit("probe", "{}") // the stub answers it with navigation.pop: visible if it reaches the engine
        host.start()
        host.await { host.failure != null }
        delay(200)
        assertEquals("E6", host.failure!!.kind)
        assertEquals(emptyList(), navigated)
        host.close()
    }

    @Test
    fun aHostThatListsItsLanguagesIsOnlyAskedForThose() = runTest {
        Dispatchers.setMain(Dispatchers.Unconfined)
        val asked = mutableListOf<String>()
        val flow = MutableStateFlow("en")
        val listing = TinyUIHost(ComponentRegistry().registerBuiltins(), sink, locale = LocaleSource(flow, available = listOf("en", "zh")) { asked += it; flow.value = it })
        val host = host(app = listing)
        try {
            host.start()
            host.await { host.tree.root.children.isNotEmpty() }
            host.dispatch(2, "onSetLocale", "{}") // zh, then fr, then none
            host.await { (host.tree.node(1)!!.props["text"] as String).count { it == ';' } == 2 }
        } finally {
            Dispatchers.resetMain()
        }
        val text = host.tree.node(1)!!.props["text"] as String
        assertTrue(text.contains("ok 31"), text)
        assertTrue(text.contains("rejected 32") && text.contains("does not offer fr"), text)
        assertEquals(listOf("zh"), asked, "fr never reached the host's setter")
        host.close()

        // a list that is given and empty offers nothing; no list at all leaves it to the setter (the test above)
        asked.clear()
        val none = host(app = TinyUIHost(ComponentRegistry().registerBuiltins(), sink, locale = LocaleSource(flow, available = emptyList()) { asked += it }))
        Dispatchers.setMain(Dispatchers.Unconfined)
        try {
            none.start()
            none.await { none.tree.root.children.isNotEmpty() }
            none.dispatch(2, "onSetLocale", "{}")
            none.await { (none.tree.node(1)!!.props["text"] as String).count { it == ';' } == 2 }
        } finally {
            Dispatchers.resetMain()
        }
        assertTrue((none.tree.node(1)!!.props["text"] as String).contains("rejected 31"))
        assertEquals(emptyList(), asked)
        none.close()
    }

    /** Dates cross the bridge as `yyyy-MM-dd`; pickers queue like dialogs, and a dismissed one answers null. */
    @Test
    fun pickDateChecksItsDatesAndAnswersTheDayPicked() = runTest {
        val host = host()
        host.start()
        host.await { host.tree.root.children.isNotEmpty() }
        host.dispatch(2, "onPickDate", "{}")
        // 43 and 44 are up one after the other, in whichever order their calls reached the queue
        var seen: DatePickerRequest? = null
        repeat(2) {
            host.await { host.ui.datePicker.let { it != null && it !== seen } }
            val request = host.ui.datePicker!!
            seen = request
            if (request.max != null) {
                assertEquals(isoDateToUtcMillis("2026-12-07"), request.selected)
                assertEquals(isoDateToUtcMillis("2026-12-20"), request.max)
                request.result.complete(isoDateToUtcMillis("2026-12-15"))
            } else {
                assertEquals(null, request.selected)
                request.result.complete(null)
            }
        }
        host.await { (host.tree.node(1)!!.props["text"] as String).count { it == ';' } == 3 }
        val text = host.tree.node(1)!!.props["text"] as String
        assertTrue(text.contains("rejected 41") && text.contains("value is a date as yyyy-MM-dd"), text)
        assertTrue(text.contains("rejected 42") && text.contains("min is after max"), text)
        assertTrue(text.contains("""ok 43 "2026-12-15""""), text)
        assertTrue(text.contains("ok 44 null"), text)
        host.close()
    }

    @Test
    fun setLocaleAsksTheHostWhichMayRefuseALanguage() = runTest {
        // the host's setter runs on the main thread, as session.signIn does
        Dispatchers.setMain(Dispatchers.Unconfined)
        val host = host()
        try {
            host.start()
            host.await { host.tree.root.children.isNotEmpty() }
            host.dispatch(2, "onSetLocale", "{}")
            host.await { (host.tree.node(1)!!.props["text"] as String).count { it == ';' } == 2 }
        } finally {
            Dispatchers.resetMain()
        }
        val text = host.tree.node(1)!!.props["text"] as String
        assertTrue(text.contains("ok 31"), text)
        assertTrue(text.contains("rejected 32") && text.contains("no fr"), text)
        assertTrue(text.contains("rejected 33") && text.contains("i18n.setLocale needs a locale"), text)
        assertEquals("zh", localeFlow.value)
        // a host that can set the language says so in its contract; one that only reads it does not
        assertTrue("i18n.setLocale" in tinyui.capabilityNames)
        assertTrue("i18n.setLocale" !in TinyUIHost(ComponentRegistry().registerBuiltins(), sink, locale = LocaleSource(localeFlow)).capabilityNames)
        host.close()
    }

    @Test
    fun rsaEncryptGoesThroughTheBridge() = runTest {
        val host = host()
        host.start()
        host.await { host.tree.root.children.isNotEmpty() }
        host.dispatch(2, "onEncrypt", RsaTestKeys.PUBLIC)
        host.await { (host.tree.node(1)!!.props["text"] as String).count { it == ';' } == 1 }
        val text = host.tree.node(1)!!.props["text"] as String
        // 256 bytes of ciphertext are 344 base64 characters, quoted
        assertTrue(Regex("ok 23 \"[A-Za-z0-9+/=]{344}\"").containsMatchIn(text), text)
        assertTrue(text.contains("rejected 24") && text.contains("E_INVALID"), text)
        host.close()
    }

    @Test
    fun timersComeBackThroughResolveAndE1ReportsKeepTheirFields() = runTest {
        val host = host()
        host.start()
        host.await { host.tree.root.children.isNotEmpty() }
        host.dispatch(2, "onTimer", "{}")
        host.await { host.tree.node(1)!!.props["text"] == "timer 7" }
        host.dispatch(2, "onBoom", "{}")
        host.await { errors.any { it.kind == "E1" } }
        val e = errors.single { it.kind == "E1" }
        assertEquals("boom", e.message)
        assertEquals("dispatch", e.entry)
        assertEquals("pages/counter", e.page)
        assertEquals("abcd1234", e.buildId)
        val frame = e.frames.first()
        assertEquals("dispatch", frame.function)
        assertEquals("tinyui-core", frame.file, "engine frames name the module; stack=${e.jsStack}")
        assertEquals(15, frame.line)
        assertNotNull(frame.column, "bytecode compiled with --strip-source keeps columns; stack=${e.jsStack}")
        host.close()
    }

    @Test
    fun framesAreMappedThroughTheModuleSourceMap() = runTest {
        // generated line 15 → src/core.ts line 3 column 7: fourteen empty groups, then one segment [0, 0, 2, 6]
        val map = SourceMaps(mapOf("tinyui-core" to """{"version":3,"sources":["src/core.ts"],"mappings":";;;;;;;;;;;;;;AAEM"}"""))
        val host = host(maps = map)
        host.start()
        host.await { host.tree.root.children.isNotEmpty() }
        host.dispatch(2, "onBoom", "{}")
        host.await { errors.any { it.kind == "E1" } }
        val frame = errors.single { it.kind == "E1" }.frames.first()
        assertEquals(true, frame.mapped)
        assertEquals("src/core.ts", frame.file)
        assertEquals(3, frame.line)
        assertEquals(7, frame.column)
        host.close()
    }

    @Test
    fun unhandledRejectionsAreE7() = runTest {
        val host = host()
        host.start()
        host.await { host.tree.root.children.isNotEmpty() }
        host.dispatch(2, "onReject", "{}")
        host.await { errors.any { it.kind == "E7" } }
        val e = errors.single { it.kind == "E7" }
        assertEquals(true, "nobody catches" in e.message, e.message)
        assertEquals(true, e.frames.isNotEmpty(), "stack=${e.jsStack}")
        assertNull(host.failure)
        host.close()
    }

    @Test
    fun hostServicesAnswerJ2J3J4AndK5() = runTest {
        val host = host()
        host.start()
        host.await { host.tree.root.children.isNotEmpty() }
        val text = { host.tree.node(1)!!.props["text"] as? String }
        host.dispatch(2, "onQuery", "{}")
        host.await { text() == """{"n":2}|"hello-hi"|${platformInfo()["os"]}""" }
        host.dispatch(2, "onHttp", "{}")
        host.await { text() == """http {"status":200,"headers":{"content-type":"application/json"},"body":[{"id":1}]}""" }
        host.dispatch(2, "onCapability", "{}")
        host.await { text()?.count { it == ';' } == 2 }
        assertEquals(
            """ok 11 {"url":"https://pay/acme/pages/counter"};rejected 12 {"code":"E_INVALID","message":"no such plan"};rejected 13 {"code":"E_UNSUPPORTED","message":"nobody.home is not available"}""",
            text(),
        )
        host.dispatch(2, "onSubscribe", "{}")
        host.await { text() == "subscribed" }
        tinyui.events.emit("net", """{"online":false}""")
        host.await { text() == """net {"online":false} #1""" }
        host.dispatch(2, "onSet", """{"n":3}""")
        host.await { text() == """store:cart {"value":{"n":3}} #2""" }
        assertEquals("""{"n":3}""", store.getJson("cart"))
        delay(100)
        assertEquals("""store:cart {"value":{"n":3}} #2""", text(), "two subscribe calls still deliver each change once")
        host.close()
    }

    @Test
    fun frameworkInterfacesWorkWithoutTheHostImplementingThem() = runTest {
        val host = host()
        host.start()
        host.await { host.tree.root.children.isNotEmpty() }
        val text = { host.tree.node(1)!!.props["text"] as? String }
        host.dispatch(2, "onFramework", "{}")
        host.await { text()?.count { it == ';' } == 4 }
        assertEquals(
            """rejected 14 {"status":404,"headers":{},"body":{"gone":true},"code":"E_HTTP","message":"HTTP 404"};""" +
                """rejected 15 {"code":"E_UNSUPPORTED","message":"the host has no http channel \"nope\""};""" +
                """rejected 16 {"code":"E_UNSUPPORTED","message":"the host provides no session"};""" +
                """rejected 17 {"code":"E_INVALID","message":"clipboard.setText needs text"};""" +
                """rejected 18 {"code":"E_UNSUPPORTED","message":"the page is not on screen"}""",
            text(),
        )
        assertEquals(listOf("pages/counter tap {n=2, ok=true, s=x}"), tracked)
        host.close()
    }

    @Test
    fun frameworkQueriesAnswerWithDefaultsWhereTheHostGaveNothing() = runTest {
        val host = host()
        host.start()
        host.await { host.tree.root.children.isNotEmpty() }
        val text = { host.tree.node(1)!!.props["text"] as? String }
        host.dispatch(2, "onQueries", "{}")
        host.await { text()?.startsWith("\"en\"") == true }
        assertEquals(""""en"|[]|"missing"|{"loggedIn":false,"userId":null}|"E_UNSUPPORTED"""", text(), "no session, no data directory")
        host.close()
    }

    @Test
    fun timeZoneQueriesFollowTheHostZoneIncludingDaylightSaving() = runTest {
        val host = host()
        host.start()
        host.await { host.tree.root.children.isNotEmpty() }
        val text = { host.tree.node(1)!!.props["text"] as? String }
        host.dispatch(2, "onZone", "{}")
        host.await { text() == """"America/New_York"|-300|-240""" }
        host.dispatch(2, "onI18nSubscribe", "{}")
        // the current locale and zone arrive first, in either order
        host.await { text()?.endsWith("#2") == true }
        zoneFlow.value = "Asia/Tokyo"
        host.await { text() == """i18n.timeZone {"timeZone":"Asia/Tokyo"} #3""" }
        host.dispatch(2, "onZone", "{}")
        host.await { text() == """"Asia/Tokyo"|540|540""" }
        zoneFlow.value = "Nowhere/Atlantis"
        host.await { text() == """i18n.timeZone {"timeZone":"Nowhere/Atlantis"} #4""" }
        host.dispatch(2, "onZone", "{}")
        host.dispatch(2, "onZone", "{}")
        val system = systemTimeZone()
        host.await { text() == """"Nowhere/Atlantis"|${zoneOffsetMinutes(system, 1767225600000)}|${zoneOffsetMinutes(system, 1782864000000)}""" }
        assertEquals(1, log.count { "unknown time zone \"Nowhere/Atlantis\"" in it }, "reported once, shown in the system zone")
        host.close()
    }

    @Test
    fun withoutAHostZoneTheSystemZoneIsCheckedAgainWhenThePageComesBack() = runTest {
        val system = MutableStateFlow("Europe/London")
        val app = TinyUIHost(ComponentRegistry().registerBuiltins(), sink).apply { systemZone = { system.value } }
        val host = host(app = app)
        host.start()
        host.await { host.tree.root.children.isNotEmpty() }
        val text = { host.tree.node(1)!!.props["text"] as? String }
        host.dispatch(2, "onI18nSubscribe", "{}")
        host.await { text() == "subscribed" }
        host.visible(false)
        host.visible(true)
        host.dispatch(2, "onZone", "{}")
        host.await { text() == """"Europe/London"|0|60""" }
        system.value = "Asia/Tokyo"
        host.visible(false)
        host.visible(true)
        // #1: coming back with the zone unchanged sent nothing
        host.await { text() == """i18n.timeZone {"timeZone":"Asia/Tokyo"} #1""" }
        host.dispatch(2, "onZone", "{}")
        host.await { text() == """"Asia/Tokyo"|540|540""" }
        host.close()
    }

    @Test
    fun renderErrorsFailThePage() = runTest {
        val host = host()
        host.start()
        host.await { host.tree.root.children.isNotEmpty() }
        repeat(3) { host.dispatch(2, "onClick", "{}") }
        host.await { host.failure != null }
        val failure = assertNotNull(host.failure)
        assertEquals("E2", failure.kind)
        assertEquals(true, "render exploded" in failure.message)
        assertEquals(true, failure.error.frames.any { it.function == "flush" && it.file == "tinyui-core" }, "stack=${failure.error.jsStack}")
        assertEquals(1, errors.count { it.kind == "E2" }, "E2 goes through the sink once")
        host.close()
    }

    private fun module(name: String, source: String): ByteArray =
        JsBytecode.compile(source.trimIndent(), name, module = true, strip = JsBytecode.Strip.SOURCE)
}

private val Merchant = PageLocal<String>()

private class Gate {
    @Volatile var entered = false
    @Volatile var open = false
}
