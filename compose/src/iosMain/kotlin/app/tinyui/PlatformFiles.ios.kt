package app.tinyui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.uikit.LocalUIViewController
import okio.Path
import okio.Path.Companion.toPath
import platform.Foundation.NSCachesDirectory
import platform.Foundation.NSSearchPathForDirectoriesInDomains
import platform.Foundation.NSURL
import platform.Foundation.NSUserDomainMask
import platform.QuickLook.QLPreviewController
import platform.QuickLook.QLPreviewControllerDataSourceProtocol
import platform.QuickLook.QLPreviewItemProtocol
import platform.UIKit.UIViewController
import platform.UniformTypeIdentifiers.UTType
import platform.darwin.NSInteger
import platform.darwin.NSObject

@Composable
internal actual fun platformFiles(): PlatformFiles {
    val controller = LocalUIViewController.current
    return remember(controller) { IosFiles(controller) }
}

private class IosFiles(private val controller: UIViewController) : PlatformFiles {
    override val cacheDir: Path
        get() = (NSSearchPathForDirectoriesInDomains(NSCachesDirectory, NSUserDomainMask, true).first() as String).toPath()

    override fun open(file: DownloadedFile): Boolean {
        val item = PreviewItem(NSURL.fileURLWithPath(file.path.toString()), file.name)
        if (!QLPreviewController.canPreviewItem(item)) return false
        // a sheet of the page's, or of the host's, may be up: a controller that already presents cannot present another
        var top = controller
        while (true) top = top.presentedViewController?.takeUnless { it.isBeingDismissed() } ?: break
        top.presentViewController(Preview(item), animated = true, completion = null)
        return true
    }
}

/** Holds its own source, which the system's only refers to weakly: another preview may open on top of this one. */
internal class Preview(item: QLPreviewItemProtocol) : QLPreviewController(nibName = null, bundle = null) {
    private val source = PreviewSource(item)

    init {
        dataSource = source
    }
}

internal class PreviewItem(private val url: NSURL, private val title: String) : NSObject(), QLPreviewItemProtocol {
    override fun previewItemURL(): NSURL = url
    override fun previewItemTitle(): String = title
}

private class PreviewSource(private val item: QLPreviewItemProtocol) : NSObject(), QLPreviewControllerDataSourceProtocol {
    override fun numberOfPreviewItemsInPreviewController(controller: QLPreviewController): NSInteger = 1
    override fun previewController(controller: QLPreviewController, previewItemAtIndex: NSInteger): QLPreviewItemProtocol = item
}

internal actual fun fileExtension(type: String): String? = UTType.typeWithMIMEType(type)?.preferredFilenameExtension

// for one it does not know the system makes up a "dynamic" type
internal actual fun mediaType(extension: String): String? =
    UTType.typeWithFilenameExtension(extension)?.takeUnless { it.isDynamic() }?.let { it.preferredMIMEType ?: Downloads.UNKNOWN_TYPE }
