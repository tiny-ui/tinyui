package app.tinyui

/*
 * Calendar dates as pages write them (`yyyy-MM-dd`, the value of a web date input) and as M3's pickers count them (the
 * UTC midnight of that day, in milliseconds). No time zone is involved: a calendar date is not an instant.
 */

private const val DAY_MS = 86_400_000L

/** The years `yyyy-MM-dd` writes: four digits, and no year zero. */
internal val ISO_YEARS = 1..9999

/** [text] as the UTC midnight of that day; null when it is not `yyyy-MM-dd` or not a day of the calendar (`2026-02-30`). */
internal fun isoDateToUtcMillis(text: String): Long? {
    if (text.length != 10 || text[4] != '-' || text[7] != '-') return null
    fun digits(from: Int, to: Int): Int? = text.substring(from, to).takeIf { part -> part.all { it in '0'..'9' } }?.toInt()
    val year = digits(0, 4) ?: return null
    val month = digits(5, 7) ?: return null
    val day = digits(8, 10) ?: return null
    if (year !in ISO_YEARS || month !in 1..12 || day < 1 || day > daysIn(year, month)) return null
    return daysFromCivil(year, month, day) * DAY_MS
}

/** The day [utcMillis] falls on in UTC, as `yyyy-MM-dd`. */
internal fun utcMillisToIsoDate(utcMillis: Long): String {
    val (year, month, day) = civilFromDays(utcMillis.floorDiv(DAY_MS))
    return "${year.toString().padStart(4, '0')}-${month.toString().padStart(2, '0')}-${day.toString().padStart(2, '0')}"
}

/** The year [utcMillis] falls in, in UTC. */
internal fun utcYear(utcMillis: Long): Int = civilFromDays(utcMillis.floorDiv(DAY_MS)).first

private fun daysIn(year: Int, month: Int): Int = when (month) {
    2 -> if (year % 4 == 0 && (year % 100 != 0 || year % 400 == 0)) 29 else 28
    4, 6, 9, 11 -> 30
    else -> 31
}

// days since 1970-01-01 in the proleptic Gregorian calendar, and back (Howard Hinnant's civil date algorithms)
private fun daysFromCivil(year: Int, month: Int, day: Int): Long {
    val y = (if (month <= 2) year - 1 else year).toLong()
    val era = y.floorDiv(400)
    val yearOfEra = y - era * 400
    val dayOfYear = (153 * (month + (if (month > 2) -3 else 9)) + 2) / 5 + day - 1
    val dayOfEra = yearOfEra * 365 + yearOfEra / 4 - yearOfEra / 100 + dayOfYear
    return era * 146_097 + dayOfEra - 719_468
}

private fun civilFromDays(days: Long): Triple<Int, Int, Int> {
    val z = days + 719_468
    val era = z.floorDiv(146_097)
    val dayOfEra = z - era * 146_097
    val yearOfEra = (dayOfEra - dayOfEra / 1_460 + dayOfEra / 36_524 - dayOfEra / 146_096) / 365
    val dayOfYear = dayOfEra - (365 * yearOfEra + yearOfEra / 4 - yearOfEra / 100)
    val mp = (5 * dayOfYear + 2) / 153
    val day = (dayOfYear - (153 * mp + 2) / 5 + 1).toInt()
    val month = (if (mp < 10) mp + 3 else mp - 9).toInt()
    val year = (yearOfEra + era * 400 + (if (month <= 2) 1 else 0)).toInt()
    return Triple(year, month, day)
}
