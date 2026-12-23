/*
 * YumaPlayer (2026) | Original work by MuwMix / GPL-3.0 License
 */

package re.muwmix.yuma.innertube

import io.ktor.client.plugins.ClientRequestException
import kotlinx.coroutines.runBlocking
import re.muwmix.yuma.innertube.models.YouTubeClient
import re.muwmix.yuma.innertube.network.InnerTubeHttp
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class InnerTubeGuestVisitorDataTest {
    private data class CapturedRequest(
        val path: String,
        val visitorHeader: String?,
        val authHeader: String?,
        val cookieHeader: String?,
        val body: String,
    )

    private fun createTestInnerTube(
        visitorResponseValue: String = "Cgt0ZXN0VmlzaXRvcg==",
        rejectPlayer: Boolean = false,
    ): Pair<InnerTube, MutableList<CapturedRequest>> {
        val captured = mutableListOf<CapturedRequest>()
        val interceptor =
            Interceptor { chain ->
                val request = chain.request()
                val path = request.url.encodedPath
                val bodyText =
                    request.body?.let { body ->
                        val buffer = Buffer()
                        body.writeTo(buffer)
                        buffer.readUtf8()
                    }.orEmpty()
                captured +=
                    CapturedRequest(
                        path = path,
                        visitorHeader = request.header("X-Goog-Visitor-Id"),
                        authHeader = request.header("Authorization"),
                        cookieHeader = request.header("cookie"),
                        body = bodyText,
                    )
                val invalidPlayer = rejectPlayer && path.endsWith("/player")
                val payload =
                    if (invalidPlayer) {
                        """{"error":{"status":"INVALID_ARGUMENT"}}"""
                    } else if (path.endsWith("sw.js_data")) {
                        ")]}'\n[[\"wrb.fr\",null,[\"$visitorResponseValue\"]]]"
                    } else {
                        "{}"
                    }
                Response.Builder()
                    .request(request)
                    .protocol(Protocol.HTTP_1_1)
                    .code(if (invalidPlayer) 400 else 200)
                    .message(if (invalidPlayer) "Bad Request" else "OK")
                    .body(payload.toResponseBody("application/json".toMediaType()))
                    .build()
            }
        return InnerTube(InnerTubeHttp(testInterceptor = interceptor)) to captured
    }

    @Test
    fun rejectedAccountPlayerRequestIsNotResentAsGuest() = runBlocking {
        val (innerTube, captured) = createTestInnerTube(rejectPlayer = true)
        val account = PlaybackAuthState(cookie = "SAPISID=test_cookie", dataSyncId = "channel")
        val result = runCatching {
            innerTube.player(YouTubeClient.WEB_REMIX, "song", null, null, authState = account)
        }
        assertTrue(result.exceptionOrNull() is ClientRequestException)
        val request = captured.single { it.path.endsWith("/player") }
        assertTrue(!request.authHeader.isNullOrBlank())
        assertTrue(!request.cookieHeader.isNullOrBlank())
    }

    @Test
    fun guestOnlyPlayerClientNeverReceivesAccountHeaders() = runBlocking {
        val (innerTube, captured) = createTestInnerTube()
        val account = PlaybackAuthState(cookie = "SAPISID=test_cookie", dataSyncId = "channel")
        innerTube.player(YouTubeClient.VISIONOS, "song", null, null, authState = account)
        val request = captured.single { it.path.endsWith("/player") }
        assertNull(request.authHeader)
        assertNull(request.cookieHeader)
        assertTrue("onBehalfOfUser" !in request.body)
    }

    @Test
    fun guestSearch_whenVisitorDataMissing_lazilyTriggersEnsureVisitorData() = runBlocking {
        val (innerTube, captured) = createTestInnerTube("Cgt0ZXN0VmlzaXRvcg==")

        innerTube.search(
            client = YouTubeClient.WEB_REMIX,
            query = "lofi",
            useAccountContext = false,
        )

        assertEquals("Cgt0ZXN0VmlzaXRvcg==", innerTube.visitorData)
        assertTrue(captured.any { it.path.endsWith("sw.js_data") })
        val searchReq = captured.first { it.path.endsWith("search") }
        assertEquals("Cgt0ZXN0VmlzaXRvcg==", searchReq.visitorHeader)
        assertTrue(searchReq.body.contains("\"visitorData\":\"Cgt0ZXN0VmlzaXRvcg==\""))
    }

    @Test
    fun guestBrowse_whenVisitorDataMissing_lazilyTriggersEnsureVisitorData() = runBlocking {
        val (innerTube, captured) = createTestInnerTube("Cgticm93c2VWaXNpdG9y")

        innerTube.browse(
            client = YouTubeClient.WEB_REMIX,
            browseId = "FEmusic_home",
            setLogin = false,
        )

        assertEquals("Cgticm93c2VWaXNpdG9y", innerTube.visitorData)
        assertTrue(captured.any { it.path.endsWith("sw.js_data") })
        val browseReq = captured.first { it.path.endsWith("browse") }
        assertEquals("Cgticm93c2VWaXNpdG9y", browseReq.visitorHeader)
        assertTrue(browseReq.body.contains("\"visitorData\":\"Cgticm93c2VWaXNpdG9y\""))
    }

    @Test
    fun search_withUseAccountContextFalse_preservesVisitorData() = runBlocking {
        val (innerTube, captured) = createTestInnerTube()
        innerTube.cookie = "SAPISID=test_cookie"
        innerTube.dataSyncId = "sync_123"
        innerTube.visitorData = "CgtwcmVzZXJ2ZWQ="
        innerTube.useLoginForBrowse = true

        innerTube.search(
            client = YouTubeClient.WEB_REMIX,
            query = "ambient",
            useAccountContext = false,
        )

        assertTrue(captured.none { it.path.endsWith("sw.js_data") })
        val searchReq = captured.single { it.path.endsWith("search") }
        assertEquals("CgtwcmVzZXJ2ZWQ=", searchReq.visitorHeader)
        assertTrue(searchReq.body.contains("\"visitorData\":\"CgtwcmVzZXJ2ZWQ=\""))
        assertNull(searchReq.authHeader)
        assertNull(searchReq.cookieHeader)
    }
}
