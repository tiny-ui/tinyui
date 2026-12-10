package app.tinyui.dev

import app.tinyui.bundle.BuildManifest
import app.tinyui.bundle.Bundle
import kotlin.concurrent.Volatile
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** The `tinyui dev` protocol this library speaks (docs/dev-server.md §2). */
const val DEV_PROTOCOL: Int = 1

/** What stands between the sources on the developer's machine and the pages on screen. */
sealed interface DevTrouble {
    val message: String

    /** The server does not answer: not started, or the device cannot reach the address. Pages keep what they have. */
    data class Unreachable(override val message: String) : DevTrouble

    /** The sources as they are now do not build; the server still serves the last build that did. */
    data class BuildFailed(override val message: String) : DevTrouble

    /**
     * What the server serves cannot run here: another package, another protocol, or a build the host cannot run
     * ([problems], as `PackageCheck` words them). Pages show this instead of running something else.
     */
    data class Rejected(val problems: List<String>) : DevTrouble {
        override val message: String get() = problems.joinToString("\n")
    }
}

/**
 * Where one package stands. [bundle] is the latest build the server gave that runs here, null while there is none:
 * pages then run from wherever the host takes them without a dev server.
 */
class DevState internal constructor(internal val build: DevBuild?, val trouble: DevTrouble?, internal val asked: Boolean = true) {
    val bundle: Bundle? get() = build?.bundle

    /** The server has not been asked yet: there is no telling so far whether pages will run from it. */
    val connecting: Boolean get() = !asked

    override fun equals(other: Any?): Boolean = other is DevState && other.build === build && other.trouble == trouble && other.asked == asked
    override fun hashCode(): Int = 31 * (31 * (build?.id?.hashCode() ?: 0) + trouble.hashCode()) + asked.hashCode()
}

/** One build of the server, loaded lazily through [bundle]; [fingerprint] tells whether a page differs between two. */
internal class DevBuild(val id: String, val bundle: Bundle, private val fingerprints: Map<String, String>) {
    /** Everything of the build that reaches [page]; null when the build has no such page. Equal means the page would be the same, byte for byte. */
    fun fingerprint(page: String): String? = fingerprints[page]
}

/**
 * The packages a debug build follows on `tinyui dev` servers (docs/dev-server.md): a page of one of them runs from the
 * server's latest build and is remounted when a build changes it. Nothing is verified and nothing is written to disk,
 * so a host creates this only from what its own build put there (`TinyUIBuild.DEV_SERVERS`, empty outside a developer's
 * machine), never from anything a user can set.
 *
 * A package is asked about while something collects its [state] ([DevPage], [DevStatusLine]), every [interval].
 *
 * @param servers package name → the server's address (`http://127.0.0.1:8790`)
 * @param fetch GET [url], the body of a 2xx response; anything else throws. Typically the host's plain HTTP client
 * @param check why a build cannot run on the host, empty when it can: `{ PackageCheck.problems(it, host) }`, with the
 *   manifests of the App's other packages as `others` when pages navigate across packages
 * @param scope where the polling runs; [close] ends the polling and leaves the scope as it was
 */
