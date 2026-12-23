/*
 * YumaPlayer (2026) | Modified work by MuwMix
 * ArchiveTune (2026) | Original work by © Rukamori
 * GPL-3.0 License | Contributors: see git history
 */

package re.muwmix.yuma.utils

import androidx.media3.common.PlaybackException
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CancellationException
import re.muwmix.yuma.innertube.PlaybackAuthState
import re.muwmix.yuma.innertube.models.response.PlayerResponse
import re.muwmix.yuma.ui.player.PlaybackErrorKind
import re.muwmix.yuma.ui.player.PlaybackRecoveryAction
import re.muwmix.yuma.ui.player.findCause
import re.muwmix.yuma.ui.player.toPlaybackErrorInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class PlaybackErrorMapperTest {

    @Test
    fun explicitVerificationStopsBothPlayerResponsePathsAndOffersConfirmation() {
        for (reason in listOf(
            "请登录，以便我们确认你不是聊天机器人",
            "請登入，以便確認你不是機器人",
            "Sign in to confirm you're not a bot",
        )) {
            assertTrue(PlaybackErrorMapper.isLoginRecoveryError("UNPLAYABLE", reason))
            assertTrue(PlaybackErrorMapper.isBotDetectionError(reason))
            val response = mockk<PlayerResponse> {
                every { playabilityStatus } returns PlayerResponse.PlayabilityStatus("UNPLAYABLE", reason)
            }
            val result = Result.success(response)
            val auth = PlaybackAuthState.EMPTY
            val metadata = runCatching { result.getPlaybackPlayerResponseOrThrow("track", auth) }
            val fallback = runCatching { result.getPlaybackPlayerResponseOrNull("track", auth) }
            for (failure in listOf(metadata.exceptionOrNull(), fallback.exceptionOrNull())) {
                assertTrue(failure is LoginRequiredForPlaybackException)
                val info = TestPlaybackException("Source error", IOException(failure), PlaybackException.ERROR_CODE_IO_UNSPECIFIED)
                    .toPlaybackErrorInfo()
                assertEquals(PlaybackErrorKind.ConfirmationRequired, info.kind)
                assertEquals("https://music.youtube.com/watch?v=track", info.loginRecoveryUrl)
            }
        }
    }

    @Test
    fun ordinaryUnavailabilityDoesNotAskForLogin() {
        val status = PlayerResponse.PlayabilityStatus("UNPLAYABLE", "该视频在你所在的国家或地区无法播放")
        PlaybackErrorMapper.checkPlaybackConfirmation("track", status)
        assertFalse(PlaybackErrorMapper.isLoginRecoveryError(status.status, status.reason))
        assertFalse(PlaybackErrorMapper.isBotDetectionError("机器人大战"))
    }

    @Test
    fun loginRequired_returnsTrueRegardlessOfReason() {
        assertTrue(PlaybackErrorMapper.isLoginRecoveryError("LOGIN_REQUIRED", null))
        assertTrue(PlaybackErrorMapper.isLoginRecoveryError("LOGIN_REQUIRED", ""))
        assertTrue(PlaybackErrorMapper.isLoginRecoveryError("LOGIN_REQUIRED", "This video is private"))
        assertTrue(PlaybackErrorMapper.isLoginRecoveryError("LOGIN_REQUIRED", "Sign in to confirm your age"))
    }

    @Test
    fun contentCheckRequired_requiresExtraContext() {
        assertFalse(PlaybackErrorMapper.isLoginRecoveryError("CONTENT_CHECK_REQUIRED", null))
        assertFalse(PlaybackErrorMapper.isLoginRecoveryError("CONTENT_CHECK_REQUIRED", ""))
        assertFalse(PlaybackErrorMapper.isLoginRecoveryError("CONTENT_CHECK_REQUIRED", "Content check failed"))

        assertTrue(PlaybackErrorMapper.isLoginRecoveryError("CONTENT_CHECK_REQUIRED", "Sign in to confirm your age"))
        assertTrue(PlaybackErrorMapper.isLoginRecoveryError("CONTENT_CHECK_REQUIRED", "Sign in to confirm you are not a bot and confirm your age"))
    }

    @Test
    fun ageCheckRequired_returnsTrueForAgeRestrictions() {
        assertTrue(PlaybackErrorMapper.isLoginRecoveryError("AGE_CHECK_REQUIRED", null))
        assertTrue(PlaybackErrorMapper.isLoginRecoveryError("AGE_CHECK_REQUIRED", "Sign in to confirm your age"))
        assertTrue(PlaybackErrorMapper.isLoginRecoveryError("AGE_VERIFICATION_REQUIRED", "Age restricted"))
    }

    @Test
    fun unplayable_returnsFalseUnlessExplicitLoginReason() {
        assertFalse(PlaybackErrorMapper.isLoginRecoveryError("UNPLAYABLE", null))
        assertFalse(PlaybackErrorMapper.isLoginRecoveryError("UNPLAYABLE", "This video is unavailable"))
        assertFalse(PlaybackErrorMapper.isLoginRecoveryError("UNPLAYABLE", "Video unavailable in your country"))

        assertTrue(PlaybackErrorMapper.isLoginRecoveryError("UNPLAYABLE", "Sign in to confirm your age"))
    }

    @Test
    fun botReason_identifiesBotDetection() {
        assertTrue(PlaybackErrorMapper.isBotDetectionError("Sign in to confirm you're not a bot"))
        assertTrue(PlaybackErrorMapper.isBotDetectionError("Unusual traffic from your computer network"))
        assertTrue(PlaybackErrorMapper.isBotDetectionError("automated queries"))
        assertFalse(PlaybackErrorMapper.isBotDetectionError("Sign in to confirm your age"))
    }

    @Test
    fun nestedLoginRequiredForPlaybackException_unwrapsCorrectly() {
        val rootCause = YTPlayerUtils.LoginRequiredForPlaybackException(
            videoId = "7JGDWKJfgxQ",
            targetUrl = "https://music.youtube.com/watch?v=7JGDWKJfgxQ",
            reason = "Sign in to confirm your age",
        )
        val intermediateIoException = IOException("ResolvingDataSource failed to open stream", rootCause)
        val outer = IOException("ExoPlayer source error", intermediateIoException)

        val unwrapped = outer.findCause<YTPlayerUtils.LoginRequiredForPlaybackException>()
        assertNotNull(unwrapped)
        assertSame(rootCause, unwrapped)
    }

    @Test
    fun nestedInvalidPlaybackLoginContextException_unwrapsCorrectly() {
        val rootCause = YTPlayerUtils.InvalidPlaybackLoginContextException(
            videoId = "testVideo",
            targetUrl = "https://music.youtube.com",
            cause = IllegalStateException("Playback credentials expired"),
        )
        val intermediateIoException = IOException("Data source open error", rootCause)
        val outer = IOException("ExoPlayer remote error", intermediateIoException)

        val unwrapped = outer.findCause<YTPlayerUtils.InvalidPlaybackLoginContextException>()
        assertNotNull(unwrapped)
        assertSame(rootCause, unwrapped)
    }

    @Test
    fun cancellationException_propagatesWithoutMappingToLoginOrFallback() {
        val cancellation = CancellationException("Prefetch job cancelled")
        assertFalse(PlaybackErrorMapper.isLoginRecoveryError("CANCELLED", cancellation.message))
        assertFalse(PlaybackErrorMapper.isBotDetectionError(cancellation.message.orEmpty()))

        val result = Result.failure<PlayerResponse>(cancellation)
        val fallback = runCatching { result.getPlaybackPlayerResponseOrNull("song", PlaybackAuthState.EMPTY) }
        assertSame(cancellation, fallback.exceptionOrNull())
    }

    @Test
    fun loginRequiredWithoutUrl_fallsBackToRefreshLoginAction() {
        val rootCause = YTPlayerUtils.LoginRequiredForPlaybackException(
            videoId = "restrictedId",
            targetUrl = "",
            reason = "Sign in to confirm your age",
        )
        val playbackEx = TestPlaybackException(
            "Source error",
            IOException(rootCause),
            PlaybackException.ERROR_CODE_IO_UNSPECIFIED,
        )

        val errorInfo = playbackEx.toPlaybackErrorInfo()
        assertEquals(PlaybackErrorKind.ConfirmationRequired, errorInfo.kind)
        assertEquals(null, errorInfo.loginRecoveryUrl)
        assertEquals(PlaybackRecoveryAction.RefreshLogin, errorInfo.recoveryAction)
    }

    @Test
    fun plainNetworkError_hasNoAuthRecoveryAction() {
        val playbackEx = TestPlaybackException(
            "Network connection failed",
            null,
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
        )

        val errorInfo = playbackEx.toPlaybackErrorInfo()
        assertEquals(PlaybackErrorKind.NoInternet, errorInfo.kind)
        assertEquals(null, errorInfo.recoveryAction)
        assertEquals(null, errorInfo.loginRecoveryUrl)
    }

    private class TestPlaybackException(
        message: String?,
        cause: Throwable?,
        errorCode: Int,
    ) : PlaybackException(message, cause, errorCode, io.mockk.mockk(relaxed = true), 0L)
}
