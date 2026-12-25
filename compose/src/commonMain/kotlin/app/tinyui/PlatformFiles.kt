package app.tinyui

import androidx.compose.runtime.Composable
import okio.Path

/** What the platform does with a page's files; it needs the screen the page is on, hence from composition. */
internal interface PlatformFiles {
    /** The App's own cache: no other app reads it, and the system may empty it when it runs short. */
    val cacheDir: Path

    /** Shows [file] with the system, on the main thread; false when nothing on the device opens its type. */
    fun open(file: DownloadedFile): Boolean
}

@Composable
internal expect fun platformFiles(): PlatformFiles

/** The usual file extension of a media type, without the dot; null when the platform knows none. */
internal expect fun fileExtension(type: String): String?

/** The media type of files with this [extension]; null when the platform does not know it, so it is no file extension. */
internal expect fun mediaType(extension: String): String?
