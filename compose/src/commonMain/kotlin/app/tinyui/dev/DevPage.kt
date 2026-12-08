package app.tinyui.dev

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.retain.retain
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.tinyui.PageError
import app.tinyui.PageFailure
import app.tinyui.PageFailureScreen
import app.tinyui.PageHost
import app.tinyui.PageLocalValue
import app.tinyui.TinyUIHost
import app.tinyui.TinyUIPage
import app.tinyui.bundle.LoadedPage
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

private val RETRY = 1.seconds

/** A page as one build has it; [fingerprint] is null when that build has no such page. */
private class Mounted(val fingerprint: String?, val page: Result<LoadedPage>)

/**
 * [TinyUIPage] for a page whose package may follow a dev server ([dev], docs/dev-server.md §3). While the server has
 * a build that runs here, the page runs from it and is remounted in place, same props and same spot in the host's
 * navigation, whenever a build changes it: its code, the code it imports, the package's strings, or what it takes
 * and hands back. A build that leaves the page as it was leaves it mounted, state and all.
 *
 * Otherwise this is [fallback], the host's page without a dev server: for a package that follows none, and for one
 * whose server has not answered. A build that cannot run here is shown as [error], not papered over with [fallback].
 *
 * The page is retained like any other (see [TinyUIPage]): one that was covered comes back as it was left, then moves
 * to the latest build if that changed it meanwhile.
 */
@Composable
fun DevPage(
    dev: DevPackages,
    name: String,
    host: TinyUIHost,
    propsJson: String = "{}",
    locals: List<PageLocalValue<*>> = emptyList(),
    modifier: Modifier = Modifier,
    error: @Composable (PageFailure) -> Unit = { PageFailureScreen(it) },
    onHost: (PageHost) -> Unit = {},
    fallback: @Composable () -> Unit,
) {
    val pkg = name.substringBefore('/')
    if (!dev.follows(pkg)) {
        fallback()
        return
    }
    // collected only while the screen is on: a build made meanwhile is picked up on the way back
    val state by dev.state(pkg).collectAsStateWithLifecycle()
    val mounted = retain(dev, name) { mutableStateOf<Mounted?>(null) }

    val trouble = state.trouble
    if (trouble is DevTrouble.Rejected) {
        val failure = remember(trouble) { PageFailure(PageError("E6", name, "", trouble.message)).also { host.sink.error(it.error) } }
        error(failure)
        return
    }
    val build = state.build
    if (build != null) {
        LaunchedEffect(build, name) {
            val fingerprint = build.fingerprint(name)
            val now = mounted.value
            // the page this build has is the one on screen: nothing to do, and nothing to lose
            if (now != null && now.fingerprint == fingerprint && now.page.isSuccess) return@LaunchedEffect
            while (true) {
                val page = try {
                    Result.success(build.bundle.page(name))
                } catch (e: CancellationException) {
                    throw e
                } catch (t: Throwable) {
                    Result.failure(t)
                }
                // the page on screen stays until the new one is read: no blank frame between two builds
                mounted.value = Mounted(fingerprint, page)
                // a build without the page stays without it; a read that failed (the server restarting, a connection
                // dropped) is tried again for as long as this is the build, so the error does not outlive its cause
                if (page.isSuccess || fingerprint == null) break
                delay(RETRY)
            }
        }
    }
    // no build any more: what was mounted from an earlier one stays. Before the first one there is the host's own
    // page, but not until the server has been asked: mounting it only to replace it a moment later would run it twice
    val shown = mounted.value
    if (shown == null) {
        if (build == null && !state.connecting) fallback()
        return
    }
    val page = shown.page.getOrElse { t ->
        val failure = remember(t) { PageFailure(PageError("E6", name, "", t.message ?: t.toString())).also { host.sink.error(it.error) } }
        error(failure)
        return
    }
    TinyUIPage(page.module, host, propsJson, locals, modifier, page.sourceMaps, error, onHost)
}
