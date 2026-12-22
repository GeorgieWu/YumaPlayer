/*
 * YumaPlayer (2026) | Modified work by MuwMix
 * ArchiveTune (2026) | Original work by © Rukamori
 * GPL-3.0 License | Contributors: see git history
 */

package re.muwmix.yuma.ui.screens.login

import android.content.Intent
import android.graphics.Bitmap
import android.webkit.CookieManager
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import re.muwmix.yuma.auth.LoginScreenState
import re.muwmix.yuma.auth.LoginViewModel

private const val EXTRACTION_ATTEMPTS = 10
private const val RETRY_DELAY_MS = 1_000L

// Return the values together so a late callback from a previous page can be discarded.
internal val loginContextScript = """
    (function() {
        if (location.protocol !== 'https:' || !/(^|\.)youtube\.com$/i.test(location.hostname)) return null;
        var cfg = window.ytcfg;
        var fallback = (window.yt && window.yt.config_) || {};
        function read(key) {
            return (cfg && cfg.get && cfg.get(key)) || fallback[key] || null;
        }
        var index = cfg && cfg.get ? cfg.get('SESSION_INDEX') : null;
        if (index == null) index = fallback.SESSION_INDEX;
        var visitor = read('VISITOR_DATA'), sync = read('DATASYNC_ID'), token = read('PO_TOKEN');
        for (var i = 0; i < document.scripts.length && (!visitor || !sync || !token || index == null); i++) {
            var text = document.scripts[i].textContent;
            visitor = visitor || (/["']VISITOR_DATA["']\s*:\s*["']([^"']+)["']/.exec(text) || [])[1];
            sync = sync || (/["'](?:DATASYNC_ID|dataSyncId|datasyncId)["']\s*:\s*["']([^"']+)["']/.exec(text) || [])[1];
            if (index == null) index = (/["']SESSION_INDEX["']\s*:\s*["']?(\d+)/.exec(text) || [])[1];
            token = token || (/["']PO_TOKEN["']\s*:\s*["']([^"']+)["']/.exec(text) || [])[1];
        }
        return {origin: location.origin, visitor: visitor, sync: sync, token: token, index: index == null ? null : String(index)};
    })()
""".trimIndent()

@Serializable
internal data class LoginContext(
    val origin: String,
    val visitor: String? = null,
    val sync: String? = null,
    val token: String? = null,
    val index: String? = null,
)

internal fun completeLoginCookie(origin: String, getCookie: (String) -> String?): String? {
    val cookies = linkedMapOf<String, String>()
    val urls = linkedSetOf(origin, "https://music.youtube.com", "https://www.youtube.com", "https://youtube.com")
    for (url in urls) {
        for (part in getCookie(url)?.split(';').orEmpty()) {
            val name = part.substringBefore('=').trim()
            val value = part.substringAfter('=', "").trim()
            if (name.isNotEmpty() && value.isNotEmpty()) cookies.putIfAbsent(name, value)
        }
    }
    // APISID alone also occurs before the signed-in session is ready.
    if ("LOGIN_INFO" !in cookies ||
        ("SAPISID" !in cookies && "__Secure-3PAPISID" !in cookies && "__Secure-1PAPISID" !in cookies)
    ) return null
    return cookies.entries.joinToString("; ") { (key, value) -> "$key=$value" }
}

internal enum class LoginPageState { Loading, Visible, Failed, TimedOut }

internal class YouTubeLoginWebViewClient(
    private val viewModel: LoginViewModel,
    private val onPageState: (LoginPageState) -> Unit,
) : WebViewClient() {
    private val cookieManager = CookieManager.getInstance()
    private var extraction: Runnable? = null
    private var usedStoreFallback = false

    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
        val target = request.url.toString()
        val action = loginNavigation(
            target,
            view.url,
            request.isForMainFrame,
            request.hasGesture(),
            allowStoreFallback = request.isRedirect && !usedStoreFallback,
        ) {
            val intent = runCatching { Intent.parseUri(target, Intent.URI_INTENT_SCHEME) }.getOrNull()
            listOf(intent?.dataString, intent?.getStringExtra("browser_fallback_url"))
        }
        return when (action) {
            LoginNavigation.Continue -> false
            LoginNavigation.Block -> true
            is LoginNavigation.OpenWebPage -> {
                if (request.isRedirect && action.url == YOUTUBE_LOGIN_FALLBACK) usedStoreFallback = true
                view.loadUrl(action.url)
                true
            }
        }
    }

    override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
        cancelExtraction(view)
        onPageState(LoginPageState.Loading)
    }

    override fun onPageCommitVisible(view: WebView, url: String?) {
        if (url == view.url && url != "about:blank") onPageState(LoginPageState.Visible)
    }

    override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
        if (request.isForMainFrame) onPageState(LoginPageState.Failed)
    }

    override fun onPageFinished(view: WebView, url: String?) = scheduleExtraction(view, url)

    override fun doUpdateVisitedHistory(view: WebView, url: String?, isReload: Boolean) {
        scheduleExtraction(view, url)
    }

    fun cancelExtraction(view: WebView) {
        extraction?.let(view::removeCallbacks)
        extraction = null
    }

    private fun scheduleExtraction(view: WebView, url: String?) {
        cancelExtraction(view)
        val origin = url.youTubeOrigin() ?: return
        var remaining = EXTRACTION_ATTEMPTS
        val task = object : Runnable {
            override fun run() {
                if (extraction !== this || view.url.youTubeOrigin() != origin ||
                    viewModel.screenState.value is LoginScreenState.Success
                ) return
                view.evaluateJavascript(loginContextScript) { result ->
                    if (extraction !== this || view.url.youTubeOrigin() != origin) return@evaluateJavascript
                    val context = runCatching { Json.decodeFromString<LoginContext>(result) }.getOrNull()
                    if (context?.origin == origin && (context.index != null || remaining < EXTRACTION_ATTEMPTS - 1)) {
                        capture(context)
                    }
                }
                if (--remaining > 0) view.postDelayed(this, RETRY_DELAY_MS)
            }
        }
        extraction = task
        view.post(task)
    }

    private fun capture(context: LoginContext) {
        val cookie = completeLoginCookie(context.origin, cookieManager::getCookie) ?: return
        viewModel.onLoginPageCaptured(cookie, context.visitor, context.sync, context.token, context.index?.toIntOrNull())
    }
}
