package app.tinyui

import io.ktor.client.HttpClient
import io.ktor.client.plugins.websocket.DefaultClientWebSocketSession
import io.ktor.client.plugins.websocket.webSocketSession
import io.ktor.client.request.header
import io.ktor.http.HttpHeaders
import io.ktor.websocket.CloseReason
import io.ktor.websocket.Frame
import io.ktor.websocket.close
import io.ktor.websocket.readText
import kotlinx.coroutines.cancel
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Opens the connections behind a page's `WebSocket` (docs/native-api.md §18). There is one, the framework's own, with no
 * identity of the host's; it is an interface so that tests can put a fake in its place.
 */
internal fun interface SocketConnector {
    /** Returns once the handshake is over; whatever it throws is why the connection did not open. */
    suspend fun connect(url: String, protocols: List<String>): SocketConnection
}

internal interface SocketConnection {
    /** The subprotocol the server picked, "" when it picked none. */
    val protocol: String

    suspend fun send(text: String)

    /** The next text frame, or null once the connection has ended ([closed] then says how); throws when it broke. */
    suspend fun receive(): String?

    /** Sends the close frame; [receive] answers null once the peer has said goodbye too, or the wait for it is over. */
    suspend fun close(code: Int, reason: String)

    /** How the connection ended, asked after [receive] answered null; null when it ended without a close frame. */
    suspend fun closed(): SocketClose?

    /** Drops the connection at once: the page is going, or gave up before it opened. */
    fun abort()
}

internal class SocketClose(val code: Int, val reason: String)

/** The connector every host gets: the platform's ktor client, the one the `default` http channel uses. */
internal class KtorSocketConnector(private val client: () -> HttpClient) : SocketConnector {
    override suspend fun connect(url: String, protocols: List<String>): SocketConnection {
        val session = client().webSocketSession(url) {
            if (protocols.isNotEmpty()) header(HttpHeaders.SecWebSocketProtocol, protocols.joinToString(", "))
        }
        return KtorSocketConnection(session)
    }
}

private class KtorSocketConnection(private val session: DefaultClientWebSocketSession) : SocketConnection {
    override val protocol: String = session.call.response.headers[HttpHeaders.SecWebSocketProtocol].orEmpty()

    override suspend fun send(text: String) = session.send(Frame.Text(text))

    override suspend fun receive(): String? {
        while (true) {
            val next = session.incoming.receiveCatching()
            val frame = next.getOrNull() ?: run {
                next.exceptionOrNull()?.let { throw it }
                return null
            }
            // text only: a binary frame is dropped; ping, pong and close are the session's own business
            if (frame is Frame.Text) return frame.readText()
        }
    }

    override suspend fun close(code: Int, reason: String) = session.close(CloseReason(code.toShort(), reason))

    // an engine that lost the connection may fail this, or never complete it: both mean there was no close frame
    override suspend fun closed(): SocketClose? =
        withTimeoutOrNull(CLOSE_REASON_WAIT_MS) { runCatching { session.closeReason.await() }.getOrNull() }
            ?.let { SocketClose(it.code.toInt(), it.message) }

    override fun abort() = session.cancel()

    private companion object {
        const val CLOSE_REASON_WAIT_MS = 2_000L
    }
}
