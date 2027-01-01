package com.hippo.ehviewer.ui.tools

import android.content.Context
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.NewLabel
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExposedDropdownMenu
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ehviewer.core.i18n.R
import com.hippo.ehviewer.client.EhTagDatabase
import com.hippo.ehviewer.client.EhTagDatabase.suggestion
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

context(_: Context, _: DialogState)
suspend fun awaitSelectTags(): List<String> = dialog { cont ->
    val selected = remember { mutableStateListOf<String>() }
    val state = rememberTextFieldState()
    var suggestionTranslate by rememberMutableStateInDataStore("SuggestionTranslate") { false }
    PausableAlertDialog(
        confirmButton = {
            TextButton(
                onClick = { if (cont.isActive) cont.resume(selected.toList()) },
                shapes = ButtonDefaults.shapes(),
                content = { Text(text = stringResource(id = android.R.string.ok)) },
            )
        },
        dismissButton = {
            TextButton(
                onClick = { cont.cancel() },
                shapes = ButtonDefaults.shapes(),
                content = { Text(text = stringResource(id = android.R.string.cancel)) },
            )
        },
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(text = stringResource(id = R.string.action_add_tag))
                if (EhTagDatabase.translatable) {
                    Spacer(modifier = Modifier.weight(1f))
                    Text(
                        text = stringResource(id = R.string.translate_tag_for_tagger),
                        style = MaterialTheme.typography.titleSmall,
                    )
                    Checkbox(
                        checked = suggestionTranslate,
                        onCheckedChange = { suggestionTranslate = !suggestionTranslate },
                    )
                }
            }
        },
        text = {
            Column {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    selected.forEach { text ->
                        InputChip(
                            selected = true,
                            onClick = { },
                            label = { Text(text = text, overflow = TextOverflow.Ellipsis, maxLines = 1) },
                            trailingIcon = {
                                Icon(
                                    imageVector = Icons.Default.Close,
                                    contentDescription = stringResource(R.string.action_remove),
                                    modifier = Modifier.clickable { selected -= text },
                                )
                            },
                        )
                    }
                }
                var expanded by remember { mutableStateOf(false) }
                ExposedDropdownMenuBox(
                    expanded = expanded,
                    onExpandedChange = { if (!it) expanded = false },
                ) {
                    OutlinedTextField(
                        modifier = Modifier.menuAnchor(ExposedDropdownMenuAnchorType.PrimaryEditable),
                        state = state,
                        label = { Text(text = stringResource(id = R.string.action_add_tag_tip)) },
                        trailingIcon = {
                            IconButton(
                                onClick = {
                                    val text = state.text.toString().trim()
                                    if (text.isNotEmpty()) {
                                        if (text !in selected) selected += text
                                        state.clearText()
                                    }
                                },
                                shapes = IconButtonDefaults.shapes(),
                                content = {
                                    Icon(
                                        imageVector = Icons.Default.Add,
                                        contentDescription = stringResource(R.string.action_add_tag),
                                    )
                                },
                            )
                        },
                    )
                    val query = state.text.toString().trim().takeIf { s -> s.isNotEmpty() }
                    var items by remember { mutableStateOf(emptyList<EhTagDatabase.Tag>()) }
                    LaunchedEffect(suggestionTranslate, query) {
                        if (query == null) {
                            items = emptyList()
                            expanded = false
                            return@LaunchedEffect
                        }
                        delay(120)
                        items = withContext(Dispatchers.Default) {
                            suggestion(query, suggestionTranslate).take(15)
                        }
                        expanded = items.isNotEmpty()
                    }
                    ExposedDropdownMenu(
                        expanded = expanded,
                        onDismissRequest = { expanded = false },
                        modifier = Modifier.heightIn(max = 192.dp),
                    ) {
                        items.forEach { (tag, hint) ->
                            DropdownMenuItem(
                                text = {
                                    Column {
                                        Text(text = tag, overflow = TextOverflow.Ellipsis, maxLines = 2)
                                        ProvideTextStyle(MaterialTheme.typography.bodySmall) {
                                            if (hint != null) {
                                                Text(
                                                    text = hint,
                                                    overflow = TextOverflow.Ellipsis,
                                                    maxLines = 1,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                )
                                            }
                                        }
                                    }
                                },
                                onClick = {
                                    if (tag.endsWith(':')) {
                                        state.setTextAndPlaceCursorAtEnd(tag)
                                    } else {
                                        if (tag !in selected) selected += tag
                                        state.clearText()
                                        expanded = false
                                    }
                                },
                                contentPadding = ExposedDropdownMenuDefaults.ItemContentPadding,
                            )
                        }
                    }
                }
            }
        },
        idleIcon = Icons.Default.NewLabel,
    )
}
