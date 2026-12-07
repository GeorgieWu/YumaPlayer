/*
 * YumaPlayer (2026) | Modified work by MuwMix
 * ArchiveTune (2026) | Original work by © Rukamori
 * GPL-3.0 License | Contributors: see git history
 */

package moe.rukamori.archivetune.innertube.network

import moe.rukamori.archivetune.innertube.models.YouTubeClient
import moe.rukamori.archivetune.innertube.utils.hasYouTubeLoginCookie
import moe.rukamori.archivetune.innertube.utils.sha1
import java.util.Locale

data class PlaybackAuthState(
    val cookie: String? = null,
    val visitorData: String? = null,
    val dataSyncId: String? = null,
    val poToken: String? = null,
    val poTokenGvs: String? = null,
    val poTokenPlayer: String? = null,
    val webClientPoTokenEnabled: Boolean = false,
    private val generatedVideoPoTokens: GeneratedVideoPoTokens? = null,
) {
    data class GeneratedVideoPoTokens internal constructor(
        internal val session: Triple<String?, String?, String?>,
        internal val tokens: Map<String, String>,
    )

    private val sessionKey get() = Triple(cookie, visitorData, dataSyncId)
    private val currentVideoPoTokens
        get() = generatedVideoPoTokens?.takeIf { it.session == sessionKey }?.tokens.orEmpty()

    fun isSameSession(other: PlaybackAuthState): Boolean = sessionKey == other.sessionKey

    val hasLoginCookie: Boolean
        get() = hasYouTubeLoginCookie(cookie)

    val hasPlaybackLoginContext: Boolean
        get() = hasLoginCookie && !dataSyncId.isNullOrBlank()

    val delegatedSessionId: String?
        get() = dataSyncId
            ?.takeIf { it.contains("||") }
            ?.substringBefore("||")
            ?.trim()
            ?.takeIf { it.isNotEmpty() }

    val sessionId: String?
        get() = if (hasPlaybackLoginContext) dataSyncId else visitorData

    val fingerprint: String
        get() =
            sha1(
                listOf(
                    cookie.orEmpty(),
                    visitorData.orEmpty(),
                    dataSyncId.orEmpty(),
                    poToken.orEmpty(),
                    poTokenGvs.orEmpty(),
                    poTokenPlayer.orEmpty(),
                    webClientPoTokenEnabled.toString(),
                ).plus(currentVideoPoTokens.toSortedMap().flatMap { (id, token) -> listOf(id, token) })
                    .joinToString(separator = "\u0000"),
            )

    /** Session and manual configuration identity, independent of generated video tokens. */
    val streamCacheFingerprint: String
        get() =
            sha1(
                listOf(
                    cookie.orEmpty(),
                    visitorData.orEmpty(),
                    dataSyncId.orEmpty(),
                    poToken.orEmpty(),
                    poTokenGvs.orEmpty(),
                    poTokenPlayer.orEmpty(),
                    webClientPoTokenEnabled.toString(),
                ).joinToString(separator = "\u0000"),
            )

    fun normalized(): PlaybackAuthState =
        copy(
            cookie = cookie.normalizeAuthValue(),
            visitorData = visitorData.normalizeAuthValue(),
            dataSyncId = dataSyncId.normalizeDataSyncId(),
            poToken = poToken.normalizeAuthValue(),
            poTokenGvs = poTokenGvs.normalizeAuthValue(),
            poTokenPlayer = poTokenPlayer.normalizeAuthValue(),
        ).let { normalized ->
            if (generatedVideoPoTokens == null || generatedVideoPoTokens.session == normalized.sessionKey) normalized
            else normalized.copy(generatedVideoPoTokens = null)
        }

    fun withVideoPoToken(videoId: String, token: String): PlaybackAuthState {
        val normalizedToken = token.normalizeAuthValue() ?: return this
        val tokens = currentVideoPoTokens.toMutableMap()
        tokens.remove(videoId)
        tokens[videoId] = normalizedToken
        if (tokens.size > MAX_VIDEO_PO_TOKENS) tokens.remove(tokens.keys.first())
        return copy(generatedVideoPoTokens = GeneratedVideoPoTokens(sessionKey, tokens))
    }

    fun withoutVideoPoTokens(videoId: String): PlaybackAuthState {
        if (videoId !in currentVideoPoTokens) return this
        val remaining = currentVideoPoTokens - videoId
        return copy(generatedVideoPoTokens = remaining.takeIf { it.isNotEmpty() }?.let { GeneratedVideoPoTokens(sessionKey, it) })
    }

    private fun generatedPoToken(videoId: String?): String? = videoId?.let { currentVideoPoTokens[it] }

    fun isWebPoTokenEnabledFor(videoId: String?): Boolean = webClientPoTokenEnabled || generatedPoToken(videoId) != null

    fun resolvePlayerPoToken(
        client: YouTubeClient,
        explicitPoToken: String? = null,
        videoId: String? = null,
    ): String? {
        val explicit = explicitPoToken.normalizeAuthValue()
        if (explicit != null) return explicit
        if (!needsServiceIntegrity(client)) return null
        return generatedPoToken(videoId) ?: if (webClientPoTokenEnabled) poTokenPlayer ?: poToken else null
    }

    fun resolveGvsPoToken(client: YouTubeClient? = null, videoId: String? = null): String? {
        if (client != null && !needsServiceIntegrity(client)) return null
        return generatedPoToken(videoId) ?: if (webClientPoTokenEnabled) poTokenGvs ?: poToken else null
    }

    companion object {
        private const val MAX_VIDEO_PO_TOKENS = 8
        val EMPTY = PlaybackAuthState()

        fun needsServiceIntegrity(client: YouTubeClient): Boolean {
            val name = client.clientName.uppercase(Locale.US)
            return name == "WEB" ||
                name == "WEB_REMIX" ||
                name == "WEB_CREATOR" ||
                name == "MWEB" ||
                name == "WEB_EMBEDDED_PLAYER" ||
                name == "TVHTML5" ||
                name == "TVHTML5_SIMPLY_EMBEDDED_PLAYER" ||
                name == "TVHTML5_SIMPLY"
        }
    }
}

private fun String?.normalizeAuthValue(): String? {
    val trimmed = this?.trim()
    return trimmed?.takeIf { it.isNotEmpty() && !it.equals("null", ignoreCase = true) }
}

private fun String?.normalizeDataSyncId(): String? {
    val normalized = this.normalizeAuthValue()?.decodePercentEscapes()?.trim() ?: return null
    if (normalized.isBlank() || normalized == "||") return null
    return if (normalized.endsWith("||")) {
        normalized.substringBefore("||").trim().takeIf(String::isNotBlank)
    } else {
        normalized
    }
}

private fun String.decodePercentEscapes(): String {
    if (!contains('%')) return this

    val builder = StringBuilder(length)
    var index = 0
    while (index < length) {
        val char = this[index]
        if (char == '%' && index + 2 < length) {
            val high = Character.digit(this[index + 1], 16)
            val low = Character.digit(this[index + 2], 16)
            if (high >= 0 && low >= 0) {
                builder.append(((high shl 4) + low).toChar())
                index += 3
                continue
            }
        }
        builder.append(char)
        index += 1
    }
    return builder.toString()
}
