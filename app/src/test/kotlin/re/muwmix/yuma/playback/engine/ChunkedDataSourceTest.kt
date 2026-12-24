package re.muwmix.yuma.playback.engine

import android.net.Uri
import android.util.Log
import androidx.media3.common.C
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.unmockkObject
import io.mockk.unmockkStatic
import io.mockk.verify
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import re.muwmix.yuma.playback.PlaybackConstants
import re.muwmix.yuma.playback.PlaybackTiming
import java.io.EOFException

class ChunkedDataSourceTest {
    @Test
    fun continuousPlaybackDoesNotReopenAtOneMiBAndTruncationIsNotNormalEof() {
        val upstream = mockk<DataSource>(relaxed = true)
        val uri = mockk<Uri> {
            every { host } returns "example.googlevideo.com"
            every { getQueryParameter("clen") } returns "4000000"
        }
        val source = ChunkedDataSource(upstream, PlaybackConstants.CHUNK_LENGTH)
        val requests = mutableListOf<DataSpec>()
        every { upstream.open(capture(requests)) } answers { firstArg<DataSpec>().length }
        every { upstream.responseHeaders } returns emptyMap()
        val buffer = ByteArray(1024 * 1024)
        every { upstream.read(any(), 0, buffer.size) } returns buffer.size andThen buffer.size andThen C.RESULT_END_OF_INPUT
        mockkObject(PlaybackTiming)
        try {
            every { PlaybackTiming.nowNanos() } returns 1L
            source.open(DataSpec.Builder().setUri(uri).build())
            repeat(2) { assertEquals(buffer.size, source.read(buffer, 0, buffer.size)) }
            assertEquals(4000000L, requests.single().length)
            val error = runCatching { source.read(buffer, 0, buffer.size) }.exceptionOrNull()
            assertTrue(error is EOFException)
        } finally {
            source.close()
            unmockkObject(PlaybackTiming)
        }
    }

    @Test
    fun prefetchAndPlaybackResumeAtTheEndOfAShortServerRange() {
        val uri = mockk<Uri> {
            every { host } returns "example.googlevideo.com"
            every { getQueryParameter("clen") } returns "20000000"
        }
        val spec = DataSpec.Builder().setUri(uri).setPosition(100L)
            .setLength(PlaybackConstants.CHUNK_LENGTH + 2L).build()
        mockkObject(PlaybackTiming)
        try {
            every { PlaybackTiming.nowNanos() } returns 1L
            for (prefetch in listOf(false, true)) {
                val upstream = mockk<DataSource>(relaxed = true)
                val requests = mutableListOf<DataSpec>()
                every { upstream.open(capture(requests)) } answers { firstArg<DataSpec>().length }
                every { upstream.responseHeaders } returns
                    mapOf("Content-Range" to listOf("bytes 100-103/20000000")) andThen emptyMap()
                every { upstream.read(any(), 0, 4) } returns 4
                val source = ChunkedDataSource.Factory.playback(DataSource.Factory { upstream }, prefetch)
                    .createDataSource()
                try {
                    assertEquals(spec.length, source.open(spec))
                    repeat(2) { assertEquals(4, source.read(ByteArray(4), 0, 4)) }
                    assertEquals(listOf(100L, 104L), requests.map { it.position })
                    assertEquals(listOf(PlaybackConstants.CHUNK_LENGTH, spec.length - 4), requests.map { it.length })
                } finally {
                    source.close()
                }
            }
        } finally {
            unmockkObject(PlaybackTiming)
        }
    }

    @Test
    fun failedChunkClosesUpstreamAndPreservesExactOffsetForRetry() {
        val upstream = mockk<DataSource>(relaxed = true)
        val uri = mockk<Uri> {
            every { host } returns "example.googlevideo.com"
            every { getQueryParameter("clen") } returns "4000000"
            every { getQueryParameter("c") } returns "WEB_REMIX"
        }
        every { uri.toString() } returns "https://example.googlevideo.com/media?secret=private"
        val spec = DataSpec.Builder().setUri(uri).setPosition(1250000L).build()
        val source = ChunkedDataSource(upstream, 4L)
        lateinit var rejected: HttpDataSource.InvalidResponseCodeException
        every { upstream.responseHeaders } returns emptyMap()
        every { upstream.open(any()) } answers {
            val request = firstArg<DataSpec>()
            if (request.position == 1250004L) {
                rejected = HttpDataSource.InvalidResponseCodeException(
                    403, "Forbidden", null, emptyMap(), request, byteArrayOf(),
                )
                throw rejected
            }
            request.length
        }
        every { upstream.read(any(), 0, 4) } returns 4
        mockkObject(PlaybackTiming)
        mockkStatic(Log::class)
        try {
            every { PlaybackTiming.nowNanos() } returns 1L
            every { Log.w(any(), any<String>()) } returns 0
            source.open(spec)
            assertEquals(4, source.read(ByteArray(4), 0, 4))
            val error = runCatching { source.read(ByteArray(4), 0, 4) }.exceptionOrNull()
            assertSame(rejected, error)
            assertEquals(1250004L, rejected.dataSpec.position)
            source.close()
            verify(exactly = 2) { upstream.close() }
            verify {
                Log.w("YumaStream", match<String> {
                    "source=playback" in it && "positionBytes=1250004" in it && "length=4" in it &&
                        "private" !in it && "https://" !in it
                })
            }
        } finally {
            unmockkStatic(Log::class)
            unmockkObject(PlaybackTiming)
        }
    }
}
