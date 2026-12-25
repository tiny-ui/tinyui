package app.tinyui

import kotlin.concurrent.atomics.AtomicReference
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.concurrent.atomics.update
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.serializer
import okio.BufferedSink

/**
 * J4 `navigation.push` / `navigation.replace` / `navigation.pop`; results travel back as K5 `navigation.result`
 * (docs/native-api.md §3).
 *
 * [from] is the mount that called. A page kept in the back stack keeps running, and pages may live in several
 * stacks, so the host acts on the caller, not on whatever is on top: it mounts each page with a [PageLocal] naming
 * its own entry and reads it back here, within the call: `locals` follow the page's latest composition, and a read
 * after hopping threads may see a newer value.
 *
 * - [pop] closes the caller, wherever it is in its stack, and tells the page below it, as Android's `finish()` or
 *   SwiftUI's `dismiss` do: that page gets `navigation.result` with `resultJson`, or with `null` when there is none
 *   (a `pop()` without a result arrives here as a null `resultJson`). The host does the same when it closes a page
 *   itself (system back, a sheet swiped away): every close is told, so a page waiting for a result learns that
 *   none is coming
 * - [replace] closes the caller and opens `page` where it stood, as one change of the stack
 * - `since`, on both, widens what closes to a run of pages: from the nearest page of that name at or below the
 *   caller in its stack, up to the caller. That is how a flow drops its finished steps or leaves as a whole; the
 *   page names the start of its own flow, not what it was opened from. A name that is not there closes the caller
 *   alone, and is worth a report through [PageSink]
 * - [push] from a page that is not on top is the host's call; ignoring it and reporting through [PageSink] is the
 *   usual choice, a covered page should not take the user elsewhere
 */
interface Navigator {
    fun push(page: String, paramsJson: String, from: PageContext)
    fun replace(page: String, paramsJson: String, since: String?, from: PageContext)
    fun pop(resultJson: String?, since: String?, from: PageContext)

    object None : Navigator {
        override fun push(page: String, paramsJson: String, from: PageContext) {}
        override fun replace(page: String, paramsJson: String, since: String?, from: PageContext) {}
        override fun pop(resultJson: String?, since: String?, from: PageContext) {}
    }
}

/** A store value with the monotonic version of its write; listeners drop what arrives out of order. */
class StoreValue(val json: String, val version: Long)

/** App-wide key → JSON text, in memory; the truth for cross-page state (docs/native-api.md §4). */
interface Store {
    fun getJson(key: String): String?
    fun setJson(key: String, json: String)
    /** [listener] receives every write to [key], possibly out of order across threads; the returned handle removes it. */
    fun observe(key: String, listener: (StoreValue) -> Unit): AutoCloseable
}

inline fun <reified T> Store.set(key: String, value: T) = setJson(key, Json.encodeToString(serializer<T>(), value))

/** Writes every value of [flow] to [key] until [scope] ends. */
fun <T> Store.bind(key: String, flow: Flow<T>, scope: CoroutineScope, serializer: KSerializer<T>): Job =
    scope.launch { flow.collect { setJson(key, Json.encodeToString(serializer, it)) } }

inline fun <reified T> Store.bind(key: String, flow: Flow<T>, scope: CoroutineScope): Job = bind(key, flow, scope, serializer<T>())

/** Copy-on-write: pages subscribe on their engine threads while the host writes from anywhere. */
@OptIn(ExperimentalAtomicApi::class)
internal class InMemoryStore : Store {
    private val values = AtomicReference<Map<String, StoreValue>>(emptyMap())
    private val listeners = Listeners<StoreValue>()

    override fun getJson(key: String): String? = values.load()[key]?.json

    override fun setJson(key: String, json: String) {
        var written: StoreValue? = null
        values.update { map -> StoreValue(json, (map[key]?.version ?: 0) + 1).also { written = it }.let { map + (key to it) } }
        listeners.notify(key, written!!)
    }

    override fun observe(key: String, listener: (StoreValue) -> Unit): AutoCloseable = listeners.add(key, listener)
}

