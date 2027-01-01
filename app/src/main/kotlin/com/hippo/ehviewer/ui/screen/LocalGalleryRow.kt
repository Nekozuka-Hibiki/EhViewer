package com.hippo.ehviewer.ui.screen

import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderZip
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.Badge
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuGroup
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.DropdownMenuPopup
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.ColorPainter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import coil3.compose.AsyncImage
import com.ehviewer.core.i18n.R
import com.ehviewer.core.ui.component.ElevatedCard
import com.hippo.ehviewer.local.LocalFolder
import com.hippo.ehviewer.local.LocalGallery
import com.hippo.ehviewer.local.LocalLibrary

// Override the global ImageLoader error drawable so missing covers leave the
// underlying folder/archive placeholder icon clean instead of drawing image_failed.
private val TransparentErrorPainter = ColorPainter(Color.Transparent)

@Composable
fun LocalCover(item: LocalGallery, modifier: Modifier = Modifier) {
    val cover = remember(item.id, item.coverKey) { LocalLibrary.coverFile(item.id) }
    Box(
        modifier = modifier.background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(8.dp)),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = Icons.Default.FolderZip,
            contentDescription = null,
            modifier = Modifier.size(32.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (item.coverKey.isNotEmpty()) {
            AsyncImage(
                model = cover.toUri(),
                contentDescription = null,
                error = TransparentErrorPainter,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize().clip(RoundedCornerShape(8.dp)),
            )
        }
    }
}

@Composable
private fun LocalFolderCover(folder: LocalFolder, modifier: Modifier = Modifier) {
    val coverItem = folder.coverItem
    Box(
        modifier = modifier.background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(8.dp)),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = Icons.Default.Folder,
            contentDescription = null,
            modifier = Modifier.size(32.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (coverItem != null && coverItem.coverKey.isNotEmpty()) {
            val cover = remember(coverItem.id, coverItem.coverKey) { LocalLibrary.coverFile(coverItem.id) }
            AsyncImage(
                model = cover.toUri(),
                contentDescription = null,
                error = TransparentErrorPainter,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize().clip(RoundedCornerShape(8.dp)),
            )
        }
    }
}

@Composable
internal fun LocalFolderRow(
    folder: LocalFolder,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val summary = if (folder.folderCount > 0) {
        stringResource(R.string.local_folder_summary, folder.folderCount, folder.galleryCount)
    } else {
        stringResource(R.string.local_folder_count, folder.galleryCount)
    }
    Card(modifier = modifier.fillMaxWidth(), onClick = onClick) {
        Row(
            modifier = Modifier.padding(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            LocalFolderCover(folder, Modifier.size(width = 64.dp, height = 92.dp))
            Column(
                modifier = Modifier.weight(1f).padding(start = 12.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = folder.name,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Icon(
                        imageVector = Icons.Default.Folder,
                        contentDescription = null,
                        modifier = Modifier.size(14.dp),
                        tint = MaterialTheme.colorScheme.primary,
                    )
                    Text(
                        text = summary,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
internal fun LocalFolderGridItem(
    folder: LocalFolder,
    onClick: () -> Unit,
) {
    ElevatedCard(onClick = onClick, onLongClick = {}) {
        Column {
            Box {
                LocalFolderCover(folder, Modifier.fillMaxWidth().aspectRatio(0.67f))
                Badge(modifier = Modifier.align(Alignment.TopEnd).padding(4.dp)) {
                    Text(
                        text = stringResource(R.string.local_folder_count, folder.galleryCount),
                        style = MaterialTheme.typography.labelSmall,
                    )
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Icon(
                    imageVector = Icons.Default.Folder,
                    contentDescription = null,
                    modifier = Modifier.size(14.dp),
                    tint = MaterialTheme.colorScheme.primary,
                )
                Text(
                    text = folder.name,
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
internal fun LocalGalleryRow(
    item: LocalGallery,
    modifier: Modifier = Modifier,
    matching: Boolean,
    selectMode: Boolean,
    pathLabel: String? = null,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onMatch: () -> Unit,
    onDelete: () -> Unit,
    onSelectAction: () -> Unit,
) {
    var rowMenu by remember { mutableStateOf(false) }
    val typeLabel = stringResource(
        if (item.isDirectory) R.string.local_type_folder else R.string.local_type_archive,
    )
    val progressLabel = when {
        item.pages <= 0 -> ""
        item.progressPage > 0 -> stringResource(R.string.local_progress, item.progressPage + 1, item.pages)
        else -> stringResource(R.string.local_pages, item.pages)
    }
    Card(modifier = modifier.fillMaxWidth().combinedClickable(onClick = onClick, onLongClick = onLongClick)) {
        Row(
            modifier = Modifier.padding(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            LocalCover(item, Modifier.size(width = 64.dp, height = 92.dp))
            Column(
                modifier = Modifier.weight(1f).padding(start = 12.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = item.title,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                val authors = item.authors.joinToString(", ")
                if (authors.isNotBlank()) {
                    Text(
                        text = authors,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (!pathLabel.isNullOrBlank()) {
                    Text(
                        text = pathLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = typeLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    if (progressLabel.isNotBlank()) {
                        Text(
                            text = progressLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (matching) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(12.dp),
                            strokeWidth = 1.5.dp,
                        )
                    }
                }
            }
            if (!selectMode) {
                Box {
                    IconButton(onClick = { rowMenu = true }, shapes = IconButtonDefaults.shapes()) {
                        Icon(Icons.Default.MoreVert, contentDescription = stringResource(R.string.action_more))
                    }
                    DropdownMenuPopup(expanded = rowMenu, onDismissRequest = { rowMenu = false }) {
                        DropdownMenuGroup(shapes = MenuDefaults.groupShape(index = 0, count = 1)) {
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        stringResource(
                                            if (item.gid > 0 && item.token.isNotBlank()) R.string.local_rematch_online else R.string.local_match_online,
                                        ),
                                    )
                                },
                                onClick = {
                                    rowMenu = false
                                    onMatch()
                                },
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(id = R.string.local_select_action)) },
                                onClick = {
                                    rowMenu = false
                                    onSelectAction()
                                },
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(id = R.string.local_delete_action)) },
                                onClick = {
                                    rowMenu = false
                                    onDelete()
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun LocalGalleryGridItem(
    item: LocalGallery,
    matching: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    ElevatedCard(
        onClick = onClick,
        onLongClick = onLongClick,
        interactionSource = remember { MutableInteractionSource() },
    ) {
        Box {
            LocalCover(item, Modifier.fillMaxWidth().aspectRatio(0.67f))
            if (item.pages > 0) {
                val label = if (item.progressPage > 0) "${item.progressPage + 1}/${item.pages}" else "${item.pages}"
                Badge(modifier = Modifier.align(Alignment.TopEnd).padding(4.dp)) {
                    Text(text = label, style = MaterialTheme.typography.labelSmall)
                }
            }
            if (matching) {
                CircularProgressIndicator(
                    modifier = Modifier.align(Alignment.TopStart).padding(6.dp).size(16.dp),
                    strokeWidth = 2.dp,
                )
            }
        }
    }
}
