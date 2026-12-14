package re.muwmix.yuma.utils.resolver

import io.mockk.every
import io.mockk.mockkObject
import io.mockk.unmockkObject
import re.muwmix.yuma.constants.PlayerStreamClient
import re.muwmix.yuma.innertube.PlaybackAuthState
import re.muwmix.yuma.innertube.models.YouTubeClient.Companion.ANDROID_MUSIC
import re.muwmix.yuma.innertube.models.YouTubeClient.Companion.VISIONOS
import re.muwmix.yuma.innertube.models.YouTubeClient.Companion.WEB_REMIX
import re.muwmix.yuma.playback.PlaybackTiming
import re.muwmix.yuma.utils.StreamClientUtils
import re.muwmix.yuma.utils.StreamUrlCache
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class PlaybackClientSelectorTest {
    @Test
    fun downloadsExcludeVisionOsAndPrioritizeWebRemixOnlyForTheMatchingToken() {
        val auth = PlaybackAuthState(cookie = "SAPISID=test", dataSyncId = "account")
            .withVideoPoToken("video-a", "token-a")

        mockkObject(PlaybackTiming, StreamUrlCache)
        try {
            every { PlaybackTiming.log(any(), any(), any(), any(), any(), any()) } returns Unit
            every { StreamUrlCache.lastSuccessfulClientKey } returns StreamClientUtils.buildClientKey(VISIONOS)

            val matching = PlaybackClientSelector.buildStreamClientOrder(
                preferredStreamClient = PlayerStreamClient.ANDROID_VR,
                authState = auth,
                videoId = "video-a",
                includeVisionOs = false,
            )
            val different = PlaybackClientSelector.buildStreamClientOrder(
                preferredStreamClient = PlayerStreamClient.ANDROID_VR,
                authState = auth,
                videoId = "video-b",
                includeVisionOs = false,
            )
            val playback = PlaybackClientSelector.buildStreamClientOrder(
                preferredStreamClient = PlayerStreamClient.ANDROID_VR,
                authState = auth,
                videoId = "video-a",
            )

            assertEquals(WEB_REMIX, matching.first())
            assertEquals(ANDROID_MUSIC, different.first())
            assertFalse(VISIONOS in matching)
            assertFalse(VISIONOS in different)
            assertEquals(VISIONOS, playback.first())
        } finally {
            unmockkObject(PlaybackTiming, StreamUrlCache)
        }
    }
}
