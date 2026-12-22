package com.mpedreira.nimwifi

/** How a measurement is named in lists. */
internal object MeasurementNames {
    /**
     * The name followed by its date, unless the name already is the date: an unnamed measurement is called
     * "Measurement of <date>", and adding the date again read "Measurement of 20 Dec 2026 · 20 Dec 2026".
     */
    fun withDate(name: String, nameIsDefault: Boolean, date: String): String =
        if (nameIsDefault) name else "$name · $date"
}
