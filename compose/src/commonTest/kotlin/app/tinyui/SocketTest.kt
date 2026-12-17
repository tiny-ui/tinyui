package app.tinyui

import app.tinyui.components.ComponentRegistry
import app.tinyui.components.registerBuiltins
import kotlin.concurrent.Volatile
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import wang.harlon.quickjs.JsBytecode

/**
 * J4 `socket.*` and the K5 signals that answer them (docs/native-api.md §18), against a connector the test holds both
 * ends of. The stand-in for `tinyui-core` sends whatever J4 the test dispatches and writes down every signal it gets.
 */
class SocketTest {
    private val log = mutableListOf<String>()
    private val sink = object : PageSink {
        override fun error(error: PageError) { log += error.toString() }
        override fun log(line: String) { log += line }
    }

    private val core = module("tinyui-core", """
        let patches = [], seen = [];
        const field = (v) => v === undefined ? "" : ":" + v;
        globalThis.__tinyui = {
            mount() { patches.push(["c",1,"Text"],["p",1,"text","mounted"],["i",0,1,0]); },
            unmount() {}, visible() {}, resolve() {}, reject() {},
            dispatch(id, event, payloadJson) { __host_send(event, payloadJson); },
            emit(topic, json) {
                const s = JSON.parse(json);
                seen.push(topic + " " + s.type + field(s.protocol) + field(s.data) + field(s.message) + field(s.code) + field(s.reason) + field(s.wasClean));
                patches.push(["p",1,"text", seen.join(" > ")]);
            },
            flush() { if (patches.length) { __host_apply(JSON.stringify(patches)); patches = []; } },
        };
        export const VERSION = "stub";
    """)
    private val native = module("tinyui-native", "export const NATIVE = 1;")
    private val page = PageModule("pages/feed", module("pages/feed", "export default function Feed() { return 'page'; }"), "abcd1234", PackageI18n("en", emptyMap()))

    private val connector = FakeConnector()
    private val tinyui = TinyUIHost(ComponentRegistry().registerBuiltins(), sink).apply { sockets = connector }

    private suspend fun mounted(): PageHost = PageHost(RuntimeBundle(core, native), page, tinyui, "{}", emptyList()).also {
        it.start()
        it.await { it.tree.root.children.isNotEmpty() }
    }

    private val PageHost.seen: String get() = tree.node(1)?.props?.get("text") as? String ?: ""

    // runTest's virtual time never advances the real engine thread: wait on a real dispatcher
    private suspend fun PageHost.await(check: () -> Boolean) = withContext(Dispatchers.Default) {
        try {
            withTimeout(5_000) {
                while (!check()) {
                    failure?.let { error("page failed: ${it.message}\n${log.joinToString("\n")}") }
                    delay(10)
                }
            }
        } catch (e: TimeoutCancellationException) {
            error("timed out; seen=$seen log=${log.joinToString(" | ")}")
        }
    }

    private suspend fun PageHost.open(id: Int = 1, url: String = "wss://example.test/feed", protocols: String = "[]") =
        dispatch(1, "socket.open", """{"id":$id,"url":"$url","protocols":$protocols}""")

    @Test
    fun aConnectionOpensCarriesTextBothWaysAndClosesWhenTheServerDoes() = runTest {
        val host = mounted()
        host.open(protocols = """["v1","v2"]""")
        val attempt = connector.next()
        assertEquals("wss://example.test/feed", attempt.url)
        assertEquals(listOf("v1", "v2"), attempt.protocols)
        val connection = FakeConnection(protocol = "v1")
        attempt.opened.complete(connection)
        host.await { host.seen == "socket:1 open:v1" }

        host.dispatch(1, "socket.send", """{"id":1,"data":"hello"}""")
        assertEquals("hello", withContext(Dispatchers.Default) { withTimeout(5_000) { connection.sent.receive() } })

        repeat(50) { connection.incoming.send("m$it") }
        host.await { host.seen.endsWith("message:m49") }
        // frames reach the page in the order they arrived
        assertEquals(List(50) { "socket:1 message:m$it" }, host.seen.split(" > ").drop(1))

        connection.serverCloses(1000, "bye")
        host.await { host.seen.endsWith("socket:1 close:1000:bye:true") }
        host.await { connection.aborted }

        // the socket is forgotten with its close signal: a late J4 for it is nothing
        host.dispatch(1, "socket.send", """{"id":1,"data":"late"}""")
        host.dispatch(1, "socket.close", """{"id":1}""")
        delay(50)
        assertTrue(connection.sent.isEmpty)
        assertNull(connection.closedWith)
        assertNull(host.failure)
        host.close()
    }

