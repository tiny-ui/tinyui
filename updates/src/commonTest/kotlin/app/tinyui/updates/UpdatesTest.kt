package app.tinyui.updates

import app.tinyui.bundle.BuildManifest
import app.tinyui.bundle.Bundle
import app.tinyui.bundle.Presentation
import app.tinyui.PageError
import app.tinyui.PageFailure
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import okio.ByteString.Companion.decodeBase64
import okio.ByteString.Companion.encodeUtf8
import okio.ForwardingFileSystem
import okio.IOException
import okio.Path
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

class UpdatesTest {
    // the real file system on both platforms (okio's fake one does not link on iOS with this Kotlin), a fresh directory per test
    private val fs = platformFileSystem
    private val root: Path = temporaryDirectory() / "tinyui-updates-test-${Random.nextLong().toULong()}"
    private val dir: Path = root / "tinyui"
    private val server = HashMap<String, ByteArray>()
    private val events = ArrayList<UpdateEvent>()
    private val fetch: suspend (String) -> ByteArray = { path -> server[path] ?: throw IOException("404 $path") }

    /** Anything but the literal "bad" verifies: the real algorithm has its own test. */
    private val lenient = SignatureVerifier { _, _, signature -> signature != "bad" }

    @AfterTest
    fun cleanUp() {
        fs.deleteRecursively(root)
    }

    private fun manifest(
        name: String = "shop",
        version: String = "v1",
        createdAt: String = "2026-09-22T10:00:00Z",
        engine: String = Fixture.ENGINE,
        tinyui: String = Fixture.TINYUI,
        publicKey: String = Fixture.PUBLIC_KEY,
        files: Map<String, String> = mapOf("pages/home.jsb" to "HOME-$version"),
        hostVersion: String? = "1",
    ): String {
        val modules = mapOf("$name/home" to "pages/home")
        val hashes = modules.values.joinToString(",") { p -> "\"$p.jsb\":\"${files.getValue("$p.jsb").encodeUtf8().sha256().hex()}\"" }
        val hostVersion = if (hostVersion == null) "" else ",\"hostVersion\":\"$hostVersion\""
        return """{"pages":["$name/home"],"files":{${modules.entries.joinToString(",") { "\"${it.key}\":\"${it.value}\"" }}},"buildIds":{},"name":"$name","publicKey":"$publicKey","version":"$version","createdAt":"$createdAt","engine":"$engine","tinyui":"$tinyui","hashes":{$hashes}$hostVersion}"""
    }

    private fun embedded(
        name: String = "shop",
        version: String = "v0",
        createdAt: String = "2026-09-22T09:00:00Z",
        publicKey: String = Fixture.PUBLIC_KEY,
        engine: String = Fixture.ENGINE,
        tinyui: String = Fixture.TINYUI,
    ): Bundle {
        val files = mapOf("pages/home.jsb" to "HOME-$version")
        val json = manifest(name, version, createdAt, engine, tinyui, publicKey, files = files, hostVersion = null)
        return Bundle(BuildManifest.parse(json)) { path -> files[path]?.encodeToByteArray() }
    }

    /** Publishes [manifestJson] as `<pkg>/<hostVersion>/<version>` with its files and a pointer to it. */
    private fun publish(manifestJson: String, pkg: String = "shop", hostVersion: String = "1", rollout: Int = 100, signature: String = "ok", pointerVersion: String? = null, files: Map<String, String>? = null) {
        val m = BuildManifest.parse(manifestJson)
        val version = pointerVersion ?: m.version
        server["$pkg/$hostVersion/current.json"] = """{"version":"$version","rollout":$rollout,"signature":"$signature"}""".encodeToByteArray()
        server["$pkg/$hostVersion/$version/manifest.json"] = manifestJson.encodeToByteArray()
        val content = files ?: mapOf("pages/home.jsb" to "HOME-${m.version}")
        for ((path, bytes) in content) server["$pkg/$hostVersion/$version/$path"] = bytes.encodeToByteArray()
    }

    private fun updates(vararg bundles: Bundle, installId: String = "install-1", hostVersion: String = "1", verifier: SignatureVerifier = lenient, engine: String = Fixture.ENGINE, tinyui: String = Fixture.TINYUI) =
        Updates(bundles.toList(), hostVersion, dir, installId, fetch, { events += it }, fs, engine, tinyui, verifier)

    private suspend fun pageBytes(bundle: Bundle) = bundle.page("shop/home").module.bytecode.decodeToString()

    @Test
    fun pageInfoIsNullForAPageOrAPackageTheAppDoesNotHave() = runTest {
        val u = updates(embedded())
        assertEquals(Presentation.Screen, u.pageInfo("shop/home")!!.presentation)
        assertNull(u.pageInfo("shop/gone"))
        assertNull(u.pageInfo("other/home"))
    }

    @Test
    fun installsAValidUpdateAndRunsItFromTheNextStart() = runTest {
        publish(manifest())
        val first = updates(embedded())
        assertEquals(listOf<UpdateEvent>(UpdateEvent.Running("shop", "v0", Source.EMBEDDED)), events)
        assertEquals(CheckResult.Installed("v1"), first.check("shop"))
        assertEquals(UpdateEvent.Installed("shop", "v1"), events.last())
        assertEquals("HOME-v0", pageBytes(first.current("shop")), "the process keeps what it started with")
        assertTrue(fs.exists(dir / "shop/installed/v1/manifest.json"))
        assertTrue(fs.exists(dir / "shop/installed/v1/pages/home.jsb"))
        assertFalse(fs.exists(dir / "shop/staging"))
        assertContains(fs.read(dir / "shop/state.json") { readUtf8() }, "\"installed\":\"v1\"")

        events.clear()
        val second = updates(embedded())
        assertEquals(listOf<UpdateEvent>(UpdateEvent.Running("shop", "v1", Source.INSTALLED)), events)
        assertEquals("HOME-v1", pageBytes(second.current("shop")))
        assertEquals(CheckResult.UpToDate("v1"), second.check("shop"))
    }

