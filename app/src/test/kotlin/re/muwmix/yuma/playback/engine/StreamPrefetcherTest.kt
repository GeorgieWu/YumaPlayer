// YumaPlayer (2026) | Original work by MuwMix / GPL-3.0 License
package re.muwmix.yuma.playback.engine

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.Uri
import android.util.Log
import android.os.Process
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.cache.Cache
import androidx.media3.datasource.cache.CacheWriter
import io.mockk.Runs
import io.mockk.coEvery
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.mockkConstructor
import io.mockk.mockkObject
import io.mockk.verify
import io.mockk.mockkStatic
import io.mockk.unmockkAll
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import re.muwmix.yuma.constants.AudioQuality
import re.muwmix.yuma.constants.PlaybackSource
import re.muwmix.yuma.constants.PlayerStreamClient
import re.muwmix.yuma.db.MusicDatabase
import re.muwmix.yuma.db.entities.FormatEntity
import re.muwmix.yuma.db.entities.Song
import re.muwmix.yuma.innertube.YouTube
import re.muwmix.yuma.models.MediaMetadata
import re.muwmix.yuma.utils.AuthScopedCacheValue
import re.muwmix.yuma.utils.StreamUrlCache as YouTubeStreamUrlCache
import re.muwmix.yuma.moriextractor.StreamingExtractionManager
import re.muwmix.yuma.playback.resolvers.LosslessStreamResolver
import re.muwmix.yuma.playback.resolvers.StreamUrlCache
import re.muwmix.yuma.utils.resolver.PinnedStreamFormat
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

class StreamPrefetcherTest {

    private lateinit var mainExecutor: ExecutorService
    private lateinit var ioExecutor: ExecutorService
    private lateinit var mainScope: CoroutineScope
    private lateinit var mainThread: Thread
    private lateinit var ioThread: Thread

    private val mainThreadName = "prefetch-test-main"
    private val ioThreadName = "prefetch-test-io"

