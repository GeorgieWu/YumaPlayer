package re.muwmix.yuma.ui.screens.login

import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class YouTubeLoginNavigationTest {
    private val store = "play.google.com/store/apps/details?id=com.google.android.apps.youtube.music&pcampaignid=web_auto_redirect"
    private val music = "https://music.youtube.com/"

    private fun automatic(target: String) =
        loginNavigation(target, music, isMainFrame = true, hasGesture = false) { error("Do not parse automatic intents") }

    @Test
    fun loginStillReturnsToMusicFirst() {
        val landing = DEFAULT_LOGIN_URL.toHttpUrl().queryParameter("continue")
        assertEquals(music, loginWebUrl(landing))
        assertEquals("https://m.youtube.com", YOUTUBE_LOGIN_FALLBACK.youTubeOrigin())
    }

    @Test
    fun recoversOnceFromMainFrameStoreRedirectEvenBeforeFirstPageCommit() {
        fun redirect(current: String?, main: Boolean = true, gesture: Boolean = false, allowed: Boolean = true) =
            loginNavigation("https://$store", current, main, gesture, allowStoreFallback = allowed) { error("store") }

        for (current in listOf(null, "about:blank", DEFAULT_LOGIN_URL, music)) {
            assertEquals(LoginNavigation.OpenWebPage(YOUTUBE_LOGIN_FALLBACK), redirect(current))
        }
        assertEquals(LoginNavigation.Block, redirect(YOUTUBE_LOGIN_FALLBACK))
        assertEquals(LoginNavigation.Block, redirect(music, main = false))
        assertEquals(LoginNavigation.Block, redirect(music, gesture = true))
        assertEquals(LoginNavigation.Block, redirect(music, allowed = false))
    }

    @Test
    fun blocksMusicStoreAndAutomaticRedirects() {
        for (url in listOf("intent://$store#Intent;scheme=https;end", "https://$store", "market://details?id=music",
            "vnd.youtube.music://music.youtube.com/", "intent://music.youtube.com/")) {
            assertEquals(LoginNavigation.Block, automatic(url))
        }
        assertEquals(LoginNavigation.Block, loginNavigation("intent://$store", music, true, true) { error("store") })
    }

    @Test
    fun leavesGoogleAndYouTubeWebNavigationAlone() {
        for (url in listOf(DEFAULT_LOGIN_URL, music, "https://accounts.google.com/challenge",
            "https://play.google.com/store/apps/details?id=another.app")) {
            assertEquals(LoginNavigation.Continue, automatic(url))
        }
    }

    @Test
    fun onlyUserInitiatedMainFrameIntentsCanUseWebFallbacks() {
        val intent = "intent://app/watch#Intent;scheme=app;end"
        val next = music + "watch?v=123"
        assertEquals(LoginNavigation.Block, loginNavigation(intent, music, false, true) { error("subframe") })
        assertEquals(LoginNavigation.OpenWebPage(next), loginNavigation(intent, music, true, true) { listOf(null, next) })
        for (url in listOf(music, "https://$store", "https://youtube.com.example.org/", "javascript:alert(1)")) {
            assertEquals(LoginNavigation.Block, loginNavigation(intent, music, true, true) { listOf(null, url) })
        }
        assertEquals(LoginNavigation.Block, loginNavigation("intent://music.youtube.com/", music, true, true) { emptyList() })
    }

    @Test
    fun validatesAppInitiatedUrlsAndRequiresRealYouTubeOriginForExtraction() {
        assertEquals(DEFAULT_LOGIN_URL, loginWebUrl(DEFAULT_LOGIN_URL))
        assertNull(DEFAULT_LOGIN_URL.youTubeOrigin())
        val recovery = music + "watch?v=abc"
        assertEquals(recovery, loginWebUrl(recovery))
        assertEquals("https://music.youtube.com", recovery.youTubeOrigin())
        for (url in listOf("intent://$store", "https://$store", "https://youtube.com.evil.example",
            "https://notyoutube.com", "https://youtube.com@evil.example", "http://youtube.com", "https://youtube.com:8443")) {
            assertNull(loginWebUrl(url))
            assertNull(url.youTubeOrigin())
        }
    }

    @Test
    fun waitsForCompleteCookiesAndKeepsNonEmptyValuesFromCurrentHost() {
        for (partial in listOf(null, "VISITOR=x", "SAPISID=x", "LOGIN_INFO=y", "LOGIN_INFO=; SAPISID=x", "LOGIN_INFO=y; APISID=x")) {
            assertNull(completeLoginCookie("https://www.youtube.com") { partial })
        }
        val cookie = completeLoginCookie("https://www.youtube.com") {
            if (it == "https://www.youtube.com") "SAPISID=first==; LOGIN_INFO=; invalid"
            else "SAPISID=second; LOGIN_INFO=ready"
        }
        assertEquals("SAPISID=first==; LOGIN_INFO=ready", cookie)
        assertEquals("LOGIN_INFO=x; __Secure-3PAPISID=y", completeLoginCookie(music) { "LOGIN_INFO=x; __Secure-3PAPISID=y" })
    }
}
