package re.muwmix.yuma.ui.screens.login

import org.junit.Assert.*
import androidx.datastore.preferences.core.mutablePreferencesOf
import re.muwmix.yuma.constants.InnerTubeCookieKey
import re.muwmix.yuma.constants.LoginPoTokenKey
import re.muwmix.yuma.constants.PoTokenKey
import re.muwmix.yuma.constants.YouTubeAccountIndexKey
import re.muwmix.yuma.utils.clearPlaybackAuthSession
import re.muwmix.yuma.utils.toPlaybackAuthState
import org.junit.Test
import re.muwmix.yuma.utils.decodeSavedAccounts
import re.muwmix.yuma.utils.encodeSavedAccounts

class SavedSessionTest {
    @Test fun manualPreferencesWinAndLogoutClearsSessionFields() {
        val prefs = mutablePreferencesOf(
            InnerTubeCookieKey to "SAPISID=test", YouTubeAccountIndexKey to 2,
            PoTokenKey to "manual", LoginPoTokenKey to "automatic",
        )
        assertEquals("manual", prefs.toPlaybackAuthState().poToken)
        assertEquals(2, prefs.toPlaybackAuthState().accountIndex)
        prefs.clearPlaybackAuthSession()
        assertNull(prefs[LoginPoTokenKey])
        assertNull(prefs[YouTubeAccountIndexKey])
    }

    @Test fun separateSessionsAndChannelsSharingCookies() {
        val old = decodeSavedAccounts(
            """[{"id":"1","name":"name","email":"","channelHandle":"","innerTubeCookie":"same","visitorData":"","dataSyncId":"a","ytmSync":false,"selectedYtmPlaylists":""}]"""
        ).single()
        assertTrue(old.matchesSession("same", 0, "a"))
        assertFalse(old.matchesSession("same", 1, "a"))
        assertFalse(old.matchesSession("same", 0, "b"))
        val second = old.copy(accountIndex = 1)
        assertEquals(second, decodeSavedAccounts(encodeSavedAccounts(listOf(second))).single())
    }
}
