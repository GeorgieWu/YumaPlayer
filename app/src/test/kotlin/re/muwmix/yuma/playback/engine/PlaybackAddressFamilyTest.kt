package re.muwmix.yuma.playback.engine

import io.mockk.every
import io.mockk.mockk
import okhttp3.Call
import okhttp3.Dns
import okhttp3.Request
import org.junit.Assert.assertEquals
import org.junit.Test
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.SocketTimeoutException

class PlaybackAddressFamilyTest {
    @Test fun directTimeoutOnlyChangesOrderingOnTheAffectedNetwork() {
        val v6 = InetAddress.getByName("2001:db8::1")
        val v4 = InetAddress.getByName("192.0.2.1")
        var answers = listOf(v6, v4)
        val resolver = object : Dns {
            override fun lookup(hostname: String) = answers
        }
        val policy = PlaybackAddressFamilyFallback()
        val host = "r.googlevideo.com"
        val call = mockk<Call>()
        every { call.request() } returns Request.Builder().url("https://$host/video").build()
        every { call.isCanceled() } returns true
        val listener = policy.connectionListener("wifi") {}
        fun fail(proxy: Proxy) = listener.connectFailed(call, InetSocketAddress(v6, 443), proxy, null, SocketTimeoutException())
        fail(Proxy.NO_PROXY)
        every { call.isCanceled() } returns false
        fail(Proxy(Proxy.Type.HTTP, InetSocketAddress(v4, 8080)))
        assertEquals(answers, policy.dns("wifi", resolver).lookup(host))
        fail(Proxy.NO_PROXY)
        assertEquals(listOf(v4, v6), policy.dns("wifi", resolver).lookup(host))
        assertEquals(answers, policy.dns("cell", resolver).lookup(host))
        assertEquals(answers, policy.dns("wifi", resolver).lookup("badgooglevideo.com"))
        answers = listOf(v6)
        assertEquals(answers, policy.dns("wifi", resolver).lookup(host))
    }
}
