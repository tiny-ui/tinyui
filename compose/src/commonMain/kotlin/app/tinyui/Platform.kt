package app.tinyui

import androidx.compose.material3.DatePickerState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.SelectableDates
import androidx.compose.ui.platform.ClipEntry
import io.ktor.client.HttpClient

internal expect fun platformInfo(): Map<String, String>

/** BCP 47, e.g. `zh-Hans-CN`. */
internal expect fun systemLocale(): String

/** IANA id, e.g. `Asia/Shanghai`; read fresh each time (iOS caches it otherwise), so a zone changed in system settings shows up. */
internal expect fun systemTimeZone(): String

/** Minutes [zone] is ahead of UTC at [epochMs] (daylight saving included); null when the platform does not know [zone]. */
internal expect fun zoneOffsetMinutes(zone: String, epochMs: Long): Int?

/**
 * The state of M3's date picker with months and weekdays named in [tag] (BCP 47). Made per platform: the locale M3
 * takes is a platform type (`CalendarLocale`), which the common code cannot name.
 */
@OptIn(ExperimentalMaterial3Api::class)
internal expect fun datePickerState(tag: String, selected: Long?, displayed: Long?, years: IntRange, selectable: SelectableDates): DatePickerState

internal expect fun plainTextClipEntry(text: String): ClipEntry

/**
 * The engine each platform ships, as one client for the process: every host's `default` channel and Image's https
 * pictures share its connections. Nothing is added to it, so nothing of a host's identity rides on it.
 */
internal expect val defaultHttpClient: HttpClient

/**
 * What `device.info().region` promises: ISO 3166-1 alpha-2, upper case, or empty. A locale's region can also be a
 * UN M.49 area such as `419` (Latin America); that is not a country, and a page looking it up in a country table
 * would find nothing.
 */
internal fun regionCode(raw: String?): String {
    val code = raw?.uppercase() ?: return ""
    return if (code.length == 2 && code.all { it in 'A'..'Z' }) code else ""
}
