package re.muwmix.yuma.innertube.network

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test
import re.muwmix.yuma.innertube.models.YouTubeClient
import re.muwmix.yuma.innertube.models.YouTubeLocale
import re.muwmix.yuma.innertube.models.YouTubeMusicRegion
import re.muwmix.yuma.innertube.models.body.AccountMenuBody
import re.muwmix.yuma.innertube.models.body.BrowseBody
import java.util.Locale

class MusicRequestLocaleTest {
    private val json = Json {
        explicitNulls = false
        encodeDefaults = true
    }

    @Test
    fun loginAndHomeSendHongKongAndKeepChinese() {
        val locale = YouTubeLocale(gl = YouTubeMusicRegion.resolve(null, Locale.CHINA), hl = "zh")
        val context = YouTubeClient.WEB_REMIX.toContext(locale, null, null)
        val requests = listOf(
            json.encodeToString(AccountMenuBody(context)),
            json.encodeToString(BrowseBody(context = context, browseId = "FEmusic_home", params = null, continuation = null)),
        )
        for (body in requests) {
            val client = json.parseToJsonElement(body).jsonObject.getValue("context").jsonObject.getValue("client").jsonObject
            assertEquals("HK", client.getValue("gl").jsonPrimitive.content)
            assertEquals("zh", client.getValue("hl").jsonPrimitive.content)
        }
    }

    @Test
    fun supportedChoicesOverrideSystemAndAreNeverRemapped() {
        for (region in YouTubeMusicRegion.supported) {
            assertEquals(region, YouTubeMusicRegion.resolve(region, Locale.CHINA))
            assertEquals(region, YouTubeMusicRegion.resolve(null, Locale.forLanguageTag("en-$region")))
        }
    }

    @Test
    fun legacyAndUnsupportedRegionsUseAnAvailableRegion() {
        assertEquals("HK", YouTubeMusicRegion.resolve("cn", Locale.US))
        assertEquals("HK", YouTubeMusicRegion.resolve("system", Locale.forLanguageTag("zh-MO")))
        assertEquals("KR", YouTubeMusicRegion.resolve(null, Locale.forLanguageTag("ko-KP")))
        assertEquals("JP", YouTubeMusicRegion.resolve(null, Locale.forLanguageTag("ja-ZZ")))
        assertEquals("US", YouTubeMusicRegion.resolve("invalid", Locale.forLanguageTag("zz-ZZ")))
        assertEquals("US", YouTubeMusicRegion.resolve(null, Locale.ROOT))
    }
}