/** One request of J3 `http.request`; [body] is the text to send, its `Content-Type` among [headers]. */
/** [tags]: the page's notes for this channel (`captchaScene`), never sent; the built-in channels ignore them (docs/native-api.md §6). */
class HttpRequest(
    val method: String,
    val url: String,
    val headers: Map<String, String>,
    val body: String?,
    val timeoutMs: Long?,
    val tags: Map<String, String> = emptyMap(),
)

/** The status line and headers; the body went into the sink of [HttpChannel.request]. */
class HttpResponse(val status: Int, val headers: Map<String, String>)

/** Where a page's requests go out (docs/native-api.md §6): the built-in `default`, or one the host registers with its identity. */
fun interface HttpChannel {
    /**
     * Sends [request] and writes the response's body, as it arrives, into [body]: a page's `http.request` reads it as
     * text, its `download` keeps it as a file, and the channel need not know which. Write the final response's only: one
     * the channel answers itself (a refresh and a retry after 401) must not leave its bytes there.
     *
     * Any status is a response; throw [HostException] for E3 codes, anything else counts as E_NET. [body] is the
     * framework's to close.
     */
    suspend fun request(request: HttpRequest, body: BufferedSink): HttpResponse
}

/** An E3 failure with one of the codes in docs/native-api.md §14. */
class HostException(val code: String, message: String) : Exception(message)

/** The login session a host provides (docs/native-api.md §9); [userId] is a stable, non-secret id, never a token; null when logged out or not yet known. */
data class Session(val loggedIn: Boolean, val userId: String?) {
    companion object {
        val LoggedOut = Session(false, null)
    }
}

/** [signIn] runs the host's login flow and returns when it ends, whatever the outcome. */
class SessionSource(val state: StateFlow<Session>, val signIn: suspend (source: String) -> Unit)

/**
 * The App's language as the host holds it (docs/native-api.md §8): [state] is the current one (BCP 47), which pages
 * follow; [set] changes it when a page asks (`i18n.setLocale`), and throws [HostException] `E_INVALID` for a
 * language the App does not have. Without [set] pages can only read it. [available] is what the App can be set to,
 * in the order the host shows them (`i18n.locales`): the one list a language picker in a page is built from. When it
 * is given, a page asking for anything else is answered `E_INVALID` without [set] being called, and an empty list
 * offers nothing. Null says the host keeps no such list: pages read an empty one and [set] decides alone.
 */
class LocaleSource(
    val state: StateFlow<String>,
    val available: List<String>? = null,
    val set: (suspend (locale: String) -> Unit)? = null,
)

/** Where `analytics.track` goes (docs/native-api.md §12); [props] hold String, Long, Double, Boolean or null. */
fun interface AnalyticsSink {
    fun track(name: String, props: Map<String, Any?>, page: PageContext)
}

/** Opens a link for `linking.openUrl` (docs/native-api.md §11); throw [HostException] `E_UNSUPPORTED` when nothing can. */
fun interface LinkOpener {
    suspend fun open(url: String, page: PageContext)

    companion object {
        /** The platform's own handling: Android `ACTION_VIEW`, iOS `UIApplication.open`. */
        val System: LinkOpener = LinkOpener { url, page -> page.openWithSystem(url) }
    }
}

/** One bus for host events and business events; pages subscribe per topic (docs/app-model.md §3). */
class EventBus {
    private val listeners = Listeners<String>()

    fun emit(topic: String, payloadJson: String) = listeners.notify(topic, payloadJson)

    fun subscribe(topic: String, listener: (String) -> Unit): AutoCloseable = listeners.add(topic, listener)
}

@OptIn(ExperimentalAtomicApi::class)
internal class Listeners<T> {
    private val byKey = AtomicReference<Map<String, List<(T) -> Unit>>>(emptyMap())

    fun add(key: String, listener: (T) -> Unit): AutoCloseable {
        byKey.update { it + (key to (it[key].orEmpty() + listener)) }
        return AutoCloseable { byKey.update { it + (key to (it[key].orEmpty() - listener)) } }
    }

    fun notify(key: String, value: T) {
        byKey.load()[key]?.forEach { it(value) }
    }
}
