package com.hippo.ehviewer.download

import arrow.fx.coroutines.parMapNotNull
import com.ehviewer.core.database.model.DownloadArtist
import com.ehviewer.core.database.model.DownloadInfo
import com.ehviewer.core.files.find
import com.hippo.ehviewer.EhDB
import com.hippo.ehviewer.spider.COMIC_INFO_FILE
import com.hippo.ehviewer.spider.SpiderQueen.Companion.SPIDER_INFO_FILENAME
import com.hippo.ehviewer.spider.readComicInfo
import com.hippo.ehviewer.spider.readCompatFromPath
import com.hippo.ehviewer.spider.toSimpleTags
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal suspend fun readDownloadMetadataFromLocal(allInfoList: List<DownloadInfo>, sortMutex: Mutex) {
    val list = sortMutex.withLock {
        allInfoList.mapNotNull {
            val updateGallery = it.pages == 0 || it.simpleTags == null
            val updateArtist = it.artistInfoList.isEmpty()
            if (updateGallery || updateArtist) {
                Triple(it, updateGallery, updateArtist)
            } else {
                null
            }
        }
    }.parMapNotNull(concurrency = 5) { (info, updateGallery, updateArtist) ->
        info.downloadDir?.run {
            val comicInfo = find(COMIC_INFO_FILE)?.let { readComicInfo(it) }
            if (comicInfo != null) {
                val galleryInfo = if (updateGallery) {
                    info.pages = comicInfo.pageCount
                    info.simpleTags = comicInfo.toSimpleTags()
                    info.galleryInfo
                } else {
                    null
                }
                val artistList = if (updateArtist && comicInfo.penciller != null) {
                    info.artistInfoList = DownloadArtist.from(info.gid, comicInfo.penciller)
                    info.gid to info.artistInfoList
                } else {
                    null
                }
                if (galleryInfo != null || artistList != null) {
                    galleryInfo to artistList
                } else {
                    null
                }
            } else if (info.pages == 0) {
                val galleryInfo = find(SPIDER_INFO_FILENAME)?.let {
                    readCompatFromPath(it)?.run {
                        info.pages = pages
                        info.galleryInfo
                    }
                }
                galleryInfo?.let { it to null }
            } else {
                null
            }
        }
    }

    val galleryInfoList = buildList {
        list.forEach { (info, artists) ->
            info?.let {
                add(it)
            }
            artists?.let { (gid, updateList) ->
                EhDB.putDownloadArtist(gid, updateList)
            }
        }
    }
    if (galleryInfoList.isNotEmpty()) EhDB.updateGalleryInfo(galleryInfoList)
}
