/*
 * YumaPlayer (2026) | Modified work by MuwMix
 * ArchiveTune (2026) | Original work by © Rukamori
 * GPL-3.0 License | Contributors: see git history
 */

package re.muwmix.yuma.utils

import re.muwmix.yuma.constants.PlayerStreamClient
import re.muwmix.yuma.innertube.YouTube
import re.muwmix.yuma.innertube.models.YouTubeClient
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import timber.log.Timber
import java.util.concurrent.ConcurrentHashMap

object StreamUrlCache {
    private const val logTag = "StreamUrlCache"
    const val FAILED_CLIENT_BACKOFF_MS = 10 * 60 * 1000L
    const val DEFAULT_STREAM_EXPIRE_SECONDS = 300
    const val STREAM_URL_EXPIRY_SAFETY_MS = 60_000L

    data class CachedStreamUrl(
        val url: String,
        val itag: Int,
        val expiresAtMs: Long,
        val authFingerprint: String,
        val contentLength: Long? = null,
        val networkHandle: Long? = null,
    ) {
        fun matchesFormat(expectedItag: Int, expectedLength: Long?, position: Long = 0): Boolean {
            if (itag != expectedItag) return false
            val knownLength = expectedLength?.takeIf { it > 0 }
            if (contentLength != null && knownLength != null && contentLength != knownLength) return false
            val length = contentLength ?: knownLength
            return length == null || position < length
        }

        fun isValidFor(
            authFingerprint: String,
            nowMs: Long = System.currentTimeMillis(),
            minimumRemainingMs: Long = STREAM_URL_EXPIRY_SAFETY_MS,
        ): Boolean = this.authFingerprint == authFingerprint && expiresAtMs > nowMs + minimumRemainingMs

        fun toAuthScopedCacheValue(): AuthScopedCacheValue =
            AuthScopedCacheValue(
                url = url,
                expiresAtMs = expiresAtMs,
                authFingerprint = authFingerprint,
            )
    }

    private val streamUrlCache = ConcurrentHashMap<String, CachedStreamUrl>()
    private val failedStreamClientsUntil = ConcurrentHashMap<String, Long>()

    @Volatile
    var lastSuccessfulClientKey: String? = null

    fun extractExpireTimestampMsFromUrl(url: String): Long? {
        val expireTimestamp =
            url
                .toHttpUrlOrNull()
                ?.queryParameter("expire")
                ?.toLongOrNull()
                ?: return null
        return expireTimestamp * 1000L
    }

    fun extractExpireSecondsFromUrl(url: String): Int? {
        val expiresAtMs = extractExpireTimestampMsFromUrl(url) ?: return null
        val remaining = (expiresAtMs - System.currentTimeMillis()) / 1000L
        return remaining.toInt().takeIf { it > 0 }
    }

    fun resolveExpireSeconds(
        apiExpire: Int?,
        streamUrl: String?,
    ): Int {
        apiExpire?.let { return it }
        streamUrl?.let { url ->
            extractExpireSecondsFromUrl(url)?.let { fromUrl ->
                Timber.tag(logTag).w("Using expire time extracted from stream URL: ${fromUrl}s")
                return fromUrl
            }
        }
        Timber.tag(logTag).w("No expire time available from API or URL, using default: ${DEFAULT_STREAM_EXPIRE_SECONDS}s")
        return DEFAULT_STREAM_EXPIRE_SECONDS
    }

    fun getCachedStreamUrl(mediaId: String): CachedStreamUrl? {
        val res = streamUrlCache[mediaId]
        Timber.tag("StreamUrlCache").d("RAW_GET [$mediaId] -> ${if (res != null) "FOUND" else "NULL"}")
        return res
    }

    fun getValidCachedStreamUrl(
        mediaId: String,
        authFingerprint: String,
        nowMs: Long = System.currentTimeMillis(),
        minimumRemainingMs: Long = STREAM_URL_EXPIRY_SAFETY_MS,
        networkHandle: Long? = null,
    ): CachedStreamUrl? {
        val entry = streamUrlCache[mediaId]
        if (entry == null) {
            Timber.tag("StreamUrlCache").d("GET_VALID [$mediaId] -> NULL (no entry)")
            return null
        }
        val fpMatch = entry.authFingerprint == authFingerprint
        val timeOk = entry.expiresAtMs > nowMs + minimumRemainingMs
        Timber.tag(logTag).d("GET_VALID [%s] sessionMatch=%b remainingMs=%d", mediaId, fpMatch, entry.expiresAtMs - nowMs)
        return entry.takeIf { fpMatch && timeOk && it.networkHandle == networkHandle }
    }

