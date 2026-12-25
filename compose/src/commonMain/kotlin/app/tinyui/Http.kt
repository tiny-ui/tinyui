package app.tinyui

import io.ktor.client.HttpClient
import io.ktor.client.plugins.ResponseException
import io.ktor.client.request.headers
import io.ktor.client.request.prepareRequest
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse as KtorResponse
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.charset
import io.ktor.http.content.TextContent
import io.ktor.utils.io.charsets.Charsets
import io.ktor.utils.io.charsets.decode
import io.ktor.utils.io.core.ByteReadPacket
import io.ktor.utils.io.readAvailable
import okio.Buffer
import okio.BufferedSink

/** Wraps a host's ktor client as a channel: its plugins (auth, refresh, common headers) apply to the page's requests. */
class KtorChannel(private val client: HttpClient) : HttpChannel {
    override suspend fun request(request: HttpRequest, body: BufferedSink): HttpResponse = try {
        val statement = client.prepareRequest(request.url) {
            method = HttpMethod.parse(request.method.uppercase())
            val contentType = request.headers.entries.firstOrNull { it.key.equals(HttpHeaders.ContentType, ignoreCase = true) }?.value
            headers { request.headers.filterKeys { !it.equals(HttpHeaders.ContentType, ignoreCase = true) }.forEach { (k, v) -> append(k, v) } }
            // ktor owns Content-Type: it travels on the body, not as a header
            request.body?.let { setBody(TextContent(it, contentType?.let(ContentType::parse) ?: ContentType.Text.Plain)) }
        }
        // Streamed, a body can be read once, and a client whose plugins read it first (a validator looking for a business
        // code) leaves nothing. What goes to memory anyway is kept by ktor instead, and may be read again.
        if (body is Buffer) statement.execute().copyTo(body) else statement.execute { it.copyTo(body) }
    } catch (e: ResponseException) {
        // a client that takes a bad status for a failure: thrown before anything was copied
        e.response.copyTo(body)
    }

    /** Piece by piece: a download never has to fit in memory. */
    private suspend fun KtorResponse.copyTo(body: BufferedSink): HttpResponse {
        val channel = bodyAsChannel()
        val chunk = ByteArray(CHUNK)
        while (true) {
            val read = channel.readAvailable(chunk)
            if (read < 0) break
            body.write(chunk, 0, read)
        }
        return HttpResponse(status.value, headers.entries().associate { (k, v) -> k.lowercase() to v.joinToString(", ") })
    }

    private companion object {
        const val CHUNK = 16 * 1024
    }
}

internal fun HttpResponse.header(name: String): String? = headers.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value

/** This body as the text [response] says it is; UTF-8 when it names no charset, or one the platform does not have. */
internal fun Buffer.text(response: HttpResponse): String {
    val charset = runCatching { response.header(HttpHeaders.ContentType)?.let(ContentType::parse)?.charset() }.getOrNull()
    return if (charset == null || charset == Charsets.UTF_8) readUtf8() else charset.newDecoder().decode(ByteReadPacket(readByteArray()))
}
