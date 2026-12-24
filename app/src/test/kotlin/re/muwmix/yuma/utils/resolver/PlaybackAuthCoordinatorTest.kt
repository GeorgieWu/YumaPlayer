package re.muwmix.yuma.utils.resolver

import android.content.Context
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkObject
import io.mockk.verify
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import re.muwmix.yuma.innertube.PlaybackAuthState
import re.muwmix.yuma.innertube.YouTube
import re.muwmix.yuma.utils.InvalidPlaybackLoginContextException
import re.muwmix.yuma.utils.LoginRequiredForPlaybackException
import re.muwmix.yuma.utils.withPlaybackAuthRepair
import java.io.IOException

class PlaybackAuthCoordinatorTest {
    private val incomplete = PlaybackAuthState(cookie = "SAPISID=test", accountIndex = 1)
    private val ready = incomplete.copy(dataSyncId = "channel")

    @Before
    fun setUp() {
        mockkObject(YouTube)
        every { YouTube.currentPlaybackAuthState() } returns incomplete
    }

    @After
    fun tearDown() = unmockkObject(YouTube)

    @Test
    fun visitorAndCompleteAccountSkipLookup() = runBlocking {
        every { YouTube.currentPlaybackAuthState() } returnsMany listOf(PlaybackAuthState.EMPTY, ready)
        assertEquals(PlaybackAuthState.EMPTY, PlaybackAuthCoordinator.playbackAuthState("visitor"))
        assertEquals(ready, PlaybackAuthCoordinator.playbackAuthState("account"))
        coVerify(exactly = 0) { YouTube.accountDataSyncId(any()) }
    }

    @Test
    fun guestLookupCannotPublishAfterLogin() = runBlocking {
        val guest = PlaybackAuthState.EMPTY
        coEvery { YouTube.visitorData() } returns Result.success("guest-visitor")
        every { YouTube.currentPlaybackAuthState() } returns ready
        every { YouTube.applyPlaybackAuthRepair(guest, guest.copy(visitorData = "guest-visitor")) } returns false
        val result = runCatching {
            PlaybackAuthCoordinator.ensureVisitorDataReady("track", guest, reason = "test")
        }
        assertTrue(result.exceptionOrNull() is CancellationException)
        verify(exactly = 0) { YouTube.visitorData = any() }
    }

    @Test
    fun concurrentGuestLookupUsesTheVisitorAlreadyPublished() = runBlocking {
        val guest = PlaybackAuthState.EMPTY
        val winner = guest.copy(visitorData = "first")
        coEvery { YouTube.visitorData() } returns Result.success("second")
        every { YouTube.currentPlaybackAuthState() } returns winner
        every { YouTube.applyPlaybackAuthRepair(guest, guest.copy(visitorData = "second")) } returns false
        assertSame(winner, PlaybackAuthCoordinator.ensureVisitorDataReady("track", guest, reason = "test"))
    }

    @Test
    fun forcedVisitorRefreshLeavesTheAtomicUpdateToItsCaller() = runBlocking {
        coEvery { YouTube.visitorData() } returns Result.success("refreshed")
        val result = PlaybackAuthCoordinator.ensureVisitorDataReady("track", ready, forceRefresh = true, reason = "test")
        assertEquals(ready.copy(visitorData = "refreshed"), result)
        verify(exactly = 0) { YouTube.visitorData = any() }
        verify(exactly = 0) { YouTube.applyPlaybackAuthRepair(any(), any()) }
    }

    @Test
    fun missingChannelRestoredOnlyForOriginalAccount() = runBlocking {
        coEvery { YouTube.accountDataSyncId(incomplete) } returns Result.success("channel")
        every { YouTube.applyPlaybackAuthRepair(incomplete, ready) } returns true
        assertEquals(ready, PlaybackAuthCoordinator.playbackAuthState("track"))
        verify(exactly = 1) { YouTube.applyPlaybackAuthRepair(incomplete, ready) }
    }

    @Test
    fun accountChangeCancelsPendingPlayback() = runBlocking {
        coEvery { YouTube.accountDataSyncId(incomplete) } returns Result.success("channel")
        every { YouTube.applyPlaybackAuthRepair(incomplete, ready) } returns false
        val result = runCatching { PlaybackAuthCoordinator.playbackAuthState("track") }
        assertTrue(result.exceptionOrNull() is CancellationException)
    }

    @Test
    fun missingChannelRequestsLoginRefreshWithoutReplacingAccount() = runBlocking {
        coEvery { YouTube.accountDataSyncId(incomplete) } returns Result.failure(IllegalStateException("missing channel"))
        val result = runCatching { PlaybackAuthCoordinator.playbackAuthState("track") }
        assertTrue(result.exceptionOrNull() is InvalidPlaybackLoginContextException)
        verify(exactly = 0) { YouTube.applyPlaybackAuthRepair(any(), any()) }
    }

    @Test
    fun invalidChannelIsReplacedBeforeASingleAuthenticatedRetry() = runBlocking {
        val updated = ready.copy(dataSyncId = "updated-channel")
        var state = ready
        every { YouTube.currentPlaybackAuthState() } answers { state }
        coEvery { YouTube.accountDataSyncId(ready) } returns Result.success("updated-channel")
        every { YouTube.applyPlaybackAuthRepair(ready, updated) } answers {
            state = updated
            true
        }
        val attempts = mutableListOf<PlaybackAuthState>()
        val failure = InvalidPlaybackLoginContextException("song", "", IllegalStateException())
        val result = mockk<Context>().withPlaybackAuthRepair {
            attempts.add(state)
            Result.failure<Unit>(failure)
        }
        assertSame(failure, result.exceptionOrNull())
        assertEquals(listOf(ready, updated), attempts)
        coVerify(exactly = 1) { YouTube.accountDataSyncId(ready) }
    }

    @Test
    fun unchangedChannelOrConfirmationDoesNotClearLoginOrReplay() = runBlocking {
        every { YouTube.currentPlaybackAuthState() } returns ready
        coEvery { YouTube.accountDataSyncId(ready) } returns Result.success("channel")
        val context = mockk<Context>()
        for (failure in listOf(
            InvalidPlaybackLoginContextException("song", "", IllegalStateException()),
            LoginRequiredForPlaybackException("song", "", "请登录，以便我们确认你不是聊天机器人"),
        )) {
            var attempts = 0
            val result = context.withPlaybackAuthRepair {
                attempts++
                Result.failure<Unit>(failure)
            }
            assertSame(failure, result.exceptionOrNull())
            assertEquals(1, attempts)
        }
        coVerify(exactly = 1) { YouTube.accountDataSyncId(ready) }
        verify(exactly = 0) { YouTube.applyPlaybackAuthRepair(any(), any()) }
    }

    @Test
    fun cancellationAndNetworkErrorsDoNotRequestLogin() = runBlocking {
        for (error in listOf(CancellationException(), IOException("offline"))) {
            coEvery { YouTube.accountDataSyncId(incomplete) } returns Result.failure(error)
            val result = runCatching { PlaybackAuthCoordinator.playbackAuthState("track") }
            assertSame(error, result.exceptionOrNull())
        }
    }
}
