package moe.rukamori.archivetune.constants

import moe.rukamori.archivetune.innertube.models.YouTubeLocale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ContentCountryTest {
    @Test
    fun savedSystemSelectionUsesDeviceCountryWithUsFallback() {
        assertEquals("JP", SYSTEM_DEFAULT.toYouTubeRequestCountry("JP"))
        assertEquals("US", SYSTEM_DEFAULT.toYouTubeRequestCountry(""))
    }

    @Test
    fun defaultIsUsAndSavedExplicitCountryStaysSelectable() {
        assertEquals("US", YouTubeLocale.DEFAULT_COUNTRY.toYouTubeRequestCountry("JP"))
        assertTrue("CN" in CountryCodeToName)
        assertEquals("CN", "CN".toYouTubeRequestCountry("JP"))
    }
}
