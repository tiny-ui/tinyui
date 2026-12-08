package app.tinyui.gradle

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class TinyUIBuildTest {
    private fun source(channel: String = "staging", dev: Map<String, String> = emptyMap()) =
        tinyUIBuildSource("com.example.tinyui", "3", channel, listOf("login", "cn-transactions"), dev)

    @Test
    fun aBuildWithoutDevServersFollowsNone() {
        val text = source()
        assertTrue("val DEV_SERVERS: Map<String, String> = emptyMap()" in text, text)
        assertTrue("""val PACKAGES: List<String> = listOf("login", "cn-transactions")""" in text)
        assertTrue("""const val CHANNEL: String = "staging"""" in text)
    }

    @Test
    fun devServersAreWrittenByPackageWithoutTheTrailingSlash() {
        val text = source(dev = mapOf("login" to "http://127.0.0.1:8791/", "cn-transactions" to "http://192.168.1.20:8793"))
        assertTrue("""val DEV_SERVERS: Map<String, String> = mapOf("cn-transactions" to "http://192.168.1.20:8793", "login" to "http://127.0.0.1:8791")""" in text, text)
    }

    @Test
    fun aBuildForProductionFollowsNoDevServer() {
        val e = assertFailsWith<IllegalArgumentException> { source(channel = "production", dev = mapOf("login" to "http://127.0.0.1:8791")) }
        assertEquals("TinyUI: tinyui.login.dev=http://127.0.0.1:8791, and this build embeds for production; remove the line", e.message)
    }

    @Test
    fun anAddressIsSchemeHostAndPortOnly() {
        for (ok in listOf("http://localhost:8790", "http://[::1]:8790", "https://dev.example", "http://10.0.2.2:8790/")) source(dev = mapOf("login" to ok))
        for (bad in listOf("127.0.0.1:8790", "http://127.0.0.1:8790/builds", "http://127.0.0.1:8790?x=\$y", "ftp://x", "http://a b", "http://\${x}")) {
            assertFailsWith<IllegalArgumentException>(bad) { source(dev = mapOf("login" to bad)) }
        }
    }

    @Test
    fun aDevServerIsForAPackageTheBuildEmbeds() {
        val e = assertFailsWith<IllegalArgumentException> { source(dev = mapOf("wallet" to "http://127.0.0.1:8790")) }
        assertTrue("the build embeds no package named wallet" in e.message!!)
    }
}