    fun putCachedStreamUrl(
        mediaId: String,
        url: String,
        itag: Int,
        expiresInSeconds: Int,
        authFingerprint: String,
        contentLength: Long? = null,
        networkHandle: Long? = null,
    ) {
        val calculatedExpiryMs = System.currentTimeMillis() + (expiresInSeconds * 1000L)
        val urlExpiryMs = extractExpireTimestampMsFromUrl(url)
        val cappedExpiryMs = if (urlExpiryMs != null) {
            minOf(urlExpiryMs, calculatedExpiryMs)
        } else {
            calculatedExpiryMs
        }

        streamUrlCache.compute(mediaId) { _, existing ->
            if (authFingerprint != YouTube.currentPlaybackAuthState().fingerprint) return@compute existing
            val safeExpiresAtMs = if (
                existing != null && existing.url == url &&
                existing.networkHandle == networkHandle && existing.authFingerprint == authFingerprint
            ) {
                minOf(existing.expiresAtMs, cappedExpiryMs)
            } else {
                cappedExpiryMs
            }
            Timber.tag(logTag).d("PUT [%s] itag=%d expiryMs=%d", mediaId, itag, safeExpiresAtMs)
            CachedStreamUrl(
                url = url,
                contentLength = contentLength?.takeIf { it > 0 },
                itag = itag,
                expiresAtMs = safeExpiresAtMs,
                networkHandle = networkHandle,
                authFingerprint = authFingerprint,
            )
        }
    }

    fun clearPlaybackAuthCaches() {
        streamUrlCache.clear()
        failedStreamClientsUntil.clear()
        lastSuccessfulClientKey = null
    }

    fun clearStreamUrls() {
        streamUrlCache.clear()
    }

    // The pending HTTP request can finish after a newer address has already been published.
    internal fun removeFailedUrl(
        videoId: String,
        failedUrl: String,
        fingerprint: String,
        networkHandle: Long? = null,
    ): CachedStreamUrl? {
        val entry = streamUrlCache[videoId] ?: return null
        if (entry.url != failedUrl || entry.authFingerprint != fingerprint || entry.networkHandle != networkHandle) return null
        return entry.takeIf { streamUrlCache.remove(videoId, entry) }
    }

    fun invalidateCachedStreamUrls(videoId: String) {
        Timber.tag("StreamUrlCache").d("INVALIDATE [$videoId]")
        streamUrlCache.remove(videoId)
    }

    fun isExpiredOrNearExpiredStreamUrl(
        url: String,
        nowMs: Long = System.currentTimeMillis(),
    ): Boolean {
        val expiresAtMs = extractExpireTimestampMsFromUrl(url) ?: return false
        return expiresAtMs <= nowMs + STREAM_URL_EXPIRY_SAFETY_MS
    }

    fun markStreamClientFailed(
        videoId: String,
        clientKey: String?,
        httpStatusCode: Int?,
        authFingerprint: String = YouTube.currentPlaybackAuthState().fingerprint,
    ) {
        if (httpStatusCode !in setOf(403, 404, 410, 416)) return
        val normalizedClientKey = normalizeStreamClientKey(clientKey)
        if (normalizedClientKey.isEmpty()) return
        failedStreamClientsUntil[buildFailedClientKey(videoId, normalizedClientKey, authFingerprint)] =
            System.currentTimeMillis() + FAILED_CLIENT_BACKOFF_MS
    }

    fun markPreferredClientFailed(
        videoId: String,
        client: PlayerStreamClient,
        httpStatusCode: Int?,
        authFingerprint: String = YouTube.currentPlaybackAuthState().fingerprint,
    ) {
        markStreamClientFailed(videoId, client.name, httpStatusCode, authFingerprint)
    }

    fun isStreamClientTemporarilyBlocked(
        videoId: String,
        clientKey: String?,
        authFingerprint: String,
    ): Boolean {
        val normalizedClientKey = normalizeStreamClientKey(clientKey)
        if (normalizedClientKey.isEmpty()) return false
        val key = buildFailedClientKey(videoId, normalizedClientKey, authFingerprint)
        val until = failedStreamClientsUntil[key] ?: return false
        if (until <= System.currentTimeMillis()) {
            failedStreamClientsUntil.remove(key)
            return false
        }
        return true
    }

    private fun normalizeStreamClientKey(clientKey: String?): String = StreamClientUtils.normalizeClientKey(clientKey)

    fun buildFailedClientKey(
        videoId: String,
        clientKey: String,
        authFingerprint: String,
    ): String = "$authFingerprint:$videoId:${normalizeStreamClientKey(clientKey)}"
}
