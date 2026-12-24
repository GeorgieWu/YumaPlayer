/*
 * YumaPlayer (2026) | Modified work by MuwMix
 * ArchiveTune (2026) | Original work by © Rukamori
 * GPL-3.0 License | Contributors: see git history
 */

package re.muwmix.yuma.utils.resolver

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import re.muwmix.yuma.constants.PlayerStreamClient
import re.muwmix.yuma.innertube.PlaybackAuthState
import re.muwmix.yuma.innertube.YouTube
import re.muwmix.yuma.innertube.models.YouTubeClient.Companion.WEB_REMIX
import re.muwmix.yuma.utils.BotDetectionPlaybackException
import re.muwmix.yuma.utils.InvalidPlaybackLoginContextException
import re.muwmix.yuma.utils.StreamUrlCache
import re.muwmix.yuma.utils.reportException
import timber.log.Timber

object PlaybackAuthCoordinator {
    private const val logTag = "PlaybackAuthCoordinator"
    private val loginContextLock = Mutex()

    /** A saved account can be visible before its channel is ready for playback. */
    internal suspend fun playbackAuthState(videoId: String): PlaybackAuthState {
        val initial = YouTube.currentPlaybackAuthState()
        if (!initial.hasLoginCookie || initial.hasPlaybackLoginContext) return initial
        return refreshPlaybackChannel(videoId, initial)
    }

