package app.tinyui.dev

import app.tinyui.bundle.BuildManifest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

@OptIn(ExperimentalCoroutinesApi::class)
class DevPackagesTest {
    private val base = "http://127.0.0.1:8790"

    /** What `tinyui dev` serves, by hand: `/current` plus each build's files, every request counted. */
    private class Server(private val base: String) {
        val requests = mutableListOf<String>()
        var down = false

        /** Takes the connection and never answers. */
        var silent = false
        var current = ""
        private val files = HashMap<String, String>()

        fun build(id: String, home: String = "h1", cart: String = "c1", strings: String = "s1", edit: (String) -> String = { it }) {
            files["/builds/$id/manifest.json"] = edit(
                """
                {
                  "pages": ["shop/home", "shop/cart"],
                  "files": { "shop/home": "pages/home", "shop/cart": "pages/cart" },
                  "buildIds": { "shop/home": "00000000", "shop/cart": "00000000" },
                  "name": "shop", "publicKey": "BMxP", "version": "dev", "createdAt": "2026-12-08T06:32:07Z",
                  "engine": "e", "tinyui": "0.14.1",
                  "hashes": { "pages/home.jsb": "$home", "pages/cart.jsb": "$cart", "i18n/en.json": "$strings" },
                  "i18n": { "default": "en", "files": { "en": "i18n/en.json" } },
                  "contracts": { "shop/home": { "params": { "type": "object" } }, "shop/cart": { "params": { "type": "object" } } }
                }
                """.trimIndent(),
            )
            files["/builds/$id/pages/home.jsb"] = "HOME $home"
            files["/builds/$id/pages/cart.jsb"] = "CART $cart"
            files["/builds/$id/pages/home.js.map"] = "{}"
            files["/builds/$id/pages/cart.js.map"] = "{}"
            files["/builds/$id/i18n/en.json"] = "{}"
            serve(id)
        }

        fun serve(id: String?, error: String? = null, protocol: Int = DEV_PROTOCOL, pkg: String = "shop") {
            current = """{"protocol":$protocol,"package":"$pkg","build":${id?.let { "\"$it\"" }},"error":${error?.let { "\"$it\"" }}}"""
        }

        val fetch: suspend (String) -> ByteArray = { url ->
            requests += url.removePrefix(base)
            if (down) throw IllegalStateException("connection refused")
            if (silent) awaitCancellation()
            val path = url.removePrefix(base)
            (if (path == "/current") current else files[path] ?: throw IllegalStateException("HTTP 404")).encodeToByteArray()
        }

        fun count(path: String) = requests.count { it == path }
    }

    private val server = Server(base)

    private fun TestScope.packages(check: (BuildManifest) -> List<String> = { emptyList() }) =
        DevPackages(mapOf("shop" to "$base/"), server.fetch, check, interval = 500.milliseconds, scope = backgroundScope, timeSource = testScheduler.timeSource)

    /** Something on screen is watching the package. */
    private fun TestScope.watch(dev: DevPackages) = backgroundScope.launch { dev.state("shop").collect() }.also { runCurrent() }

    @Test
    fun pagesRunFromTheServersBuildReadFromThatBuildsOwnPath() = runTest {
        server.build("b1")
        val dev = packages()
        assertTrue(dev.state("shop").value.connecting, "nothing is known before the server is asked")
        val bundle = dev.bundle("shop")!!
        assertEquals("shop", bundle.name)
        assertFalse(dev.state("shop").value.connecting)
        assertNull(dev.state("shop").value.trouble)
        assertEquals("HOME h1", bundle.page("shop/home").module.bytecode.decodeToString())
        assertTrue("/builds/b1/pages/home.jsb" in server.requests)
        assertNull(dev.bundle("other"), "a package that follows no server")
        assertFalse(dev.follows("other"))
        assertFailsWith<IllegalArgumentException> { dev.state("other") }
        assertEquals(base, dev.server("shop"), "the address as written, without the trailing slash")
    }

