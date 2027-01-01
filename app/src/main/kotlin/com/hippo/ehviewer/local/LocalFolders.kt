package com.hippo.ehviewer.local

/**
 * A virtual folder derived from the relative paths of the indexed galleries.
 * Folders are never stored in the index: the tree is rebuilt from [LocalGallery.relPath]
 * on demand, so moves or renames on disk only need a refresh.
 */
data class LocalFolder(
    val path: String,
    val name: String,
    val galleryCount: Int,
    val folderCount: Int,
    val coverItem: LocalGallery?,
)

data class LocalFolderContent(
    val folders: List<LocalFolder> = emptyList(),
    val items: List<LocalGallery> = emptyList(),
)

/**
 * Lists the direct child folders and galleries of [dir] ("" is the library root).
 * Galleries are [LocalGallery] entries whose relative path is directly inside [dir];
 * every other entry belongs to a child folder whose counts include its whole subtree.
 */
fun localFolderContent(all: List<LocalGallery>, dir: String): LocalFolderContent {
    val prefix = if (dir.isEmpty()) "" else "$dir/"
    val folders = LinkedHashMap<String, FolderAccumulator>()
    val items = ArrayList<LocalGallery>()
    for (item in all) {
        val rel = item.relPath
        if (prefix.isNotEmpty() && !rel.startsWith(prefix)) continue
        val rest = rel.removePrefix(prefix)
        if (rest.isEmpty()) continue
        val parts = rest.split('/')
        if (parts.size == 1) {
            items += item
            continue
        }
        var parentPath = dir
        for (index in 0 until parts.size - 1) {
            val name = parts[index]
            val childPath = if (parentPath.isEmpty()) name else "$parentPath/$name"
            val parent = folders.getOrPut(parentPath) { FolderAccumulator(parentPath) }
            parent.childFolders += name
            val child = folders.getOrPut(childPath) { FolderAccumulator(childPath) }
            child.consider(item)
            parentPath = childPath
        }
    }
    val directFolders = folders.values
        .filter { it.path != dir && parentPathOf(it.path) == dir }
        .map { LocalFolder(it.path, it.name, it.count, it.childFolders.size, it.cover ?: it.first) }
    return LocalFolderContent(directFolders, items)
}

/** True when [dir] still exists in the indexed paths (the root always exists). */
fun localFolderExists(all: List<LocalGallery>, dir: String): Boolean {
    if (dir.isEmpty()) return true
    val prefix = "$dir/"
    return all.any { it.relPath.startsWith(prefix) }
}

private fun parentPathOf(path: String): String = path.substringBeforeLast('/', "")

private class FolderAccumulator(val path: String) {
    val name: String = path.substringAfterLast('/')
    val childFolders = HashSet<String>()
    var count = 0
    var first: LocalGallery? = null
    var cover: LocalGallery? = null

    fun consider(item: LocalGallery) {
        count++
        if (first == null || naturalCompare(item.relPath, first!!.relPath) < 0) first = item
        if (item.coverKey.isNotEmpty() && (cover == null || naturalCompare(item.relPath, cover!!.relPath) < 0)) {
            cover = item
        }
    }
}
