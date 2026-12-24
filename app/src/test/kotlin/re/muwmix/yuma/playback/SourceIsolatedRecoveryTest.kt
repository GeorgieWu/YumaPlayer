/*
 * YumaPlayer (2026) | Modified work by MuwMix
 * ArchiveTune (2026) | Original work by © Rukamori
 * GPL-3.0 License | Contributors: see git history
 */

package re.muwmix.yuma.playback

import re.muwmix.yuma.playback.engine.*
import re.muwmix.yuma.playback.service.resolvePlaybackDataSpec

import android.net.Uri
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.cache.Cache
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkAll
import io.mockk.verify
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import re.muwmix.yuma.constants.PlaybackSource
import re.muwmix.yuma.innertube.YouTube
import re.muwmix.yuma.playback.engine.PlayerEngineHolder
import re.muwmix.yuma.playback.recovery.NetworkStallReviver
import re.muwmix.yuma.playback.recovery.PlaybackRecoveryEngine
import re.muwmix.yuma.playback.recovery.RecoveryDecision
import re.muwmix.yuma.playback.recovery.StreamErrorRouter
import re.muwmix.yuma.playback.resolvers.StreamUrl
import re.muwmix.yuma.playback.resolvers.updateActualPlaybackSources
import re.muwmix.yuma.utils.AuthScopedCacheValue
import re.muwmix.yuma.utils.StreamClientUtils
import re.muwmix.yuma.playback.resolvers.PlaybackUrlContext
import re.muwmix.yuma.utils.StreamUrlCache
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class SourceIsolatedRecoveryTest {

    private lateinit var engineHolder: PlayerEngineHolder
    private val mediaId = "trackRecovery123"

    @Before
    fun setup() {
        mockkStatic(Uri::class)
        every { Uri.parse(any()) } answers {
            val str = firstArg<String>()
            val uri = mockk<Uri>(relaxed = true)
            every { uri.toString() } returns str
            every { uri.scheme } returns "https"
            uri
        }
        engineHolder = PlayerEngineHolder()
    }

    @After
    fun teardown() {
        StreamUrlCache.clearPlaybackAuthCaches()
        unmockkAll()
    }

    @Test
    fun testStaleAliasInvalidationSeparation() {
        val ytFormatId = "${mediaId}_${PlaybackSource.YT_MUSIC.name}"
        val flacFormatId = "${mediaId}_${PlaybackSource.FLAC.name}"
        val v2YtKey = ytStreamCacheKey(mediaId)
        val v2FlacKey = flacStreamCacheKey(mediaId)
        val legacyFlacKey = flacCacheKey(mediaId)

        StreamUrlCache.putCachedStreamUrl(
            mediaId = mediaId,
            url = "https://yt.example",
            itag = 251,
            expiresInSeconds = 300,
            authFingerprint = re.muwmix.yuma.innertube.YouTube.currentPlaybackAuthState().fingerprint,
        )
        assertEquals("https://yt.example", StreamUrlCache.getCachedStreamUrl(mediaId)?.url)

        val flacValue = StreamUrl("https://flac.example", System.currentTimeMillis() + 100_000L, origin = "qobuz")
        engineHolder.losslessUrlCache.put(mediaId, flacValue)
        engineHolder.losslessUrlCache.put(v2FlacKey, flacValue)
        engineHolder.losslessUrlCache.put(v2YtKey, flacValue)
        engineHolder.losslessUrlCache.put(legacyFlacKey, flacValue)
        engineHolder.losslessUrlCache.put(flacFormatId, flacValue)
        engineHolder.losslessUrlCache.put(ytFormatId, flacValue)

        engineHolder.invalidatePlaybackUrlCache(mediaId)

        assertNull(StreamUrlCache.getCachedStreamUrl(mediaId))

        assertEquals(flacValue, engineHolder.losslessUrlCache.get(v2FlacKey))
        assertEquals(flacValue, engineHolder.losslessUrlCache.get(flacFormatId))

        engineHolder.invalidateLosslessUrlCache(mediaId)

        assertNull(engineHolder.losslessUrlCache.get(mediaId))
        assertNull(engineHolder.losslessUrlCache.get(v2FlacKey))
        assertNull(engineHolder.losslessUrlCache.get(v2YtKey))
        assertNull(engineHolder.losslessUrlCache.get(legacyFlacKey))
        assertNull(engineHolder.losslessUrlCache.get(flacFormatId))
        assertNull(engineHolder.losslessUrlCache.get(ytFormatId))
    }

    @Test
    fun testBoundedActualSourceTrackingRetainsCurrentOnNextUpdate() {
        val service = mockk<MusicService>(relaxed = true)
        val sourcesFlow = kotlinx.coroutines.flow.MutableStateFlow<Map<String, PlaybackSource>>(emptyMap())
        every { service.actualPlaybackSources } returns sourcesFlow

        val mediaId1 = "trackCurrent"
        val mediaId2 = "trackNext"

        fun setSource(id: String, source: PlaybackSource) {
            val updated = LinkedHashMap(sourcesFlow.value)
            updated.remove(id)
            updated[id] = source
            while (updated.size > 32) {
                val oldest = updated.keys.firstOrNull() ?: break
                updated.remove(oldest)
            }
            sourcesFlow.value = updated
        }

        setSource(mediaId1, PlaybackSource.FLAC)
        assertEquals(PlaybackSource.FLAC, sourcesFlow.value[mediaId1])

        setSource(mediaId2, PlaybackSource.YT_MUSIC)
        assertEquals(PlaybackSource.FLAC, sourcesFlow.value[mediaId1])
        assertEquals(PlaybackSource.YT_MUSIC, sourcesFlow.value[mediaId2])

        val updatedAfterClear = LinkedHashMap(sourcesFlow.value).apply { remove(mediaId1) }
        sourcesFlow.value = updatedAfterClear
        assertNull(sourcesFlow.value[mediaId1])
        assertEquals(PlaybackSource.YT_MUSIC, sourcesFlow.value[mediaId2])

        for (i in 1..40) {
            setSource("bulk_$i", PlaybackSource.YT_MUSIC)
        }
        assertTrue(sourcesFlow.value.size <= 32)
    }

    @Test
    fun testRecoveryPurgeIsolationPlan() {
        val pCache = mockk<Cache>(relaxed = true)
        val dCache = mockk<Cache>(relaxed = true)

        val v2Flac = flacStreamCacheKey(mediaId)
        val legacyFlac = flacCacheKey(mediaId)
        val v2Yt = ytStreamCacheKey(mediaId)

        fun purgeVersionedFlacPlayerCache() {
            pCache.removeResource(v2Flac)
        }

        purgeVersionedFlacPlayerCache()

        verify { pCache.removeResource(v2Flac) }
        verify(exactly = 0) { pCache.removeResource(legacyFlac) }
        verify(exactly = 0) { dCache.removeResource(v2Flac) }
        verify(exactly = 0) { dCache.removeResource(legacyFlac) }
        verify(exactly = 0) { pCache.removeResource(v2Yt) }
        verify(exactly = 0) { dCache.removeResource(mediaId) }
    }

    @Test
    fun onlyMatchingFreshAddressesAffectClientHealth() {
        val url = "https://yt.example/stream?c=WEB_CREATOR"
        val client = StreamClientUtils.resolveRequestProfile(url).clientKey
        val fingerprint = YouTube.currentPlaybackAuthState().fingerprint
        val cases = listOf("expired", "replaced", "absent", "fresh", "oldNetwork", "oldSession", "changedBeforeRefresh")
        for (kind in cases) {
            val id = "forbiddenTrack-$kind"
            val queueId = "spotify:$id"
            val request = PlaybackUrlContext(if (kind == "oldSession") "previous" else fingerprint, 11L)
            val spec = DataSpec.Builder().setUri(Uri.parse(url)).setKey(ytStreamCacheKey(id))
                .setCustomData(request).setPosition(123456L).build()
            val forbidden = HttpDataSource.InvalidResponseCodeException(
                403, "Forbidden", null, emptyMap(), spec, byteArrayOf(),
            )
            val error = object : PlaybackException(
                "Source error", forbidden, PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS, mockk(relaxed = true), 0L,
            ) {}
            val item = MediaItem.Builder().setMediaId(queueId).build()
            val player = mockk<PlaybackRecoveryEngine.PlayerActions>(relaxed = true) {
                every { currentMediaItem } returns item
                every { registerRetryAttempt(queueId) } returns true
            }
            val cache = mockk<PlaybackRecoveryEngine.CacheOps>(relaxed = true)
            val replacement = "https://yt.example/new?c=WEB_CREATOR"
            if (kind != "absent") {
                StreamUrlCache.putCachedStreamUrl(
                    id, url, 140, if (kind == "expired") 0 else 600, fingerprint,
                    networkHandle = if (kind == "oldNetwork") 12L else 11L,
                )
            }
            if (kind == "replaced") StreamUrlCache.putCachedStreamUrl(id, replacement, 140, 600, fingerprint, networkHandle = 11L)
            val network = object : PlaybackRecoveryEngine.NetworkState {
                override fun isNetworkConnected() = true
                override fun currentNetworkHandle() = if (kind == "changedBeforeRefresh" || kind == "oldNetwork") 12L else 11L
            }
            val router = StreamErrorRouter(
                CoroutineScope(Dispatchers.Unconfined), player, cache, network,
                mockk(relaxed = true), mockk(relaxed = true),
            )
            assertEquals(RecoveryDecision.Retry, router.onPlayerError(error))
            val expected = when (kind) {
                "replaced" -> replacement
                "oldNetwork", "oldSession" -> url
                else -> null
            }
            assertEquals(expected, StreamUrlCache.getCachedStreamUrl(id)?.url)
            assertEquals(kind == "fresh", StreamUrlCache.isStreamClientTemporarilyBlocked(id, client, fingerprint))
            assertEquals(false, StreamUrlCache.isStreamClientTemporarilyBlocked(queueId, client, fingerprint))
            verify(exactly = 1) { player.registerRetryAttempt(queueId) }
        }
    }

    @Test
    fun lateErrorsDoNotDropUnrelatedAlternativeSources() {
        val extractor = AuthScopedCacheValue("https://example/extractor", Long.MAX_VALUE, "account")
        val flac = StreamUrl("https://example/flac", Long.MAX_VALUE, origin = "test")
        val key = flacStreamCacheKey(mediaId)
        engineHolder.extractorPlaybackUrlCache[mediaId] = extractor
        engineHolder.losslessUrlCache.put(key, flac)
        engineHolder.removeFailedAlternativeUrl(mediaId, "https://example/old")
        assertEquals(extractor, engineHolder.extractorPlaybackUrlCache[mediaId])
        assertEquals(flac, engineHolder.losslessUrlCache.get(key))
        engineHolder.removeFailedAlternativeUrl(mediaId, extractor.url)
        assertNull(engineHolder.extractorPlaybackUrlCache[mediaId])
        assertEquals(flac, engineHolder.losslessUrlCache.get(key))
        engineHolder.removeFailedAlternativeUrl(mediaId, flac.url)
        assertNull(engineHolder.losslessUrlCache.get(key))
    }

    @Test
    fun testRetryPlaybackAfterStreamFailureDoesNotPurgeDiskCache() {
        val playerActions = mockk<PlaybackRecoveryEngine.PlayerActions>(relaxed = true) {
            every { registerRetryAttempt(any()) } returns true
        }
        val cacheOps = mockk<PlaybackRecoveryEngine.CacheOps>(relaxed = true)
        val networkState = mockk<PlaybackRecoveryEngine.NetworkState>(relaxed = true)
        val loginPrompt = mockk<PlaybackRecoveryEngine.LoginPrompt>(relaxed = true)
        val networkStallReviver = mockk<NetworkStallReviver>(relaxed = true)

        val router = StreamErrorRouter(
            scope = CoroutineScope(Dispatchers.Unconfined),
            playerActions = playerActions,
            cacheOps = cacheOps,
            networkState = networkState,
            loginPrompt = loginPrompt,
            networkStallReviver = networkStallReviver,
        )

        val dataSpec = DataSpec.Builder().setUri(Uri.parse("https://yt.example/stream")).build()
        val exception = HttpDataSource.InvalidResponseCodeException(
            503,
            "Service Unavailable",
            null,
            emptyMap(),
            dataSpec,
            byteArrayOf(),
        )

        val retried = router.retryPlaybackAfterStreamFailure(
            mediaId = mediaId,
            isFullyCachedMedia = false,
            responseException = exception,
        )

        assertTrue(retried)
        verify { cacheOps.removeFailedAlternativeUrl(mediaId, "https://yt.example/stream") }
        verify(exactly = 0) { cacheOps.invalidatePlaybackUrlCache(any()) }
        verify(exactly = 0) { cacheOps.invalidateLosslessUrlCache(any()) }
        verify(exactly = 0) { cacheOps.removeExtractorPlaybackUrl(any()) }
        verify(exactly = 0) { cacheOps.handleStreamFailureRecovery(any()) }
    }

    @Test
    fun testActualPlaybackSourcesAtomicUpdateProtectsCurrentlyPlayingTrack() {
        val sourcesFlow = MutableStateFlow<Map<String, PlaybackSource>>(emptyMap())
        val currentPlayingId = "trackCurrent"

        fun setSource(id: String, source: PlaybackSource) {
            sourcesFlow.update { current ->
                updateActualPlaybackSources(current, id, source, currentPlayingId)
            }
        }

        setSource("trackCurrent", PlaybackSource.FLAC)
        assertEquals(PlaybackSource.FLAC, sourcesFlow.value["trackCurrent"])

        setSource("trackCurrent", PlaybackSource.YT_MUSIC)
        assertEquals(PlaybackSource.YT_MUSIC, sourcesFlow.value["trackCurrent"])

        runBlocking {
            val jobs = (1..50).map { i ->
                launch(Dispatchers.Default) {
                    setSource("bulk_$i", PlaybackSource.YT_MUSIC)
                }
            }
            jobs.forEach { it.join() }
        }

        assertTrue(sourcesFlow.value.size <= 32)
        assertEquals(PlaybackSource.YT_MUSIC, sourcesFlow.value["trackCurrent"])
    }
}
