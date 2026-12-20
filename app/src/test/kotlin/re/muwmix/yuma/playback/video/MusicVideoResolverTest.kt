/* YumaPlayer | GPL-3.0 */
package re.muwmix.yuma.playback.video

import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockkObject
import io.mockk.unmockkObject
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import re.muwmix.yuma.innertube.YouTube
import re.muwmix.yuma.innertube.models.Artist
import re.muwmix.yuma.innertube.models.SongItem
import re.muwmix.yuma.innertube.models.WatchEndpoint
import re.muwmix.yuma.innertube.pages.SearchResult

class MusicVideoResolverTest {
    private val empty = Result.success(SearchResult(items = emptyList(), continuation = null))

    @Before
    fun setup() {
        runBlocking { MusicVideoResolver.clearCache() }
        mockkObject(YouTube)
    }

    @After
    fun teardown() {
        unmockkObject(YouTube)
        runBlocking { MusicVideoResolver.clearCache() }
    }

    private suspend fun resolve(title: String = "Song") =
        MusicVideoResolver.resolveMusicVideo("test-video", title, listOf("Artist"), 180)

    @Test
    fun incompleteLookupIsRetriedAndOnlyConfirmedMissIsCached() = runBlocking {
        coEvery { YouTube.getMusicVideoCounterpart(any()) } returns Result.failure(IOException()) andThen Result.success(null)
        coEvery { YouTube.search(any(), any()) } returns empty andThen Result.failure(IOException()) andThen empty
        repeat(4) { assertNull(resolve()) }
        coVerify(exactly = 3) { YouTube.getMusicVideoCounterpart(any()) }
        coVerify(exactly = 3) { YouTube.search(any(), any()) }
    }

    @Test
    fun successfulSearchRescuesFailedCounterpartAndIsCached() = runBlocking {
        val match = SongItem(
            id = "official",
            title = "Song",
            artists = listOf(Artist("Artist", null)),
            duration = 180,
            thumbnail = "",
            endpoint = WatchEndpoint(
                videoId = "official",
                watchEndpointMusicSupportedConfigs = WatchEndpoint.WatchEndpointMusicSupportedConfigs(
                    watchEndpointMusicConfig = WatchEndpoint.WatchEndpointMusicSupportedConfigs.WatchEndpointMusicConfig(
                        musicVideoType = "MUSIC_VIDEO_TYPE_OMV",
                    ),
                ),
            ),
        )
        coEvery { YouTube.getMusicVideoCounterpart(any()) } returns Result.failure(IOException())
        coEvery { YouTube.search(any(), any()) } returns Result.success(SearchResult(listOf(match), null))
        repeat(2) { assertEquals("official", resolve()?.targetVideoId) }
        coVerify(exactly = 1) { YouTube.search(any(), any()) }
    }

    @Test
    fun lackOfTitleDoesNotPreventLaterSearch() = runBlocking {
        coEvery { YouTube.getMusicVideoCounterpart(any()) } returns Result.success(null)
        coEvery { YouTube.search(any(), any()) } returns empty
        assertNull(resolve(""))
        assertNull(resolve())
        coVerify(exactly = 1) { YouTube.search(any(), any()) }
    }

    @Test(expected = CancellationException::class)
    fun cancellationStopsBeforeSearch() {
        coEvery { YouTube.getMusicVideoCounterpart(any()) } returns Result.failure(CancellationException())
        coEvery { YouTube.search(any(), any()) } returns empty
        runBlocking { resolve() }
    }
}
