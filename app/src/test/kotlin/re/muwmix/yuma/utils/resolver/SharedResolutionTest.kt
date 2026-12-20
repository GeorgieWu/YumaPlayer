/* YumaPlayer | GPL-3.0 */
package re.muwmix.yuma.utils.resolver

import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart.UNDISPATCHED
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import re.muwmix.yuma.constants.AudioQuality
import re.muwmix.yuma.constants.PlayerStreamClient
import re.muwmix.yuma.innertube.models.YouTubeLocale

class SharedResolutionTest {
    private val requests = SharedResolution<String, String>()

    @Test
    fun cancellingPrefetchLeavesPlaybackRunning() = runBlocking {
        withTimeout(5000) {
            val release = CompletableDeferred<String>()
            val prefetch = async(start = UNDISPATCHED) { requests.resolve("B") { release.await() } }
            val playback = async(start = UNDISPATCHED) { requests.resolve("B") { error("duplicate request") } }
            prefetch.cancelAndJoin()
            release.complete("stream")
            assertEquals("stream", playback.await())
            assertEquals("new", requests.resolve("B") { "new" })
        }
    }

    @Test
    fun lastWaiterCancelsWorkAndAllowsRetry() = runBlocking {
        withTimeout(5000) {
            val started = CompletableDeferred<Unit>()
            val stopped = CompletableDeferred<Unit>()
            val prefetch = async(start = UNDISPATCHED) {
                requests.resolve("A") {
                    try {
                        started.complete(Unit)
                        awaitCancellation()
                    } finally {
                        stopped.complete(Unit)
                    }
                }
            }
            started.await()
            prefetch.cancelAndJoin()
            stopped.await()
            assertEquals("new", requests.resolve("A") { "new" })
        }
    }

    @Test
    fun failureDoesNotPoisonNextRequest() = runBlocking {
        val error = runCatching { requests.resolve("A") { throw IOException() } }.exceptionOrNull()
        assertTrue(error is IOException)
        assertEquals("retry", requests.resolve("A") { "retry" })
    }

    @Test
    fun differentPlaybackContextsDoNotShareARequest() = runBlocking {
        val key = PlaybackRequestKey(
            "id", null, AudioQuality.AUTO, PlayerStreamClient.ANDROID_VR, 1L, false,
            "a", YouTubeLocale("US", "en"), PinnedStreamFormat(251, 100), true, false,
        )
        val variants = listOf(
            key.copy(playlistId = "playlist"), key.copy(quality = AudioQuality.LOW),
            key.copy(client = PlayerStreamClient.IOS), key.copy(networkHandle = 2L),
            key.copy(metered = true), key.copy(authFingerprint = "b"),
            key.copy(locale = YouTubeLocale("HK", "zh")), key.copy(pinnedFormat = PinnedStreamFormat(251, 99)),
            key.copy(allowVisionOs = false), key.copy(preferMp4 = true),
        )
        val shared = SharedResolution<PlaybackRequestKey, String>()
        withTimeout(5000) {
            val release = CompletableDeferred<String>()
            val old = async(start = UNDISPATCHED) { shared.resolve(key) { release.await() } }
            variants.forEach { assertEquals("new", shared.resolve(it) { "new" }) }
            release.complete("old")
            assertEquals("old", old.await())
        }
    }
}
