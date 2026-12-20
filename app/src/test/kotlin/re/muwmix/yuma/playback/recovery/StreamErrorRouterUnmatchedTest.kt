package re.muwmix.yuma.playback.recovery

import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import java.io.IOException
import re.muwmix.yuma.R
import re.muwmix.yuma.spotify.SpotifyPlaceholders
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

class StreamErrorRouterUnmatchedTest {
    private val playerActions = mockk<PlaybackRecoveryEngine.PlayerActions>(relaxed = true)
    private var current = MediaItem.Builder().setMediaId("spotify:unmatched-a").build()

    private val network = mockk<PlaybackRecoveryEngine.NetworkState>()
    private val reviver = mockk<NetworkStallReviver>(relaxed = true)
    private val router =
        StreamErrorRouter(
            scope = CoroutineScope(Dispatchers.Unconfined),
            playerActions = playerActions,
            cacheOps = mockk(relaxed = true),
            networkState = network,
            loginPrompt = mockk(relaxed = true),
            networkStallReviver = reviver,
        )

    private val notFound = TestPlaybackException(PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND)

    @Before
    fun setUp() {
        SpotifyPlaceholders.isOnline = { true }
        every { playerActions.currentMediaItem } answers { current }
        listOf("spotify:unmatched-a", "spotify:unmatched-b").forEach(SpotifyPlaceholders::markUnmatched)
    }

    private fun failOn(mediaId: String): RecoveryDecision {
        current = MediaItem.Builder().setMediaId(mediaId).build()
        return router.onPlayerError(notFound)
    }

    @Test
    fun aSongWithNoYouTubeVersionIsSkipped() {
        every { playerActions.nextMediaItemIndex } returns 4

        assertEquals(RecoveryDecision.SkipNext, failOn("spotify:unmatched-a"))

        verify { playerActions.seekTo(4, C.TIME_UNSET) }
        verify(exactly = 1) { playerActions.showToast(R.string.track_skipped_no_match) }
    }

    @Test
    fun playbackStopsAtTheEndOfTheQueue() {
        every { playerActions.nextMediaItemIndex } returns C.INDEX_UNSET

        assertEquals(RecoveryDecision.Stop, failOn("spotify:unmatched-a"))

        verify { playerActions.pause() }
        verify(exactly = 1) { playerActions.showToast(R.string.track_skipped_no_match) }
    }

    @Test
    fun aRepeatingQueueOfUnavailableSongsIsSkippedOnlyOnce() {
        every { playerActions.nextMediaItemIndex } returns 1

        assertEquals(RecoveryDecision.SkipNext, failOn("spotify:unmatched-a"))
        assertEquals(RecoveryDecision.SkipNext, failOn("spotify:unmatched-b"))
        // The run is back at the first song, so nothing in the queue can play.
        assertEquals(RecoveryDecision.Stop, failOn("spotify:unmatched-a"))
        verify(exactly = 2) { playerActions.showToast(R.string.track_skipped_no_match) }
    }

    private fun lookupFailure() = TestPlaybackException(
        PlaybackException.ERROR_CODE_IO_UNSPECIFIED,
        IOException(SpotifyLookupFailure("spotify:unmatched-a", IOException("timeout"))),
    )

    @Test
    fun lookupFailureTakesPriorityOverOldMissAndHonorsRetryLimit() {
        every { network.isNetworkConnected() } returns true
        every { playerActions.registerRetryAttempt(current.mediaId) } returns true andThen false
        every { playerActions.shouldAutoSkipOnError() } returns false
        assertEquals(RecoveryDecision.Retry, router.onPlayerError(lookupFailure()))
        assertEquals(RecoveryDecision.Stop, router.onPlayerError(lookupFailure()))
        verify(exactly = 1) { playerActions.prepare() }
        verify(exactly = 1) { playerActions.pause() }
        verify(exactly = 0) { playerActions.showToast(any()) }
    }

    @Test
    fun cancelledLookupNeverSkipsOrRetries() {
        val error = TestPlaybackException(
            PlaybackException.ERROR_CODE_IO_UNSPECIFIED,
            SpotifyLookupCancelled(InterruptedException()),
        )
        assertEquals(RecoveryDecision.None, router.onPlayerError(error))
        verify(exactly = 0) { playerActions.registerRetryAttempt(any()) }
        verify(exactly = 0) { playerActions.showToast(any()) }
        verify(exactly = 0) { playerActions.seekTo(any(), any()) }
    }

    @Test
    fun offlineLookupWaitsWithoutSkipping() {
        every { network.isNetworkConnected() } returns false
        assertEquals(RecoveryDecision.WaitForNetwork, router.onPlayerError(lookupFailure()))
        verify { reviver.waitOnNetworkError() }
        verify(exactly = 0) { playerActions.registerRetryAttempt(any()) }
        verify(exactly = 0) { playerActions.showToast(any()) }
    }

    @Test
    fun oldFailureDoesNotInterruptCurrentSong() {
        current = MediaItem.Builder().setMediaId("spotify:unmatched-b").build()
        assertEquals(RecoveryDecision.None, router.onPlayerError(lookupFailure()))
        verify(exactly = 0) { playerActions.prepare() }
        verify(exactly = 0) { playerActions.showToast(any()) }
    }

    private class TestPlaybackException(
        errorCode: Int,
        cause: Throwable? = null,
    ) : PlaybackException("test", cause, errorCode, mockk(relaxed = true), 0L)
}
