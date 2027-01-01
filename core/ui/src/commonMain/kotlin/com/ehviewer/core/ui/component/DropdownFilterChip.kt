package com.ehviewer.core.ui.component

import androidx.compose.foundation.layout.Box
import androidx.compose.material3.DropdownMenuGroup
import androidx.compose.material3.DropdownMenuPopup
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.SelectableDropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier

@Composable
fun DropdownFilterChip(
    label: String,
    menuItems: List<String>,
    selectedItemIndex: Int,
    onSelectedItemIndexChange: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    var expanded by remember { mutableStateOf(false) }
    Box(modifier = modifier) {
        FilterChip(
            selected = selectedItemIndex != 0,
            onClick = { expanded = !expanded },
            label = {
                Text(text = if (selectedItemIndex == 0) label else menuItems[selectedItemIndex])
            },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
        )
        DropdownMenuPopup(expanded = expanded, onDismissRequest = { expanded = false }) {
            DropdownMenuGroup(shapes = MenuDefaults.groupShape(index = 0, count = 1)) {
                menuItems.forEachIndexed { index, item ->
                    SelectableDropdownMenuItem(
                        selected = index == selectedItemIndex,
                        onClick = {
                            expanded = false
                            onSelectedItemIndexChange(index)
                        },
                        text = { Text(text = item) },
                        shapes = MenuDefaults.itemShape(index = index, count = menuItems.size),
                    )
                }
            }
        }
    }
}