    /** [manifest] plus one image at `assets/<version>.png` (docs/build-chain.md §12). */
    private fun manifestWithImage(version: String, createdAt: String): Pair<String, Map<String, String>> {
        val files = mapOf("pages/home.jsb" to "HOME-$version", "assets/$version.png" to "PNG-$version")
        val base = manifest(version = version, createdAt = createdAt, files = files)
        val image = "\"assets/$version.png\":\"${files.getValue("assets/$version.png").encodeUtf8().sha256().hex()}\""
        return base.replace("\"hashes\":{", "\"assets\":[\"assets/$version.png\"],\"hashes\":{$image,") to files
    }

    @Test
    fun anInstalledPackagesImagesAreReadFromDiskWhenAskedAndCheckedAgain() = runTest {
        val (json, files) = manifestWithImage("v1", "2026-09-22T10:00:00Z")
        publish(json, files = files)
        updates(embedded()).check("shop")
        val running = updates(embedded()).current("shop")
        val assets = running.page("shop/home").module.assets
        assertEquals("PNG-v1", assets.read("assets/v1.png")?.decodeToString(), "verified at startup, read when Image asks")
        fs.write(dir / "shop/installed/v1/assets/v1.png") { writeUtf8("PNG-v1 changed") }
        assertNull(assets.read("assets/v1.png"), "a file changed since startup is not drawn")
    }

    @Test
    fun aNewerInstallKeepsTheRunningVersionsDirectoryUntilTheNextStart() = runTest {
        val (v1, v1Files) = manifestWithImage("v1", "2026-09-22T10:00:00Z")
        publish(v1, files = v1Files)
        updates(embedded()).check("shop")
        val running = updates(embedded())
        val (v2, v2Files) = manifestWithImage("v2", "2026-09-22T11:00:00Z")
        publish(v2, files = v2Files)
        assertEquals(CheckResult.Installed("v2"), running.check("shop"))
        assertTrue(fs.exists(dir / "shop/installed/v1/assets/v1.png"), "pages of this process still read their images from v1")
        assertEquals("PNG-v1", running.current("shop").page("shop/home").module.assets.read("assets/v1.png")?.decodeToString())
        updates(embedded())
        assertFalse(fs.exists(dir / "shop/installed/v1"), "the next start runs v2 and clears v1")
    }

    @Test
    fun anInstalledPackageForAnotherEngineOrTinyuiIsNotRunAfterTheHostChanges() = runTest {
        publish(manifest())
        for (host in listOf<() -> Updates>({ updates(embedded(), tinyui = "0.0.2") }, { updates(embedded(), engine = "f".repeat(40)) })) {
            assertEquals(CheckResult.Installed("v1"), updates(embedded()).check("shop"))
            events.clear()
            val u = host()
            assertEquals(Source.EMBEDDED, events.filterIsInstance<UpdateEvent.Running>().single().source)
            assertEquals("HOME-v0", pageBytes(u.current("shop")))
            assertFalse(fs.exists(dir / "shop/installed/v1"))
        }
    }

    @Test
    fun aBrokenOrEscapingPointerFails() = runTest {
        val u = updates(embedded())
        assertEquals(FailStage.POINTER, (u.check("shop") as CheckResult.Failed).stage, "404")
        server["shop/1/current.json"] = "not json".encodeToByteArray()
        assertEquals(FailStage.POINTER, (u.check("shop") as CheckResult.Failed).stage)
        server["shop/1/current.json"] = """{"version":"v1","rollout":"all","signature":"ok"}""".encodeToByteArray()
        assertEquals(FailStage.POINTER, (u.check("shop") as CheckResult.Failed).stage, "a rollout that is not an integer is not a default")
        publish(manifest(), pointerVersion = "../escape")
        val escaped = assertIs<CheckResult.Failed>(u.check("shop"))
        assertEquals(FailStage.POINTER, escaped.stage)
        assertFalse(fs.exists(dir / "shop/staging"))
    }

    @Test
    fun aBadSignatureFailsBeforeAnythingElseIsLookedAt() = runTest {
        publish(manifest(name = "other", engine = "x"), signature = "bad")
        val same = assertIs<CheckResult.Failed>(updates(embedded()).check("shop"))
        assertEquals(FailStage.SIGNATURE, same.stage)
        assertContains(same.message, "embedded publicKey")
        publish(manifest(publicKey = Fixture.OTHER_PUBLIC_KEY), signature = "bad")
        val rotated = assertIs<CheckResult.Failed>(updates(embedded()).check("shop"))
        assertContains(rotated.message, "another publicKey")
        assertFalse(fs.exists(dir / "shop/installed"))
    }

