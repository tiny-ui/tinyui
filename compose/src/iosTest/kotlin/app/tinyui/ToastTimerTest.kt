package app.tinyui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.v2.runComposeUiTest
import kotlin.test.Test
import kotlin.test.assertEquals

/** `ui.toast` keeps its length while a surface over the page (a bottom sheet) takes the toast and gives it back. */
@OptIn(ExperimentalTestApi::class)
class ToastTimerTest {
    /** A page whose toast is drawn by it, or by a surface over it while [sheet] says one is up. */
    private fun page(long: Boolean = false, block: ComposeUiTest.(sheet: (Boolean) -> Unit, answer: () -> Any?) -> Unit) = runComposeUiTest {
        val ui = PageUI()
        var sheet by mutableStateOf(false)
        var answer: Any? = "pending"
        mainClock.autoAdvance = false
        setContent {
            MaterialTheme {
                Box(Modifier.fillMaxSize()) {
                    if (sheet) ui.toasts.Host(Modifier)
                    ui.Overlay(Modifier)
                }
            }
            LaunchedEffect(Unit) { answer = ui.toast("Saved", null, long) }
        }
        mainClock.advanceTimeByFrame()
        block({ sheet = it; mainClock.advanceTimeByFrame() }, { answer })
    }

    private fun ComposeUiTest.after(millis: Long) = mainClock.advanceTimeBy(millis)

    @Test
    fun aShortToastEndsAfterFourSecondsWhileASheetComesAndGoes() = page { sheet, answer ->
        onNodeWithText("Saved").assertExists()
        after(1_000)
        sheet(true)
        onNodeWithText("Saved").assertExists()
        after(1_000)
        sheet(false)
        after(1_000)
        sheet(true)
        after(800)
        assertEquals("pending", answer(), "still within its four seconds")
        after(400)
        assertEquals(SnackbarResult.Dismissed, answer(), "the sheet opening and closing did not start the time again")
        after(1_000)
        onNodeWithText("Saved").assertDoesNotExist()
    }

    @Test
    fun aLongToastKeepsItsTenSeconds() = page(long = true) { sheet, answer ->
        after(4_500)
        sheet(true)
        after(5_000)
        assertEquals("pending", answer(), "long is ten seconds, not four")
        sheet(false)
        after(700)
        assertEquals(SnackbarResult.Dismissed, answer())
    }
}
