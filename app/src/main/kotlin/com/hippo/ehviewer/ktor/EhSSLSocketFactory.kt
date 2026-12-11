package com.hippo.ehviewer.ktor

import java.net.InetAddress
import java.net.Socket
import java.security.KeyStore
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager
import okhttp3.OkHttpClient

private const val EXCEPTIONAL_DOMAIN = "hath.network"

private val defaultSSLSocketFactory: SSLSocketFactory =
    SSLContext.getInstance("TLS").apply {
        init(null, null, null)
    }.socketFactory

internal object EhSSLSocketFactory : SSLSocketFactory() {
    override fun getDefaultCipherSuites(): Array<String> = defaultSSLSocketFactory.defaultCipherSuites

    override fun getSupportedCipherSuites(): Array<String> = defaultSSLSocketFactory.supportedCipherSuites

    override fun createSocket(socket: Socket, host: String, port: Int, autoClose: Boolean): Socket =
        defaultSSLSocketFactory.createSocket(socket, resolveHost(socket, host), port, autoClose) as SSLSocket

    override fun createSocket(host: String, port: Int): Socket = defaultSSLSocketFactory.createSocket(host, port)

    override fun createSocket(host: String, port: Int, localHost: InetAddress, localPort: Int): Socket =
        defaultSSLSocketFactory.createSocket(host, port, localHost, localPort)

    override fun createSocket(host: InetAddress, port: Int): Socket = defaultSSLSocketFactory.createSocket(host, port)

    override fun createSocket(address: InetAddress, port: Int, localAddress: InetAddress, localPort: Int): Socket =
        defaultSSLSocketFactory.createSocket(address, port, localAddress, localPort)

    private fun resolveHost(socket: Socket, host: String): String =
        socket.inetAddress.hostAddress.takeIf {
            host in domainFrontingDomains || EXCEPTIONAL_DOMAIN in host
        } ?: host
}

internal fun OkHttpClient.Builder.installDirectConnectionTls() {
    val trustManagerFactory = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply {
        init(null as KeyStore?)
    }
    val trustManager = trustManagerFactory.trustManagers.filterIsInstance<X509TrustManager>().firstOrNull()
        ?: error("No X509 trust manager available")
    sslSocketFactory(EhSSLSocketFactory, trustManager)
}
