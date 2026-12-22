package com.mpedreira.nimwifi

import android.content.Context

/**
 * The name of a band as the screens write it, in the language of the app ("2.4 GHz" in English, "2,4 GHz" in
 * Spanish). [WifiBands.label] is the Spanish text of the exported reports and is not for the screens.
 */
fun Context.bandLabel(band: String?): String = when (band) {
    WifiBands.B24 -> getString(R.string.band_24)
    WifiBands.B5 -> getString(R.string.band_5)
    WifiBands.B6 -> getString(R.string.band_6)
    else -> "?"
}
