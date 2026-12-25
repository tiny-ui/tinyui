package app.tinyui.sample

import app.tinyui.AnalyticsSink
import app.tinyui.HttpChannel
import app.tinyui.HttpResponse
import app.tinyui.LocaleSource
import app.tinyui.Navigator
import app.tinyui.PageContext
import app.tinyui.PageError
import app.tinyui.PageSink
import app.tinyui.Session
import app.tinyui.SessionSource
import app.tinyui.TinyUIHost
import app.tinyui.components.ComponentRegistry
import app.tinyui.components.registerBuiltins
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import okio.Path

/** Raise when [sampleHost] changes what pages can use; `tinyui-host/<n>.txt` records each value (docs/updates.md §4.1). */
internal const val HOST_VERSION = "5"

/** The App's language setting; the language button in [App] flips it. */
internal val sampleLocale = MutableStateFlow("en")

private val signedIn = MutableStateFlow(Session.LoggedOut)

/** Stands in for a backend behind the `todos` channel: three pages of todos, 300 ms each. */
private val fakeTodos = HttpChannel { request, body ->
    delay(300)
    val page = Regex("page=(\\d+)").find(request.url)?.groupValues?.get(1)?.toInt()
    if (page == null || page > 3) return@HttpChannel HttpResponse(404, emptyMap())
    val items = (1..8).joinToString(",") { i -> val id = (page - 1) * 8 + i; """{"id":$id,"title":"Todo #$id","done":${id % 3 == 0}}""" }
    val next = if (page < 3) "${page + 1}" else "null"
    body.writeUtf8("""{"items":[$items],"next":$next}""")
    HttpResponse(200, mapOf("content-type" to "application/json"))
}

/** App-level, built once (docs/native-api.md §1); [dataDir] backs `storage`. */
internal fun sampleHost(dataDir: Path? = null) = TinyUIHost(
    components = ComponentRegistry().registerBuiltins(),
    sink = object : PageSink {
        override fun error(error: PageError) = println("TinyUI $error")
        override fun log(line: String) = println("TinyUI $line")
    },
    channels = mapOf("todos" to fakeTodos),
    // read-only for pages: the language button is the App's own (letting pages set it would be a new capability in the host snapshot)
    locale = LocaleSource(sampleLocale, available = listOf("en", "zh")),
    session = SessionSource(signedIn) { delay(500); signedIn.value = Session(true, "demo") },
    // tabs, no stack: a page closing itself (navigation.pop, top bar back) only shows up in the log
    navigator = object : Navigator {
        override fun push(page: String, paramsJson: String, from: PageContext) = println("TinyUI navigation.push $page from ${from.name}")
        override fun replace(page: String, paramsJson: String, since: String?, from: PageContext) = println("TinyUI navigation.replace $page since $since from ${from.name}")
        override fun pop(resultJson: String?, since: String?, from: PageContext) = println("TinyUI navigation.pop since $since from ${from.name}")
    },
    analytics = AnalyticsSink { name, props, page -> println("TinyUI analytics ${page.name} $name $props") },
    dataDir = dataDir,
)