    @Test
    fun aManifestForAnotherPackageHostOrEngineIsSkippedAsIncompatible() = runTest {
        val u = updates(embedded())
        publish(manifest(name = "other"))
        assertEquals(CheckResult.Skipped("v1", SkipReason.INCOMPATIBLE, setOf(Mismatch.NAME)), u.check("shop"))
        publish(manifest(engine = "f".repeat(40), tinyui = "0.9.0", hostVersion = "2"))
        assertEquals(setOf(Mismatch.ENGINE, Mismatch.TINYUI, Mismatch.HOST_VERSION), (u.check("shop") as CheckResult.Skipped).mismatch)
        publish(manifest(version = "v9"), pointerVersion = "v1")
        assertEquals(setOf(Mismatch.VERSION), (u.check("shop") as CheckResult.Skipped).mismatch)
        publish(manifest(createdAt = "2026-09-22T09:00:00Z"))
        assertEquals(CheckResult.Skipped("v1", SkipReason.OLDER_THAN_EMBEDDED), u.check("shop"))
    }

    @Test
    fun aPointerAtTheEmbeddedVersionIsUpToDateWithoutFetchingItsManifest() = runTest {
        server["shop/1/current.json"] = """{"version":"v0","rollout":100,"signature":"ok"}""".encodeToByteArray()
        assertEquals(CheckResult.UpToDate("v0"), updates(embedded()).check("shop"), "v0 is embedded, no manifest on the server was needed")
    }

    @Test
    fun anEmbeddedPackageForAnotherEngineDegradesInsteadOfFailingTheHost() = runTest {
        val hostEngine = "0".repeat(40)
        val u = updates(embedded(), engine = hostEngine)
        assertEquals(listOf(UpdateEvent.EmbeddedIncompatible("shop", "v0", setOf(Mismatch.ENGINE)), UpdateEvent.Running("shop", "v0", Source.EMBEDDED)), events)
        publish(manifest(createdAt = "2026-09-22T08:00:00Z", engine = hostEngine))
        assertEquals(CheckResult.Installed("v1"), u.check("shop"), "older than the unusable embedded package, still the one that can run")
        assertEquals("HOME-v1", pageBytes(updates(embedded(), engine = hostEngine).current("shop")))
    }

    @Test
    fun rolloutIsARepeatableDiceRollPerInstallPackageAndVersion() = runTest {
        publish(manifest(), rollout = 0)
        assertEquals(CheckResult.Skipped("v1", SkipReason.ROLLOUT), updates(embedded()).check("shop"))
        publish(manifest(), rollout = 50)
        val hits = (1..200).count { i ->
            Updates(listOf(embedded()), "1", root / "roll-$i", "install-$i", fetch, {}, fs, Fixture.ENGINE, Fixture.TINYUI, lenient).check("shop") is CheckResult.Installed
        }
        assertTrue(hits in 70..130, "about half of 200 installs are in a 50% rollout, got $hits")
        val once = Updates(listOf(embedded()), "1", root / "once", "install-7", fetch, {}, fs, Fixture.ENGINE, Fixture.TINYUI, lenient).check("shop")
        val again = Updates(listOf(embedded()), "1", root / "again", "install-7", fetch, {}, fs, Fixture.ENGINE, Fixture.TINYUI, lenient).check("shop")
        assertEquals(once::class, again::class, "the same install rolls the same")
    }

    @Test
    fun aPackageBuiltAgainstAnOlderTinyuiOfTheSameMajorInstallsANewerOrOtherMajorDoesNot() = runTest {
        publish(manifest(tinyui = "0.4.0"))
        assertEquals(CheckResult.Installed("v1"), updates(embedded()).check("shop"))
        publish(manifest(version = "v2", createdAt = "2026-09-22T11:00:00Z", tinyui = "0.5.1"))
        assertEquals(setOf(Mismatch.TINYUI), (updates(embedded()).check("shop") as CheckResult.Skipped).mismatch)
        publish(manifest(version = "v3", createdAt = "2026-09-22T12:00:00Z", tinyui = "0.5.0"))
        assertEquals(setOf(Mismatch.TINYUI), (updates(embedded(), tinyui = "1.0.0").check("shop") as CheckResult.Skipped).mismatch)
    }

    @Test
    fun aFileThatDoesNotMatchItsHashOrCannotBeFetchedLeavesNothingBehind() = runTest {
        publish(manifest(), files = mapOf("pages/home.jsb" to "tampered"))
        val integrity = assertIs<CheckResult.Failed>(updates(embedded()).check("shop"))
        assertEquals(FailStage.INTEGRITY, integrity.stage)
        assertContains(integrity.message, "pages/home.jsb")
        server.remove("shop/1/v1/pages/home.jsb")
        publish(manifest(), files = emptyMap())
        val download = assertIs<CheckResult.Failed>(updates(embedded()).check("shop"))
        assertEquals(FailStage.DOWNLOAD, download.stage)
        assertFalse(fs.exists(dir / "shop/staging"))
        assertFalse(fs.exists(dir / "shop/installed"))
    }

    @Test
    fun packagesAreCheckedIndependently() = runTest {
        publish(manifest())
        publish(manifest(name = "orders"), pkg = "orders", signature = "bad")
        val results = updates(embedded(), embedded(name = "orders")).check()
        assertEquals(CheckResult.Installed("v1"), results["shop"])
        assertEquals(FailStage.SIGNATURE, (results["orders"] as CheckResult.Failed).stage)
        assertTrue(fs.exists(dir / "shop/installed/v1/manifest.json"))
        assertFalse(fs.exists(dir / "orders/installed"))
    }