    @Test
    fun aNewBuildReplacesTheBundleAndOnlyThePagesItChangedDiffer() = runTest {
        server.build("b1")
        val dev = packages()
        watch(dev)
        val first = dev.state("shop").value.build!!
        server.build("b2", cart = "c2")
        advanceTimeBy(600)
        val second = dev.state("shop").value.build!!
        assertEquals("b2", second.id)
        assertEquals(first.fingerprint("shop/home"), second.fingerprint("shop/home"), "a page the build left alone stays mounted")
        assertNotEquals(first.fingerprint("shop/cart"), second.fingerprint("shop/cart"))
        assertNull(second.fingerprint("shop/gone"))

        // the strings reach every page; so does what a page takes, for that page
        server.build("b3", cart = "c2", strings = "s2")
        advanceTimeBy(600)
        val third = dev.state("shop").value.build!!
        assertNotEquals(second.fingerprint("shop/home"), third.fingerprint("shop/home"))
        server.build("b4", cart = "c2", strings = "s2") { it.replace(""""shop/home": { "params": { "type": "object" } }""", """"shop/home": { "params": { "type": "object", "required": ["id"] } }""") }
        advanceTimeBy(600)
        val fourth = dev.state("shop").value.build!!
        assertNotEquals(third.fingerprint("shop/home"), fourth.fingerprint("shop/home"))
        assertEquals(third.fingerprint("shop/cart"), fourth.fingerprint("shop/cart"))
    }

    @Test
    fun theSameBuildIsNotFetchedAgainAndTheStateDoesNotChange() = runTest {
        server.build("b1")
        val dev = packages()
        watch(dev)
        val state = dev.state("shop").value
        advanceTimeBy(2_100)
        assertSame(state, dev.state("shop").value)
        assertEquals(1, server.count("/builds/b1/manifest.json"))
        assertEquals(5, server.count("/current"), "once on being watched, then every interval")
    }

    @Test
    fun sourcesThatDoNotBuildKeepTheLastBuildOnScreenAndSayWhy() = runTest {
        server.build("b1")
        val dev = packages()
        watch(dev)
        val bundle = dev.state("shop").value.bundle
        server.serve("b1", error = "src/pages/home.tsx:3:1: Unexpected token")
        advanceTimeBy(600)
        val state = dev.state("shop").value
        assertSame(bundle, state.bundle)
        assertEquals(DevTrouble.BuildFailed("src/pages/home.tsx:3:1: Unexpected token"), state.trouble)
        server.serve("b1")
        advanceTimeBy(600)
        assertNull(dev.state("shop").value.trouble)
    }

    @Test
    fun aServerWithoutABuildYetLeavesPagesToTheHost() = runTest {
        server.serve(null, error = "no pages found")
        val dev = packages()
        assertNull(dev.bundle("shop"))
        assertEquals(DevTrouble.BuildFailed("no pages found"), dev.state("shop").value.trouble)
    }

    @Test
    fun aServerThatDoesNotAnswerKeepsWhatIsOnScreenAndIsAskedLessOften() = runTest {
        server.down = true
        val dev = packages()
        assertNull(dev.bundle("shop"))
        val trouble = assertIs<DevTrouble.Unreachable>(dev.state("shop").value.trouble)
        assertEquals("$base: connection refused", trouble.message)

        server.requests.clear()
        watch(dev)
        advanceTimeBy(4_100)
        assertEquals(3, server.count("/current"), "every fourth interval while it is down")

        server.down = false
        server.build("b1")
        advanceTimeBy(2_100)
        val bundle = dev.state("shop").value.bundle!!
        server.down = true
        advanceTimeBy(600)
        assertSame(bundle, dev.state("shop").value.bundle, "the pages stay as they are")
        assertIs<DevTrouble.Unreachable>(dev.state("shop").value.trouble)
    }

    @Test
    fun aServerThatTakesTooLongIsUnreachableAndIsAskedAgain() = runTest {
        server.build("b1")
        val dev = packages()
        watch(dev)
        val bundle = dev.state("shop").value.bundle!!
        server.silent = true
        advanceTimeBy(4_000)
        assertSame(bundle, dev.state("shop").value.bundle)
        assertEquals("$base: no answer within 3s", assertIs<DevTrouble.Unreachable>(dev.state("shop").value.trouble).message)
        // the polling did not end with the request that ran out of time
        server.silent = false
        server.build("b2", home = "h2")
        advanceTimeBy(6_000)
        assertEquals("b2", dev.state("shop").value.build!!.id)
        assertNull(dev.state("shop").value.trouble)

        // a page's file that does not come is an error of the read, not the end of whoever asked for it
        server.silent = true
        val failure = assertFailsWith<IllegalStateException> { dev.state("shop").value.bundle!!.page("shop/cart") }
        assertEquals("no answer within 10s", failure.message)
        // nor does asking before a page opens wait for ever
        advanceTimeBy(5_000)
        assertSame(dev.state("shop").value.bundle, dev.bundle("shop"))
    }

