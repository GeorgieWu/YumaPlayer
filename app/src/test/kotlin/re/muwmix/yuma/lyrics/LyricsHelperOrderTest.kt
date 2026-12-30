package re.muwmix.yuma.lyrics

import android.content.Context
import android.os.SystemClock
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.unmockkAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import re.muwmix.yuma.constants.EnableBetterLyricsKey
import re.muwmix.yuma.constants.EnableKugouKey
import re.muwmix.yuma.constants.EnableLrcLibKey
import re.muwmix.yuma.constants.EnableSimpMusicLyricsKey
import re.muwmix.yuma.constants.EnableUnisonLyricsKey
import re.muwmix.yuma.constants.EnableYouLyPlusLyricsKey
import re.muwmix.yuma.constants.LyricsProviderOrderKey
import re.muwmix.yuma.constants.PreferredLyricsProvider
import re.muwmix.yuma.db.entities.LyricsEntity.Companion.LYRICS_NOT_FOUND
import re.muwmix.yuma.lyrics.providers.KuGouLyricsProvider
import re.muwmix.yuma.lyrics.providers.LrcLibLyricsProvider
import re.muwmix.yuma.lyrics.providers.SimpMusicLyricsProvider
import re.muwmix.yuma.lyrics.providers.YouTubeLyricsProvider
import re.muwmix.yuma.models.MediaMetadata
import re.muwmix.yuma.spotify.SpotifyPlaybackResolver
import re.muwmix.yuma.utils.NetworkConnectivityObserver
import re.muwmix.yuma.utils.dataStore
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

class LyricsHelperOrderTest {

    private lateinit var context: Context
    private lateinit var testDataStore: DataStore<Preferences>
    private lateinit var networkConnectivity: NetworkConnectivityObserver
    private lateinit var lyricsHelper: LyricsHelper

    @Before
    fun setup() {
        context = mockk(relaxed = true)
        // DataStore creates the file itself; an existing one cannot be replaced on Windows.
        val tempFile = Files.createTempFile("test_prefs", ".preferences_pb").toFile().also { it.delete() }
        testDataStore = PreferenceDataStoreFactory.create(
            produceFile = { tempFile }
        )
        
        mockkStatic("re.muwmix.yuma.utils.DataStoreKt")
        every { context.dataStore } returns testDataStore
        
        networkConnectivity = mockk(relaxed = true)
        lyricsHelper = LyricsHelper(context, networkConnectivity)
    }

    @After
    fun teardown() {
        unmockkAll()
    }

    @Test
    fun pendingSpotifyMatchDoesNotCacheAMissForEitherLookup() = runBlocking {
        mockkStatic(SystemClock::class)
        every { SystemClock.elapsedRealtime() } returns 1000L
        every { networkConnectivity.isCurrentlyConnected() } returns true
        testDataStore.edit { prefs ->
            listOf(
                EnableBetterLyricsKey, EnableKugouKey, EnableLrcLibKey,
                EnableSimpMusicLyricsKey, EnableUnisonLyricsKey, EnableYouLyPlusLyricsKey,
            ).forEach { prefs[it] = false }
        }
        assertEquals(listOf(YouTubeLyricsProvider), lyricsHelper.orderedProviders())
        mockkObject(SpotifyPlaybackResolver, YouTubeLyricsProvider)
        val lyrics = "[00:01.00]Matched lyrics"
        coEvery { YouTubeLyricsProvider.getLyrics(any(), any(), any(), any(), any()) } coAnswers {
            assertEquals("yt-match", firstArg<String>())
            Result.success(lyrics)
        }
        val track = MediaMetadata(id = "spotify:single", title = "Song", artists = emptyList(), duration = 180)
        coEvery { SpotifyPlaybackResolver.cachedYouTubeId(track.id) } returnsMany listOf(null, "yt-match")
        assertEquals(LYRICS_NOT_FOUND, lyricsHelper.getLyrics(track))
        assertEquals(lyrics, lyricsHelper.getLyrics(track))

        coEvery { SpotifyPlaybackResolver.cachedYouTubeId("spotify:all") } returnsMany listOf(null, "yt-match")
        val results = mutableListOf<String>()
        suspend fun search() = lyricsHelper.getAllLyrics("spotify:all", "Song", "", null, 180) {
            results.add(it.lyrics)
        }
        search()
        assertEquals(emptyList<String>(), results)
        search()
        assertEquals(listOf(lyrics), results)
    }

    @Test
    fun `orderedProviders returns providers in DataStore order`() = runTest {
        // Set custom order in DataStore
        val customOrder = listOf(
            PreferredLyricsProvider.KUGOU,
            PreferredLyricsProvider.SIMPMUSIC,
            PreferredLyricsProvider.LRCLIB
        ).joinToString(",") { it.name }
        
        testDataStore.edit { prefs ->
            prefs[LyricsProviderOrderKey] = customOrder
        }

        val providers = lyricsHelper.orderedProviders()

        // Verify the first 3 providers match our custom order
        assertEquals(KuGouLyricsProvider, providers[0])
        assertEquals(SimpMusicLyricsProvider, providers[1])
        assertEquals(LrcLibLyricsProvider, providers[2])
    }
}
