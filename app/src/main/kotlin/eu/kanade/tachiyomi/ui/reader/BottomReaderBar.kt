package eu.kanade.tachiyomi.ui.reader

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsIgnoringVisibility
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Timer
import androidx.compose.material3.DropdownMenuGroup
import androidx.compose.material3.DropdownMenuPopup
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.SelectableDropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.ehviewer.core.i18n.R
import com.ehviewer.core.ui.icons.EhIcons
import com.ehviewer.core.ui.icons.filled.Crop
import com.ehviewer.core.ui.icons.filled.CropOff
import com.hippo.ehviewer.Settings
import com.hippo.ehviewer.asMutableState
import com.hippo.ehviewer.collectAsState
import eu.kanade.tachiyomi.ui.reader.setting.OrientationType
import eu.kanade.tachiyomi.ui.reader.setting.PreferenceType
import eu.kanade.tachiyomi.ui.reader.setting.ReadingModeType

@Composable
fun BottomReaderBar(
    onClickSettings: () -> Unit,
    containerColor: Color,
    autoPlay: Boolean = false,
    onToggleAutoPlay: () -> Unit = {},
) = Row(
    modifier = Modifier.fillMaxWidth().background(containerColor).padding(horizontal = 8.dp)
        .windowInsetsPadding(WindowInsets.navigationBarsIgnoringVisibility),
    horizontalArrangement = Arrangement.SpaceEvenly,
    verticalAlignment = Alignment.CenterVertically,
) {
    val readingMode by Settings.readingMode.collectAsState { ReadingModeType.fromPreference(it) }
    val isWebtoon = ReadingModeType.isWebtoon(readingMode)
    DropdownIconButton(
        label = stringResource(R.string.viewer),
        menuItems = ReadingModeType.entries,
        selectedItem = readingMode,
        onSelectedItemChange = {
            Settings.readingMode.value = it.prefValue
        },
        minMenuWidth = 192.dp,
    )
    val orientationMode by Settings.orientationMode.collectAsState { OrientationType.fromPreference(it) }
    DropdownIconButton(
        label = stringResource(R.string.pref_rotation_type),
        menuItems = OrientationType.entries,
        selectedItem = orientationMode,
        onSelectedItemChange = {
            Settings.orientationMode.value = it.prefValue
        },
        minMenuWidth = 192.dp,
    )
    var cropBorder by Settings.cropBorder.asMutableState()
    ActionButton(
        onClick = { cropBorder = !cropBorder },
        imageVector = if (cropBorder) EhIcons.Default.Crop else EhIcons.Default.CropOff,
        contentDescription = stringResource(R.string.pref_crop_borders),
    )
    ActionButton(
        onClick = onToggleAutoPlay,
        imageVector = if (autoPlay) Icons.Filled.Timer else Icons.Outlined.Timer,
        contentDescription = stringResource(if (isWebtoon) R.string.auto_scroll_webtoon else R.string.auto_page_turning),
        active = autoPlay,
    )
    ActionButton(
        onClick = onClickSettings,
        imageVector = Icons.Outlined.Settings,
        contentDescription = stringResource(R.string.action_settings),
    )
}

@Composable
private fun DropdownIconButton(
    label: String,
    menuItems: List<PreferenceType>,
    selectedItem: PreferenceType,
    onSelectedItemChange: (PreferenceType) -> Unit,
    modifier: Modifier = Modifier,
    minMenuWidth: Dp = Dp.Unspecified,
) {
    var expanded by remember { mutableStateOf(false) }
    Box(modifier = modifier) {
        ActionButton(
            onClick = { expanded = true },
            imageVector = selectedItem.icon,
            contentDescription = label,
        )
        DropdownMenuPopup(
            expanded = expanded,
            onDismissRequest = { expanded = false },
        ) {
            DropdownMenuGroup(shapes = MenuDefaults.groupShape(index = 0, count = 1)) {
                menuItems.forEachIndexed { index, item ->
                    SelectableDropdownMenuItem(
                        selected = selectedItem == item,
                        onClick = {
                            expanded = false
                            onSelectedItemChange(item)
                        },
                        text = { Text(stringResource(item.stringRes)) },
                        shapes = MenuDefaults.itemShape(index = index, count = menuItems.size),
                        modifier = Modifier.widthIn(min = minMenuWidth),
                        leadingIcon = {
                            if (selectedItem == item) {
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

@Composable
private fun ActionButton(
    onClick: () -> Unit,
    imageVector: ImageVector,
    contentDescription: String,
    modifier: Modifier = Modifier,
    active: Boolean = false,
) {
    IconButton(onClick = onClick, modifier = modifier, shapes = IconButtonDefaults.shapes()) {
        Icon(
            imageVector = imageVector,
            contentDescription = contentDescription,
            modifier = Modifier.size(24.dp),
            tint = if (active) MaterialTheme.colorScheme.primary else LocalContentColor.current,
        )
    }
}
