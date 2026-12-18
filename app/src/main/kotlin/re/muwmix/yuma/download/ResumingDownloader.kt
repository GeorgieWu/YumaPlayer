/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */

package re.muwmix.yuma.download

import androidx.media3.common.C
import androidx.media3.exoplayer.offline.DownloadRequest
import androidx.media3.exoplayer.offline.Downloader
import androidx.media3.exoplayer.offline.DownloaderFactory
import re.muwmix.yuma.playback.recovery.PlaybackErrorClassifiers
import java.io.IOException

internal class ResumingDownloader(
    private val request: DownloadRequest,
    private val factory: DownloaderFactory,
    private val invalidate: (String) -> Unit,
    private val resetContent: (String) -> Unit,
) : Downloader {
    private val lock = Any()
    private var activeDownloader: Downloader? = null

    @Volatile
    private var cancelled = false

    private var resets = 0

    override fun download(progressListener: Downloader.ProgressListener?) {
        val downloader = factory.createDownloader(request)
        synchronized(lock) {
            if (cancelled || Thread.currentThread().isInterrupted) throw InterruptedException()
            activeDownloader = downloader
        }
        try {
            downloader.download(progressListener)
        } catch (exception: IOException) {
            if (cancelled || Thread.currentThread().isInterrupted) throw InterruptedException()
            val key = request.customCacheKey ?: request.id
            if (exception is DownloadContentChangedException && resets++ < 2) {
                // CacheWriter has released its hole span. Let DownloadManager own retries.
                resetContent(key)
                progressListener?.onProgress(C.LENGTH_UNSET.toLong(), 0L, 0f)
            } else if (PlaybackErrorClassifiers.findRetryableStreamFailure(exception) != null) {
                invalidate(key)
            }
            throw exception
        } finally {
            synchronized(lock) {
                activeDownloader = null
            }
        }
    }

    override fun cancel() {
        val downloader = synchronized(lock) {
            cancelled = true
            activeDownloader
        }
        downloader?.cancel()
    }

    override fun remove() {
        factory.createDownloader(request).remove()
        resetContent(request.customCacheKey ?: request.id)
    }
}

internal class DownloadContentChangedException : IOException("Download audio content changed")