    @Test
    fun startupDropsWhatNoLongerApplies() = runTest {
        publish(manifest())
        updates(embedded()).check("shop")
        fs.createDirectories(dir / "shop/staging/v2")
        fs.createDirectories(dir / "gone/installed/v1")
        fs.write(dir / "gone/state.json") { writeUtf8("{}") }

        // the App now embeds something newer than what was installed
        events.clear()
        val upgraded = updates(embedded(version = "v5", createdAt = "2026-09-23T00:00:00Z"))
        assertEquals("HOME-v5", pageBytes(upgraded.current("shop")))
        assertEquals(Source.EMBEDDED, (events.single() as UpdateEvent.Running).source)
        assertFalse(fs.exists(dir / "shop/installed/v1"))
        assertFalse(fs.exists(dir / "shop/staging"))
        assertFalse(fs.exists(dir / "gone"), "a package the App no longer embeds")

        // installed for another host version
        publish(manifest())
        updates(embedded()).check("shop")
        assertTrue(fs.exists(dir / "shop/installed/v1"))
        val other = updates(embedded(), hostVersion = "2")
        assertEquals("HOME-v0", pageBytes(other.current("shop")))
        assertFalse(fs.exists(dir / "shop/installed/v1"))
    }

    @Test
    fun startupChecksTheInstalledBytesAndBlacklistsACorruptedPackage() = runTest {
        publish(manifest())
        updates(embedded()).check("shop")
        fs.write(dir / "shop/installed/v1/pages/home.jsb") { writeUtf8("HOME-v1 ") }
        events.clear()
        val u = updates(embedded())
        assertEquals("HOME-v0", pageBytes(u.current("shop")))
        assertEquals(3, events.size, "$events")
        assertEquals(UpdateEvent.Running("shop", "v1", Source.INSTALLED), events[0], "selected from its manifest, before the bytes are read")
        assertEquals(FailStage.INTEGRITY, assertIs<UpdateEvent.Failed>(events[1]).stage)
        assertEquals(UpdateEvent.Running("shop", "v0", Source.EMBEDDED), events[2], "the last Running counts")
        assertFalse(fs.exists(dir / "shop/installed/v1"))
        assertEquals(CheckResult.Skipped("v1", SkipReason.FAILED_BEFORE), u.check("shop"))
        assertContains(fs.read(dir / "shop/state.json") { readUtf8() }, "\"failed\":[\"v1\"]")
    }

    @Test
    fun runningIsSentBeforeTheInstalledBytesAreRead() = runTest {
        publish(manifest())
        updates(embedded()).check("shop")
        events.clear()
        // a file that changes once Running is out is still caught: the bytes are read after it
        val u = Updates(listOf(embedded()), "1", dir, "install-1", fetch, { e ->
            if (e is UpdateEvent.Running && events.isEmpty()) fs.write(dir / "shop/installed/v1/pages/home.jsb") { writeUtf8("late") }
            events += e
        }, fs, Fixture.ENGINE, Fixture.TINYUI, lenient)
        assertEquals(FailStage.INTEGRITY, assertIs<UpdateEvent.Failed>(events[1]).stage)
        assertEquals("HOME-v0", pageBytes(u.current("shop")))
    }

    @Test
    fun aFailedPageRollsThePackageBackToEmbedded() = runTest {
        publish(manifest())
        updates(embedded()).check("shop")
        events.clear()
        val u = updates(embedded())
        assertEquals("HOME-v1", pageBytes(u.current("shop")))
        u.rollBack("shop", u.current("shop"), "shop/home", PageFailure(PageError("E2", "shop/home", "cccccccc", "boom")))
        assertSame(u.embedded("shop"), u.current("shop"))
        assertEquals(UpdateEvent.RolledBack("shop", "v1", "shop/home", "E2", "cccccccc", "boom"), events.last())
        assertTrue(fs.exists(dir / "shop/installed/v1"), "its pages that are still open read their images from it")
        assertEquals(CheckResult.Skipped("v1", SkipReason.FAILED_BEFORE), u.check("shop"))
        assertEquals("HOME-v0", pageBytes(updates(embedded()).current("shop")), "and stays embedded after a restart")
        assertFalse(fs.exists(dir / "shop/installed/v1"), "the next start clears it")
    }

    @Test
    fun aRollbackOnlyDropsTheVersionThatFailedNotOneInstalledMeanwhile() = runTest {
        publish(manifest())
        updates(embedded()).check("shop")
        val u = updates(embedded())
        val running = u.current("shop")
        assertEquals("v1", running.manifest.version)
        publish(manifest(version = "v2", createdAt = "2026-09-22T11:00:00Z"))
        assertEquals(CheckResult.Installed("v2"), u.check("shop"))
        u.rollBack("shop", running, "shop/home", PageFailure(PageError("E6", "shop/home", "cccccccc", "boom")))
        assertEquals("v1", (events.last() as UpdateEvent.RolledBack).version)
        assertSame(u.embedded("shop"), u.current("shop"), "no more pages from the failed bundle in this process")
        assertTrue(fs.exists(dir / "shop/installed/v2/manifest.json"), "the newer install stays")
        assertContains(fs.read(dir / "shop/state.json") { readUtf8() }, "\"installed\":\"v2\"")
        assertEquals("HOME-v2", pageBytes(updates(embedded()).current("shop")), "and runs from the next start")
    }