    @Before
    fun setUp() {
        mainExecutor = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, mainThreadName).apply {
                isDaemon = true
                mainThread = this
            }
        }
        ioExecutor = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, ioThreadName).apply {
                isDaemon = true
                ioThread = this
            }
        }
        mainScope = CoroutineScope(SupervisorJob() + mainExecutor.asCoroutineDispatcher())

        mockkStatic(Process::class)
        every { Process.setThreadPriority(any()) } just Runs

        mockkObject(YouTube)
        every { YouTube.currentPlaybackAuthState() } returns mockk(relaxed = true) {
            every { fingerprint } returns "test-auth-fp"
        }
    }

    @After
    fun tearDown() {
        mainScope.cancel()
        mainExecutor.shutdownNow()
        ioExecutor.shutdownNow()
        YouTubeStreamUrlCache.clearPlaybackAuthCaches()
        unmockkAll()
    }

    @Test
    fun `pendingNextTarget checks isPlaying on main and performs caching and follow-up io on io thread`() {
        exercisePrefetch(changeNetwork = false)
    }

    @Test
    fun `network change during extraction discards the result and prevents follow-up`() {
        exercisePrefetch(changeNetwork = true)
    }

    @Test
    fun rejectedPrefetchEvictsOnlyTheFailedAddressAndIdentifiesTheRequest() = runBlocking {
        mockkStatic(Uri::class, Log::class)
        every { Log.w(any(), any<String>()) } returns 0
        val url = "https://media.example/test?private=value"
        val uri = mockk<Uri>(relaxed = true)
        every { uri.toString() } returns url
        every { Uri.parse(url) } returns uri
        val spec = DataSpec.Builder().setUri(uri).setPosition(1_048_576L).build()
        val network = mockk<Network> { every { networkHandle } returns 101L }
        val cm = mockk<ConnectivityManager>(relaxed = true)
        every { cm.activeNetwork } returns network
        val format = mockk<FormatEntity>(relaxed = true)
        every { format.itag } returns 140
        val delegate = mockk<StreamPrefetcher.Delegate>(relaxed = true) {
            every { connectivityManager } returns cm
            every { isPlaying } returns true
            every { mediaItemCount } returns 2
            every { nextMediaItemIndex } returns 1
            every { getMediaItemAt(any()) } answers { MediaItem.Builder().setMediaId("track-${firstArg<Int>()}").build() }
            every { preferredStreamClient } returns PlayerStreamClient.WEB_REMIX
            every { currentPlaybackSource } returns PlaybackSource.YT_MUSIC
            every { audioQuality } returns AudioQuality.AUTO
            every { database.getFormatById(any()) } returns format
            every { pinnedStreamFormat(any()) } returns null
        }
        val fp = "test-auth-fp"
        val newer = "https://media.example/new"
        for (id in listOf("track-0", "track-1")) {
            YouTubeStreamUrlCache.putCachedStreamUrl(id, url, 140, 600, fp, networkHandle = 101L)
        }
        mockkConstructor(CacheWriter::class)
        val attempts = AtomicInteger()
        every { anyConstructed<CacheWriter>().cache() } answers {
            if (attempts.incrementAndGet() == 2) {
                YouTubeStreamUrlCache.putCachedStreamUrl("track-1", newer, 140, 600, fp, networkHandle = 101L)
            }
            throw HttpDataSource.InvalidResponseCodeException(403, "Forbidden", null, emptyMap(), spec, byteArrayOf())
        }
        val prefetcher = StreamPrefetcher(
            PrefetchCacheSpec(mockk(relaxed = true), ConcurrentHashMap(), StreamUrlCache(),
                ConcurrentHashMap(), ConcurrentHashMap(), ConcurrentHashMap()),
            PrefetchDataSourceFactories(mockk(relaxed = true), mockk(relaxed = true)),
            mainScope, delegate, ioExecutor.asCoroutineDispatcher(),
        )
        mainExecutor.submit { prefetcher.prefetchAround(0) }.get(5, TimeUnit.SECONDS)
        withTimeout(10_000) { mainScope.coroutineContext.job.children.toList().forEach { it.join() } }
        assertEquals(2, attempts.get())
        assertNull(YouTubeStreamUrlCache.getValidCachedStreamUrl("track-0", fp, networkHandle = 101L))
        assertEquals(newer, YouTubeStreamUrlCache.getValidCachedStreamUrl("track-1", fp, networkHandle = 101L)?.url)
        for (role in listOf("CURRENT", "NEXT")) {
            verify { Log.w("YumaStream", match<String> { "prefetch_$role" in it && "1048576" in it && "private" !in it }) }
        }
    }

    private fun exercisePrefetch(changeNetwork: Boolean) = runBlocking {
        val network = mockk<Network>(relaxed = true)
        val currentNetwork = AtomicReference(network)
        val otherNetwork = mockk<Network>(relaxed = true)
        val caps = mockk<NetworkCapabilities>(relaxed = true) {
            every { hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) } returns false
        }
        val cm = mockk<ConnectivityManager>(relaxed = true) {
            every { activeNetwork } answers { currentNetwork.get() }
            every { getNetworkCapabilities(any()) } returns caps
            every { isActiveNetworkMetered } returns false
        }

        val item1 = MediaItem.Builder().setMediaId("track-1").build()
        val item2 = MediaItem.Builder().setMediaId("track-2").build()
        val items = listOf(item1, item2)

        val isPlayingThreads = CopyOnWriteArrayList<Thread>()
        val extractThreads = CopyOnWriteArrayList<Thread>()
        val extractedUrls = CopyOnWriteArrayList<String>()
        val followUpCacheCheckThreads = CopyOnWriteArrayList<Thread>()
        val firstExtractionDone = AtomicInteger(0)
        val extractorCache = ConcurrentHashMap<String, AuthScopedCacheValue>()

        val extractionManager = mockk<StreamingExtractionManager>(relaxed = true) {
            coEvery { extractAudioUrl(any(), any(), any(), any()) } answers {
                val url = firstArg<String>()
                extractThreads.add(Thread.currentThread())
                extractedUrls.add(url)
                firstExtractionDone.incrementAndGet()
                if (changeNetwork) currentNetwork.set(otherNetwork)
                // Return blank URL so cacheMediaItem exits without touching OkHttp/CacheWriter.
                ""
            }
        }

        val delegate = object : StreamPrefetcher.Delegate {
            override val context: Context = mockk(relaxed = true)
            override val isPlaying: Boolean
                get() {
                    val currentThread = Thread.currentThread()
                    isPlayingThreads.add(currentThread)
                    check(currentThread === mainThread) {
                        "Player isPlaying accessed on ${currentThread.name} instead of $mainThreadName"
                    }
                    return true
                }
            override val nextMediaItemIndex: Int = 1
            override val mediaItemCount: Int = items.size
            override val repeatMode: Int = Player.REPEAT_MODE_OFF
            override fun getMediaItemAt(index: Int): MediaItem? = items.getOrNull(index)

            override val connectivityManager: ConnectivityManager = cm
            override fun isLowDataModeActive(): Boolean = false
            override fun isTrackFullyCached(mediaId: String): Boolean = false
            override fun isSourceFullyCached(mediaId: String, source: PlaybackSource): Boolean {
                if (firstExtractionDone.get() > 0 && mediaId == "track-2") {
                    followUpCacheCheckThreads.add(Thread.currentThread())
                }
                return false
            }

            override fun pinnedStreamFormat(mediaId: String): PinnedStreamFormat? = null
            override val isLowDataEnabled: Boolean = false
            override val currentPlaybackSource: PlaybackSource = PlaybackSource.YT_MUSIC
            override val preferredStreamClient: PlayerStreamClient = PlayerStreamClient.ARCHIVETUNE_EXTRACTOR
            override val audioQuality: AudioQuality = AudioQuality.AUTO
            override val enableMemoryCache: Boolean = false
            override val database: MusicDatabase = mockk(relaxed = true)
            override val streamingExtractionManager: StreamingExtractionManager = extractionManager
            override val losslessStreamResolver: LosslessStreamResolver = mockk(relaxed = true)
            override val dataStore: DataStore<Preferences> = mockk(relaxed = true)
            override fun createTransientSong(metadata: MediaMetadata): Song = mockk(relaxed = true)
            override fun calculateAudioNormalization(format: FormatEntity): Float = 1f
            override fun kickOffTrackAnalysis(mediaId: String, mediaItem: MediaItem?) = Unit
        }

        val prefetcher = StreamPrefetcher(
            cacheSpec = PrefetchCacheSpec(
                downloadCache = mockk<Cache>(relaxed = true),
                extractorPlaybackUrlCache = extractorCache,
                losslessUrlCache = mockk<StreamUrlCache>(relaxed = true),
                remotePlaybackTrackingUrlCache = ConcurrentHashMap(),
                contentLengthCache = ConcurrentHashMap(),
                audioNormalizationFactorCache = ConcurrentHashMap(),
            ),
            dataSourceFactories = PrefetchDataSourceFactories(
                mediaOkHttpClient = mockk<OkHttpClient>(relaxed = true),
                extractorMediaOkHttpClient = mockk<OkHttpClient>(relaxed = true),
            ),
            scope = mainScope,
            delegate = delegate,
            ioDispatcher = ioExecutor.asCoroutineDispatcher(),
        )

        mainExecutor.submit {
            prefetcher.prefetchAround(currentIndex = 0)
        }.get(5, TimeUnit.SECONDS)
        withTimeout(10_000) {
            mainScope.coroutineContext.job.children.toList().forEach { it.join() }
        }

        if (changeNetwork) {
            assertEquals(1, extractedUrls.size)
            assertTrue(extractedUrls.single().contains("track-1"))
            assertTrue(extractorCache.isEmpty())
            return@runBlocking
        }

        assertEquals(2, extractedUrls.size)
        assertTrue("Expected track-1 extraction", extractedUrls[0].contains("track-1"))
        assertTrue("Expected track-2 follow-up extraction", extractedUrls[1].contains("track-2"))

        assertTrue(
            "Expected at least initial + follow-up isPlaying checks, got ${isPlayingThreads.size}",
            isPlayingThreads.size >= 2,
        )
        assertTrue(
            "Expected all isPlaying reads on $mainThreadName, got $isPlayingThreads",
            isPlayingThreads.all { it === mainThread },
        )
        assertTrue(
            "Expected all extractAudioUrl calls on $ioThreadName, got $extractThreads",
            extractThreads.all { it === ioThread },
        )
        assertTrue(
            "Expected follow-up isSourceFullyCached check on $ioThreadName, got $followUpCacheCheckThreads",
            followUpCacheCheckThreads.isNotEmpty() && followUpCacheCheckThreads.all { it === ioThread },
        )
    }
}
