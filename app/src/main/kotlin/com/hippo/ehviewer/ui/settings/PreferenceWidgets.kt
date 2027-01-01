package com.hippo.ehviewer.ui.settings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContract
import androidx.annotation.ArrayRes
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.DropdownMenuGroup
import androidx.compose.material3.DropdownMenuPopup
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.SelectableDropdownMenuItem
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.integerArrayResource
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.ehviewer.core.util.logcat
import com.ehviewer.core.util.withUIContext
import com.hippo.ehviewer.ui.openBrowser
import com.hippo.ehviewer.util.ProgressDialog
import com.ramcosta.composedestinations.navigation.DestinationsNavigator
import com.ramcosta.composedestinations.spec.DirectionDestinationSpec
import kotlin.concurrent.atomics.AtomicReference
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.suspendCancellableCoroutine
import moe.tarsin.coroutines.runSuspendCatching
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

@Composable
fun PreferenceHeader(
    icon: ImageVector,
    @StringRes title: Int,
    @StringRes summary: Int? = null,
    childRoute: DirectionDestinationSpec,
    navigator: DestinationsNavigator,
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 5.dp)
            .clip(RoundedCornerShape(20.dp))
            .clickable { navigator.navigate(childRoute) },
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(24.dp),
            )
            Spacer(modifier = Modifier.width(16.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(text = stringResource(title), style = MaterialTheme.typography.titleMedium)
                if (summary != null) {
                    Text(
                        text = stringResource(summary),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Spacer(modifier = Modifier.width(8.dp))
            Icon(
                imageVector = Icons.AutoMirrored.Default.KeyboardArrowRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
fun SettingsSection(title: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 20.dp, end = 20.dp, top = 20.dp, bottom = 6.dp),
    )
}

@Composable
fun Preference(title: String, summary: String? = null, onClick: (() -> Unit)? = null) {
    Preference(
        title = { Text(title) },
        summary = summary?.let { { Text(it) } },
        onClick = onClick,
    )
}

@Composable
fun SwitchPreference(title: String, summary: String? = null, state: MutableState<Boolean>, enabled: Boolean = true) {
    Preference(
        title = { Text(title) },
        summary = summary?.let { { Text(it) } },
        enabled = enabled,
        widgetContainer = {
            Switch(
                checked = state.value,
                onCheckedChange = null,
                enabled = enabled,
            )
        },
        onClick = { state.value = !state.value },
    )
}

@Composable
fun IntSliderPreference(maxValue: Int, minValue: Int = 0, step: Int = maxValue - minValue - 1, title: String, summary: String? = null, state: MutableState<Int>, enabled: Boolean = true, display: (Int) -> Int = { it }) {
    val sliderState = remember { mutableIntStateOf(state.value) }
    IntSliderPreference(
        state = state,
        title = { Text(title) },
        valueRange = minValue..maxValue,
        valueSteps = step,
        sliderState = sliderState,
        enabled = enabled,
        summary = summary?.let { { Text(it) } },
        valueText = {
            Text(
                text = display(sliderState.intValue).toString(),
                color = MaterialTheme.colorScheme.onSurface,
                style = MaterialTheme.typography.bodyLarge.copy(fontFeatureSettings = "tnum"),
                textAlign = TextAlign.End,
                modifier = Modifier.widthIn(min = 36.dp),
            )
        },
    )
}

@Composable
fun UrlPreference(title: String, url: String) = with(LocalContext.current) {
    Preference(title, url) { openBrowser(url) }
}

@Composable
fun HtmlPreference(title: String, summary: AnnotatedString? = null, onClick: (() -> Unit)? = null) {
    Preference(
        title = { Text(title) },
        summary = summary?.let { { Text(summary) } },
        onClick = onClick,
    )
}

@Composable
fun SimpleMenuPreferenceInt(title: String, summary: String? = null, @ArrayRes entry: Int, @ArrayRes entryValueRes: Int, state: MutableState<Int>) {
    val entryArray = stringArrayResource(id = entry)
    val valuesArray = integerArrayResource(id = entryValueRes)
    check(entryArray.size == valuesArray.size)
    val map = remember(entryArray, valuesArray) {
        val iter = entryArray.iterator()
        valuesArray.associateWith { iter.next() }
    }
    DropdownListPreference(
        state = state,
        items = map,
        title = { Text(title) },
        summary = { Text(summary ?: map[state.value].orEmpty()) },
    )
}

/** Dropdown backed by an in-code option list instead of string arrays. */
@Composable
fun SimpleMenuPreference(title: String, options: List<Pair<Int, String>>, state: MutableState<Int>) {
    val items = remember(options) { options.toMap() }
    DropdownListPreference(
        state = state,
        items = items,
        title = { Text(title) },
        summary = { Text(items[state.value].orEmpty()) },
    )
}

/** Live swatches of the active color scheme shown under the palette style setting. */
@Composable
fun ThemePalettePreview() {
    val scheme = MaterialTheme.colorScheme
    val swatches = listOf(
        scheme.primary,
        scheme.secondary,
        scheme.tertiary,
        scheme.primaryContainer,
        scheme.secondaryContainer,
        scheme.tertiaryContainer,
        scheme.surfaceContainerHigh,
        scheme.outline,
    )
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        swatches.forEach { color ->
            Box(
                modifier = Modifier
                    .size(28.dp)
                    .clip(CircleShape)
                    .background(color)
                    .border(1.dp, scheme.outlineVariant, CircleShape),
            )
        }
    }
}

/** Dropdown with many numeric choices; opens scrolled near the current value. */
@Composable
fun ScrollableMenuPreferenceInt(
    title: String,
    state: MutableState<Int>,
    values: List<Int>,
    label: (Int) -> String,
    summary: @Composable (Int) -> String,
    menuHeight: Dp = 320.dp,
) {
    var openSelector by rememberSaveable { mutableStateOf(false) }
    val current = state.value
    Box(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
        DropdownMenuPopup(
            expanded = openSelector,
            onDismissRequest = { openSelector = false },
        ) {
            DropdownMenuGroup(shapes = MenuDefaults.groupShape(index = 0, count = 1)) {
                val initialIndex = (values.indexOf(current) - 3).coerceIn(0, (values.size - 7).coerceAtLeast(0))
                val rowHeightPx = with(LocalDensity.current) { 48.dp.roundToPx() }
                val scrollState = rememberScrollState(initial = initialIndex * rowHeightPx)
                Column(
                    modifier = Modifier
                        .height(menuHeight)
                        .width(160.dp)
                        .verticalScroll(scrollState),
                ) {
                    values.forEachIndexed { index, value ->
                        SelectableDropdownMenuItem(
                            selected = value == current,
                            onClick = {
                                state.value = value
                                openSelector = false
                            },
                            text = { Text(text = label(value)) },
                            shapes = MenuDefaults.itemShape(index = index, count = values.size),
                        )
                    }
                }
            }
        }
    }
    Preference(
        title = { Text(title) },
        summary = { Text(summary(current)) },
    ) {
        openSelector = true
    }
}

@Composable
fun WorkPreference(title: String, summary: String? = null, work: suspend CoroutineScope.() -> Unit) {
    val coroutineScope = rememberCoroutineScope { Dispatchers.IO }
    var completed by remember { mutableStateOf(true) }
    if (!completed) {
        ProgressDialog()
    }
    Preference(title = title, summary = summary) {
        completed = false
        coroutineScope.launch(block = work).invokeOnCompletion { completed = true }
    }
}

@Composable
fun <I, O> LauncherPreference(
    title: String,
    summary: String? = null,
    contract: ActivityResultContract<I, O>,
    key: I,
    onDone: (O) -> Unit = {},
    work: suspend CoroutineScope.(O) -> Unit,
) {
    val coroutineScope = rememberCoroutineScope { Dispatchers.IO }
    val callback = remember { AtomicReference<(O) -> Unit> {} }
    val launcher = rememberLauncherForActivityResult(contract = contract) { callback.exchange { }.invoke(it) }
    var completed by remember { mutableStateOf(true) }
    if (!completed) {
        ProgressDialog()
    }
    Preference(title = title, summary = summary) {
        coroutineScope.launch {
            runSuspendCatching {
                val o = suspendCancellableCoroutine { cont ->
                    callback.store { result ->
                        if (cont.isActive) cont.resume(result)
                    }
                    cont.invokeOnCancellation { callback.store {} }
                    coroutineScope.launch(Dispatchers.Main.immediate) {
                        runCatching { launcher.launch(key) }.onFailure { err ->
                            callback.store {}
                            if (cont.isActive) cont.resumeWithException(err)
                        }
                    }
                }
                completed = false
                try {
                    work(o)
                } finally {
                    completed = true
                }
                withUIContext { onDone(o) }
            }.onFailure { logcat(it) }
        }
    }
}