    @Test
    fun aRollbackWaitingForACheckSwitchesPagesAtOnceAndIsNotUndoneByLeaving() = runTest {
        publish(manifest())
        updates(embedded()).check("shop")
        val gate = CompletableDeferred<Unit>()
        val u = Updates(listOf(embedded()), "1", dir, "install-1", { path -> gate.await(); fetch(path) }, { events += it }, fs, Fixture.ENGINE, Fixture.TINYUI, lenient)
        val failedBundle = u.current("shop")
        val checking = launch { u.check("shop") }
        runCurrent()
        val rolling = launch { u.rollBack("shop", failedBundle, "shop/home", PageFailure(PageError("E2", "shop/home", "cccccccc", "boom"))) }
        runCurrent()
        assertSame(u.embedded("shop"), u.current("shop"), "pages opened while check() holds the package get embedded")

        rolling.cancel() // the page that asked is gone
        gate.complete(Unit)
        checking.join()
        rolling.join()
        assertEquals("v1", assertIs<UpdateEvent.RolledBack>(events.last()).version)
        assertContains(fs.read(dir / "shop/state.json") { readUtf8() }, "\"failed\":[\"v1\"]")
        assertTrue(fs.exists(dir / "shop/installed/v1"), "blacklisted on disk; the files stay for the pages still open, until the next start")
    }

    @Test
    fun aRollbackThatCannotBeSavedStillFallsBackAndSaysSo() = runTest {
        publish(manifest())
        updates(embedded()).check("shop")
        val u = updates(embedded())
        // a directory where the state is written first: saving fails on both platforms, the old state stays readable
        fs.createDirectories(dir / "shop/state.json.tmp/blocked")
        events.clear()
        u.rollBack("shop", u.current("shop"), "shop/home", PageFailure(PageError("E6", "shop/home", "cccccccc", "boom")))
        assertSame(u.embedded("shop"), u.current("shop"))
        val failed = assertIs<UpdateEvent.Failed>(events[0])
        assertEquals(FailStage.STORAGE, failed.stage)
        assertEquals("v1", failed.version)
        assertIs<UpdateEvent.RolledBack>(events[1])
        assertFalse(fs.exists(dir / "shop/installed/v1"), "the bad package goes even when the state does not save")

        // the disk is still full at the next start: the state names a version whose files are gone
        events.clear()
        val next = updates(embedded())
        assertEquals(listOf<UpdateEvent>(UpdateEvent.Running("shop", "v0", Source.EMBEDDED)), events, "construction does not throw")
        assertEquals("HOME-v0", pageBytes(next.current("shop")))
    }

    /** The trigger of every check outcome so far, and whether it failed. */
    private fun checks() = events.mapNotNull {
        when (it) {
            is UpdateEvent.UpToDate -> it.trigger to "ok"
            is UpdateEvent.Installed -> it.trigger to "ok"
            is UpdateEvent.Skipped -> it.trigger to "ok"
            is UpdateEvent.Failed -> it.trigger?.let { t -> t to it.stage.name }
            else -> null
        }
    }

    private fun upToDate() {
        server["shop/1/current.json"] = """{"version":"v0","rollout":100,"signature":"ok"}""".encodeToByteArray()
    }

    @Test
    fun aStartupThatFailsOnTheNetworkIsRetriedOnceInTheForeground() = runTest {
        val s = UpdatesScheduler(updates(embedded()), backgroundScope, timeSource = testScheduler.timeSource)
        s.start(followAppLifecycle = false)
        s.onForeground()
        runCurrent()
        assertEquals(listOf(CheckTrigger.STARTUP to "POINTER"), checks(), "a foreground right after a failure waits for the retry")
        advanceTimeBy(10.seconds)
        runCurrent()
        assertEquals(listOf(CheckTrigger.STARTUP to "POINTER", CheckTrigger.RETRY to "POINTER"), checks())
        advanceTimeBy(10.minutes)
        assertEquals(2, checks().size, "only once")
    }

    @Test
    fun noRetryInTheBackgroundButTheNextForegroundChecks() = runTest {
        val s = UpdatesScheduler(updates(embedded()), backgroundScope, timeSource = testScheduler.timeSource)
        s.start(followAppLifecycle = false)
        advanceTimeBy(2.minutes)
        assertEquals(listOf(CheckTrigger.STARTUP to "POINTER"), checks())
        upToDate()
        s.onForeground()
        runCurrent()
        assertEquals(CheckTrigger.FOREGROUND to "ok", checks().last(), "a failed check is due again after a minute")
    }

    @Test
    fun aGoodCheckHoldsTheForegroundForTheInterval() = runTest {
        upToDate()
        val s = UpdatesScheduler(updates(embedded()), backgroundScope, timeSource = testScheduler.timeSource)
        s.start(followAppLifecycle = false)
        runCurrent()
        s.onForeground()
        advanceTimeBy(59.minutes)
        s.onForeground()
        runCurrent()
        assertEquals(listOf(CheckTrigger.STARTUP to "ok"), checks())
        advanceTimeBy(1.minutes)
        s.onForeground()
        runCurrent()
        assertEquals(listOf(CheckTrigger.STARTUP to "ok", CheckTrigger.FOREGROUND to "ok"), checks())
        s.checkNow()
        runCurrent()
        assertEquals(CheckTrigger.MANUAL to "ok", checks().last(), "checkNow ignores the interval")
    }

    @Test
    fun aFailureTheNetworkCannotFixIsNotRetried() = runTest {
        publish(manifest(), signature = "bad")
        val s = UpdatesScheduler(updates(embedded()), backgroundScope, timeSource = testScheduler.timeSource)
        s.onForeground()
        s.start(followAppLifecycle = false)
        advanceTimeBy(2.minutes)
        s.onForeground()
        runCurrent()
        assertEquals(listOf(CheckTrigger.STARTUP to "SIGNATURE"), checks(), "no retry, and the interval holds")
    }