    internal suspend fun refreshPlaybackChannel(
        videoId: String,
        expected: PlaybackAuthState,
    ): PlaybackAuthState =
        loginContextLock.withLock {
            val current = YouTube.currentPlaybackAuthState()
            if (current.cookie != expected.cookie || current.accountIndex != expected.accountIndex) {
                throw CancellationException("Account changed while waiting for playback")
            }
            // A concurrent playback or prefetch may have already restored the channel.
            if (current.dataSyncId != expected.dataSyncId) {
                if (current.hasPlaybackLoginContext) return@withLock current
                throw CancellationException("Channel cleared while waiting for playback")
            }
            val restored = try {
                val dataSyncId = YouTube.accountDataSyncId(current).getOrThrow()
                current.copy(dataSyncId = dataSyncId).normalized().also {
                    check(it.hasPlaybackLoginContext) { "Missing playback channel" }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (failure: IllegalStateException) {
                throw InvalidPlaybackLoginContextException(
                    videoId, "https://music.youtube.com/watch?v=$videoId", failure,
                )
            }
            if (restored == current) return@withLock current
            if (!YouTube.applyPlaybackAuthRepair(current, restored)) {
                throw CancellationException("Account changed while resolving playback")
            }
            restored
        }

    suspend fun recoverFromBadStreamPlayerResponse(videoId: String) {
        val authState = YouTube.currentPlaybackAuthState()
        val refreshedAuthState =
            ensureVisitorDataReady(
                videoId = videoId,
                authState = authState,
                forceRefresh = true,
                reason = "all stream clients failed",
            )
        if (refreshedAuthState.fingerprint != authState.fingerprint) {
            if (!YouTube.applyPlaybackAuthRepair(authState, refreshedAuthState)) return
        }
        StreamUrlCache.clearPlaybackAuthCaches()
    }

    internal suspend fun ensureVisitorDataReady(
        videoId: String,
        authState: PlaybackAuthState,
        forceRefresh: Boolean = false,
        reason: String,
    ): PlaybackAuthState {
        if (!forceRefresh) {
            authState.visitorData
                ?.takeIf { it.isNotBlank() }
                ?.let { return authState }
        }

        val action = if (forceRefresh) "Refreshing" else "Fetching"
        Timber.tag(logTag).i("%s visitorData for %s (%s)", action, videoId, reason)

        val refreshedVisitorData =
            YouTube
                .visitorData()
                .onFailure {
                    Timber.tag(logTag).e(it, "Failed to refresh visitorData for $videoId")
                    reportException(it)
                }.getOrNull()
                ?.takeIf { it.isNotBlank() }

        if (refreshedVisitorData != null) {
            val refreshed = authState.copy(visitorData = refreshedVisitorData).normalized()
            // Forced repairs publish all their changes atomically at the call site.
            if (forceRefresh || YouTube.applyPlaybackAuthRepair(authState, refreshed)) return refreshed
            val current = YouTube.currentPlaybackAuthState()
            if (!current.visitorData.isNullOrBlank() && current.copy(visitorData = authState.visitorData) == authState) {
                return current
            }
            throw CancellationException("Session changed while preparing playback")
        }

        return authState
    }

    internal suspend fun repairAuthStateAfterBotDetection(
        videoId: String,
        authState: PlaybackAuthState,
        reason: String,
    ): PlaybackAuthState {
        var repairedAuthState = authState

        if (authState.hasLoginCookie) {
            val activeChannel =
                YouTube
                    .accountChannels()
                    .onFailure {
                        Timber.tag(logTag).w(it, "Failed to refresh playback account channel for $videoId")
                        reportException(it)
                    }.getOrNull()
                    ?.let { channels ->
                        channels.firstOrNull { it.isSelected } ?: channels.firstOrNull()
                    }

            val refreshedDataSyncId = activeChannel?.dataSyncId?.takeIf { it.isNotBlank() }
            if (refreshedDataSyncId != null && refreshedDataSyncId != repairedAuthState.dataSyncId) {
                Timber.tag(logTag).i("Refreshed playback dataSyncId for %s after bot detection", videoId)
                repairedAuthState = repairedAuthState.copy(dataSyncId = refreshedDataSyncId).normalized()
            }
        }

        if (
            repairedAuthState.visitorData.isNullOrBlank() ||
            !hasCompleteWebPlaybackPoToken(repairedAuthState)
        ) {
            repairedAuthState =
                ensureVisitorDataReady(
                    videoId = videoId,
                    authState = repairedAuthState,
                    forceRefresh = true,
                    reason = reason,
                )
        }

        if (repairedAuthState.fingerprint != authState.fingerprint) {
            if (!YouTube.applyPlaybackAuthRepair(authState, repairedAuthState)) return YouTube.currentPlaybackAuthState()
            StreamUrlCache.clearPlaybackAuthCaches()
        }

        return repairedAuthState
    }

    fun shouldPreferWebRemixForLoggedInPlayback(
        preferredStreamClient: PlayerStreamClient,
        isLoggedIn: Boolean,
        webClientPoTokenEnabled: Boolean,
        hasPlayerPoToken: Boolean,
        hasGvsPoToken: Boolean,
    ): Boolean =
        preferredStreamClient == PlayerStreamClient.ANDROID_VR &&
            isLoggedIn &&
            webClientPoTokenEnabled &&
            hasPlayerPoToken &&
            hasGvsPoToken

    internal fun hasCompleteWebPlaybackPoToken(authState: PlaybackAuthState): Boolean =
        authState.webClientPoTokenEnabled &&
            !authState.resolvePlayerPoToken(WEB_REMIX).isNullOrBlank() &&
            !authState.resolveGvsPoToken(WEB_REMIX).isNullOrBlank()

    fun shouldSkipCipheredWebPlaybackCandidate(
        webClientPoTokenEnabled: Boolean,
        isWebClient: Boolean,
        isCiphered: Boolean,
        hasGvsPoToken: Boolean,
    ): Boolean =
        webClientPoTokenEnabled &&
            isWebClient &&
            isCiphered &&
            !hasGvsPoToken

    internal suspend fun refreshIpRotationForBotDetection(
        videoId: String,
        failure: BotDetectionPlaybackException?,
    ): Boolean {
        if (failure == null) return false
        if (YouTube.ipRotationActiveCount.value <= 0) return false

        return runCatching {
            Timber.tag(logTag).w(
                failure,
                "Refreshing IP rotation after YouTube bot detection blocked playback for %s",
                videoId,
            )
            YouTube.refreshIpRotation()
            StreamUrlCache.clearPlaybackAuthCaches()
        }.onFailure {
            Timber.tag(logTag).w(it, "Failed to refresh IP rotation after bot detection for %s", videoId)
            reportException(it)
        }.isSuccess
    }
}
