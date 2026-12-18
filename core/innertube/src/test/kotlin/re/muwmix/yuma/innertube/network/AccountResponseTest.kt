package re.muwmix.yuma.innertube.network

import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class AccountResponseTest {
    @Test fun lateAuthRepairCannotReplaceAnotherSessionWithTheSameCookie() {
        val original = AuthSessionStore.authState
        val first = PlaybackAuthState(cookie = "SAPISID=test", accountIndex = 0, dataSyncId = "channel")
        val second = first.copy(accountIndex = 1)
        try {
            AuthSessionStore.authState = second
            assertFalse(AuthSessionStore.applyRepair(first, first.copy(visitorData = "late")))
            assertEquals(second, AuthSessionStore.authState)
            assertTrue(AuthSessionStore.applyRepair(second, second.copy(visitorData = "now")))
            assertEquals("now", AuthSessionStore.authState.visitorData)
        } finally {
            AuthSessionStore.authState = original
        }
    }

    @Test fun sessionIndexRequiresSignedInPage() {
        assertEquals(0, signedInAccountIndex("""{"LOGGED_IN":true,"SESSION_INDEX":0}"""))
        assertEquals(2, signedInAccountIndex("""{"LOGGED_IN": true,"SESSION_INDEX":"2"}"""))
        assertNull(signedInAccountIndex("""{"LOGGED_IN":false,"SESSION_INDEX":1}"""))
    }

    @Test fun readsBothChannelShapesAndPrefersSelectedUsableAccount() {
        val response = Json.parseToJsonElement("""[
            {"accountItemRenderer":{"dataSyncId":"first"}},
            {"accountItem":{"isDisabled":true,"isSelected":true,"datasyncId":"disabled"}},
            {"accountItem":{"hasChannel":false,"isSelected":true,"datasyncId":"missing"}},
            {"accountItem":{"isSelected":true,"serviceEndpoint":{"datasyncIdToken":"selected"}}}
        ]""")
        assertEquals(4, response.accountItems().count())
        assertEquals("selected", response.findAccountDataSyncId())
    }

    @Test fun handlesBothContextSpellingsBeforeFallingBackToChannelList() {
        for (key in listOf("datasyncId", "dataSyncId")) {
            val json = """{"responseContext":{"mainAppWebResponseContext":{"$key":"primary"}},"accountItem":{"dataSyncId":"secondary"}}"""
            assertEquals("primary", Json.parseToJsonElement(json).findAccountDataSyncId())
        }
    }

    @Test fun sessionIndexSeparatesCacheKeysAndIsRemovedForGuests() {
        val first = PlaybackAuthState(cookie = "SAPISID=test", accountIndex = 0)
        assertNotEquals(first.fingerprint, first.copy(accountIndex = 1).fingerprint)
        assertNull(first.copy(cookie = null).normalized().accountIndex)
        assertNull(first.copy(accountIndex = -1).normalized().accountIndex)
    }
}
