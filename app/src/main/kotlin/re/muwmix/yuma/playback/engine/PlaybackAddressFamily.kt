/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */

package re.muwmix.yuma.playback.engine

import re.muwmix.yuma.innertube.YouTube
import okhttp3.OkHttpClient
import okhttp3.Call
import okhttp3.Dns
import okhttp3.EventListener
import okhttp3.Protocol
import java.io.IOException
import java.net.ConnectException
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NoRouteToHostException
import java.net.Proxy
import java.net.SocketTimeoutException
import java.util.concurrent.atomic.AtomicReference

private val playbackAddressFamilyFallback = PlaybackAddressFamilyFallback()

internal fun OkHttpClient.Builder.mediaNetwork(network: () -> Long?): OkHttpClient.Builder {
    val proxy = YouTube.streamOkHttpProxy
    proxy(proxy)
    if (proxy.type() != Proxy.Type.DIRECT) return this
    dns(object : Dns {
        override fun lookup(hostname: String): List<InetAddress> {
            val id = network() ?: return YouTube.dns.lookup(hostname)
            return playbackAddressFamilyFallback.dns(id.toString(), YouTube.dns).lookup(hostname)
        }
    })
    return eventListenerFactory {
        val id = network()
        if (id == null) EventListener.NONE
        else playbackAddressFamilyFallback.connectionListener(id.toString()) {}
    }
}

internal class PlaybackAddressFamilyFallback {
    private val ipv4NetworkIdentity = AtomicReference<String?>(null)

    fun dns(
        networkIdentity: String,
        delegate: Dns,
    ): Dns = if (networkIdentity == ipv4NetworkIdentity.get()) Ipv4PreferredDns(delegate) else delegate

    fun connectionListener(
        networkIdentity: String,
        onFallback: () -> Unit,
    ): EventListener =
        object : EventListener() {
            override fun connectFailed(
                call: Call,
                inetSocketAddress: InetSocketAddress,
                proxy: Proxy,
                protocol: Protocol?,
                ioe: IOException,
            ) {
                if (proxy.type() != Proxy.Type.DIRECT ||
                    inetSocketAddress.address !is Inet6Address ||
                    !ioe.isUnreachableConnect() ||
                    call.isCanceled() ||
                    !call.request().url.host.isGoogleVideoHost()
                ) {
                    return
                }
                if (ipv4NetworkIdentity.getAndSet(networkIdentity) != networkIdentity) onFallback()
            }
        }
}

private data class Ipv4PreferredDns(
    private val delegate: Dns,
) : Dns {
    override fun lookup(hostname: String): List<InetAddress> {
        val addresses = delegate.lookup(hostname)
        return if (hostname.isGoogleVideoHost()) addresses.sortedBy { it !is Inet4Address } else addresses
    }
}

private fun IOException.isUnreachableConnect(): Boolean =
    this is SocketTimeoutException || this is ConnectException || this is NoRouteToHostException

internal fun String.isGoogleVideoHost(): Boolean = this == "googlevideo.com" || endsWith(".googlevideo.com")
