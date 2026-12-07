package app.tinyui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** `ui.pickDate` as the page's overlay draws it: M3's modal date picker, in the App's language (docs/native-api.md §10). */
@OptIn(ExperimentalTestApi::class)
class DatePickerTest {
    private fun day(text: String) = isoDateToUtcMillis(text)!!

    private fun request(value: String? = null, min: String? = null, max: String? = null, today: String = "2026-12-07", locale: String = "en") =
        DatePickerRequest(value?.let(::day), min?.let(::day), max?.let(::day), day(today), title = "Pick a day", confirm = "Use it", cancel = "Never mind", locale = locale)

    /** Shows [request] the way a page's `ui.pickDate` does; [block] gets where the answer lands (unset: "pending"). */
    private fun picker(request: DatePickerRequest, block: ComposeUiTest.(answer: () -> Any?) -> Unit) = runComposeUiTest {
        val ui = PageUI()
        var answer: Any? = "pending"
        setContent {
            MaterialTheme { Box(Modifier.fillMaxSize()) { ui.Overlay(Modifier) } }
            LaunchedEffect(Unit) { answer = ui.pickDate(request) }
        }
        waitForIdle()
        block { answer }
    }

    @Test
    fun aDayIsPickedWithTheConfirmButton() = picker(request(value = "2026-12-07")) { answer ->
        onNodeWithText("Pick a day").assertExists()
        onNode(hasText("December 15, 2026", substring = true)).performClick()
        waitForIdle()
        assertEquals("pending", answer(), "a tap on a day selects it; the button answers")
        onNodeWithText("Use it").performClick()
        waitForIdle()
        assertEquals(day("2026-12-15"), answer())
        onNodeWithText("Pick a day").assertDoesNotExist()
    }

    @Test
    fun theValueIsSelectedAtFirst() = picker(request(value = "2026-12-07")) { answer ->
        onNodeWithText("Use it").performClick()
        waitForIdle()
        assertEquals(day("2026-12-07"), answer())
    }

    @Test
    fun cancelAnswersNull() = picker(request(value = "2026-12-07")) { answer ->
        onNodeWithText("Never mind").performClick()
        waitForIdle()
        assertNull(answer())
    }

    @Test
    fun withNothingSelectedThereIsNothingToConfirm() = picker(request()) { answer ->
        onNodeWithText("Use it").assertIsNotEnabled()
        onNode(hasText("December 15, 2026", substring = true)).performClick()
        waitForIdle()
        onNodeWithText("Use it").assertIsEnabled().performClick()
        waitForIdle()
        assertEquals(day("2026-12-15"), answer())
    }

    @Test
    fun daysOutsideMinAndMaxCannotBePicked() = picker(request(min = "2026-12-05", max = "2026-12-20")) { _ ->
        onNode(hasText("December 4, 2026", substring = true)).assertIsNotEnabled()
        onNode(hasText("December 5, 2026", substring = true)).assertIsEnabled()
        onNode(hasText("December 20, 2026", substring = true)).assertIsEnabled()
        onNode(hasText("December 21, 2026", substring = true)).assertIsNotEnabled()
    }

    /** Today is past `max`: the calendar opens on the last month with a day to pick, not on an all-grey one. */
    @Test
    fun opensOnTheMonthNearestTodayThatHasADayToPick() = picker(request(max = "2026-10-20")) { _ ->
        onNode(hasText("October 20, 2026", substring = true)).assertIsEnabled()
    }

    @Test
    fun aValueThatCannotBePickedIsNotSelected() {
        val request = request(value = "2027-01-15", max = "2026-12-20")
        assertNull(request.selected)
        assertEquals(day("2026-12-07"), request.displayed)
        assertEquals(1900..2026, request.years)
        picker(request) { _ -> onNodeWithText("Use it").assertIsNotEnabled() }
    }

    /** Months and weekdays are named in the App's language, whatever the system's is. */
    @Test
    fun theCalendarSpeaksTheAppsLanguage() = picker(request(value = "2026-12-07", locale = "zh-Hans")) { _ ->
        assertTrue(onAllNodes(hasText("2026年12月15日", substring = true)).fetchSemanticsNodes().isNotEmpty(), "the 15th, described in Chinese")
        onNode(hasText("December 15, 2026", substring = true)).assertDoesNotExist()
    }

    /** The side left open ends where M3's list does (1900, 2100), or a century past the other bound when that is further. */
    @Test
    fun anOpenSideListsM3sYearsOrACenturyPastTheBound() {
        assertEquals(1900..2100, request().years)
        assertEquals(2023..2123, request(min = "2023-12-07").years)
        assertEquals(1900..2026, request(max = "2026-12-07").years)
        assertEquals(2050..2150, request(min = "2050-01-01").years)
        assertEquals(2200..2300, request(min = "2200-01-10").years)
        assertEquals(1750..1850, request(max = "1850-06-20").years)
        assertEquals(2023..2026, request(min = "2023-12-07", max = "2026-12-07").years)
    }

    /** The years listed stay within what `yyyy-MM-dd` writes (0001 to 9999): a day picked can always go back in. */
    @Test
    fun theYearsListedStayWithinWhatADateWrites() {
        assertEquals(9950..9999, request(min = "9950-01-01").years)
        assertEquals(1..50, request(max = "0050-06-20").years)
    }

    /** A bound on one side only, beyond the years M3 lists by default: the list reaches it, and the day can be picked. */
    @Test
    fun aBoundOnOneSideBeyondM3sYearsStillOpens() {
        picker(request(min = "2200-01-10")) { answer ->
            onNode(hasText("January 15, 2200", substring = true)).performClick()
            waitForIdle()
            onNodeWithText("Use it").performClick()
            waitForIdle()
            assertEquals(day("2200-01-15"), answer())
        }
        picker(request(max = "1850-06-20")) { answer ->
            onNode(hasText("June 15, 1850", substring = true)).performClick()
            waitForIdle()
            onNodeWithText("Use it").performClick()
            waitForIdle()
            assertEquals(day("1850-06-15"), answer())
        }
    }
}