    @Test
    fun closeFromThePageIsACloseFrameAndTheSignalFollows() = runTest {
        val host = mounted()
        host.open()
        val connection = FakeConnection()
        connector.next().opened.complete(connection)
        host.await { host.seen == "socket:1 open:" }
        host.dispatch(1, "socket.close", """{"id":1,"code":4000,"reason":"done","opened":true}""")
        host.await { host.seen.endsWith("socket:1 close:4000:done:true") }
        assertEquals(4000, connection.closedWith?.code)
        assertEquals("done", connection.closedWith?.reason)
        host.close()
    }

    @Test
    fun aHandshakeThatFailsIsAnErrorThenClose1006() = runTest {
        val host = mounted()
        host.open()
        connector.next().opened.completeExceptionally(IllegalStateException("connection refused"))
        host.await { host.seen == "socket:1 error:connection refused > socket:1 close:1006::false" }
        host.close()
    }

    @Test
    fun aConnectionThatBreaksIsAnErrorThenClose1006() = runTest {
        val host = mounted()
        host.open()
        val connection = FakeConnection()
        connector.next().opened.complete(connection)
        host.await { host.seen == "socket:1 open:" }
        connection.incoming.close(IllegalStateException("connection reset"))
        host.await { host.seen.endsWith("socket:1 error:connection reset > socket:1 close:1006::false") }
        host.await { connection.aborted }
        host.close()
    }

    /** The engine dropping the session ends `receive` with a cancellation that is not the page's: the page still has to hear. */
    @Test
    fun aConnectionCancelledUnderALivePageIsAnErrorThenClose1006() = runTest {
        val host = mounted()
        host.open()
        val connection = FakeConnection()
        connector.next().opened.complete(connection)
        host.await { host.seen == "socket:1 open:" }
        connection.incoming.close(CancellationException("engine gone"))
        host.await { host.seen.endsWith("socket:1 error:engine gone > socket:1 close:1006::false") }
        host.await { connection.aborted }
        host.close()
    }

    @Test
    fun aFrameThatCannotGoOutEndsTheConnection() = runTest {
        val host = mounted()
        host.open()
        val connection = FakeConnection(sendFailure = IllegalStateException("broken pipe"))
        connector.next().opened.complete(connection)
        host.await { host.seen == "socket:1 open:" }
        host.dispatch(1, "socket.send", """{"id":1,"data":"hello"}""")
        host.await { host.seen.endsWith("socket:1 error:broken pipe > socket:1 close:1006::false") }
        host.await { connection.aborted }
        host.close()
    }

    /** A send that ends in a cancellation which is not the page's (the engine dropped the session) is a failed send like any other. */
    @Test
    fun aSendCancelledUnderALivePageEndsTheConnection() = runTest {
        val host = mounted()
        host.open()
        val connection = FakeConnection(sendFailure = CancellationException("engine gone"))
        connector.next().opened.complete(connection)
        host.await { host.seen == "socket:1 open:" }
        host.dispatch(1, "socket.send", """{"id":1,"data":"hello"}""")
        host.await { host.seen.endsWith("socket:1 error:engine gone > socket:1 close:1006::false") }
        host.await { connection.aborted }
        host.close()
    }

    /** `close()` in a page whose `open` signal is still queued: for that page the connection never opened (§18). */
    @Test
    fun closeFromAPageThatHasNotSeenOpenGivesTheConnectionUp() = runTest {
        val host = mounted()
        host.open()
        val connection = FakeConnection()
        connector.next().opened.complete(connection)
        host.await { host.seen == "socket:1 open:" }
        host.dispatch(1, "socket.close", """{"id":1,"code":1000,"reason":"","opened":false}""")
        host.await { host.seen.endsWith("socket:1 close:1006::false") }
        host.await { connection.aborted }
        assertNull(connection.closedWith)
        host.close()
    }

