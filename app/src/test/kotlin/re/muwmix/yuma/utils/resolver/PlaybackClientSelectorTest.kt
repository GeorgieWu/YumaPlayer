package re.muwmix.yuma.utils.resolver

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import re.muwmix.yuma.constants.PlayerStreamClient
import re.muwmix.yuma.innertube.PlaybackAuthState
import re.muwmix.yuma.innertube.models.YouTubeClient
import re.muwmix.yuma.utils.StreamClientUtils
import re.muwmix.yuma.utils.StreamUrlCache

class PlaybackClientSelectorTest {
    private val signedIn = PlaybackAuthState(cookie = "SAPISID=test", dataSyncId = "channel")

    @Test
    fun savedAccountNeverUsesGuestFastPath() {
        assertFalse(PlaybackClientSelector.useVisionOsFastPath(signedIn, true))
        assertFalse(PlaybackClientSelector.useVisionOsFastPath(signedIn.copy(dataSyncId = null), true))
        assertEquals(YouTubeClient.WEB_REMIX, PlaybackClientSelector.resolveMetadataClient(signedIn))
    }

    @Test
    fun rememberedGuestCannotPreemptSignedInClients() = withPreviousClient(YouTubeClient.VISIONOS) {
        val order = PlaybackClientSelector.buildStreamClientOrder(PlayerStreamClient.ANDROID_VR, signedIn)
        assertEquals(YouTubeClient.ANDROID_MUSIC, order.first())
        assertTrue(YouTubeClient.VISIONOS in order)
        assertTrue(order.dropWhile { it.loginSupported }.none { it.loginSupported })
        assertEquals(order.distinct(), order)
    }

    @Test
    fun rememberedLoginCapableClientKeepsPriority() = withPreviousClient(YouTubeClient.WEB_CREATOR) {
        val order = PlaybackClientSelector.buildStreamClientOrder(PlayerStreamClient.WEB_REMIX, signedIn)
        assertEquals(YouTubeClient.WEB_CREATOR, order.first())
    }

    @Test
    fun visitorFastPathRespectsExclusionEvenForPreviousClient() = withPreviousClient(YouTubeClient.VISIONOS) {
        val guest = PlaybackAuthState.EMPTY
        val preferred = PlayerStreamClient.WEB_REMIX
        assertTrue(PlaybackClientSelector.useVisionOsFastPath(guest, true))
        assertEquals(YouTubeClient.VISIONOS, PlaybackClientSelector.buildStreamClientOrder(preferred, guest).first())
        assertFalse(PlaybackClientSelector.useVisionOsFastPath(guest, false))
        assertFalse(YouTubeClient.VISIONOS in PlaybackClientSelector.buildStreamClientOrder(preferred, guest, false))
    }

    private fun withPreviousClient(client: YouTubeClient, block: () -> Unit) {
        val old = StreamUrlCache.lastSuccessfulClientKey
        try {
            StreamUrlCache.lastSuccessfulClientKey = StreamClientUtils.buildClientKey(client)
            block()
        } finally {
            StreamUrlCache.lastSuccessfulClientKey = old
        }
    }
}
