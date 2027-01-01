package com.hippo.ehviewer.ui.screen

import androidx.compose.foundation.interaction.HoverInteraction
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.hippo.ehviewer.Settings
import com.hippo.ehviewer.collectAsState
import com.hippo.ehviewer.ui.main.DEFAULT_RATIO
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge

@Composable
fun CheckableItem(
    checked: Boolean,
    modifier: Modifier = Modifier,
    content: @Composable (MutableInteractionSource) -> Unit,
) {
    val src = controlledInteractionSource(enabled = checked)
    Box(modifier) {
        content(src)
        if (checked) {
            Icon(
                imageVector = Icons.Default.CheckCircle,
                contentDescription = null,
                modifier = Modifier.align(Alignment.TopEnd),
            )
        }
    }
}

// Linear map from the slider (20..140) to card height in dp (120..300.dp).
// Never call Density's Int.toDp() here: it treats Int as pixels and divides by
// screen density, which used to clamp low slider values to 120.dp on some phones.
private fun listThumbSizeDp(slider: Int): Float = 90f + slider * 1.5f

@Composable
@Stable
fun collectDetailColumnWidthAsState(): State<Dp> {
    // Detail rows are cover + text horizontally; the cover is DEFAULT_RATIO times the row
    // height, so the minimum column width must grow with the thumbnail slider.
    // 180dp keeps the title and metadata readable, 12dp covers the item's text padding.
    return Settings.listThumbSize.collectAsState {
        (listThumbSizeDp(it) * DEFAULT_RATIO + 180f + 12f).dp
    }
}

@Composable
@Stable
fun collectListThumbSizeAsState(): State<Dp> {
    return Settings.listThumbSize.collectAsState { listThumbSizeDp(it).dp }
}

@Composable
private fun controlledInteractionSource(enabled: Boolean): MutableInteractionSource {
    val update by rememberUpdatedState(newValue = enabled)
    return remember {
        val impl = MutableInteractionSource()
        val controlled = snapshotFlow { update }.map { enable ->
            if (enable) enter else exit
        }
        object : MutableInteractionSource by impl {
            override val interactions = merge(controlled, impl.interactions)
        }
    }
}

private val enter = HoverInteraction.Enter()
private val exit = HoverInteraction.Exit(enter)
