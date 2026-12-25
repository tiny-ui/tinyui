package app.tinyui

import io.ktor.http.ContentDisposition
import io.ktor.http.HttpHeaders
import io.ktor.http.decodeURLPart
import kotlin.concurrent.Volatile
import kotlin.time.Clock
import kotlin.time.Duration.Companion.hours
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import okio.Buffer
import okio.BufferedSink
import okio.FileSystem
import okio.IOException
import okio.Path
import okio.Sink
import okio.Timeout
import okio.buffer

/** A file a page downloaded; the page itself only gets [id], [name], [type] and [size]. */
internal class DownloadedFile(val id: String, val path: Path, val type: String, val size: Long) {
    val name: String get() = path.name
}

/** What came of a download: [file], or for a status that is not 2xx no file and the body in [refusal]. */
internal class Download(val response: HttpResponse, val file: DownloadedFile?, val refusal: String)

/**
 * The files pages download (docs/native-api.md §19), each in a directory of its own under the App's cache. They may be
 * vouchers and statements, so they do not stay: what is over [KEEP] old goes when the first page of the process shows,
 * and all of it when the user signs out
 * or is found signed out. Not when the page closes: the app that opened a file may still be reading it.
 */
internal class Downloads(
    private val session: StateFlow<Session>?,
    private val sink: PageSink,
    private val fs: FileSystem = platformFileSystem,
    private val extensionOf: (type: String) -> String? = ::fileExtension,
    private val now: () -> Long = { Clock.System.now().toEpochMilliseconds() },
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    @Volatile private var root: Path? = null
    /** The sweep of what earlier processes left; a download waits for it, so it never takes a file of this one. */
    @Volatile private var swept: Job? = null

    /** Called by every page as it shows, on the main thread; the first one of the process counts. */
    fun attach(cacheDir: Path) {
        if (root != null) return
        val dir = cacheDir / DIR
        // read here, not in the coroutines: a sign-out before they get to run must not be missed
        val at = session?.value
        // nobody signed in: whatever is there is from before a sign-out no page was there to see
        swept = scope.launch { sweep(dir, if (at?.loggedIn == false) Long.MAX_VALUE else now() - KEEP.inWholeMilliseconds) }
        root = dir
        if (at != null) scope.launch { clearAtSignOut(session, at, dir) }
    }

    private suspend fun clearAtSignOut(state: StateFlow<Session>, from: Session, dir: Path) {
        swept?.join()
        var last = from
        state.collect { next ->
            val other = last.userId != null && next.userId != null && next.userId != last.userId
            if (last.loggedIn && (!next.loggedIn || other)) sweep(dir, Long.MAX_VALUE)
            last = next
        }
    }

    /** Removes every download last touched before [before]. */
    private fun sweep(dir: Path, before: Long) {
        for (entry in fs.listOrNull(dir).orEmpty()) {
            val at = fs.metadataOrNull(entry)?.lastModifiedAtMillis ?: 0
            if (at < before) delete(entry)
        }
    }

    private fun delete(path: Path) {
        try {
            fs.deleteRecursively(path)
        } catch (e: IOException) {
            sink.log("downloads: could not delete $path: ${e.message}")
        }
    }

    /**
     * Runs [exchange] into a new file. The file is named once the response is known: [fileName] from the page, else the
     * server's, else the end of [url]. Whatever keeps it from being finished, the page closing included, leaves nothing.
     */
    @OptIn(ExperimentalUuidApi::class)
    suspend fun receive(fileName: String?, url: String, exchange: suspend (BufferedSink) -> HttpResponse): Download {
        val root = root ?: throw HostException("E_UNSUPPORTED", "no page has been on screen yet")
        swept?.join()
        val id = Uuid.random().toHexString()
        val dir = root / id
        val part = dir / PART
        var kept = false
        try {
            val out = disk { fs.createDirectories(dir); Watched(fs.sink(part)) }
            val response = try {
                val body = out.buffer()
                try {
                    exchange(body)
                } finally {
                    body.close()
                }
            } catch (e: IOException) {
                // the connection breaking is an IOException as well: only one the file raised is about the disk
                throw out.failure?.let(::noRoom) ?: e
            }
            if (response.status !in 200..299) return Download(response, null, fs.read(part) { Buffer().also { it.writeAll(this) } }.text(response))
            // signed out while it was on its way: the file is gone, and was the last user's
            if (!fs.exists(part)) throw HostException("E_CANCELLED", "the user signed out during the download")
            val type = response.header(HttpHeaders.ContentType)?.substringBefore(';')?.trim()?.lowercase()?.ifEmpty { null } ?: UNKNOWN_TYPE
            val path = dir / named(fileName, response, url, type)
            disk { fs.atomicMove(part, path) }
            val file = DownloadedFile(id, path, type, fs.metadata(path).size ?: 0)
            kept = true
            return Download(response, file, "")
        } finally {
            if (!kept && fs.exists(dir)) delete(dir)
        }
    }

    private fun named(fileName: String?, response: HttpResponse, url: String, type: String): String {
        val name = safeFileName(fileName) ?: safeFileName(response.header(HttpHeaders.ContentDisposition)?.let(::fileNameOf)) ?: safeFileName(lastSegment(url)) ?: "download"
        // the other side picks the app by it, iOS by nothing else
        if ('.' in name || type == UNKNOWN_TYPE) return name
        return extensionOf(type)?.let { "$name.$it" } ?: name
    }

    fun exists(file: DownloadedFile): Boolean = fs.exists(file.path)

    private inline fun <T> disk(block: () -> T): T = try { block() } catch (e: IOException) { throw noRoom(e) }

    private fun noRoom(e: IOException) = HostException("E_QUOTA", "the file could not be written: ${e.message}")

    /** Remembers the file's own failure. */
    private class Watched(private val file: Sink) : Sink {
        var failure: IOException? = null
            private set

        override fun write(source: Buffer, byteCount: Long) = watch { file.write(source, byteCount) }
        override fun flush() = watch { file.flush() }
        override fun close() = watch { file.close() }
        override fun timeout(): Timeout = file.timeout()

        private inline fun watch(block: () -> Unit) = try { block() } catch (e: IOException) { failure = e; throw e }
    }

    internal companion object {
        /** Also in `res/xml/tinyui_files.xml`, which lets Android share this directory and no other. */
        const val DIR = "tinyui-files"
        const val UNKNOWN_TYPE = "application/octet-stream"
        val KEEP = 24.hours
        private const val PART = ".part"
    }
}

