package com.hippo.ehviewer.ui

import com.hippo.ehviewer.client.parser.Torrent

fun Torrent.toCompactMagnetLink(): String {
    val hash = url.dropLast(8).takeLast(40)
    return "magnet:?xt=urn:btih:$hash"
}