    @Test
    fun theIntervalCountsFromWhenASlowCheckEnds() = runTest {
        upToDate()
        val slow: suspend (String) -> ByteArray = { path -> delay(2.hours); fetch(path) }
        val u = Updates(listOf(embedded()), "1", dir, "install-1", slow, { events += it }, fs, Fixture.ENGINE, Fixture.TINYUI, lenient)
        val s = UpdatesScheduler(u, backgroundScope, timeSource = testScheduler.timeSource)
        s.start(followAppLifecycle = false)
        advanceTimeBy(2.hours + 1.minutes)
        s.onForeground()
        advanceTimeBy(3.hours) // long enough for a second slow check to report
        assertEquals(listOf(CheckTrigger.STARTUP to "ok"), checks(), "a minute after it ended, not two hours after it began")
    }

    @Test
    fun aJoinedCheckCancelledWithItsCallerCountsAsAFailedAttempt() = runTest {
        upToDate()
        val gate = CompletableDeferred<Unit>()
        val u = Updates(listOf(embedded()), "1", dir, "install-1", { path -> gate.await(); fetch(path) }, { events += it }, fs, Fixture.ENGINE, Fixture.TINYUI, lenient)
        val host = launch { u.check() }
        runCurrent()
        val s = UpdatesScheduler(u, backgroundScope, timeSource = testScheduler.timeSource)
        s.onForeground()
        s.start(followAppLifecycle = false)
        runCurrent()
        host.cancel() // the screen that called check() itself went away
        runCurrent()
        gate.complete(Unit)
        advanceTimeBy(10.seconds)
        runCurrent()
        assertEquals(listOf(CheckTrigger.RETRY to "ok"), checks(), "the scheduler keeps going and retries")
    }

    @Test
    fun aForegroundBeforeStartLeavesTheFirstCheckToStartup() = runTest {
        upToDate()
        val s = UpdatesScheduler(updates(embedded()), backgroundScope, timeSource = testScheduler.timeSource)
        s.onForeground()
        runCurrent()
        s.start(followAppLifecycle = false)
        s.start(followAppLifecycle = false)
        runCurrent()
        assertEquals(listOf(CheckTrigger.STARTUP to "ok"), checks())
    }

    @Test
    fun refusesAMisconfiguredHost() {
        assertFailsWith<IllegalArgumentException> { updates(embedded(), embedded()) }
        for (bad in listOf("../x", "1.2.0", "0", "01", "")) assertFailsWith<IllegalArgumentException>(bad) { updates(embedded(), hostVersion = bad) }
        assertFailsWith<IllegalArgumentException> { updates(embedded()).current("nowhere") }
    }

    @Test
    fun installsTheConformancePackageWholeWithTheRealVerifier() = runTest {
        // what tinyui build and tinyui bundle of this commit produce (testdata/package): every kind of file a package carries
        val c = ConformancePackage
        for ((path, base64) in c.SERVED) server[path] = base64.decodeBase64()!!.toByteArray()
        val manifest = BuildManifest.parse(server.getValue("${c.NAME}/${c.HOST_VERSION}/${c.VERSION}/manifest.json").decodeToString())
        assertTrue(manifest.assets.isNotEmpty() && manifest.i18n != null && manifest.pages.size > 1 && "data/untyped.bin" in manifest.hashes, "the package has every kind of file, or this proves less")
        val older = embedded(name = c.NAME, createdAt = "2025-12-01T00:00:00Z", publicKey = c.PUBLIC_KEY, engine = c.ENGINE, tinyui = c.TINYUI)
        fun real() = updates(older, verifier = PlatformSignatureVerifier, engine = c.ENGINE, tinyui = c.TINYUI)

        assertEquals(CheckResult.Installed(c.VERSION), real().check(c.NAME))
        // the next start rereads every file hashes lists and checks it: one missing and it would run embedded
        val next = real()
        assertEquals(c.VERSION, next.current(c.NAME).manifest.version)
        assertTrue(events.none { it is UpdateEvent.Failed }, "$events")
        val bundle = next.current(c.NAME)
        // data/untyped.bin, which nothing reads yet, was downloaded and checked too: the start above reread every file of
        // hashes and would have run embedded without it
        for (page in manifest.pages) bundle.page(page)
        for (asset in manifest.assets) assertEquals(server.getValue("${c.NAME}/${c.HOST_VERSION}/${c.VERSION}/$asset").toList(), bundle.page(manifest.pages.first()).module.assets.read(asset)?.toList())

        // signed bytes changed by one field: refused before anything is read from it
        val manifestPath = "${c.NAME}/${c.HOST_VERSION}/${c.VERSION}/manifest.json"
        server[manifestPath] = server.getValue(manifestPath).decodeToString().replace("\"tinyui\": \"${c.TINYUI}\"", "\"tinyui\": \"0.0.2\"").encodeToByteArray()
        fs.deleteRecursively(dir)
        assertEquals(FailStage.SIGNATURE, (real().check(c.NAME) as CheckResult.Failed).stage)
    }

    @Test
    fun refusesAManifestListingItselfOrAFileInsideAnother() = runTest {
        for ((i, key) in listOf("manifest.json", "manifest.json/x", "pages/home.jsb/x").withIndex()) {
            // a version that failed is not tried again: each case is a version of its own
            val version = "v${i + 1}"
            server["shop/1/current.json"] = """{"version":"$version","rollout":100,"signature":"ok"}""".encodeToByteArray()
            server["shop/1/$version/manifest.json"] = manifest(version = version).replace("\"hashes\":{", "\"hashes\":{\"$key\":\"00\",").encodeToByteArray()
            val failed = updates(embedded()).check("shop") as CheckResult.Failed
            assertEquals(FailStage.MANIFEST, failed.stage, key)
            assertContains(failed.message, "a package cannot hold that file")
        }
    }

