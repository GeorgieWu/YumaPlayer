/*
 * YumaPlayer (2026) | Modified work by MuwMix
 * ArchiveTune (2026) | Original work by © Rukamori
 * GPL-3.0 License | Contributors: see git history
 */

package re.muwmix.yuma.ui.screens.login

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

internal const val DEFAULT_LOGIN_URL = "https://accounts.google.com/ServiceLogin?continue=https%3A%2F%2Fmusic.youtube.com"
internal const val YOUTUBE_LOGIN_FALLBACK = "https://m.youtube.com/"

private val HttpUrl.isYouTube: Boolean
    get() = host == "youtube.com" || host.endsWith(".youtube.com")

private val HttpUrl.isMusicStore: Boolean
    get() = host.trimEnd('.') == "play.google.com" &&
        encodedPath.trimEnd('/') == "/store/apps/details" &&
        "com.google.android.apps.youtube.music" in queryParameterValues("id")

internal fun String?.youTubeOrigin(): String? {
    val url = this?.toHttpUrlOrNull() ?: return null
    return if (url.isHttps && url.port == 443 && url.isYouTube) "https://${url.host}" else null
}

// App-initiated loadUrl calls do not go through shouldOverrideUrlLoading.
internal fun loginWebUrl(value: String?): String? {
    val url = value?.toHttpUrlOrNull() ?: return null
    if (!url.isHttps || url.port != 443 || url.username.isNotEmpty() || url.password.isNotEmpty()) return null
    return url.toString().takeIf { url.isYouTube || url.host == "accounts.google.com" }
}

internal sealed interface LoginNavigation {
    data object Continue : LoginNavigation
    data object Block : LoginNavigation
    data class OpenWebPage(val url: String) : LoginNavigation
}

internal fun loginNavigation(
    target: String,
    current: String?,
    isMainFrame: Boolean,
    hasGesture: Boolean,
    allowStoreFallback: Boolean = false,
    intentUrls: () -> List<String?>,
): LoginNavigation {
    val scheme = target.substringBefore(':').lowercase()
    if (scheme == "http" || scheme == "https") {
        val url = target.toHttpUrlOrNull() ?: return LoginNavigation.Block
        if (!url.isMusicStore) return LoginNavigation.Continue
        // Music can redirect Android browsers to Google Play before the first page commits.
        return if (allowStoreFallback && isMainFrame && !hasGesture && loginWebUrl(current) != YOUTUBE_LOGIN_FALLBACK) {
            LoginNavigation.OpenWebPage(YOUTUBE_LOGIN_FALLBACK)
        } else {
            LoginNavigation.Block
        }
    }
    if (scheme in listOf("javascript", "data", "blob", "about")) return LoginNavigation.Continue

    // Never reload a page on an automatic deep link. Music can issue the same intent again on every load.
    if (scheme != "intent" || !isMainFrame || !hasGesture) return LoginNavigation.Block
    val asHttps = "https:" + target.substringAfter(':').substringBefore('#')
    if (asHttps.toHttpUrlOrNull()?.isMusicStore == true) return LoginNavigation.Block
    val candidates = intentUrls()
    val destination = sequenceOf(candidates.firstOrNull(), asHttps, candidates.getOrNull(1))
        .mapNotNull(::loginWebUrl)
        .firstOrNull()
    return if (destination == null || destination == loginWebUrl(current)) {
        LoginNavigation.Block
    } else {
        LoginNavigation.OpenWebPage(destination)
    }
}
