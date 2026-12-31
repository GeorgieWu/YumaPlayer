package re.muwmix.yuma.utils

import org.junit.Assert.assertEquals
import org.junit.Test
import re.muwmix.yuma.constants.SYSTEM_DEFAULT
import re.muwmix.yuma.innertube.models.YouTubeLocale
import java.util.Locale

class YouTubeContentLocaleTest {
    @Test
    fun legacyLanguageCodesKeepTheSelectedRegion() {
        assertEquals(YouTubeLocale("JP", "id"), youTubeContentLocale("JP", "in", Locale.CHINA))
        assertEquals(YouTubeLocale("HK", "he"), youTubeContentLocale("CN", "iw", Locale.CHINA))
        assertEquals(YouTubeLocale("JP", "he"), youTubeContentLocale("JP", null, Locale("iw", "IL")))
    }

    @Test
    fun systemDefaultAndRestoredSettingsUseTheSameRegion() {
        val system = Locale.forLanguageTag("zh-Hans-CN")
        for (saved in listOf(null, "system", SYSTEM_DEFAULT, "CN")) {
            assertEquals(YouTubeLocale("HK", "zh"), youTubeContentLocale(saved, SYSTEM_DEFAULT, system))
        }
    }

    @Test
    fun selectingARegionNeverChangesTheContentLanguage() {
        assertEquals(YouTubeLocale("JP", "zh-CN"), youTubeContentLocale("JP", "zh-CN", Locale.CHINA))
        assertEquals(YouTubeLocale("HK", "en"), youTubeContentLocale(SYSTEM_DEFAULT, "en", Locale.CHINA))
        assertEquals(YouTubeLocale("TW", "zh"), youTubeContentLocale("TW", null, Locale.CHINA))
    }
}
