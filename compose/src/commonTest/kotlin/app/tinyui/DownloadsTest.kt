package app.tinyui

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okio.Buffer
import okio.ByteString.Companion.decodeHex
import okio.FileSystem
import okio.ForwardingFileSystem
import okio.IOException
import okio.Path
import okio.Path.Companion.toPath
import okio.Sink
import okio.Timeout
import okio.fakefilesystem.FakeFileSystem

/** The files pages download (docs/native-api.md §19): what they are called, what is left behind, and when they go. */
class DownloadsTest {
    // as on both platforms: a file can go while it is open
    private val fs = FakeFileSystem().apply { emulateUnix() }
    private val cache = "/cache".toPath()
    private val root = cache / Downloads.DIR
    private val log = ArrayList<String>()
    private val sink = object : PageSink {
        override fun error(error: PageError) { log += error.toString() }
        override fun log(line: String) { log += line }
    }
    private val session = MutableStateFlow(Session(true, "u1"))
    private val pdf = mapOf("Content-Type" to "Application/PDF; charset=binary")

    private fun downloads(fs: FileSystem = this.fs, now: () -> Long = { fs.metadataOrNull(root)?.lastModifiedAtMillis ?: 0 }) =
        Downloads(session, sink, fs, extensionOf = { mapOf("application/pdf" to "pdf", Downloads.UNKNOWN_TYPE to "bin")[it] }, now = now).also { it.attach(cache) }

    private fun left(): List<Path> = fs.listOrNull(root).orEmpty()

    private suspend fun Downloads.pdf(name: String? = null, url: String = "https://x/voucher?id=1", headers: Map<String, String> = pdf) =
        receive(name, url) { it.writeUtf8("%PDF"); HttpResponse(200, headers) }

    private suspend fun eventually(check: () -> Boolean) = withContext(Dispatchers.Default) { withTimeout(5_000) { while (!check()) delay(5) } }

    @Test
    fun theFileHoldsTheBodyAndSaysWhatItIs() = runTest {
        val file = downloads().pdf("voucher.pdf").file!!
        assertEquals("%PDF", fs.read(file.path) { readUtf8() })
        assertEquals(listOf("voucher.pdf", "application/pdf", "4"), listOf(file.name, file.type, file.size.toString()))
        assertEquals(listOf("voucher.pdf"), fs.list(file.path.parent!!).map { it.name }, "nothing next to it")
    }

    @Test
    fun theNameIsThePagesThenTheServersThenTheUrls() = runTest {
        val d = downloads()
        val named = pdf + ("content-disposition" to "attachment; filename=\"fallback.pdf\"; filename*=UTF-8''%E5%87%AD%E8%AF%81.pdf")
        assertEquals("mine.pdf", d.pdf("mine.pdf", headers = named).file!!.name)
        assertEquals("凭证.pdf", d.pdf(headers = named).file!!.name)
        assertEquals("plain.pdf", d.pdf(headers = pdf + ("Content-Disposition" to "attachment; filename=\"plain.pdf\"")).file!!.name)
        assertEquals("voucher.pdf", d.pdf().file!!.name, "the extension comes from the type")
        assertEquals("a b.pdf", d.pdf(url = "https://x/files/a%20b.pdf#p").file!!.name)
        assertEquals("download.pdf", d.pdf(url = "https://x.com").file!!.name)
        assertEquals("download", d.pdf(url = "https://x.com/", headers = emptyMap()).file!!.let { assertEquals(Downloads.UNKNOWN_TYPE, it.type); it.name })
    }

    @Test
    fun aNameCannotLeaveTheDirectory() = runTest {
        val d = downloads()
        for (hostile in listOf("../../evil.pdf", "/etc/evil.pdf", "..\\..\\evil.pdf", "a/../evil.pdf", "\u202Eevil.pdf", "ev\u0000il.pdf", "...evil.pdf")) {
            val file = d.pdf(hostile).file!!
            assertEquals("evil.pdf", file.name, hostile)
            assertEquals(root, file.path.parent!!.parent, hostile)
        }
        for (empty in listOf("..", ".", "/", "  ", "a/..")) assertEquals("voucher.pdf", d.pdf(empty).file!!.name, "\"$empty\" is no name")
        assertEquals("evil.pdf", d.pdf(url = "https://x/%2E%2E%2Fevil.pdf").file!!.name)
        assertEquals("evil.pdf", d.pdf(headers = pdf + ("content-disposition" to "attachment; filename*=UTF-8''..%2F..%2Fevil.pdf")).file!!.name)
    }

    @Test
    fun aLongNameKeepsItsExtension() {
        val name = safeFileName("凭".repeat(200) + "😀.pdf")!!
        assertTrue(name.endsWith("凭.pdf") && name.encodeToByteArray().size <= 200, name)
        val emoji = safeFileName("😀".repeat(100) + ".pdf")!!
        assertEquals(emoji, emoji.encodeToByteArray().decodeToString(), "no half of a surrogate pair left")
    }

    @Test
    fun aRefusalGivesItsTextAndLeavesNoFile() = runTest {
        val answer = downloads().receive(null, "https://x/gone") { it.writeUtf8("""{"error":"none"}"""); HttpResponse(409, emptyMap()) }
        assertNull(answer.file)
        assertEquals("""{"error":"none"}""", answer.refusal)
        assertEquals(emptyList(), left())
    }

