package app.tinyui.sample

import androidx.compose.ui.window.ComposeUIViewController
import okio.Path.Companion.toPath
import platform.Foundation.NSApplicationSupportDirectory
import platform.Foundation.NSFileManager
import platform.Foundation.NSURL
import platform.Foundation.NSUserDomainMask
import platform.UIKit.UIViewController

@OptIn(kotlin.experimental.ExperimentalNativeApi::class)
fun MainViewController(): UIViewController {
    val support = NSFileManager.defaultManager.URLsForDirectory(NSApplicationSupportDirectory, NSUserDomainMask).first() as NSURL
    val dir = support.path!!.toPath() / "tinyui"
    // the Kotlin framework of Xcode's Debug configuration is a debug binary; an archive's is not
    return ComposeUIViewController { App(updatesDir = dir, debuggable = Platform.isDebugBinary) }
}
