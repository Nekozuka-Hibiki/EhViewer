package com.hippo.ehviewer.ui.screen

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ehviewer.core.i18n.R
import com.hippo.ehviewer.local.LocalLibrary

@Composable
fun LocalHiddenDialog(
    onDismiss: () -> Unit,
    onUnhide: (List<String>) -> Unit,
) {
    val hidden by LocalLibrary.hidden.collectAsState()
    LaunchedEffect(hidden.isEmpty()) {
        if (hidden.isEmpty()) onDismiss()
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(text = stringResource(id = R.string.local_hidden_title)) },
        text = {
            if (hidden.isEmpty()) {
                Text(text = stringResource(id = R.string.local_hidden_empty))
            } else {
                Column(
                    modifier = Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
                ) {
                    hidden.forEach { item ->
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            LocalCover(
                                item = item,
                                modifier = Modifier.size(width = 48.dp, height = 68.dp),
                            )
                            Column(
                                modifier = Modifier.weight(1f).padding(horizontal = 10.dp),
                            ) {
                                Text(
                                    text = item.title,
                                    style = MaterialTheme.typography.titleSmall,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = item.relPath,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            TextButton(
                                onClick = { onUnhide(listOf(item.id)) },
                                shapes = ButtonDefaults.shapes(),
                            ) {
                                Text(text = stringResource(id = R.string.local_unhide))
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss, shapes = ButtonDefaults.shapes()) {
                Text(text = stringResource(id = R.string.local_close))
            }
        },
        dismissButton = {
            if (hidden.isNotEmpty()) {
                TextButton(
                    onClick = { onUnhide(hidden.map { it.id }) },
                    shapes = ButtonDefaults.shapes(),
                ) {
                    Text(text = stringResource(id = R.string.local_unhide_all))
                }
            }
        },
    )
}