    @Test
    fun refusesAManifestNamingAFileHashesDoesNotList() = runTest {
        // what 0.15 and earlier wrote: a page's bytecode keyed by its module name, so "hashes" does not list pages/home.jsb
        server["shop/1/current.json"] = """{"version":"v1","rollout":100,"signature":"ok"}""".encodeToByteArray()
        server["shop/1/v1/manifest.json"] = manifest().replace("\"pages/home.jsb\":", "\"shop/home\":").encodeToByteArray()
        server["shop/1/v1/pages/home.jsb"] = "HOME-v1".encodeToByteArray()
        val failed = updates(embedded()).check("shop") as CheckResult.Failed
        assertEquals(FailStage.MANIFEST, failed.stage)
        assertContains(failed.message, "names pages/home.jsb, which hashes does not list")
    }

    @Test
    fun statusTellsWhatRunsAndWhatWaitsForTheNextStart() = runTest {
        val first = updates(embedded())
        assertEquals(PackageStatus(first.current("shop").manifest, Source.EMBEDDED), first.status.value["shop"])

        val gate = CompletableDeferred<Unit>()
        val slow = Updates(listOf(embedded()), "1", dir, "install-1", { path -> gate.await(); fetch(path) }, { events += it }, fs, Fixture.ENGINE, Fixture.TINYUI, lenient)
        publish(manifest())
        val check = launch { slow.check("shop") }
        runCurrent()
        assertTrue(slow.status.value.getValue("shop").checking)
        gate.complete(Unit)
        check.join()
        val after = slow.status.value.getValue("shop")
        assertFalse(after.checking)
        assertEquals("v0", after.running.version, "this process keeps what it started with")
        assertEquals("v1", after.pending?.version)
        assertEquals(CheckResult.Installed("v1"), after.lastCheck)

        val next = updates(embedded()).status.value.getValue("shop")
        assertEquals("v1" to Source.INSTALLED, next.running.version to next.source)
        assertEquals(null, next.pending, "nothing waits once it runs")
    }

    @Test
    fun aRollbackShowsInStatusAndLeavesWhatWaitsForTheNextStart() = runTest {
        publish(manifest())
        updates(embedded()).check("shop")
        val u = updates(embedded())
        publish(manifest(version = "v2", createdAt = "2026-09-22T11:00:00Z"))
        u.check("shop")
        assertEquals("v1" to "v2", u.status.value.getValue("shop").let { it.running.version to it.pending?.version })
        u.rollBack("shop", u.current("shop"), "shop/home", PageFailure(PageError("E2", "shop/home", "b1", "boom")))
        val status = u.status.value.getValue("shop")
        assertEquals("v0" to Source.EMBEDDED, status.running.version to status.source)
        assertEquals("v2", status.pending?.version, "v1 failed, v2 still waits")
    }

    @Test
    fun theStatusLineSaysWhatATesterNeedsToKnow() {
        val labels = UpdatesStatusLineLabels()
        val v0 = embedded().manifest
        val v1 = BuildManifest.parse(manifest(version = "20261114T073603Z-2c393a5deb22", createdAt = "2026-11-14T07:36:03Z"))
        fun line(status: PackageStatus, note: String? = null) = statusLineOf("shop", status, note, labels, ::shortVersion)

        assertEquals("1114-0736Z · 2c393a5", shortVersion(v1))
        assertEquals("v0", shortVersion(v0), "a version of another form is shown as it is")

        val plain = line(PackageStatus(v1, Source.INSTALLED), note = "production")
        assertEquals("shop · production · 1114-0736Z · 2c393a5", plain.text)
        assertEquals(StatusLineAction.CHECK, plain.action)
        assertEquals("shop · v0 · embedded", line(PackageStatus(v0, Source.EMBEDDED)).text)

        val waiting = line(PackageStatus(v0, Source.EMBEDDED, pending = v1, checking = true, lastCheck = CheckResult.Failed(null, FailStage.POINTER, "x")))
        assertEquals("shop · v0 · embedded → 1114-0736Z · 2c393a5 · tap to restart", waiting.text)
        assertEquals(StatusLineAction.RESTART to true, waiting.action to waiting.highlighted)

        assertEquals(StatusLineAction.NONE, line(PackageStatus(v0, Source.EMBEDDED, checking = true)).action)
        val failed = line(PackageStatus(v0, Source.EMBEDDED, lastCheck = CheckResult.Failed(null, FailStage.POINTER, "x")))
        assertTrue(failed.text.endsWith(labels.failed))
        assertEquals(StatusLineAction.CHECK, failed.action)
        val otherHost = line(PackageStatus(v0, Source.EMBEDDED, lastCheck = CheckResult.Skipped("v1", SkipReason.INCOMPATIBLE, setOf(Mismatch.HOST_VERSION))))
        assertTrue(otherHost.highlighted && otherHost.text.endsWith(labels.incompatible))
        assertEquals(StatusLineAction.CHECK, otherHost.action)
        val wrongDirectory = line(PackageStatus(v0, Source.EMBEDDED, lastCheck = CheckResult.Skipped("v1", SkipReason.INCOMPATIBLE, setOf(Mismatch.NAME))))
        assertEquals("shop · v0 · embedded", wrongDirectory.text, "a new app build would not help")
        val failedBefore = line(PackageStatus(v0, Source.EMBEDDED, lastCheck = CheckResult.Skipped("v1", SkipReason.FAILED_BEFORE)))
        assertTrue(failedBefore.text.endsWith(labels.failedBefore))
        assertEquals(StatusLineAction.CHECK, failedBefore.action)
        assertEquals("shop · v0 · embedded", line(PackageStatus(v0, Source.EMBEDDED, lastCheck = CheckResult.Skipped("v1", SkipReason.ROLLOUT))).text)
    }

