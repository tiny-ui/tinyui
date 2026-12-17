package app.tinyui

import androidx.compose.material3.DatePickerState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.SelectableDates
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.platform.ClipEntry
import io.ktor.client.HttpClient
import io.ktor.client.engine.darwin.Darwin
import io.ktor.client.plugins.websocket.WebSockets
import okio.FileSystem
import platform.Foundation.NSDate
import platform.Foundation.NSLocale
import platform.Foundation.NSTimeZone
import platform.Foundation.countryCode
import platform.Foundation.currentLocale
import platform.Foundation.dateWithTimeIntervalSince1970
import platform.Foundation.localTimeZone
import platform.Foundation.resetSystemTimeZone
import platform.Foundation.localeIdentifier
import platform.Foundation.preferredLanguages
import platform.Foundation.timeZoneWithName
import platform.UIKit.UIDevice

internal actual fun platformInfo(): Map<String, String> = mapOf(
    "os" to "ios",
    "osVersion" to UIDevice.currentDevice.systemVersion,
    "model" to UIDevice.currentDevice.model,
    // the region of the device's locale setting, ISO 3166-1 alpha-2; empty when the locale has none
    "region" to regionCode(NSLocale.currentLocale.countryCode),
)

internal actual fun systemLocale(): String =
    (NSLocale.preferredLanguages.firstOrNull() as? String) ?: NSLocale.currentLocale.localeIdentifier.replace('_', '-')

// the system zone is cached for the process until reset, so a change in Settings would never show
internal actual fun systemTimeZone(): String {
    NSTimeZone.resetSystemTimeZone()
    return NSTimeZone.localTimeZone.name
}

internal actual fun zoneOffsetMinutes(zone: String, epochMs: Long): Int? =
    NSTimeZone.timeZoneWithName(zone)?.secondsFromGMTForDate(NSDate.dateWithTimeIntervalSince1970(epochMs / 1000.0))?.toInt()?.div(60)

@OptIn(ExperimentalMaterial3Api::class)
internal actual fun datePickerState(tag: String, selected: Long?, displayed: Long?, years: IntRange, selectable: SelectableDates): DatePickerState =
    DatePickerState(locale = NSLocale(localeIdentifier = tag), initialSelectedDateMillis = selected, initialDisplayedMonthMillis = displayed, yearRange = years, selectableDates = selectable)

@OptIn(ExperimentalComposeUiApi::class)
internal actual fun plainTextClipEntry(text: String): ClipEntry = ClipEntry.withPlainText(text)

internal actual val platformFileSystem: FileSystem = FileSystem.SYSTEM

// WebSockets: a page's `WebSocket` goes through this client too (docs/native-api.md §18)
internal actual val defaultHttpClient: HttpClient by lazy { HttpClient(Darwin) { install(WebSockets) } }
