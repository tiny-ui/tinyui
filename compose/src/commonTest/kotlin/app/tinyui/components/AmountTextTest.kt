package app.tinyui.components

import app.tinyui.components.impl.decimalInsert
import app.tinyui.components.impl.groupingOffsets
import kotlin.test.Test
import kotlin.test.assertEquals

/** What `keyboard="decimal"` reads an edit as, and where `grouping` shows its commas (docs/components.md §3). */
class AmountTextTest {
    @Test
    fun theDecimalSeparatorIsADotWhateverWasTyped() {
        for ((typed, read) in listOf(
            "," to ".", "." to ".", "5" to "5", "" to "",
            "1,5" to "1.5", "0,125" to "0.125", "12,50" to "12.50",
            // pasted, grouped: the later separator is the decimal, one that repeats is grouping
            "20,000" to "20000", "1,234,567" to "1234567", "1,234.50" to "1234.50", "1.234,50" to "1234.50", "1.234.567" to "1234567",
            // a lone dot is what it says
            "1.234" to "1.234",
        )) assertEquals(read, decimalInsert(typed), "read of '$typed'")
    }

    @Test
    fun commasGoBetweenThousandsOfTheIntegerPart() {
        fun shown(text: String) = StringBuilder(text).apply { groupingOffsets(text).asReversed().forEach { insert(it, ",") } }.toString()
        for ((text, shown) in listOf(
            "" to "", "0" to "0", "100" to "100", "1000" to "1,000", "20000.5" to "20,000.5", "1234567.1234" to "1,234,567.1234",
            "." to ".", ".5" to ".5", "1000." to "1,000.",
            // not a number: left as it is
            "12a4" to "12a4", "-1000" to "-1000",
        )) assertEquals(shown, shown(text), "'$text' shown")
    }
}
