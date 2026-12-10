package app.tinyui.updates

import app.tinyui.PageFailure
import app.tinyui.TinyUI
import app.tinyui.bundle.BuildManifest
import app.tinyui.bundle.Bundle
import app.tinyui.bundle.PageInfo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okio.ByteString.Companion.encodeUtf8
import okio.ByteString.Companion.toByteString
import okio.FileSystem
import okio.IOException
import okio.Path
import wang.harlon.quickjs.QuickJs
import kotlin.concurrent.Volatile

/**
 * Hot updates for a set of packages (docs/updates.md §4): verifies, stores, selects and rolls back, never
 * fetches on its own. The host provides its embedded packages, a `fetch` for the relative paths of §2, a
 * directory, a stable install id and the `hostVersion` it declares.
 */
class Updates internal constructor(
    packages: List<Bundle>,
    val hostVersion: String,
    private val dir: Path,
    private val installId: String,
    private val fetch: suspend (path: String) -> ByteArray,
    private val onEvent: (UpdateEvent) -> Unit,
    private val fs: FileSystem,
    private val engine: String,
    private val tinyui: String,
    private val verifier: SignatureVerifier,
) {
    constructor(
        packages: List<Bundle>,
        hostVersion: String,
        dir: Path,
        installId: String,
        fetch: suspend (path: String) -> ByteArray,
        onEvent: (UpdateEvent) -> Unit = {},
    ) : this(packages, hostVersion, dir, installId, fetch, onEvent, platformFileSystem, QuickJs.upstreamCommit, TinyUI.version, PlatformSignatureVerifier)

    private val packages: Map<String, Package>
    private val checkLock = Mutex()
    private var inFlight: CompletableDeferred<Map<String, CheckResult>>? = null
    private val _status = MutableStateFlow<Map<String, PackageStatus>>(emptyMap())

    /**
     * What every package is doing in this process, by package name (docs/updates.md §4.7): for a host's debug panel
     * or [UpdatesStatusLine]. It only tells; what a process runs is still chosen at construction.
     */
    val status: StateFlow<Map<String, PackageStatus>> = _status.asStateFlow()

    init {
        require(packages.isNotEmpty()) { "Updates needs at least one embedded package" }
        require(isHostVersion(hostVersion)) { "hostVersion must be a positive integer, got \"$hostVersion\"; it counts what the host provides to pages, it is not the App version" }
        val byName = LinkedHashMap<String, Package>()
        for (bundle in packages) {
            require(bundle.name !in byName) { "two embedded packages are named ${bundle.name}" }
            byName[bundle.name] = Package(bundle)
        }
        this.packages = byName
        for (p in byName.values) p.unusable.takeIf { it.isNotEmpty() }?.let { onEvent(UpdateEvent.EmbeddedIncompatible(p.name, p.embedded.manifest.version, it)) }
        for (p in byName.values) p.selectAtStartup()
        // App upgrades drop packages: their directories go too; one that will not go must not fail the host's startup
        fs.listOrNull(dir)?.filter { it.name !in byName }?.forEach { runCatching { fs.deleteRecursively(it) } }
        // Running goes out before the bytes are read, so a host tagging its events with it has it on the first one;
        // a corrupted install sends a second Running for embedded, before any page can get this instance
        for (p in byName.values) {
            val selected = p.selected
            onEvent(UpdateEvent.Running(p.name, selected?.version ?: p.embedded.manifest.version, if (selected == null) Source.EMBEDDED else Source.INSTALLED))
        }
        for (p in byName.values) {
            if (!p.verifyAtStartup()) onEvent(UpdateEvent.Running(p.name, p.embedded.manifest.version, Source.EMBEDDED))
        }
        _status.value = byName.values.associate { it.name to PackageStatus(it.current.manifest, if (it.current === it.embedded) Source.EMBEDDED else Source.INSTALLED) }
    }

    /** The bundle every page of [pkg] loads from in this process: chosen at construction, embedded again after a rollback. */
    fun current(pkg: String): Bundle = pkg(pkg).current

    /**
     * What the page named [name] (`<package>/<path>`) declares about itself, in the bundle its package runs from in
     * this process; null when the App has no such package or the package no such page. A host asks before opening a
     * page a page or its own code named: null means do not open, and report.
     */
    fun pageInfo(name: String): PageInfo? = packages[name.substringBefore('/')]?.current?.manifest?.pageInfo(name)

    /**
     * Runs the check for every package at once; a second call while one is running joins it, and its events keep the
     * [trigger] of the call that started it.
     */
    suspend fun check(trigger: CheckTrigger = CheckTrigger.MANUAL): Map<String, CheckResult> {
        val (run, owner) = checkLock.withLock {
            inFlight?.let { it to false } ?: CompletableDeferred<Map<String, CheckResult>>().also { inFlight = it }.let { it to true }
        }
        if (!owner) return run.await()
        try {
            val results = coroutineScope { packages.keys.map { pkg -> async { pkg to check(pkg, trigger) } }.map { it.await() } }.toMap()
            run.complete(results)
            return results
        } catch (e: Throwable) {
            run.completeExceptionally(e)
            throw e
        } finally {
            checkLock.withLock { inFlight = null }
        }
    }

    /**
     * One package; two calls for the same package at once run one after the other. What [status] says of the check is
     * written under the package lock, so it is true at every instant however the calls overlap.
     */
    suspend fun check(pkg: String, trigger: CheckTrigger = CheckTrigger.MANUAL): CheckResult {
        val p = pkg(pkg)
        return p.lock.withLock {
            change(p) { it.copy(checking = true) }
            try {
                p.check().also { result ->
                    change(p) { it.copy(lastCheck = result, pending = if (result is CheckResult.Installed) p.installedManifest else it.pending) }
                }
            } finally {
                change(p) { it.copy(checking = false) }
            }
        }.also { onEvent(it.toEvent(pkg, trigger)) }
    }

    internal fun embedded(pkg: String): Bundle = pkg(pkg).embedded

    /**
     * A page of [bundle], an installed package of [pkg], failed (docs/updates.md §4.5): blacklist that version and go
     * back to embedded. A newer version `check()` installed meanwhile is left alone, only the failed one is dropped.
     *
     * Pages opened from now on get embedded at once; the rest waits for the package lock, which a running `check()`
     * holds for its whole download, and is not cancellable: the page that asked may be gone by then. Never throws:
     * a state that cannot be saved is a [UpdateEvent.Failed] (storage), the process stays on embedded anyway.
     */
    internal suspend fun rollBack(pkg: String, bundle: Bundle, page: String, failure: PageFailure) {
        val p = pkg(pkg)
        val version = bundle.manifest.version
        p.current = p.embedded
        change(p) { it.copy(running = p.embedded.manifest, source = Source.EMBEDDED) }
        withContext(NonCancellable) {
            p.lock.withLock {
                if (version !in p.failed) p.failed += version
                val drop = p.installed == version
                if (drop) p.installed = null
                // the blacklist reaches the disk before the files go: a crash in between must not let check() install it again
                val saved = try {
                    p.saveState()
                    true
                } catch (e: IOException) {
                    onEvent(UpdateEvent.Failed(pkg, version, FailStage.STORAGE, "rollback not saved: ${e.message ?: e}"))
                    false
                }
                // The version this process started on keeps its files for the pages still open, and the next start clears
                // it. Not when the blacklist did not reach the disk: then the missing files are all that keeps the next
                // start off the bad version, and that outweighs the pictures of a page that is failing anyway
                if (drop && (version != p.startedOn || !saved)) runCatching { fs.deleteRecursively(p.root / INSTALLED / version) }
            }
            onEvent(UpdateEvent.RolledBack(pkg, version, page, failure.kind, failure.error.buildId, failure.message))
        }
    }

    /** [status] is where these facts live: each place changes its own part of the latest value, in one step. */
    private fun change(p: Package, change: (PackageStatus) -> PackageStatus) {
        _status.update { all -> all[p.name]?.let { all + (p.name to change(it)) } ?: all }
    }

    private fun pkg(name: String): Package = packages[name] ?: throw IllegalArgumentException("no embedded package named $name; have ${packages.keys}")

    private fun inRollout(pkg: String, version: String, rollout: Int): Boolean {
        val hash = "$installId:$pkg:$version".encodeUtf8().sha256()
        val bucket = ((hash[0].toLong() and 0xff) shl 24 or ((hash[1].toLong() and 0xff) shl 16) or ((hash[2].toLong() and 0xff) shl 8) or (hash[3].toLong() and 0xff)) % 100
        return bucket < rollout
    }

    @Serializable
    private class State(val installed: String? = null, val failed: List<String> = emptyList())

    private class Pointer(val version: String, val rollout: Int, val signature: String)

    private inner class Package(val embedded: Bundle) {
        val name: String = embedded.name
        val root: Path = dir / name
        val lock = Mutex()
        var installed: String? = null
        val failed = ArrayList<String>()
        /** Written by a rollback outside [lock], read by pages on other threads: they must see embedded at once. */
        @Volatile
        var current: Bundle = embedded
        /** The manifest of what [check] installed last; written and read under [lock]. */
        var installedManifest: BuildManifest? = null

        /**
         * The installed version this process started on, if any. Its directory stays until the next start, whatever
         * happens meanwhile (a newer install, a rollback): its pages that are still open read their images from it.
         */
        var startedOn: String? = null
        /** Why embedded cannot run on this host; it then stays the floor only in name: pages fail, installs do not compare against it. */
        val unusable: Set<Mismatch> = buildSet {
            if (embedded.manifest.engine != engine) add(Mismatch.ENGINE)
            if (!TinyUI.isCompatible(tinyui, embedded.manifest.tinyui)) add(Mismatch.TINYUI)
        }
        private val embeddedCreatedAt: String? get() = embedded.manifest.createdAt.takeIf { unusable.isEmpty() }

        /** The install [selectAtStartup] picked from its manifest, until [verifyAtStartup] has checked its bytes. */
        var selected: BuildManifest? = null
            private set

        fun selectAtStartup() {
            readState()
            runCatching { fs.deleteRecursively(root / STAGING) }
            val installedDir = root / INSTALLED
            val keep = installed
            // an older version that will not go stays for the next start to try: it is never the one selected
            fs.listOrNull(installedDir)?.filter { it.name != keep }?.forEach { runCatching { fs.deleteRecursively(it) } }
            if (keep == null) return
            selected = selectInstalled(installedDir / keep)
            if (selected == null) dropInstalled()
        }

        /** The installed manifest when it is still the one to run: newer than embedded, this host version and engine, a compatible tinyui. */
        private fun selectInstalled(dir: Path): BuildManifest? {
            val manifest = runCatching { BuildManifest.parse(fs.read(dir / MANIFEST) { readUtf8() }) }.getOrNull() ?: return null
            if (manifest.name != name || manifest.hostVersion != hostVersion || manifest.version in failed) return null
            if (manifest.engine != engine || !TinyUI.isCompatible(tinyui, manifest.tinyui)) return null
            if (embeddedCreatedAt?.let { manifest.createdAt <= it } == true) return null
            return manifest
        }

        /**
         * Reads every file of [selected] against its hash; false when one does not match and the package is back on embedded.
         * Bytecode and strings stay in memory (small, read once per page). Nothing else does: images can be hundreds of KB
         * each and Image's cache keeps what is on screen, and a kind of file this library does not read yet need not cost
         * memory for the life of the process, so they are read from disk again when asked, and checked again, since the
         * file may have changed since startup. The directory of the version the process started on stays until the next start (see [startedOn]).
         */
        fun verifyAtStartup(): Boolean {
            val manifest = selected ?: return true
            selected = null
            val dir = root / INSTALLED / manifest.version
            val files = HashMap<String, ByteArray>()
            val kept = manifest.pages.mapTo(HashSet(), manifest::bytecode) + manifest.i18n?.files?.values.orEmpty()
            for (path in manifest.payload) {
                val bytes = runCatching { fs.read(dir / path) { readByteArray() } }.getOrNull()
                if (bytes == null || bytes.toByteString().sha256().hex() != manifest.hashes[path]) {
                    failed += manifest.version
                    onEvent(UpdateEvent.Failed(name, manifest.version, FailStage.INTEGRITY, "$path is missing or does not match manifest.hashes"))
                    dropInstalled()
                    return false
                }
                if (path in kept) files[path] = bytes
            }
            current = Bundle(manifest) { path -> files[path] ?: manifest.hashes[path]?.let { readVerified(dir / path, it) } }
            startedOn = manifest.version
            return true
        }

        /** The file when it still matches [hash]; null when it is gone or changed. */
        private fun readVerified(file: Path, hash: String?): ByteArray? {
            val bytes = runCatching { fs.read(file) { readByteArray() } }.getOrNull() ?: return null
            return bytes.takeIf { it.toByteString().sha256().hex() == hash }
        }

        private fun dropInstalled() {
            val keep = installed ?: return
            installed = null
            // a full disk must not fail the host's startup: unsaved, the next start makes the same choice again
            runCatching { saveState() }
            runCatching { fs.deleteRecursively(root / INSTALLED / keep) }
        }

        suspend fun check(): CheckResult {
            val pointer = try {
                parsePointer(fetch("$name/$hostVersion/$POINTER").decodeToString())
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                currentCoroutineContext().ensureActive()
                return CheckResult.Failed(null, FailStage.POINTER, e.message ?: e.toString())
            }
            val version = pointer.version
            if (!isPathSegment(version)) return CheckResult.Failed(version, FailStage.POINTER, "version \"$version\" is not a path segment")
            if (version == installed) return CheckResult.UpToDate(version)
            if (version == embedded.manifest.version && unusable.isEmpty()) return CheckResult.UpToDate(version)
            if (version in failed) return CheckResult.Skipped(version, SkipReason.FAILED_BEFORE)
            if (!inRollout(name, version, pointer.rollout)) return CheckResult.Skipped(version, SkipReason.ROLLOUT)

            val manifestBytes = try {
                fetch("$name/$hostVersion/$version/$MANIFEST")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                currentCoroutineContext().ensureActive()
                return CheckResult.Failed(version, FailStage.MANIFEST, e.message ?: e.toString())
            }
            val trusted = embedded.manifest.publicKey
            if (!verifier.verify(trusted, manifestBytes, pointer.signature)) {
                val theirs = runCatching { BuildManifest.parse(manifestBytes.decodeToString()).publicKey }.getOrNull()
                val hint = if (theirs == trusted) "the manifest names the embedded publicKey" else "the manifest names another publicKey (rotated?)"
                return CheckResult.Failed(version, FailStage.SIGNATURE, "signature does not verify; $hint")
            }
            val manifest = try {
                BuildManifest.parse(manifestBytes.decodeToString())
            } catch (e: Exception) {
                return CheckResult.Failed(version, FailStage.MANIFEST, e.message ?: e.toString())
            }
            val mismatch = buildSet {
                if (manifest.name != name) add(Mismatch.NAME)
                if (manifest.version != version) add(Mismatch.VERSION)
                if (manifest.hostVersion != hostVersion) add(Mismatch.HOST_VERSION)
                if (manifest.engine != engine) add(Mismatch.ENGINE)
                if (!TinyUI.isCompatible(tinyui, manifest.tinyui)) add(Mismatch.TINYUI)
            }
            if (mismatch.isNotEmpty()) return CheckResult.Skipped(version, SkipReason.INCOMPATIBLE, mismatch)
            if (embeddedCreatedAt?.let { manifest.createdAt <= it } == true) return CheckResult.Skipped(version, SkipReason.OLDER_THAN_EMBEDDED)

            val stagingRoot = root / STAGING
            val staging = stagingRoot / version
            fun discard() = runCatching { fs.deleteRecursively(stagingRoot) }
            try {
                fs.deleteRecursively(stagingRoot)
                fs.createDirectories(staging)
                val failure = downloadInto(staging, manifest, manifestBytes)
                if (failure != null) {
                    discard()
                    return failure
                }
                val target = root / INSTALLED / version
                fs.createDirectories(root / INSTALLED)
                fs.deleteRecursively(target)
                fs.atomicMove(staging, target)
                discard()
                installed = version
                saveState()
                installedManifest = manifest
                // the install is committed: an older directory that will not go is cleaned up at the next start, not a failed check.
                // The version this process started on stays: its pages read their images from it until the next start
                runCatching { fs.list(root / INSTALLED).filter { it.name != version && it.name != startedOn }.forEach { fs.deleteRecursively(it) } }
            } catch (e: CancellationException) {
                discard()
                throw e
            } catch (e: IOException) {
                discard()
                return CheckResult.Failed(version, FailStage.STORAGE, e.message ?: e.toString())
            }
            return CheckResult.Installed(version)
        }

        /** Every file of [manifest] into [staging], each checked against `hashes`; null once all are there. */
        private suspend fun downloadInto(staging: Path, manifest: BuildManifest, manifestBytes: ByteArray): CheckResult.Failed? {
            val version = manifest.version
            for (path in manifest.payload) {
                val bytes = try {
                    fetch("$name/$hostVersion/$version/$path")
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    currentCoroutineContext().ensureActive()
                    return CheckResult.Failed(version, FailStage.DOWNLOAD, "$path: ${e.message ?: e}")
                }
                if (bytes.toByteString().sha256().hex() != manifest.hashes[path]) {
                    return CheckResult.Failed(version, FailStage.INTEGRITY, "$path does not match manifest.hashes")
                }
                val file = staging / path
                file.parent?.let { fs.createDirectories(it) }
                fs.write(file) { write(bytes) }
            }
            fs.write(staging / MANIFEST) { write(manifestBytes) }
            return null
        }

        private fun readState() {
            val state = runCatching { json.decodeFromString(State.serializer(), fs.read(root / STATE) { readUtf8() }) }.getOrNull() ?: return
            installed = state.installed
            failed += state.failed
        }

        fun saveState() {
            // a temporary file and a rename: the state is whole at every instant
            fs.createDirectories(root)
            val tmp = root / "$STATE.tmp"
            fs.write(tmp) { writeUtf8(json.encodeToString(State.serializer(), State(installed, failed.takeLast(MAX_FAILED)))) }
            fs.atomicMove(tmp, root / STATE)
        }
    }

    private fun parsePointer(text: String): Pointer {
        val root = Json.parseToJsonElement(text).jsonObject
        val version = root["version"]?.jsonPrimitive?.content ?: throw IllegalArgumentException("current.json has no version")
        val signature = root["signature"]?.jsonPrimitive?.content ?: throw IllegalArgumentException("current.json has no signature")
        val rollout = root["rollout"]?.let { it.jsonPrimitive.intOrNull ?: throw IllegalArgumentException("current.json rollout is not an integer: $it") } ?: 100
        return Pointer(version, rollout.coerceIn(0, 100), signature)
    }

    private companion object {
        const val POINTER = "current.json"
        const val MANIFEST = "manifest.json"
        const val STATE = "state.json"
        const val STAGING = "staging"
        const val INSTALLED = "installed"
        const val MAX_FAILED = 10
        val json = Json { ignoreUnknownKeys = true }

        fun isHostVersion(value: String): Boolean = value.isNotEmpty() && value[0] in '1'..'9' && value.all { it in '0'..'9' }

        fun isPathSegment(value: String): Boolean = value.isNotEmpty() && value != "." && value != ".." && value.all { it.isLetterOrDigit() || it == '.' || it == '_' || it == '-' }
    }
}

/** okio declares `FileSystem.SYSTEM` per platform, not in common code. */
internal expect val platformFileSystem: FileSystem
