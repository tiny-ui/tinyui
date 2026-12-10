package app.tinyui.gradle

import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The package `tinyui build` and `tinyui bundle` produce, as a channel serves it (`testdata/package`, kept current by
 * `pnpm conformance:check`): what the plugin embeds is exactly the files its manifest's `hashes` lists, whatever kinds
 * of file those are.
 */
class ConformanceTest {
    private val served = File(System.getProperty("tinyui.conformance"))
    private val base = "https://updates.example/demo/production"
    private val out = File(Files.createTempDirectory("tinyui-conformance").toFile(), "conformance")
    private val delivery = Delivery { url -> File(served, url.removePrefix("$base/")).takeIf { it.isFile }?.readBytes() }
    private val publicKey = (groovy.json.JsonSlurper().parse(File(served, "conformance/1/conformance/manifest.json")) as Map<*, *>)["publicKey"] as String

    private fun resolve() = delivery.resolve(base, "conformance", "1", publicKey, strict = true, out)

    /** [out] holds the manifest and exactly the files its `hashes` lists, each as hashed. */
    private fun assertWhole() {
        val manifest = groovy.json.JsonSlurper().parse(File(out, "manifest.json")) as Map<*, *>
        val hashes = manifest["hashes"] as Map<*, *>
        val files = out.walk().filter { it.isFile }.map { it.relativeTo(out).invariantSeparatorsPath }.filter { it != "manifest.json" }.toSet()
        assertEquals(hashes.keys, files)
        for ((path, hash) in hashes) assertEquals(hash, Delivery.sha256(File(out, path as String).readBytes()), path)
        assertTrue((manifest["assets"] as List<*>).isNotEmpty() && manifest["i18n"] != null && "data/untyped.bin" in hashes, "the package has every kind of file, or this proves less")
    }

    @Test
    fun embedsEveryFileThePackageCarries() {
        assertTrue(resolve().changed)
        assertWhole()
    }

    @Test
    fun aDirectoryMissingAFileIsDownloadedAgain() {
        // what 0.15.0-alpha01 left: the pages and strings, none of the images
        resolve()
        val manifest = groovy.json.JsonSlurper().parse(File(out, "manifest.json")) as Map<*, *>
        val image = File(out, (manifest["assets"] as List<*>).first() as String)
        image.delete()
        assertFalse(image.exists())
        assertTrue(resolve().changed)
        assertWhole()
    }
}
