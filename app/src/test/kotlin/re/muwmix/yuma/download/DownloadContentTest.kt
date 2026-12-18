package re.muwmix.yuma.download

import android.net.Uri
import androidx.media3.exoplayer.offline.DownloadRequest
import androidx.media3.exoplayer.offline.Downloader
import androidx.media3.exoplayer.offline.DownloaderFactory
import io.mockk.mockk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DownloadContentTest {
    @Test fun resetIsBoundedAndCancellationDoesNotDeleteSegments() {
        val request = DownloadRequest.Builder("a", mockk<Uri>(relaxed = true)).setCustomCacheKey("track-a").build()
        val keys = mutableListOf<String>()
        val delegate = object : Downloader {
            override fun download(progressListener: Downloader.ProgressListener?) = throw DownloadContentChangedException()
            override fun cancel() = Unit
            override fun remove() = Unit
        }
        val downloader = ResumingDownloader(request, DownloaderFactory { delegate }, {}, { keys.add(it) })
        repeat(3) {
            assertTrue(runCatching { downloader.download(null) }.exceptionOrNull() is DownloadContentChangedException)
        }
        assertEquals(listOf("track-a", "track-a"), keys)
        val cancelled = ResumingDownloader(request, DownloaderFactory { delegate }, {}, { keys.add(it) })
        cancelled.cancel()
        assertTrue(runCatching { cancelled.download(null) }.exceptionOrNull() is InterruptedException)
        assertEquals(2, keys.size)
    }

    @Test fun refusesUnverifiedOrDifferentBytes() {
        val track = DownloadContent("yt:id:251", 1024)
        assertFalse(track.matches(null, 1024))
        assertFalse(track.matches("flac:id", 1024))
        assertFalse(track.matches("yt:id:140", 1024))
        assertFalse(track.matches(track.identity, 1025))
        assertTrue(track.matches(track.identity, 1024))
        assertTrue(track.matches(track.identity, -1))
        assertTrue(track.copy(length = null).matches(track.identity, 1024))
    }
}
