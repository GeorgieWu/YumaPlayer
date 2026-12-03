package moe.rukamori.archivetune.utils.resolver

import io.mockk.every
import io.mockk.mockkObject
import io.mockk.unmockkObject
import moe.rukamori.archivetune.constants.PlayerStreamClient
import moe.rukamori.archivetune.innertube.PlaybackAuthState
import moe.rukamori.archivetune.innertube.models.YouTubeClient.Companion.ANDROID_MUSIC
import moe.rukamori.archivetune.innertube.models.YouTubeClient.Companion.VISIONOS
import moe.rukamori.archivetune.innertube.models.YouTubeClient.Companion.WEB_REMIX
import moe.rukamori.archivetune.playback.PlaybackTiming
import moe.rukamori.archivetune.utils.StreamClientUtils
import moe.rukamori.archivetune.utils.StreamUrlCache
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