class DevPackages(
    servers: Map<String, String>,
    private val fetch: suspend (url: String) -> ByteArray,
    private val check: (BuildManifest) -> List<String>,
    private val interval: Duration = 500.milliseconds,
    scope: CoroutineScope = CoroutineScope(Dispatchers.Default),
    private val timeSource: TimeSource = TimeSource.Monotonic,
) {
    // a job of its own under the caller's: closing this ends the polling, not whatever else runs in that scope
    private val job = SupervisorJob(scope.coroutineContext[Job])
    private val scope = CoroutineScope(scope.coroutineContext + job)
    private val followers = servers.mapValues { (pkg, url) -> Follower(pkg, url.trimEnd('/')) }

    val packages: Set<String> get() = followers.keys

    fun follows(pkg: String): Boolean = pkg in followers

    /** Throws for a package that is not followed; see [follows]. */
    fun state(pkg: String): StateFlow<DevState> = follower(pkg).state

    /** The address [pkg] is followed at. */
    fun server(pkg: String): String = follower(pkg).base

    /**
     * What pages of [pkg] run from right now, asking the server first unless it was asked a moment ago: for what a
     * host decides before it composes a page (how the page is presented), and so that the page then opens on the
     * latest build rather than on the one from when a page of the package was last on screen. Null when [pkg] is not
     * followed or its server has given nothing that runs here.
     */
    suspend fun bundle(pkg: String): Bundle? {
        val follower = followers[pkg] ?: return null
        if (follower.stale) follower.poll()
        return follower.state.value.bundle
    }

    fun close() = job.cancel()

    /**
     * [fetch] within [timeout]. Running out of time is a server that does not answer, an error like any other of
     * [fetch]'s: `withTimeout` would report it as a cancellation, and that ends the coroutine that asked instead.
     */
    private suspend fun get(url: String, timeout: Duration): ByteArray =
        withTimeoutOrNull(timeout) { fetch(url) } ?: throw IllegalStateException("no answer within $timeout")

    private fun follower(pkg: String): Follower = followers[pkg] ?: throw IllegalArgumentException("package $pkg follows no dev server; followed: ${followers.keys}")

    private inner class Follower(val pkg: String, val base: String) {
        private val _state = MutableStateFlow(DevState(null, null, asked = false))
        val state: StateFlow<DevState> = _state.asStateFlow()
        private val lock = Mutex()

        @Volatile private var askedAt: TimeMark? = null

        /** Nobody is watching the package, so what [state] holds may be from long ago. */
        val stale: Boolean get() = askedAt?.let { it.elapsedNow() > interval * 2 } ?: true

        /** The build that was refused, so each poll does not fetch and check it again. */
        private var refused: Pair<String, DevTrouble.Rejected>? = null

        init {
            scope.launch {
                _state.subscriptionCount.map { it > 0 }.distinctUntilChanged().collectLatest { watched ->
                    while (watched) {
                        poll()
                        // a server that is not there is asked less often: each try may sit in a connect timeout
                        delay(if (_state.value.trouble is DevTrouble.Unreachable) interval * 4 else interval)
                    }
                }
            }
        }

        suspend fun poll() = lock.withLock {
            val before = _state.value
            _state.value = try {
                next(before)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                DevState(before.build, DevTrouble.Unreachable("$base: ${e.message ?: e.toString()}"))
            }
            askedAt = timeSource.markNow()
        }

        private suspend fun next(before: DevState): DevState {
            val current = Json.parseToJsonElement(get("$base/current", CURRENT_TIMEOUT).decodeToString()).jsonObject
            val protocol = current["protocol"]?.jsonPrimitive?.intOrNull
            if (protocol != DEV_PROTOCOL) {
                return DevState(null, DevTrouble.Rejected(listOf("$base speaks dev protocol ${protocol ?: "(none)"}, this tinyui speaks $DEV_PROTOCOL: the tinyui-cli of the page project and the tinyui of the host are too far apart")))
            }
            val served = current["package"]?.jsonPrimitive?.contentOrNull
            if (served != pkg) return DevState(null, DevTrouble.Rejected(listOf("$base serves package ${served ?: "(none)"}, not $pkg")))
            val failure = current["error"]?.jsonPrimitive?.contentOrNull?.let { DevTrouble.BuildFailed(it) }
            val id = current["build"]?.jsonPrimitive?.contentOrNull
                ?: return DevState(before.build, failure ?: DevTrouble.BuildFailed("the server has no build yet"))
            if (id == before.build?.id) return DevState(before.build, failure)
            refused?.let { (refusedId, why) -> if (refusedId == id) return DevState(null, why) }

            val text = get("$base/builds/$id/manifest.json", FILE_TIMEOUT).decodeToString()
            val manifest = BuildManifest.parse(text)
            val problems = if (manifest.name != pkg) listOf("$base built package ${manifest.name}, not $pkg") else check(manifest)
            if (problems.isNotEmpty()) {
                val why = DevTrouble.Rejected(problems)
                refused = id to why
                // the previous build is not kept on screen: the sources on the developer's machine are no longer it
                return DevState(null, why)
            }
            refused = null
            val bundle = Bundle(manifest) { path -> get("$base/builds/$id/$path", FILE_TIMEOUT) }
            return DevState(DevBuild(id, bundle, fingerprints(Json.parseToJsonElement(text).jsonObject, manifest)), failure)
        }
    }

    private companion object {
        val CURRENT_TIMEOUT = 3.seconds
        val FILE_TIMEOUT = 10.seconds

        /**
         * Per page, everything of the manifest that reaches it: its bytecode (the code it shares with other pages is
         * bundled into it, and so are the paths of its images), the package's strings, and what it takes and hands back.
         */
        fun fingerprints(raw: JsonObject, manifest: BuildManifest): Map<String, String> {
            val strings = manifest.i18n?.let { i18n -> i18n.defaultLocale + i18n.files.entries.sortedBy { it.key }.joinToString { "${it.key}=${manifest.hashes[it.value]}" } }
            val contracts = raw["contracts"] as? JsonObject
            return manifest.pages.associateWith { page ->
                listOf(manifest.engine, manifest.tinyui, manifest.hashes[manifest.bytecode(page)], manifest.presentation[page], strings, contracts?.get(page)?.toString()).joinToString("|")
            }
        }
    }
}
