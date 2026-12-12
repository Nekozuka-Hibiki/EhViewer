package com.hippo.ehviewer.ktor

import com.ehviewer.core.util.isAtLeastQ
import io.ktor.client.engine.okhttp.OkHttpConfig
import java.net.Proxy
import okhttp3.AsyncDns
import okhttp3.android.AndroidAsyncDns

fun OkHttpConfig.configureClient(enableDirectConnection: Boolean = false) {
    config {
        retryOnConnectionFailure(false)
        if (enableDirectConnection) {
            dns(EhDns())
            proxy(Proxy.NO_PROXY)
            installDirectConnectionTls()
        } else if (isAtLeastQ) {
            dns(AsyncDns.toDns(AndroidAsyncDns.IPv4, AndroidAsyncDns.IPv6))
        }
    }
}
