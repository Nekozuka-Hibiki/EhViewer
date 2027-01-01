/*
 * Domain-fronting TLS socket factory.
 *
 * For hosts in [frontingDomains], the TLS handshake is given the concrete
 * peer IP as the SNI/peer host instead of the original hostname, bypassing
 * SNI-based blocking. The certificate is still validated against the
 * original hostname because OkHttp builds InetAddress via
 * InetAddress.getByAddress(host, bytes), which keeps the hostname bound to
 * the address. This is the mechanism used by UjuiUjuMandan and SXJ.
 */
package com.hippo.ehviewer.client

import com.ehviewer.core.util.logcat
import java.net.InetAddress
import java.net.Socket
import java.security.KeyStore
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager
import okhttp3.OkHttpClient

private val defaultSslSocketFactory: SSLSocketFactory = SSLContext.getInstance("TLS").apply {
    init(null, null, null)
}.socketFactory

object EhSSLSocketFactory : SSLSocketFactory() {
    override fun getDefaultCipherSuites(): Array<String> = defaultSslSocketFactory.defaultCipherSuites
    override fun getSupportedCipherSuites(): Array<String> = defaultSslSocketFactory.supportedCipherSuites

    override fun createSocket(s: Socket, host: String, port: Int, autoClose: Boolean): Socket {
        // A VPN terminates the tunnel on its own; rewriting SNI to the peer IP
        // would make the origin see a handshake that does not match the host
        // (SXJ disables SNI rewriting under VPN for the same reason).
        val peerHost = if (host.isFronted() && !VpnDetector.shouldFallback()) {
            s.inetAddress?.hostAddress ?: host
        } else {
            host
        }
        logcat("EhTls") { "createSocket host=$host peer=${s.inetAddress?.hostAddress} sni=$peerHost fronted=${host.isFronted()} vpn=${VpnDetector.shouldFallback()}" }
        return defaultSslSocketFactory.createSocket(s, peerHost, port, autoClose)
    }

    override fun createSocket(host: String, port: Int): Socket = defaultSslSocketFactory.createSocket(host, port)
    override fun createSocket(host: String, port: Int, localHost: InetAddress, localPort: Int): Socket =
        defaultSslSocketFactory.createSocket(host, port, localHost, localPort)
    override fun createSocket(host: InetAddress, port: Int): Socket = defaultSslSocketFactory.createSocket(host, port)
    override fun createSocket(address: InetAddress, port: Int, localAddress: InetAddress, localPort: Int): Socket =
        defaultSslSocketFactory.createSocket(address, port, localAddress, localPort)
}

/** Install the fronting SSL factory while keeping the platform trust managers. */
fun OkHttpClient.Builder.installFrontingSsl() = apply {
    val factory = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
        ?: error("Default TrustManagerFactory unavailable")
    factory.init(null as KeyStore?)
    val trustManager = factory.trustManagers?.filterIsInstance<X509TrustManager>()?.firstOrNull()
        ?: error("No X509TrustManager available")
    sslSocketFactory(EhSSLSocketFactory, trustManager)
}
