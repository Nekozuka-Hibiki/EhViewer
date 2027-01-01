package com.hippo.ehviewer.ui.screen

import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.CircularWavyProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.ehviewer.core.i18n.R
import com.ehviewer.core.util.logcat
import com.hippo.ehviewer.local.LocalGallery
import com.hippo.ehviewer.local.LocalLibrary
import com.hippo.ehviewer.ui.Screen
import com.hippo.ehviewer.ui.destinations.GalleryDetailScreenDestination
import com.hippo.ehviewer.ui.destinations.ReaderScreenDestination
import com.hippo.ehviewer.ui.main.NavigationIcon
import com.hippo.ehviewer.ui.reader.ReaderScreenArgs
import com.ramcosta.composedestinations.annotation.Destination
import com.ramcosta.composedestinations.annotation.RootGraph
import com.ramcosta.composedestinations.navigation.DestinationsNavigator
import com.ehviewer.core.util.launch
import moe.tarsin.coroutines.runSuspendCatching
import moe.tarsin.navigate
import moe.tarsin.launchSnackbar

@Destination<RootGraph>
@Composable
fun AnimatedVisibilityScope.LocalDetailScreen(id: String, navigator: DestinationsNavigator) = Screen(navigator) {
    val items by LocalLibrary.items.collectAsState()
    val matchingIds by LocalLibrary.matchingIds.collectAsState()
    var matchDialogItem by remember { mutableStateOf<LocalGallery?>(null) }
    var loaded by remember { mutableStateOf(false) }
    val deleteFailed = stringResource(id = R.string.local_delete_failed)
    LaunchedEffect(id) {
        LocalLibrary.ensureLoaded()
        loaded = true
    }
    val item = items.firstOrNull { it.id == id }


    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(text = stringResource(id = R.string.local_detail)) },
                navigationIcon = { NavigationIcon() },
                actions = {
                    if (item != null) {
                        IconButton(
                            onClick = {
                                launch {
                                    val choice = confirmDeleteLocal(item)
                                    if (choice != 0) {
                                        runSuspendCatching { LocalLibrary.remove(item, choice == 1) }
                                            .onSuccess { navigator.popBackStack() }
                                            .onFailure {
                                                logcat(it)
                                                launchSnackbar(deleteFailed)
                                            }
                                    }
                                }
                            },
                            shapes = IconButtonDefaults.shapes(),
                        ) {
                            Icon(Icons.Default.Delete, contentDescription = stringResource(R.string.delete))
                        }
                    }
                },
            )
        },
    ) { paddingValues ->
        when {
            !loaded -> Box(
                modifier = Modifier.padding(paddingValues).fillMaxSize(),
                contentAlignment = Alignment.Center,
            ) {
                CircularWavyProgressIndicator()
            }
            item == null -> Box(
                modifier = Modifier.padding(paddingValues).fillMaxSize().padding(32.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = stringResource(id = R.string.local_missing),
                    style = MaterialTheme.typography.bodyLarge,
                )
            }
            else -> LocalDetailContent(
                item = item,
                navigator = navigator,
                modifier = Modifier.padding(paddingValues),
                matching = item.id in matchingIds,
                onMatchClick = { matchDialogItem = item },
            )
        }
    }
    matchDialogItem?.let { target ->
        LocalMatchDialog(item = target, onDismiss = { matchDialogItem = null })
    }
}

@Composable
private fun LocalDetailContent(
    item: LocalGallery,
    navigator: DestinationsNavigator,
    modifier: Modifier = Modifier,
    matching: Boolean,
    onMatchClick: () -> Unit,
) {
    val rootPath = remember(item.id, item.relPath) { LocalLibrary.rootPath() }
    val fullPath = remember(rootPath, item.relPath) { rootPath?.let { it / item.relPath }?.toString() }
    val typeLabel = stringResource(
        if (item.isDirectory) R.string.local_type_folder else R.string.local_type_archive,
    )
    val pagesLabel = when {
        item.pages <= 0 -> null
        item.progressPage > 0 -> stringResource(R.string.local_progress, item.progressPage + 1, item.pages)
        else -> stringResource(R.string.local_pages, item.pages)
    }
    val hasOnline = item.gid > 0 && item.token.isNotBlank()

    Column(
        modifier = modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        LocalCover(
            item = item,
            modifier = Modifier.align(Alignment.CenterHorizontally).size(width = 180.dp, height = 250.dp),
        )
        Text(
            text = item.title,
            style = MaterialTheme.typography.headlineSmall,
            modifier = Modifier.fillMaxWidth(),
        )
        item.alternateTitle?.takeIf { it.isNotBlank() }?.let { title ->
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        if (item.authors.isNotEmpty()) {
            DetailField(
                label = stringResource(id = R.string.local_authors),
                value = item.authors.joinToString(", "),
            )
        }
        if (item.tags.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = stringResource(id = R.string.local_tags),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    item.tags.forEach { tag ->
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant,
                        ) {
                            Text(
                                text = tag,
                                style = MaterialTheme.typography.labelMedium,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            )
                        }
                    }
                }
            }
        }
        DetailField(label = stringResource(id = R.string.local_type), value = typeLabel)
        pagesLabel?.let { DetailField(label = stringResource(id = R.string.local_reading_progress), value = it) }
        item.language?.takeIf { it.isNotBlank() }?.let {
            DetailField(label = stringResource(id = R.string.local_language), value = it)
        }
        item.rating?.takeIf { it.isNotBlank() }?.let {
            DetailField(label = stringResource(id = R.string.local_rating), value = it)
        }
        DetailField(label = stringResource(id = R.string.local_path), value = item.relPath)
        Spacer(modifier = Modifier.height(4.dp))
        Button(
            onClick = {
                if (fullPath != null) {
                    navigator.navigate(
                        ReaderScreenDestination(
                            ReaderScreenArgs.Local(
                                path = fullPath,
                                title = item.title,
                                isDirectory = item.isDirectory,
                                startPage = item.progressPage,
                                id = item.id,
                            ),
                        ),
                    ) { launchSingleTop = true }
                }
            },
            enabled = fullPath != null,
            shapes = ButtonDefaults.shapes(),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(
                text = stringResource(
                    if (item.progressPage > 0) R.string.local_continue else R.string.local_start,
                ),
            )
        }
        if (hasOnline) {
            OutlinedButton(
                onClick = {
                    navigator.navigate(GalleryDetailScreenDestination(TokenArgs(item.gid, item.token)))
                },
                shapes = ButtonDefaults.shapes(),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(stringResource(id = R.string.local_read_online))
            }
        }
        OutlinedButton(
            onClick = onMatchClick,
            enabled = !matching,
            shapes = ButtonDefaults.shapes(),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(
                stringResource(
                    if (hasOnline) R.string.local_rematch_online else R.string.local_match_online,
                ),
            )
        }
        if (matching) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth(),
            ) {
                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                Text(
                    text = stringResource(id = R.string.local_matching),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun DetailField(label: String, value: String) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.primary,
        )
        Text(text = value, style = MaterialTheme.typography.bodyMedium)
    }
}

