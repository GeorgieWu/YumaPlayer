package moe.rukamori.archivetune.innertube

import kotlinx.serialization.json.Json
import moe.rukamori.archivetune.innertube.network.findAccountDataSyncId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AccountDataSyncIdParserTest {
    @Test
    fun readsYouTubeLowercaseResponseKey() {
        assertEquals("test-primary", response("\"datasyncId\":\"test-primary||\"").findAccountDataSyncId())
    }

    @Test
    fun preservesCamelCaseCompatibilityAndSecondaryChannelContext() {
        assertEquals("test-channel||test-user", response("\"dataSyncId\":\"test-channel||test-user\"").findAccountDataSyncId())
    }

    @Test
    fun canonicalKeyTakesPriorityOverLegacyAlias() {
        assertEquals("test-primary", response("\"datasyncId\":\"test-primary||\",\"dataSyncId\":\"legacy\"").findAccountDataSyncId())
    }

    @Test
    fun unusableCanonicalValueDoesNotHideUsableAlias() {
        assertEquals("test-alias", response("\"datasyncId\":\"||\",\"dataSyncId\":\"test-alias%7C%7C\"").findAccountDataSyncId())
    }

    @Test
    fun missingOrInvalidContextDoesNotInventAnId() {
        listOf("{}", "[]", "null", "{\"responseContext\":{\"mainAppWebResponseContext\":[]}}")
            .forEach { assertNull(Json.parseToJsonElement(it).findAccountDataSyncId()) }
        assertNull(response("\"datasyncId\":null").findAccountDataSyncId())
        assertNull(response("\"datasyncId\":\"null\"").findAccountDataSyncId())
    }

    @Test
    fun missingContextFallsBackToTheSelectedUsableChannel() {
        val payload = Json.parseToJsonElement(
            """{"items":[
                {"accountItemRenderer":{"dataSyncId":"disabled","isSelected":true,"isDisabled":true}},
                {"accountItemRenderer":{"dataSyncId":"other"}},
                {"accountItemRenderer":{"dataSyncId":"selected%7C%7Cowner","isSelected":true}}
            ]}""",
        )
        assertEquals("selected||owner", payload.findAccountDataSyncId())
    }

    private fun response(fields: String) =
        Json.parseToJsonElement("""{"responseContext":{"mainAppWebResponseContext":{$fields}}}""")
}
