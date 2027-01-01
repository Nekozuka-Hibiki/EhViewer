package com.hippo.ehviewer.ui.reader

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material3.DropdownMenuGroup
import androidx.compose.material3.DropdownMenuPopup
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.SelectableDropdownMenuItem
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.ehviewer.core.ui.component.Slider

@Composable
fun SpinnerChoice(
    title: String,
    entries: Array<String>,
    values: List<Int>,
    field: MutableState<Int>,
    preview: (@Composable (Int) -> Unit)? = null,
) {
    var value by field
    var dropdown by remember { mutableStateOf(false) }
    val data = remember(entries, values) { entries zip values }
    Row(
        modifier = Modifier.fillMaxWidth().height(48.dp).clickable { dropdown = true }.padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text = title, modifier = Modifier.weight(0.5f), color = MaterialTheme.colorScheme.onSurfaceVariant)
        Box(modifier = Modifier.weight(0.5f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = data.firstNotNullOfOrNull { (k, v) -> k.takeIf { v == value } } ?: data.firstOrNull()?.first.orEmpty(),
                    modifier = Modifier.weight(1f),
                )
                Icon(
                    imageVector = Icons.Default.KeyboardArrowDown,
                    contentDescription = null,
                    modifier = Modifier.size(24.dp),
                )
            }
            DropdownMenuPopup(expanded = dropdown, onDismissRequest = { dropdown = false }) {
                DropdownMenuGroup(shapes = MenuDefaults.groupShape(index = 0, count = 1)) {
                    data.forEachIndexed { index, (k, v) ->
                        SelectableDropdownMenuItem(
                            selected = value == v,
                            onClick = {
                                dropdown = false
                                value = v
                            },
                            text = {
                                if (preview != null) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                                    ) {
                                        Text(text = k, modifier = Modifier.weight(1f))
                                        preview(v)
                                    }
                                } else {
                                    Text(text = k)
                                }
                            },
                            shapes = MenuDefaults.itemShape(index = index, count = data.size),
                            modifier = Modifier.widthIn(min = 192.dp),
                            leadingIcon = {
                                if (value == v) {
                                    Icon(imageVector = Icons.Default.Check, contentDescription = null)
                                } else {
                                    Spacer(modifier = Modifier.size(24.dp))
                                }
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun SwitchChoice(title: String, summary: String? = null, field: MutableState<Boolean>) {
    var value by field
    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable { value = !value }
            .padding(horizontal = 16.dp, vertical = if (summary == null) 0.dp else 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(text = title, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (summary != null) {
                Text(
                    text = summary,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Switch(
            checked = value,
            onCheckedChange = { value = !value },
        )
    }
}

@Composable
fun SliderSetting(
    title: String,
    summary: String? = null,
    valueText: String,
    range: IntRange,
    field: MutableState<Int>,
) {
    var value by field
    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text(text = title, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (summary != null) {
                    Text(
                        text = summary,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Text(text = valueText)
        }
        Slider(
            value = value,
            onValueChange = { value = it },
            modifier = Modifier.fillMaxWidth(),
            valueRange = range,
        )
    }
}

@Composable
fun SliderChoice(
    startSlot: @Composable () -> Unit,
    endSlot: @Composable () -> Unit,
    range: IntRange,
    field: MutableState<Int>,
) {
    var value by field
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        startSlot()
        Slider(
            value = value,
            onValueChange = { value = it },
            modifier = Modifier.weight(1f).padding(8.dp),
            valueRange = range,
        )
        endSlot()
    }
}
