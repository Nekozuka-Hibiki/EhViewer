package com.hippo.ehviewer.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.ehviewer.core.i18n.R
import com.hippo.ehviewer.backup.DataBackupCategory

@Composable
fun BackupCategoryDialog(
    title: String,
    confirmText: String,
    selected: Set<DataBackupCategory>,
    onSelectionChange: (Set<DataBackupCategory>) -> Unit,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
    options: Set<DataBackupCategory> = DataBackupCategory.entries.toSet(),
) {
    val allSelected = selected.containsAll(options)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(modifier = Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                DataBackupCategory.entries.filter { it in options }.forEach { category ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                onSelectionChange(
                                    if (category in selected) selected - category else selected + category,
                                )
                            }
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(
                            checked = category in selected,
                            onCheckedChange = { checked ->
                                onSelectionChange(if (checked) selected + category else selected - category)
                            },
                        )
                        Text(text = stringResource(id = category.titleRes))
                    }
                }
                TextButton(
                    onClick = {
                        onSelectionChange(if (allSelected) emptySet() else options.toSet())
                    },
                ) {
                    Text(
                        text = stringResource(
                            id = if (allSelected) R.string.backup_select_none else R.string.backup_select_all,
                        ),
                    )
                }
            }
        },
        confirmButton = {
            TextButton(enabled = selected.isNotEmpty(), onClick = onConfirm) {
                Text(text = confirmText)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(text = stringResource(id = android.R.string.cancel))
            }
        },
    )
}
