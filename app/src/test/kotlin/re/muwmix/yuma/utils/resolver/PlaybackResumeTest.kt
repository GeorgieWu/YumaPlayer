package re.muwmix.yuma.utils.resolver

import io.ktor.client.plugins.ClientRequestException
import io.ktor.http.HttpStatusCode
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkObject
import io.mockk.verify
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import re.muwmix.yuma.constants.AudioQuality
import re.muwmix.yuma.constants.PlayerStreamClient
import re.muwmix.yuma.innertube.PlaybackAuthState
import re.muwmix.yuma.innertube.YouTube
import re.muwmix.yuma.innertube.models.YouTubeClient
import re.muwmix.yuma.innertube.models.response.PlayerResponse
import re.muwmix.yuma.playback.PlaybackTiming
import re.muwmix.yuma.utils.PlaybackErrorMapper
import re.muwmix.yuma.utils.StreamClientUtils
import re.muwmix.yuma.utils.StreamUrlCache
import re.muwmix.yuma.utils.potoken.BotGuardTokenGenerator
import re.muwmix.yuma.utils.potoken.PoTokenResult
import re.muwmix.yuma.utils.resolver.fetcher.PlaybackFallbackLadderResolver
import re.muwmix.yuma.utils.resolver.fetcher.PlaybackMetadataFetcher

class PlaybackResumeTest {
    private fun badArgument(detail: String) = mockk<ClientRequestException> {
        every { response.status } returns HttpStatusCode.BadRequest
        every { message } returns "Client request(POST https://music.youtube.com/youtubei/v1/player) " +
            "invalid: 400 . Text: {\"message\":\"$detail\",\"status\":\"INVALID_ARGUMENT\"}"
    }

    @Test
    fun onlyChannelSpecificBadArgumentsSuggestLoginRepair() {
        assertFalse(PlaybackErrorMapper.isInvalidPlaybackLoginContextFailure(badArgument("Request contains an invalid argument.")))
        assertTrue(PlaybackErrorMapper.isInvalidPlaybackLoginContextFailure(badArgument("Invalid context.user.onBehalfOfUser")))
    }

    @Test
    fun prefetchAndMetadataNeverReuseAnotherTracksStateOrOverwriteTheAccount() = runBlocking {
        val session = PlaybackAuthState(cookie = "SAPISID=test", dataSyncId = "channel", visitorData = "visitor")
        val received = mutableListOf<Pair<String, String?>>()
        val response = PlayerResponse(mockk(), PlayerResponse.PlayabilityStatus("OK", null), null, null, null, null)
        mockkObject(YouTube, PlaybackTiming, PlaybackStreamUrlDecipher, BotGuardTokenGenerator)
        try {
            every { PlaybackTiming.nowNanos() } returns 1L
            every { YouTube.currentPlaybackAuthState() } returns session
            coEvery { PlaybackStreamUrlDecipher.getSignatureTimestampOrNull(any()) } returns null
            coEvery { BotGuardTokenGenerator.mintToken(any(), "visitor") } coAnswers {
                PoTokenResult("local-${firstArg<String>()}", "session")
            }
            coEvery { YouTube.player(any(), null, YouTubeClient.WEB_REMIX, null, any(), true, any()) } coAnswers {
                val state = arg<PlaybackAuthState>(6)
                received.add(firstArg<String>() to state.poTokenPlayer)
                Result.success(response)
            }
            val main = PlaybackMetadataFetcher.fetchMetadataForPlayback("A", null, null, session, 1L)
            PlaybackMetadataFetcher.fetchMetadataOnly("B", null, session).getOrThrow()
            PlaybackMetadataFetcher.fetchMetadataForPlayback("A", null, null, session, 2L)
            assertEquals(listOf("A" to "local-A", "B" to "local-B", "A" to "local-A"), received)
            assertEquals("local-A", main.authState.poTokenPlayer)
            verify(exactly = 0) { YouTube.authState = any() }
        } finally {
            unmockkObject(YouTube, PlaybackTiming, PlaybackStreamUrlDecipher, BotGuardTokenGenerator)
        }
    }

    @Test
    fun preservesServerProvidedClientVersionOnTheFinalMediaUrl() = runBlocking {
        val original = "https://example.googlevideo.com/videoplayback?itag=140&cver=server-version&x=1"
        val format = mockk<PlayerResponse.StreamingData.Format>()
        every { format.mimeType } returns "audio/mp4"
        every { format.url } returns original
        val resolved = PlaybackStreamUrlDecipher.findUrlOrNull(format, "track", YouTubeClient.WEB_REMIX, PlaybackAuthState.EMPTY)
        assertEquals(original, resolved)
    }

    @Test
    fun afterMedia403GenericPlayer400DoesNotStopAuthenticatedResume() = runBlocking {
        val video = "resume-test"
        val auth = PlaybackAuthState(cookie = "SAPISID=test", dataSyncId = "channel")
        val rejected = badArgument("Request contains an invalid argument.")
        val url = "https://example.googlevideo.com/videoplayback?itag=140"
        val format = mockk<PlayerResponse.StreamingData.Format>(relaxed = true)
        every { format.url } returns url
        every { format.isAudio } returns true
        every { format.bitrate } returns 128000
        every { format.itag } returns 140
        every { format.contentLength } returns 4000000L
        every { format.mimeType } returns "audio/mp4"
        val playable = PlayerResponse(
            mockk(), PlayerResponse.PlayabilityStatus("OK", null), null,
            PlayerResponse.StreamingData(null, listOf(format), 300), null, null,
        )
        val previous = StreamUrlCache.lastSuccessfulClientKey
        val clients = mutableListOf<YouTubeClient>()
        val blocked = StreamClientUtils.buildClientKey(YouTubeClient.WEB_CREATOR)
        mockkObject(YouTube, PlaybackTiming, PlaybackStreamUrlDecipher)
        try {
            StreamUrlCache.lastSuccessfulClientKey = blocked
            StreamUrlCache.markStreamClientFailed(video, blocked, 403, auth.fingerprint)
            every { PlaybackTiming.nowNanos() } returns 1L
            every { YouTube.currentPlaybackAuthState() } returns auth
            coEvery { PlaybackStreamUrlDecipher.getSignatureTimestampOrNull(video) } returns null
            coEvery { PlaybackStreamUrlDecipher.findUrlOrNull(format, video, any(), auth) } returns url
            coEvery { YouTube.player(video, null, any(), null, null, any(), auth) } coAnswers {
                val client = arg<YouTubeClient>(2)
                clients.add(client)
                assertTrue(arg<Boolean>(5))
                if (client == YouTubeClient.WEB_REMIX) Result.failure(rejected) else Result.success(playable)
            }
            val result = PlaybackFallbackLadderResolver.resolve(
                video, null, AudioQuality.HIGH, mockk(), PlayerStreamClient.WEB_REMIX, false,
                PinnedStreamFormat(140, 4000000L, 1250000L),
            )
            assertEquals(url, result.streamUrl)
            assertEquals(2, clients.size)
            assertEquals(YouTubeClient.WEB_REMIX, clients.first())
            assertTrue(clients.last().loginSupported)
            assertFalse(clients.last() == YouTubeClient.WEB_CREATOR || clients.last() == YouTubeClient.WEB_REMIX)
        } finally {
            StreamUrlCache.lastSuccessfulClientKey = previous
            unmockkObject(YouTube, PlaybackTiming, PlaybackStreamUrlDecipher)
        }
    }
}
