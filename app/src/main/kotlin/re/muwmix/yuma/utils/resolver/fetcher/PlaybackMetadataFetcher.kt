/*
 * YumaPlayer (2026) | Modified work by MuwMix
 * ArchiveTune (2026) | Original work by © Rukamori
 * GPL-3.0 License | Contributors: see git history
 */

package re.muwmix.yuma.utils.resolver.fetcher

import re.muwmix.yuma.innertube.PlaybackAuthState
import re.muwmix.yuma.innertube.YouTube
import re.muwmix.yuma.innertube.models.YouTubeClient
import re.muwmix.yuma.innertube.models.response.PlayerResponse
import re.muwmix.yuma.utils.getPlaybackPlayerResponseOrThrow
import re.muwmix.yuma.utils.potoken.BotGuardTokenGenerator
import re.muwmix.yuma.utils.resolver.PlaybackClientSelector
import re.muwmix.yuma.utils.resolver.PlaybackStreamUrlDecipher
import timber.log.Timber

internal data class PlaybackMetadataResult(
    val playerResponse: PlayerResponse,
    val expectedDurationMs: Long?,
    val authState: PlaybackAuthState,
    val metadataClient: YouTubeClient,
)

internal object PlaybackMetadataFetcher {
    private const val TAG = "PlaybackMetadataFetcher"

    // The provider already caches by session and video. Never publish a track's
    // temporary credentials to the account shared by playback and prefetch.
    internal suspend fun requestState(
        videoId: String,
        client: YouTubeClient,
        session: PlaybackAuthState,
    ): PlaybackAuthState {
        val visitor = session.visitorData?.takeIf { it.isNotBlank() } ?: return session
        if (!client.useWebPoTokens) return session
        val tokens = try {
            BotGuardTokenGenerator.mintToken(videoId, visitor)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Timber.tag(TAG).w("Playback credentials unavailable (%s)", e.javaClass.simpleName)
            null
        } ?: return session
        return session.copy(
            poTokenGvs = tokens.sessionToken,
            poTokenPlayer = tokens.playerToken,
            webClientPoTokenEnabled = true,
        )
    }

    suspend fun fetchMetadataForPlayback(
        videoId: String,
        playlistId: String?,
        signatureTimestamp: Int?,
        initialAuthState: PlaybackAuthState,
        fetchAttemptId: Long,
    ): PlaybackMetadataResult {
        if (videoId.startsWith("spotify:")) {
            Timber.tag(TAG).w("Refusing to fetch YouTube playback metadata for unresolved Spotify placeholder: %s", videoId)
            throw IllegalArgumentException("Unresolved Spotify placeholder: $videoId")
        }
        val metadataClient = PlaybackClientSelector.resolveMetadataClient(initialAuthState)
        val authState = requestState(videoId, metadataClient, initialAuthState)
        if (re.muwmix.yuma.BuildConfig.DEBUG) {
            re.muwmix.yuma.playback.PlaybackTiming.log(
                "METADATA_CLIENT_SELECTED",
                attemptId = fetchAttemptId,
                mediaId = videoId,
                extra = "client=${PlaybackClientSelector.describeClient(metadataClient)}",
            )
        }

        Timber.tag(TAG).i("Fetching metadata response using client: ${metadataClient.clientName}")

        val metadataStartNanos = if (re.muwmix.yuma.BuildConfig.DEBUG) {
            re.muwmix.yuma.playback.PlaybackTiming.nowNanos()
        } else 0L
        val metadataResult =
            YouTube.player(
                videoId = videoId,
                playlistId = playlistId,
                client = metadataClient,
                signatureTimestamp = signatureTimestamp,
                setLogin = authState.hasPlaybackLoginContext && metadataClient.loginSupported,
                authState = authState,
            )
        if (re.muwmix.yuma.BuildConfig.DEBUG) {
            re.muwmix.yuma.playback.PlaybackTiming.log(
                "METADATA_FETCH_END",
                attemptId = fetchAttemptId,
                mediaId = videoId,
                startNanos = metadataStartNanos,
                extra = "client=${PlaybackClientSelector.describeClient(metadataClient)} ok=${metadataResult.isSuccess}",
            )
        }

        val metadataPlayerResponse = metadataResult.getPlaybackPlayerResponseOrThrow(videoId, authState)
        val expectedDurationMs =
            metadataPlayerResponse.videoDetails
                ?.lengthSeconds
                ?.toLongOrNull()
                ?.takeIf { it > 0 }
                ?.times(1000L)

        return PlaybackMetadataResult(
            playerResponse = metadataPlayerResponse,
            expectedDurationMs = expectedDurationMs,
            authState = authState,
            metadataClient = metadataClient,
        )
    }

    suspend fun fetchMetadataOnly(
        videoId: String,
        playlistId: String? = null,
        authState: PlaybackAuthState = YouTube.currentPlaybackAuthState(),
    ): Result<PlayerResponse> {
        if (videoId.startsWith("spotify:")) {
            Timber.tag(TAG).w("Refusing to fetch YouTube metadata for unresolved Spotify placeholder: %s", videoId)
            return Result.failure(IllegalArgumentException("Unresolved Spotify placeholder: $videoId"))
        }
        Timber.tag(TAG).i("Fetching metadata player response for videoId: $videoId")

        val signatureTimestamp = PlaybackStreamUrlDecipher.getSignatureTimestampOrNull(videoId)
        val currentAuthState = requestState(videoId, PlaybackClientSelector.MAIN_CLIENT, authState)
        return YouTube
            .player(
                videoId = videoId,
                playlistId = playlistId,
                client = PlaybackClientSelector.MAIN_CLIENT,
                signatureTimestamp = signatureTimestamp,
                setLogin = true,
                authState = currentAuthState,
            ).onSuccess { Timber.tag(TAG).d("Successfully fetched metadata") }
            .onFailure { Timber.tag(TAG).e(it, "Failed to fetch metadata") }
    }
}
