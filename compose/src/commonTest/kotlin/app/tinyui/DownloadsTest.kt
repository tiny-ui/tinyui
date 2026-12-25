package app.tinyui

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.HttpResponseValidator
import io.ktor.client.statement.bodyAsText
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
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import okio.Buffer
import okio.ByteString.Companion.decodeHex
import okio.FileSystem
import okio.ForwardingFileSystem
import okio.IOException
import okio.Path
import okio.Path.Companion.toPath
import okio.Sink
import okio.Timeout
import okio.buffer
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
    private val pdf = mapOf("Content-Type" to "Application/PDF; charset=binary")

    private val extensions = mapOf("application/pdf" to "pdf", "text/plain" to "txt", "application/vnd.ms-excel" to "xls", Downloads.UNKNOWN_TYPE to "bin")
    private val types = mapOf("pdf" to "application/pdf", "xlsx" to "application/x-xlsx", "csv" to "text/csv", "php" to "text/php")

    private fun downloads(fs: FileSystem = this.fs, now: () -> Long = { fs.metadataOrNull(root)?.lastModifiedAtMillis ?: 0 }) =
        Downloads(sink, fs, extensions::get, types::get, now).also { it.attach(cache) }

    private fun left(): List<Path> = fs.listOrNull(root).orEmpty()

    private suspend fun Downloads.pdf(name: String? = null, url: String = "https://x/voucher?id=1", headers: Map<String, String> = pdf) =
        receive(name, url) { it.writeUtf8("%PDF"); HttpResponse(200, headers) }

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
    fun aDotInTheNameIsNotAnExtension() = runTest {
        val d = downloads()
        suspend fun name(given: String?, type: String = "application/pdf", url: String = "https://x/") = d.pdf(given, url, mapOf("content-type" to type)).file!!.name
        for (plain in listOf("Statement 2026.12", "No.123")) assertEquals("$plain.pdf", name(plain))
        assertEquals("export.do.pdf", name(null, url = "https://x/export.do?id=1"))
        assertEquals("export.do", name(null, Downloads.UNKNOWN_TYPE, "https://x/export.do"), "nothing says what it is")
        // a server's loose type does not spoil a name that was right
        assertEquals("r.xlsx", name("r.xlsx", "application/vnd.ms-excel"))
        assertEquals("r.xlsx", name(null, "application/vnd.ms-excel", "https://x/r.xlsx"))
        assertEquals("d.csv", name(null, "text/plain", "https://x/d.csv"))
        // the script that answered, unless someone called the file that
        assertEquals("export.php.pdf", name(null, url = "https://x/export.php"))
        assertEquals("export.php", name("export.php"))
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
    fun withNoPageShownYetThereIsNowhereToPutIt() = runTest {
        assertEquals("E_UNSUPPORTED", assertFailsWith<HostException> { Downloads(sink, fs, extensions::get, types::get).pdf() }.code)
    }

    @Test
    fun aClientThatReadsTheBodyFirstLeavesItForThePage() = runTest {
        val client = HttpClient(MockEngine { respond("{}") }) { HttpResponseValidator { validateResponse { it.bodyAsText() } } }
        val body = Buffer()
        assertEquals(200, KtorChannel(client).request(HttpRequest("GET", "https://x/", emptyMap(), null, null), body).status)
        assertEquals("{}", body.readUtf8())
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
            // a download's sink is no Buffer: the same bytes, streamed
            val streamed = Buffer()
            (streamed as Sink).buffer().let { out -> channel.request(HttpRequest("GET", "https://x/pdf", emptyMap(), null, null), out); out.flush() }
            assertEquals(bytes, streamed.readByteString())
            get("/pdf").let { (body, r) -> assertEquals(bytes, body.readByteString()); assertEquals("application/pdf", r.headers["content-type"]) }
            get("/latin").let { (body, r) -> assertEquals("é", body.text(r)) }
            get("/none").let { (body, r) -> assertEquals(404, r.status); assertEquals("""{"gone":true}""", body.text(r)) }
        }
    }
}
