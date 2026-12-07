package app.tinyui

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDefaults
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.tinyui.components.ToastLayer
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** `ui.alert` / `ui.confirm`; [cancel] is null for an alert. */
internal class DialogRequest(val title: String?, val message: String, val confirm: String, val cancel: String?) {
    val result = CompletableDeferred<Boolean>()
}

/**
 * `ui.pickDate`: one day of the calendar, between [min] and [max] where given. Days are the UTC midnights M3's picker
 * counts in ([isoDateToUtcMillis]). [value] is the day selected at first, when it is one that may be picked; today
 * decides the month shown when there is none. [locale] is the App's language, for the names of months and weekdays.
 */
@OptIn(ExperimentalMaterial3Api::class)
internal class DatePickerRequest(
    value: Long?,
    val min: Long?,
    val max: Long?,
    today: Long,
    val title: String,
    val confirm: String,
    val cancel: String,
    val locale: String,
) : SelectableDates {
    /** The picked day; null when the dialog was dismissed. */
    val result = CompletableDeferred<Long?>()

    // M3 lists these years and refuses a selection or a month outside them. A side the page leaves open ends where
    // M3's own list does (1900, 2100), or a century past the bound on the other side when that is further: from 2200
    // on is 2200 to 2300, not a list that ends before it starts. Never past the years a date can be written in: the day
    // picked goes back to the page as `yyyy-MM-dd`
    val years: IntRange = run {
        val from = min?.let(::utcYear)
        val to = max?.let(::utcYear)
        val first = from ?: minOf(DatePickerDefaults.YearRange.first, (to ?: Int.MAX_VALUE) - OPEN_YEARS)
        val last = to ?: maxOf(DatePickerDefaults.YearRange.last, (from ?: Int.MIN_VALUE + OPEN_YEARS) + OPEN_YEARS)
        maxOf(first, ISO_YEARS.first)..minOf(last, ISO_YEARS.last)
    }
    val selected: Long? = value?.takeIf { isSelectableDate(it) && utcYear(it) in years }

    /** The month the calendar opens on: the selected day's, else the one nearest [today] that has a day to pick. */
    val displayed: Long? = selected ?: today.coerceIn(min ?: Long.MIN_VALUE, max ?: Long.MAX_VALUE).takeIf { utcYear(it) in years }

    override fun isSelectableDate(utcTimeMillis: Long): Boolean = (min == null || utcTimeMillis >= min) && (max == null || utcTimeMillis <= max)
    override fun isSelectableYear(year: Int): Boolean = year in years

    private companion object {
        /** How many years an open side lists past the bound on the other side, at the least. */
        const val OPEN_YEARS = 100
    }
}

/** The page's own snackbar and dialog (docs/native-api.md `ui`), drawn by [TinyUIPage] over the page. */
internal class PageUI {
    val snackbar = SnackbarHostState()

    /** One snackbar state, drawn by the page or by the topmost surface over it (a bottom sheet). */
    val toasts = ToastLayer { modifier -> SnackbarHost(snackbar, modifier) }
    var dialog: DialogRequest? by mutableStateOf(null)
        private set

    var datePicker: DatePickerRequest? by mutableStateOf(null)
        private set

    // one at a time, dialogs and pickers alike
    private val queue = Mutex()

    /** Shows [request] after any dialog already up; true when confirmed. */
    suspend fun ask(request: DialogRequest): Boolean = queue.withLock {
        dialog = request
        try {
            request.result.await()
        } finally {
            dialog = null
        }
    }

    /** Shows [request] after any dialog already up; the picked day, or null when dismissed. */
    suspend fun pickDate(request: DatePickerRequest): Long? = queue.withLock {
        datePicker = request
        try {
            request.result.await()
        } finally {
            datePicker = null
        }
    }

    @Composable
    fun Overlay(modifier: Modifier) {
        if (!toasts.covered) SnackbarHost(snackbar, modifier)
        dialog?.let { d ->
            AlertDialog(
                onDismissRequest = { d.result.complete(false) },
                title = d.title?.let { { Text(it) } },
                text = { Text(d.message) },
                confirmButton = { TextButton(onClick = { d.result.complete(true) }) { Text(d.confirm) } },
                dismissButton = d.cancel?.let { { TextButton(onClick = { d.result.complete(false) }) { Text(it) } } },
            )
        }
        datePicker?.let { DatePickerOverlay(it) }
    }
}

/**
 * M3's modal date picker, calendar only. The title, the headline and the buttons are written here: M3's own take their
 * words and the date's format from the system language, which is not always the App's ([DatePickerRequest.locale]).
 * Without the toggle to typed input, whose labels have the same trouble.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DatePickerOverlay(request: DatePickerRequest) {
    val state = remember(request) { datePickerState(request.locale, request.selected, request.displayed, request.years, request) }
    val formatter = remember { DatePickerDefaults.dateFormatter() }
    DatePickerDialog(
        onDismissRequest = { request.result.complete(null) },
        confirmButton = {
            TextButton(onClick = { request.result.complete(state.selectedDateMillis) }, enabled = state.selectedDateMillis != null) { Text(request.confirm) }
        },
        dismissButton = { TextButton(onClick = { request.result.complete(null) }) { Text(request.cancel) } },
    ) {
        DatePicker(
            state = state,
            dateFormatter = formatter,
            // M3's paddings for the two (DatePickerTitlePadding, DatePickerHeadlinePadding), which it keeps to itself
            title = { Text(request.title, Modifier.padding(start = 24.dp, end = 12.dp, top = 16.dp)) },
            headline = {
                // a blank keeps the headline's line while no day is selected
                val day = state.selectedDateMillis?.let { formatter.formatDate(it, state.locale) }
                Text(day ?: " ", Modifier.padding(start = 24.dp, end = 12.dp, bottom = 12.dp), maxLines = 1)
            },
            showModeToggle = false,
        )
    }
}

/** The framework's own words when a page gives none: the buttons of a dialog, the title of a date picker. */
internal class DialogTexts(val ok: String, val cancel: String, val selectDate: String) {
    companion object {
        fun of(locale: String): DialogTexts = if (locale.lowercase().startsWith("zh")) DialogTexts("确定", "取消", "选择日期") else DialogTexts("OK", "Cancel", "Select date")
    }
}
