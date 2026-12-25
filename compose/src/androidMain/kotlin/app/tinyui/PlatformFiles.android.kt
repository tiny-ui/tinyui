package app.tinyui

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.webkit.MimeTypeMap
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.FileProvider
import okio.Path
import okio.Path.Companion.toOkioPath

@Composable
internal actual fun platformFiles(): PlatformFiles {
    val context = LocalContext.current
    return remember(context) { AndroidFiles(context) }
}

private class AndroidFiles(private val context: Context) : PlatformFiles {
    override val cacheDir: Path get() = context.cacheDir.toOkioPath()

    override fun open(file: DownloadedFile): Boolean {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.tinyui.files", file.path.toFile())
        // a server that does not say what it sent: the name may
        val type = file.type.takeUnless { it == Downloads.UNKNOWN_TYPE }
            ?: mediaType(file.name.substringAfterLast('.', ""))
            ?: file.type
        val intent = Intent(Intent.ACTION_VIEW).setDataAndType(uri, type).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        if (!context.isActivity()) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return try {
            context.startActivity(intent)
            true
        } catch (_: ActivityNotFoundException) {
            false
        }
    }
}

private fun Context.isActivity(): Boolean = generateSequence(this) { (it as? ContextWrapper)?.baseContext }.any { it is Activity }

internal actual fun fileExtension(type: String): String? = MimeTypeMap.getSingleton().getExtensionFromMimeType(type)

internal actual fun mediaType(extension: String): String? = MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension.lowercase())
