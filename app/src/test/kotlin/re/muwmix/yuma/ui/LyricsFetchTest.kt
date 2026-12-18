package re.muwmix.yuma.ui

import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.*
import org.junit.Assert.assertFalse
import org.junit.Test
import re.muwmix.yuma.db.entities.LyricsEntity
import re.muwmix.yuma.lyrics.LyricsHelper
import re.muwmix.yuma.repository.LyricsRepository
import re.muwmix.yuma.ui.state.PlayerUiState

@OptIn(ExperimentalCoroutinesApi::class)
class LyricsFetchTest {
    @Test fun timeoutAndEmptyResultAllowRetryWithoutOverwritingManualLyrics() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        try {
            val repo = mockk<LyricsRepository>(relaxed = true)
            val helper = mockk<LyricsHelper>(relaxed = true)
            val ui = MutableStateFlow(PlayerUiState(trackUrl = "song", title = "title", artist = "artist", darkMutedColor = 0, gradientColor = 0))
            val delegate = LyricsDelegate(
                this, helper, repo, mockk(), { null }, { null }, ui,
                { update -> ui.value = update(ui.value) }, { 0L }, dispatcher, dispatcher,
            )
            coEvery { repo.getLyricsById("song") } returns null
            coEvery { helper.getLyrics(any()) } coAnswers { awaitCancellation() }
            delegate.fetchLyrics()
            advanceUntilIdle()
            assertFalse(ui.value.isLoadingLyrics)
            coEvery { helper.getLyrics(any()) } returns LyricsEntity.LYRICS_NOT_FOUND
            delegate.fetchLyrics()
            advanceUntilIdle()
            coVerify(exactly = 0) { repo.replaceLyrics(any(), any(), any()) }
            coVerify(exactly = 0) { repo.saveFetchedLyrics(any(), any(), any()) }
            coEvery { helper.getLyrics(any()) } returns "found"
            delegate.fetchLyrics()
            advanceUntilIdle()
            coVerify(exactly = 1) { repo.saveFetchedLyrics("song", "found", null) }
            coEvery { repo.getLyricsById("song") } returns LyricsEntity("song", "mine", "USER_EDIT")
            delegate.fetchLyrics(force = true)
            advanceUntilIdle()
            coVerify(exactly = 1) { repo.saveFetchedLyrics(any(), any(), any()) }
        } finally {
            Dispatchers.resetMain()
        }
    }
}
