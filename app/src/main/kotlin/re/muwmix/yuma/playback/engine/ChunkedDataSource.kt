/*
 * YumaPlayer (2026) | Original work by MuwMix / GPL-3.0 License
 */

package re.muwmix.yuma.playback.engine

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.TransferListener
import re.muwmix.yuma.playback.PlaybackConstants
import re.muwmix.yuma.playback.PlaybackTiming
import timber.log.Timber
import java.io.EOFException

internal const val STREAM_CHUNK_BYTES: Long = 1024 * 1024L
private const val SMALL_STREAM_CHUNK_BYTES: Long = 512 * 1024L

@UnstableApi
class ChunkedDataSource(
    private val upstream: DataSource,
    private val chunkBytes: Long = STREAM_CHUNK_BYTES,
    private val source: Source = Source.PLAYBACK,
) : DataSource {
    enum class Source(val label: String) {
        PLAYBACK("playback"), PREFETCH("prefetch"), DOWNLOAD("download"),
    }

    private var baseSpec: DataSpec? = null
    private var position = 0L
    private var bytesRemaining = 0L
    private var chunkRemaining = 0L
    private var chunkOpen = false
    private var rangeBytes = chunkBytes
    private var passthrough = false
    private var openStartNanos = 0L
    private var firstReadLogged = false

    override fun addTransferListener(transferListener: TransferListener) {
        upstream.addTransferListener(transferListener)
    }

    override fun open(dataSpec: DataSpec): Long {
        closeChunk()
        baseSpec = dataSpec
        position = dataSpec.position
        passthrough = false
        openStartNanos = if (re.muwmix.yuma.BuildConfig.DEBUG) {
            PlaybackTiming.nowNanos()
        } else 0L
        firstReadLogged = false

        val host = dataSpec.uri.host
        val isGoogleVideo = host != null && (
            host.equals("googlevideo.com", ignoreCase = true) ||
                host.endsWith(".googlevideo.com", ignoreCase = true)
        )
        val total = if (isGoogleVideo) {
            dataSpec.uri.getQueryParameter("clen")?.toLongOrNull()
        } else {
            null
        }

        if (total == null || total <= 0L) {
            passthrough = true
            return openUpstream(dataSpec)
        }

        val end = if (dataSpec.length == C.LENGTH_UNSET.toLong()) {
            total
        } else {
            minOf(total, position + dataSpec.length)
        }
        bytesRemaining = (end - position).coerceAtLeast(0L)
        rangeBytes = resolveChunkBytes(dataSpec.uri)
        if (bytesRemaining > 0L) {
            openChunk()
        }
        if (re.muwmix.yuma.BuildConfig.DEBUG) {
            PlaybackTiming.log(
                "DATASOURCE_OPEN", startNanos = openStartNanos,
                extra = "router=chunked passthrough=$passthrough host=${dataSpec.uri.host}",
            )
        }
        return bytesRemaining
    }

    private fun openChunk() {
        closeChunk()
        val length = minOf(rangeBytes, bytesRemaining)
        val spec = requireNotNull(baseSpec).buildUpon()
            .setPosition(position)
            .setLength(length)
            .build()
        openUpstream(spec)
        chunkRemaining = parseContentRangeLength(upstream.responseHeaders, length)
    }

    private fun openUpstream(spec: DataSpec): Long {
        try {
            val opened = upstream.open(spec)
            chunkOpen = true
            if (re.muwmix.yuma.BuildConfig.DEBUG && upstream is HttpDataSource) {
                Timber.tag("YumaStream").d("%s openedBytes=%d", describeRequest(spec, upstream.responseCode), opened)
            }
            return opened
        } catch (failure: Exception) {
            // Media3 requires close even if open failed, including on a later chunk.
            try {
                upstream.close()
            } catch (closeFailure: Exception) {
                failure.addSuppressed(closeFailure)
            }
            // StreamPrefetcher logs failures with the current/next track distinction.
            if (source != Source.PREFETCH && failure is HttpDataSource.InvalidResponseCodeException) {
                android.util.Log.w("YumaStream", describeRequest(spec, failure.responseCode))
            }
            throw failure
        }
    }

    private fun describeRequest(spec: DataSpec, status: Int): String {
        val client = spec.uri.getQueryParameter("c")?.takeIf { it.matches(CLIENT_NAME) } ?: "unknown"
        return "HTTP $status source=${source.label} client=$client positionBytes=${spec.position} " +
            "length=${spec.length} initialPosition=${baseSpec?.position}"
    }

    private fun resolveChunkBytes(uri: Uri): Long {
        if (chunkBytes != STREAM_CHUNK_BYTES) return chunkBytes
        val client = uri.getQueryParameter("c")?.trim() ?: return STREAM_CHUNK_BYTES
        return if (
            client.startsWith("ANDROID_VR", ignoreCase = true) ||
            client.startsWith("TVHTML5_SIMPLY", ignoreCase = true)
        ) {
            SMALL_STREAM_CHUNK_BYTES
        } else {
            STREAM_CHUNK_BYTES
        }
    }

    private fun parseContentRangeLength(
        headers: Map<String, List<String>>,
        fallbackLength: Long,
    ): Long {
        val headerValue = headers.entries
            .firstOrNull { (key, _) -> key.equals("Content-Range", ignoreCase = true) }
            ?.value
            ?.firstOrNull()
            ?.trim()
            ?: return fallbackLength
        val match = CONTENT_RANGE_REGEX.matchEntire(headerValue) ?: return fallbackLength
        val start = match.groupValues[1].toLongOrNull() ?: return fallbackLength
        val end = match.groupValues[2].toLongOrNull() ?: return fallbackLength
        if (end < start) return fallbackLength
        val returnedLength = end - start + 1L
        return returnedLength.coerceIn(1L, fallbackLength)
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (passthrough) return upstream.read(buffer, offset, length)
        if (bytesRemaining == 0L) return C.RESULT_END_OF_INPUT

        if (chunkRemaining == 0L) openChunk()
        val bytesToRead = minOf(length.toLong(), chunkRemaining).toInt()
        val read = upstream.read(buffer, offset, bytesToRead)
        if (read == C.RESULT_END_OF_INPUT) {
            throw EOFException("Incomplete audio range at $position ($chunkRemaining bytes missing)")
        }
        position += read
        chunkRemaining -= read
        bytesRemaining -= read
        if (re.muwmix.yuma.BuildConfig.DEBUG && !firstReadLogged && read > 0) {
            firstReadLogged = true
            PlaybackTiming.log("DATASOURCE_FIRST_READ", startNanos = openStartNanos, extra = "bytes=$read")
        }
        return read
    }

    private fun closeChunk() {
        if (chunkOpen) {
            try {
                upstream.close()
            } finally {
                chunkOpen = false
            }
        }
    }

    override fun getUri(): Uri? = upstream.uri ?: baseSpec?.uri

    override fun getResponseHeaders(): Map<String, List<String>> = upstream.responseHeaders

    override fun close() {
        closeChunk()
        baseSpec = null
        bytesRemaining = 0L
        chunkRemaining = 0L
        passthrough = false
    }

    private companion object {
        val CLIENT_NAME = Regex("[A-Z0-9_]{1,40}")
        val CONTENT_RANGE_REGEX = Regex("""^bytes\s+(\d+)-(\d+)/(\d+|\*)$""", RegexOption.IGNORE_CASE)
    }

    class Factory(
        private val upstream: DataSource.Factory,
        private val chunkBytes: Long = STREAM_CHUNK_BYTES,
        private val source: Source = Source.PLAYBACK,
    ) : DataSource.Factory {
        override fun createDataSource(): DataSource =
            ChunkedDataSource(upstream.createDataSource(), chunkBytes, source)

        companion object {
            internal fun playback(upstream: DataSource.Factory, prefetch: Boolean = false) =
                Factory(
                    upstream,
                    PlaybackConstants.CHUNK_LENGTH,
                    if (prefetch) Source.PREFETCH else Source.PLAYBACK,
                )
        }
    }
}
