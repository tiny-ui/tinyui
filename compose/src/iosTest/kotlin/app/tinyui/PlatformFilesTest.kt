package app.tinyui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.uikit.LocalUIViewController
import app.tinyui.components.ComponentRegistry
import app.tinyui.components.registerBuiltins
import kotlin.native.runtime.GC
import kotlin.native.runtime.NativeRuntimeApi
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import platform.Foundation.NSURL
import platform.UIKit.UIViewController

/** A page's files on iOS: ready when the page starts, and a preview that lasts as long as it is shown. */
class PlatformFilesTest {
    @OptIn(ExperimentalTestApi::class)
    @Test
    fun aPageHasItsPlatformBeforeItStartsAndNotOnceItLeft() = runComposeUiTest {
        val sink = object : PageSink {
            override fun error(error: PageError) {}
            override fun log(line: String) {}
        }
        val host = TinyUIHost(ComponentRegistry().registerBuiltins(), sink)
        val page = PageModule("pages/empty@0", "export default () => null;".encodeToByteArray())
        var atStart: PlatformFiles? = null
        var context: PageContext? = null
        var shown by mutableStateOf(true)
        setContent {
            // called just before the page starts
            CompositionLocalProvider(LocalUIViewController provides UIViewController()) {
                if (shown) TinyUIPage(page, host, onHost = { context = it.context; atStart = it.context.files })
            }
        }
        waitForIdle()
        assertNotNull(atStart, "a download made while mounting must find its directory")
        shown = false
        waitForIdle()
        assertNull(context!!.files)
    }

    @OptIn(NativeRuntimeApi::class)
    @Test
    fun aPreviewKeepsItsFileWhileAnotherOpens() {
        val first = preview("a.pdf")
        val second = preview("b.pdf")
        GC.collect()
        // the controller's own reference is weak: null here is an empty preview on screen
        for ((preview, name) in listOf(first to "a.pdf", second to "b.pdf")) {
            val source = assertNotNull(preview.dataSource)
            assertEquals(name, source.previewController(preview, 0).previewItemTitle())
        }
    }

    private fun preview(name: String) = Preview(PreviewItem(NSURL.fileURLWithPath("/tmp/$name"), name))
}
