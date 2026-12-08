package app.tinyui.dev

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.tinyui.bundle.BuildManifest

/** The words of [DevStatusLine]: a host shows it to its own developers, in their language. */
class DevStatusLineLabels(
    val dev: String = "dev",
    val connecting: String = "connecting…",
    val unreachable: String = "dev server unreachable",
    val buildFailed: String = "build failed",
    val rejected: String = "cannot run here",
)

/**
 * One line telling a developer what the pages of [pkg] run from while the package follows a dev server
 * (docs/dev-server.md §3): the build on screen, and what stands between it and the sources when something does. The
 * place a host shows `UpdatesStatusLine` on a page of a package that follows none.
 *
 * @param buildLabel how a build reads; the default is [buildTime]
 */
@Composable
fun DevStatusLine(
    dev: DevPackages,
    pkg: String,
    modifier: Modifier = Modifier,
    labels: DevStatusLineLabels = DevStatusLineLabels(),
    buildLabel: (BuildManifest) -> String = ::buildTime,
) {
    val state by dev.state(pkg).collectAsStateWithLifecycle()
    val line = devLineOf(pkg, state, labels, buildLabel)
    BasicText(
        text = line.text,
        style = TextStyle(color = if (line.highlighted) Highlight else Color.White, fontSize = 10.sp),
        maxLines = 2,
        modifier = modifier.background(Scrim, RoundedCornerShape(4.dp)).padding(horizontal = 6.dp, vertical = 2.dp),
    )
}

/** `HH:mm:ssZ`, the time of day the build was made, in UTC; the whole of `createdAt` when it is not in the form `tinyui build` writes. */
fun buildTime(manifest: BuildManifest): String {
    val at = manifest.createdAt
    return if (at.length == 20 && at[10] == 'T' && at.endsWith("Z")) at.substring(11) else at
}

internal class DevLine(val text: String, val highlighted: Boolean)

internal fun devLineOf(pkg: String, state: DevState, labels: DevStatusLineLabels, buildLabel: (BuildManifest) -> String): DevLine {
    val running = listOfNotNull(pkg, labels.dev, state.bundle?.let { buildLabel(it.manifest) }).joinToString(" · ")
    return when (val trouble = state.trouble) {
        null -> if (state.connecting) DevLine("$running · ${labels.connecting}", false) else DevLine(running, false)
        is DevTrouble.Unreachable -> DevLine("$running · ${labels.unreachable}", true)
        // the first line names the file and what is wrong with it; the rest is in the terminal the server runs in
        is DevTrouble.BuildFailed -> DevLine("$running · ${labels.buildFailed}: ${trouble.message.lineSequence().first()}", true)
        is DevTrouble.Rejected -> DevLine("$running · ${labels.rejected}", true)
    }
}

private val Scrim = Color(0x99000000)
private val Highlight = Color(0xFFFFC107)