private const val MAX_NAME_BYTES = 200
private const val MAX_EXTENSION = 16

/**
 * [raw] as a plain file name, or null when nothing of it is left. It comes from a server or a page: a path in it must not
 * lead out of the download's directory, and nothing in it may disguise what the file is (direction overrides).
 */
internal fun safeFileName(raw: String?): String? {
    val name = raw.orEmpty().substringAfterLast('/').substringAfterLast('\\')
        .filterNot { it.isISOControl() || it in "<>:\"|?*" || it in '\u200E'..'\u200F' || it in '\u202A'..'\u202E' || it in '\u2066'..'\u2069' }
        .trim().trimStart('.').trimEnd('.', ' ')
    if (name.isEmpty()) return null
    if (name.encodeToByteArray().size <= MAX_NAME_BYTES) return name
    // file systems count bytes: the end of the stem goes, the extension stays
    val extension = name.substringAfterLast('.', "").let { if (it.isEmpty() || it.length > MAX_EXTENSION) "" else ".$it" }
    var stem = name.removeSuffix(extension)
    while (stem.encodeToByteArray().size + extension.encodeToByteArray().size > MAX_NAME_BYTES) {
        stem = stem.dropLast(if (stem.last().isLowSurrogate()) 2 else 1)
    }
    return stem + extension
}

/** The name in a `Content-Disposition`: `filename*` (RFC 5987) before `filename`; null when it has none or cannot be read. */
internal fun fileNameOf(disposition: String): String? = runCatching {
    val parsed = ContentDisposition.parse(disposition)
    val extended = parsed.parameter("filename*")?.takeIf { it.startsWith("utf-8'", ignoreCase = true) }
        ?.let { runCatching { it.substringAfter('\'').substringAfter('\'').decodeURLPart() }.getOrNull() }
    extended ?: parsed.parameter("filename")
}.getOrNull()

private fun lastSegment(url: String): String {
    val path = url.substringBefore('#').substringBefore('?').let { if ("://" in it) it.substringAfter("://").substringAfter('/', "") else it }
    val segment = path.substringAfterLast('/')
    return runCatching { segment.decodeURLPart() }.getOrDefault(segment)
}
