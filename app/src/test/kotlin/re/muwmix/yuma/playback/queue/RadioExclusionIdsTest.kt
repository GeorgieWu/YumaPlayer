/* YumaPlayer | GPL-3.0 */
package re.muwmix.yuma.playback.queue

import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import re.muwmix.yuma.db.MusicDatabase
import re.muwmix.yuma.db.entities.SpotifyMatchEntity
import re.muwmix.yuma.spotify.SpotifyPlaceholders

class RadioExclusionIdsTest {
    private val database = mockk<MusicDatabase>()

    @Test
    fun oneBatchIncludesOnlyUniquePlaceholdersAndKeepsUnknownIds() {
        val queue = listOf("spotify:a", "song", "spotify:b", "spotify:a")
        every { database.getSpotifyMatches(listOf("a", "b")) } returns
            listOf(SpotifyMatchEntity("a", "mapped", "Title", "Artist", 1.0))
        assertEquals(
            setOf("seed", "song", "mapped", "spotify:a", "spotify:b"),
            radioExclusionIds("seed", queue, database),
        )
        verify(exactly = 1) { database.getSpotifyMatches(any()) }
    }

    @Test
    fun nativeQueueAndMissingDatabaseStillExcludeSeed() {
        assertEquals(setOf("seed", "song"), radioExclusionIds("seed", listOf("song"), database))
        assertEquals(setOf("seed", "spotify:a"), radioExclusionIds("seed", listOf("spotify:a"), null))
        verify(exactly = 0) { database.getSpotifyMatches(any()) }
    }

    @Test
    fun localFilesAndBlankIdsCannotBecomeRemoteVideoIds() = runBlocking {
        assertNull(SpotifyPlaceholders.remoteVideoIdFor("content://media/123"))
        assertNull(SpotifyPlaceholders.remoteVideoIdFor("/music/local.mp3"))
        assertNull(SpotifyPlaceholders.remoteVideoIdFor(""))
        assertEquals("yt-song", SpotifyPlaceholders.remoteVideoIdFor("yt-song"))
    }
}