    @Test
    fun closingEndsThePollingAndLeavesTheCallersScopeRunning() = runTest {
        server.build("b1")
        val dev = packages()
        watch(dev)
        advanceTimeBy(1_100)
        val asked = server.count("/current")
        dev.close()
        advanceTimeBy(5_000)
        assertEquals(asked, server.count("/current"))
        assertTrue(backgroundScope.isActive, "the scope is the host's: other work of it goes on")
    }

    @Test
    fun aBuildTheHostCannotRunIsRefusedOnceAndNothingElseIsShownInItsPlace() = runTest {
        server.build("b1")
        val dev = packages { manifest -> if (manifest.hashes["pages/home.jsb"] == "bad") listOf("shop/home uses component x.Y, which the host does not register") else emptyList() }
        watch(dev)
        assertEquals("b1", dev.state("shop").value.build!!.id)
        server.build("b2", home = "bad")
        advanceTimeBy(2_100)
        val state = dev.state("shop").value
        assertNull(state.bundle, "not the build before it: the sources are no longer that")
        assertEquals(DevTrouble.Rejected(listOf("shop/home uses component x.Y, which the host does not register")), state.trouble)
        assertEquals(1, server.count("/builds/b2/manifest.json"), "the refused build is not fetched on every poll")
        server.build("b3")
        advanceTimeBy(600)
        assertEquals("b3", dev.state("shop").value.build!!.id)
        assertNull(dev.state("shop").value.trouble)
    }

    @Test
    fun aServerOfAnotherPackageOrAnotherProtocolIsRefused() = runTest {
        server.build("b1")
        server.serve("b1", pkg = "wallet")
        val dev = packages()
        assertNull(dev.bundle("shop"))
        assertEquals(listOf("$base serves package wallet, not shop"), assertIs<DevTrouble.Rejected>(dev.state("shop").value.trouble).problems)
        assertEquals(0, server.count("/builds/b1/manifest.json"))

        server.serve("b1", protocol = 2)
        advanceTimeBy(1_100)
        assertNull(dev.bundle("shop"))
        assertTrue("speaks dev protocol 2, this tinyui speaks 1" in dev.state("shop").value.trouble!!.message)
    }

    @Test
    fun aPackageIsAskedAboutOnlyWhileSomethingWatchesIt() = runTest {
        server.build("b1")
        val dev = packages()
        advanceTimeBy(5_000)
        assertEquals(0, server.requests.size)
        val watching = watch(dev)
        advanceTimeBy(1_100)
        assertEquals(3, server.count("/current"))
        watching.cancel()
        advanceTimeBy(5_000)
        assertEquals(3, server.count("/current"))
    }

    @Test
    fun askingForTheBundleAsksTheServerUnlessItWasJustAsked() = runTest {
        server.build("b1")
        val dev = packages()
        dev.bundle("shop")
        dev.bundle("shop")
        assertEquals(1, server.count("/current"))
        // nothing watched the package meanwhile: a page opened now opens on the latest build
        server.build("b2", home = "h2")
        advanceTimeBy(5_000)
        assertEquals("HOME h2", dev.bundle("shop")!!.page("shop/home").module.bytecode.decodeToString())
        assertEquals(2, server.count("/current"))
    }

    @Test
    fun theStatusLineSaysWhatRunsAndWhatIsInTheWay() = runTest {
        val labels = DevStatusLineLabels()
        fun line(state: DevState) = devLineOf("shop", state, labels, ::buildTime).let { (if (it.highlighted) "! " else "") + it.text }
        val dev = packages()
        assertEquals("shop · dev · connecting…", line(dev.state("shop").value))
        server.down = true
        dev.bundle("shop")
        assertEquals("! shop · dev · dev server unreachable", line(dev.state("shop").value))
        server.down = false
        server.build("b1")
        advanceTimeBy(1_100)
        dev.bundle("shop")
        assertEquals("shop · dev · 06:32:07Z", line(dev.state("shop").value))
        server.serve("b1", error = "src/pages/home.tsx:3:1: Unexpected token\\n    3 | <Column>")
        advanceTimeBy(1_100)
        dev.bundle("shop")
        assertEquals("! shop · dev · 06:32:07Z · build failed: src/pages/home.tsx:3:1: Unexpected token", line(dev.state("shop").value))
        server.serve("b1", pkg = "wallet")
        advanceTimeBy(1_100)
        dev.bundle("shop")
        assertEquals("! shop · dev · cannot run here", line(dev.state("shop").value))
    }
}