    @Test
    fun anEndWithoutACloseFrameIsNotClean() = runTest {
        val host = mounted()
        host.open()
        val connection = FakeConnection()
        connector.next().opened.complete(connection)
        host.await { host.seen == "socket:1 open:" }
        connection.incoming.close()
        host.await { host.seen.endsWith("socket:1 close:1006::false") }
        host.close()
    }

    @Test
    fun closeBeforeTheHandshakeIsOverGivesTheConnectionUp() = runTest {
        val host = mounted()
        host.open()
        val attempt = connector.next()
        host.dispatch(1, "socket.close", """{"id":1}""")
        host.await { host.seen == "socket:1 close:1006::false" }
        withContext(Dispatchers.Default) { withTimeout(5_000) { attempt.cancelled.await() } }
        host.close()
    }

    @Test
    fun aUrlThatIsNotWsNeverReachesTheConnector() = runTest {
        val host = mounted()
        host.open(url = "https://example.test")
        host.await { host.seen.endsWith("socket:1 close:1006::false") }
        assertTrue(host.seen.startsWith("socket:1 error:"), host.seen)
        assertTrue(connector.attempts.isEmpty)
        host.close()
    }

    @Test
    fun everySocketHasItsOwnTopic() = runTest {
        val host = mounted()
        host.open(id = 1, url = "wss://example.test/a")
        val a = FakeConnection()
        connector.next().opened.complete(a)
        host.await { host.seen == "socket:1 open:" }
        host.open(id = 2, url = "wss://example.test/b")
        val b = FakeConnection()
        connector.next().opened.complete(b)
        host.await { host.seen.endsWith("socket:2 open:") }
        b.incoming.send("to-b")
        host.await { host.seen.endsWith("socket:2 message:to-b") }
        a.incoming.send("to-a")
        host.await { host.seen.endsWith("socket:1 message:to-a") }
        host.close()
    }

    @Test
    fun closingThePageDropsItsConnections() = runTest {
        val host = mounted()
        host.open(id = 1)
        val open = FakeConnection()
        connector.next().opened.complete(open)
        host.await { host.seen == "socket:1 open:" }
        host.open(id = 2)
        val opening = connector.next()
        host.close()
        withContext(Dispatchers.Default) {
            withTimeout(5_000) {
                while (!open.aborted) delay(10)
                opening.cancelled.await()
            }
        }
    }

    private fun module(name: String, source: String): ByteArray =
        JsBytecode.compile(source.trimIndent(), name, module = true, strip = JsBytecode.Strip.SOURCE)
}

private class FakeConnector : SocketConnector {
    class Attempt(val url: String, val protocols: List<String>) {
        val opened = CompletableDeferred<FakeConnection>()
        val cancelled = CompletableDeferred<Unit>()
    }

    val attempts = Channel<Attempt>(Channel.UNLIMITED)

    suspend fun next(): Attempt = withContext(Dispatchers.Default) { withTimeout(5_000) { attempts.receive() } }

    override suspend fun connect(url: String, protocols: List<String>): SocketConnection {
        val attempt = Attempt(url, protocols)
        attempts.send(attempt)
        try {
            return attempt.opened.await()
        } catch (e: CancellationException) {
            attempt.cancelled.complete(Unit)
            throw e
        }
    }
}

private class FakeConnection(override val protocol: String = "", private val sendFailure: Exception? = null) : SocketConnection {
    val sent = Channel<String>(Channel.UNLIMITED)
    val incoming = Channel<String>(Channel.UNLIMITED)
    @Volatile var closedWith: SocketClose? = null
    @Volatile var aborted = false
    @Volatile private var closeFrame: SocketClose? = null

    override suspend fun send(text: String) {
        sendFailure?.let { throw it }
        sent.send(text)
    }

    override suspend fun receive(): String? {
        val next = incoming.receiveCatching()
        return next.getOrNull() ?: next.exceptionOrNull()?.let { throw it }
    }

    /** A server that answers a close frame with the same one, as most do. */
    override suspend fun close(code: Int, reason: String) {
        closedWith = SocketClose(code, reason)
        serverCloses(code, reason)
    }

    override suspend fun closed(): SocketClose? = closeFrame

    override fun abort() { aborted = true }

    fun serverCloses(code: Int, reason: String) {
        closeFrame = SocketClose(code, reason)
        incoming.close()
    }
}