    @Test
    fun aFailureOrAClosedPageLeavesNothing() = runTest {
        val d = downloads()
        assertEquals("reset", assertFailsWith<IOException> { d.receive(null, "/x") { it.writeUtf8("half"); throw IOException("reset") } }.message, "the network's failure, not the disk's")
        assertEquals(emptyList(), left())
        val started = CompletableDeferred<Unit>()
        val job = launch(Dispatchers.Default) { d.receive(null, "/x") { it.writeUtf8("half"); started.complete(Unit); awaitCancellation() } }
        started.await()
        assertEquals(1, left().size)
        job.cancelAndJoin()
        assertEquals(emptyList(), left())
    }

    @Test
    fun aFullDiskIsAQuota() = runTest {
        val full = object : ForwardingFileSystem(fs) {
            override fun sink(file: Path, mustCreate: Boolean): Sink {
                val real = super.sink(file, mustCreate)
                return object : Sink {
                    override fun write(source: Buffer, byteCount: Long) = throw IOException("ENOSPC")
                    override fun flush() = real.flush()
                    override fun timeout(): Timeout = real.timeout()
                    override fun close() = real.close()
                }
            }
        }
        val d = downloads(full)
        // met while writing, and only at the end by a body small enough to sit in the buffer
        for (size in listOf(100_000, 4)) {
            assertEquals("E_QUOTA", assertFailsWith<HostException> { d.receive(null, "/x") { it.write(ByteArray(size)); HttpResponse(200, pdf) } }.code)
        }
        assertEquals(emptyList(), left())
    }

    @Test
    fun theFirstPageOfAProcessRemovesWhatIsOverADayOld() = runTest {
        fs.createDirectories(root / "old")
        fs.write(root / "old" / "a.pdf") { writeUtf8("a") }
        val written = fs.metadata(root / "old").lastModifiedAtMillis!!
        downloads { written + 23.hours.inWholeMilliseconds }.pdf()
        assertTrue(fs.exists(root / "old" / "a.pdf"), "younger than a day")
        downloads { written + 25.hours.inWholeMilliseconds }.pdf()
        assertFalse(fs.exists(root / "old"))
        assertTrue(log.isEmpty(), log.toString())
    }

    @Test
    fun signingOutRemovesEveryFile() = runTest {
        val d = downloads()
        val file = d.pdf().file!!
        delay(1)
        assertTrue(d.exists(file))
        session.value = Session(true, null)
        session.value = Session.LoggedOut
        eventually { left().isEmpty() }
        assertFalse(d.exists(file))
    }

    @Test
    fun aSignOutNoPageSawIsMadeUpForByTheNextProcess() = runTest {
        // written by a process that is gone, so nothing but the next one can remove it
        fs.createDirectories(root / "old")
        fs.write(root / "old" / "a.pdf") { writeUtf8("a") }
        session.value = Session.LoggedOut
        val next = downloads()
        val file = next.pdf().file!!
        assertFalse(fs.exists(root / "old"))
        assertTrue(next.exists(file), "one downloaded signed out stays")
    }

    @Test
    fun aDownloadUnderWayWhenTheUserSignsOutIsNotHandedOver() = runTest {
        val d = downloads()
        d.pdf()
        val e = assertFailsWith<HostException> {
            d.receive(null, "/x") {
                it.writeUtf8("the last user's")
                it.flush()
                session.value = Session.LoggedOut
                eventually { left().isEmpty() }
                HttpResponse(200, pdf)
            }
        }
        assertEquals("E_CANCELLED", e.code)
        assertEquals(emptyList(), left())
    }

    @Test
    fun withNoPageShownYetThereIsNowhereToPutIt() = runTest {
        assertEquals("E_UNSUPPORTED", assertFailsWith<HostException> { Downloads(null, sink, fs, { null }).pdf() }.code)
    }

    @Test
    fun ktorsBodyArrivesByteForByteAndTextInItsCharset() = runTest {
        val bytes = "255044460080ff00fe".decodeHex()
        for (strict in listOf(false, true)) {
            val client = HttpClient(MockEngine { request ->
                when (request.url.encodedPath) {
                    "/pdf" -> respond(bytes.toByteArray(), HttpStatusCode.OK, headersOf("Content-Type", "application/pdf"))
                    "/latin" -> respond("e9".decodeHex().toByteArray(), HttpStatusCode.OK, headersOf("Content-Type", "text/plain; charset=ISO-8859-1"))
                    else -> respond("""{"gone":true}""", HttpStatusCode.NotFound)
                }
            }) { expectSuccess = strict }
            val channel = KtorChannel(client)
            suspend fun get(path: String) = Buffer().let { it to channel.request(HttpRequest("GET", "https://x$path", emptyMap(), null, null), it) }
            get("/pdf").let { (body, r) -> assertEquals(bytes, body.readByteString()); assertEquals("application/pdf", r.headers["content-type"]) }
            get("/latin").let { (body, r) -> assertEquals("é", body.text(r)) }
            get("/none").let { (body, r) -> assertEquals(404, r.status); assertEquals("""{"gone":true}""", body.text(r)) }
        }
    }
}
