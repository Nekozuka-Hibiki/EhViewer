package com.hippo.ehviewer.download

import android.net.Uri
import com.ehviewer.core.database.model.DownloadInfo
import com.ehviewer.core.files.find
import com.ehviewer.core.files.toOkioPath as uriToOkioPath
import com.ehviewer.core.files.toUri
import com.ehviewer.core.model.GalleryInfo
import com.hippo.ehviewer.Settings
import com.hippo.ehviewer.util.AppConfig
import okio.Path
import okio.Path.Companion.toOkioPath

val downloadLocation: Path
    get() {
        val scheme = Settings.downloadScheme.value ?: return AppConfig.defaultDownloadDir.toOkioPath()
        return Uri.Builder()
            .scheme(scheme)
            .encodedAuthority(Settings.downloadAuthority.value)
            .encodedPath(Settings.downloadPath.value)
            .encodedQuery(Settings.downloadQuery.value)
            .encodedFragment(Settings.downloadFragment.value)
            .build().uriToOkioPath()
    }

suspend fun setDownloadLocation(path: Path?) {
    val uri = path?.toUri()
    Settings.withMutableSnapshot {
        it[Settings.downloadScheme] = uri?.scheme
        it[Settings.downloadAuthority] = uri?.encodedAuthority
        it[Settings.downloadPath] = uri?.encodedPath
        it[Settings.downloadQuery] = uri?.encodedQuery
        it[Settings.downloadFragment] = uri?.encodedFragment
    }
}

val DownloadInfo.downloadDir get() = dirname?.let { downloadLocation / it }
val DownloadInfo.archiveFile get() = downloadDir?.run {
    find("$gid.cbz")?.takeIf { find("$gid.cbz.pending") == null } ?: find("$gid.zip")
}
val GalleryInfo.tempDownloadDir get() = AppConfig.externalTempPersistDir?.let { it / "$gid" }
