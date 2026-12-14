package app.tinyui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.assertWidthIsEqualTo
import androidx.compose.ui.test.hasProgressBarRangeInfo
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** `Loading` is M3 Expressive's indicator unless the host's [LoadingStyle] says circular (docs/components.md §6). */
@OptIn(ExperimentalTestApi::class)
class LoadingDefaultsTest {
    @Test
    fun expressiveWhenTheHostSetsNone() = runComposeUiTest {
        var got: LoadingIndicatorKind? = null
        setContent { MaterialTheme { got = loadingIndicatorKind() } }
        waitForIdle()
        assertEquals(LoadingIndicatorKind.Expressive, got)
    }

    @Test
    fun expressiveWhenTheHostLeavesTheIndicatorOut() = runComposeUiTest {
        var got: LoadingIndicatorKind? = null
        setContent {
            MaterialTheme {
                CompositionLocalProvider(LocalTinyUIDefaults provides TinyUIDefaults(loading = LoadingStyle())) { got = loadingIndicatorKind() }
            }
        }
        waitForIdle()
        assertEquals(LoadingIndicatorKind.Expressive, got)
    }

    @Test
    fun circularWhenTheHostSaysSo() = runComposeUiTest {
        var got: LoadingIndicatorKind? = null
        setContent {
            MaterialTheme {
                CompositionLocalProvider(LocalTinyUIDefaults provides TinyUIDefaults(loading = LoadingStyle(LoadingIndicatorKind.Circular))) {
                    got = loadingIndicatorKind()
                }
            }
        }
        waitForIdle()
        assertEquals(LoadingIndicatorKind.Circular, got)
    }

    /** Both kinds draw at the page's size — `width` / `height` drawing it smaller than `size` — inside a stretched row too. */
    private fun rendersAtThePagesSize(defaults: TinyUIDefaults) = runComposeUiTest {
        val problems = ArrayList<PatchProblem>()
        val registry = ComponentRegistry().registerBuiltins()
        val tree = NodeTree(registry) { problems += it }
        val renderer = NodeRenderer(registry, onEvent = { _, _, _ -> })
        tree.apply(
            """[["c",1,"Row"],["p",1,"align","stretch"],["c",2,"Loading"],["p",2,"width",20],["p",2,"height",20],""" +
                """["i",0,1,0],["i",1,2,0]]""",
        )
        setContent { MaterialTheme { CompositionLocalProvider(LocalTinyUIDefaults provides defaults) { Box { renderer.Render(tree.node(1)!!) } } } }
        waitForIdle()
        assertTrue(problems.isEmpty(), problems.toString())
        onNode(hasProgressBarRangeInfo(ProgressBarRangeInfo.Indeterminate)).assertWidthIsEqualTo(20.dp).assertHeightIsEqualTo(20.dp)
    }

    @Test
    fun expressiveRendersAtThePagesSize() = rendersAtThePagesSize(TinyUIDefaults())

    @Test
    fun circularRendersAtThePagesSize() = rendersAtThePagesSize(TinyUIDefaults(loading = LoadingStyle(LoadingIndicatorKind.Circular)))

    @Test
    fun circularStrokeKeepsM3Proportion() {
        assertEquals(4.dp, circularStrokeWidth(40.dp))
        assertEquals(2.4.dp, circularStrokeWidth(24.dp))
        assertEquals(2.dp, circularStrokeWidth(20.dp))
    }
}
