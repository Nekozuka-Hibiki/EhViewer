package com.hippo.ehviewer.ui.screen

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import coil3.compose.AsyncImage
import com.ehviewer.core.i18n.R
import com.ehviewer.core.model.BaseGalleryInfo
import com.hippo.ehviewer.local.LocalGallery
import com.hippo.ehviewer.local.LocalLibrary
import com.hippo.ehviewer.local.LocalOnlineMatcher
import com.hippo.ehviewer.ui.main.requestOf
import kotlinx.coroutines.launch

@Composable
fun LocalMatchDialog(item: LocalGallery, onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    val initialQuery = remember(item.id) {
        val fallback = item.relPath.substringAfterLast('/').substringBeforeLast('.', item.title)
        item.title.takeIf { it.isNotBlank() && it != fallback }?.let { LocalOnlineMatcher.cleanQuery(it) }
            ?: LocalOnlineMatcher.cleanQuery(fallback)
    }
    var query by remember(item.id) { mutableStateOf(initialQuery) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var results by remember { mutableStateOf<List<BaseGalleryInfo>>(emptyList()) }
    var searched by remember { mutableStateOf(false) }

    val matchFailed = stringResource(id = R.string.local_match_failed)

    fun bindById(gid: Long, token: String) {
        if (loading) return
        loading = true
        error = null
        scope.launch {
            val ok = runCatching { LocalLibrary.bindOnline(item.id, gid, token) }.getOrDefault(false)
            loading = false
            if (ok) onDismiss() else error = matchFailed
        }
    }

    fun runAction() {
        if (loading) return
        val input = query.trim()
        if (input.isEmpty()) return
        val ref = LocalOnlineMatcher.parseGalleryRef(input)
        if (ref != null) {
            bindById(ref.first, ref.second)
            return
        }
        loading = true
        error = null
        scope.launch {
            val list = runCatching { LocalOnlineMatcher.searchOnline(input) }.getOrNull()
            loading = false
            if (list == null) {
                error = matchFailed
            } else {
                results = list
                searched = true
            }
        }
    }

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(28.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            tonalElevation = 6.dp,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(modifier = Modifier.padding(20.dp)) {
                Text(
                    text = stringResource(id = R.string.local_match_title),
                    style = MaterialTheme.typography.titleLarge,
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = stringResource(id = R.string.local_match_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(modifier = Modifier.height(12.dp))
                OutlinedTextField(
                    value = query,
                    onValueChange = { value ->
                        query = value
                        error = null
                    },
                    label = { Text(stringResource(id = R.string.local_match_input_hint)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(modifier = Modifier.height(8.dp))

                if (loading) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.padding(vertical = 8.dp),
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                        Text(
                            text = stringResource(id = R.string.local_matching),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
                error?.let { message ->
                    Text(
                        text = message,
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(vertical = 4.dp),
                    )
                }
                if (!loading && searched && results.isEmpty() && error == null) {
                    Text(
                        text = stringResource(id = R.string.local_match_no_results),
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(vertical = 12.dp),
                    )
                }
                if (results.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(4.dp))
                    LazyColumn(
                        modifier = Modifier.fillMaxWidth().heightIn(max = 300.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        items(results, key = { it.gid }) { candidate ->
                            Row(
                                modifier = Modifier.fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .clickable(enabled = !loading) { bindById(candidate.gid, candidate.token) }
                                    .padding(vertical = 6.dp, horizontal = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                AsyncImage(
                                    model = requestOf(candidate),
                                    contentDescription = null,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.size(width = 44.dp, height = 62.dp)
                                        .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(6.dp))
                                        .clip(RoundedCornerShape(6.dp)),
                                )
                                Column(
                                    modifier = Modifier.weight(1f).padding(start = 10.dp),
                                    verticalArrangement = Arrangement.spacedBy(2.dp),
                                ) {
                                    Text(
                                        text = candidate.title.orEmpty(),
                                        style = MaterialTheme.typography.titleSmall,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    val lang = candidate.simpleLanguage.orEmpty()
                                    val pagesLabel = stringResource(id = R.string.local_pages, candidate.pages)
                                    val infoText = buildString {
                                        append(pagesLabel)
                                        if (lang.isNotBlank()) append(" · ").append(lang)
                                        candidate.uploader?.takeIf { it.isNotBlank() }?.let {
                                            append(" · ").append(it)
                                        }
                                    }
                                    Text(
                                        text = infoText,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (item.gid > 0 && item.token.isNotBlank()) {
                        TextButton(
                            onClick = {
                                scope.launch {
                                    LocalLibrary.unbindOnline(item.id)
                                    onDismiss()
                                }
                            },
                            enabled = !loading,
                            shapes = ButtonDefaults.shapes(),
                        ) {
                            Text(
                                text = stringResource(id = R.string.local_unmatch_online),
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                    } else {
                        Spacer(modifier = Modifier.width(0.dp))
                    }
                    Spacer(modifier = Modifier.weight(1f))
                    TextButton(
                        onClick = onDismiss,
                        shapes = ButtonDefaults.shapes(),
                    ) {
                        Text(stringResource(id = android.R.string.cancel))
                    }
                    TextButton(
                        onClick = { runAction() },
                        enabled = !loading && query.isNotBlank(),
                        shapes = ButtonDefaults.shapes(),
                    ) {
                        Text(stringResource(id = R.string.local_match_action))
                    }
                }
            }
        }
    }
}