    @Test
    fun withoutUpdatesTheStatusLineStillNamesTheEmbeddedVersion() {
        val labels = UpdatesStatusLineLabels()
        val v1 = BuildManifest.parse(manifest(version = "20261114T073603Z-2c393a5deb22", createdAt = "2026-11-14T07:36:03Z"))
        val line = embeddedLineOf(v1, "updates off", labels, ::shortVersion)
        assertEquals("shop · updates off · 1114-0736Z · 2c393a5 · embedded", line.text)
        assertEquals(StatusLineAction.NONE to false, line.action to line.highlighted, "nothing to check, nothing to restart")
        assertEquals("shop · v0 · embedded", embeddedLineOf(embedded().manifest, null, labels, ::shortVersion).text)
    }

    @Test
    fun aShortIntervalAlsoShortensTheGapAfterAFailure() = runTest {
        val s = UpdatesScheduler(updates(embedded()), backgroundScope, interval = 10.seconds, retryAfter = 1.seconds, timeSource = testScheduler.timeSource)
        s.start(followAppLifecycle = false)
        advanceTimeBy(5.seconds)
        runCurrent()
        s.onForeground()
        runCurrent()
        assertEquals(listOf(CheckTrigger.STARTUP to "POINTER"), checks(), "not yet")
        advanceTimeBy(10.seconds)
        s.onForeground()
        runCurrent()
        assertEquals(CheckTrigger.FOREGROUND to "POINTER", checks().last())
    }

    @Test
    fun statusStaysTrueWhileTwoChecksOfAPackageRunOneAfterTheOther() = runTest {
        upToDate()
        val first = CompletableDeferred<Unit>()
        val second = CompletableDeferred<Unit>()
        val gates = ArrayDeque(listOf(first, second))
        val u = Updates(listOf(embedded()), "1", dir, "install-1", { path -> gates.removeFirst().await(); fetch(path) }, { events += it }, fs, Fixture.ENGINE, Fixture.TINYUI, lenient)
        events.clear()
        val a = launch { u.check("shop", CheckTrigger.STARTUP) }
        val b = launch { u.check("shop", CheckTrigger.MANUAL) }
        runCurrent()
        assertTrue(u.status.value.getValue("shop").checking)
        first.complete(Unit)
        runCurrent()
        assertTrue(a.isCompleted && !b.isCompleted)
        val between = u.status.value.getValue("shop")
        assertTrue(between.checking, "the second check is running")
        assertEquals(CheckResult.UpToDate("v0"), between.lastCheck, "and the first one has told its result")
        second.complete(Unit)
        b.join()
        assertFalse(u.status.value.getValue("shop").checking)
        assertEquals(listOf(CheckTrigger.STARTUP to "ok", CheckTrigger.MANUAL to "ok"), checks())
    }

    @Test
    fun theStatusLineDoesNotBlameTheAppForAMisplacedPackageNorShortenAVersionTheHostChose() {
        val labels = UpdatesStatusLineLabels()
        val v0 = embedded().manifest
        val mixed = statusLineOf("shop", PackageStatus(v0, Source.EMBEDDED, lastCheck = CheckResult.Skipped("v1", SkipReason.INCOMPATIBLE, setOf(Mismatch.NAME, Mismatch.HOST_VERSION))), null, labels, ::shortVersion)
        assertEquals("shop · v0 · embedded", mixed.text, "a package published to the wrong place is not fixed by a new app build")
        val custom = BuildManifest.parse(manifest(version = "release-abcdef012345", createdAt = "2026-11-14T07:36:03Z"))
        assertEquals("release-abcdef012345", shortVersion(custom), "a version the host chose is shown as it is")
    }

    @Test
    fun anOlderVersionThatCannotBeRemovedDoesNotFailTheInstall() = runTest {
        publish(manifest())
        updates(embedded()).check("shop")
        val stuck = object : ForwardingFileSystem(fs) {
            override fun delete(path: Path, mustExist: Boolean) {
                val at = path.toString().replace('\\', '/')
                if (at.contains("installed/v1") || at.contains("tinyui/gone")) throw IOException("cannot delete $path")
                super.delete(path, mustExist)
            }
        }
        val u = Updates(listOf(embedded()), "1", dir, "install-1", fetch, { events += it }, stuck, Fixture.ENGINE, Fixture.TINYUI, lenient)
        publish(manifest(version = "v2", createdAt = "2026-09-22T11:00:00Z"))
        assertEquals(CheckResult.Installed("v2"), u.check("shop"))
        assertEquals("v2", u.status.value.getValue("shop").pending?.version)
        // and the directory of a package a later App no longer has
        fs.createDirectories(dir / "gone")
        fs.write(dir / "gone/state.json") { writeUtf8("{}") }
        val next = Updates(listOf(embedded()), "1", dir, "install-1", fetch, { events += it }, stuck, Fixture.ENGINE, Fixture.TINYUI, lenient)
        assertEquals("HOME-v2", pageBytes(next.current("shop")), "and the next start runs it, the old directory still there")
    }
}
