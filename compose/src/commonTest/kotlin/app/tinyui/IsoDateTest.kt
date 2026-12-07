package app.tinyui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class IsoDateTest {
    @Test
    fun aDateIsTheUtcMidnightOfThatDay() {
        assertEquals(0L, isoDateToUtcMillis("1970-01-01"))
        assertEquals(1_767_225_600_000L, isoDateToUtcMillis("2026-01-01"))
        assertEquals(951_782_400_000L, isoDateToUtcMillis("2000-02-29"))
        assertEquals(-86_400_000L, isoDateToUtcMillis("1969-12-31"))
    }

    @Test
    fun whatIsNotADayOfTheCalendarIsNull() {
        for (text in listOf("", "2026-1-1", "2026/01/01", "2026-01-01T00:00", "2026-13-01", "2026-00-10", "2026-02-30", "2025-02-29", "1900-02-29", "2026-04-31", "0000-01-01", "20x6-01-01", "+026-01-01")) {
            assertNull(isoDateToUtcMillis(text), text)
        }
    }

    @Test
    fun millisGoBackToTheSameDate() {
        for (text in listOf("1970-01-01", "1969-12-31", "2000-02-29", "2024-12-31", "2026-12-07", "1900-03-01", "2100-01-01", "0001-01-01", "9999-12-31")) {
            assertEquals(text, utcMillisToIsoDate(isoDateToUtcMillis(text)!!))
        }
        // any time of that day in UTC is that day
        assertEquals("2026-01-01", utcMillisToIsoDate(1_767_225_600_000L + 86_399_999L))
        assertEquals("1969-12-31", utcMillisToIsoDate(-1L))
        assertEquals(2026, utcYear(1_767_225_600_000L))
        assertEquals(1969, utcYear(-1L))
    }
}
