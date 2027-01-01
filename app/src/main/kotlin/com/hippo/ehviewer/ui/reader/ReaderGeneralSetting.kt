package com.hippo.ehviewer.ui.reader

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.integerArrayResource
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import com.ehviewer.core.i18n.R
import com.ehviewer.core.util.isAtLeastP
import com.hippo.ehviewer.Settings
import com.hippo.ehviewer.asMutableState

@Composable
fun ReaderGeneralSetting() = Column(modifier = Modifier.verticalScroll(rememberScrollState()).navigationBarsPadding()) {
    SpinnerChoice(
        title = stringResource(id = R.string.pref_reader_theme),
        entries = stringArrayResource(id = com.hippo.ehviewer.R.array.reader_themes),
        values = integerArrayResource(id = com.hippo.ehviewer.R.array.reader_themes_values).toList(),
        field = Settings.readerTheme.asMutableState(),
    )
    SwitchChoice(
        title = stringResource(id = R.string.pref_show_page_number),
        field = Settings.showPageNumber.asMutableState(),
    )
    val showSeekbar = Settings.showReaderSeekbar.asMutableState()
    SwitchChoice(
        title = stringResource(id = R.string.pref_show_reader_seekbar),
        field = showSeekbar,
    )
    AnimatedVisibility(visible = showSeekbar.value) {
        Column {
            val navPosition = Settings.readerNavPosition.asMutableState()
            SpinnerChoice(
                title = stringResource(id = R.string.pref_reader_nav_position),
                entries = stringArrayResource(id = com.hippo.ehviewer.R.array.reader_nav_position),
                values = listOf(0, 1, 2),
                field = navPosition,
            )
            AnimatedVisibility(visible = navPosition.value != 0) {
                val navHeight = Settings.readerNavHeight.asMutableState()
                SliderChoice(
                    startSlot = { Text(text = stringResource(id = R.string.pref_reader_nav_height)) },
                    endSlot = { Text(text = "${navHeight.value}%") },
                    range = 75..100,
                    field = navHeight,
                )
            }
        }
    }
    SwitchChoice(
        title = stringResource(id = R.string.pref_show_reader_thumbnail_bar),
        field = Settings.showReaderThumbnailBar.asMutableState(),
    )
    val autoInterval = Settings.autoPageTurningInterval.asMutableState()
    SliderSetting(
        title = stringResource(id = R.string.pref_auto_page_turning_interval),
        summary = stringResource(R.string.pref_auto_page_turning_interval_default, Settings.DEFAULT_AUTO_PAGE_TURNING_INTERVAL),
        valueText = stringResource(R.string.auto_page_turning_interval_value, autoInterval.value),
        range = 1..30,
        field = autoInterval,
    )
    val doubleTapToZoom = Settings.doubleTapToZoom.asMutableState()
    SwitchChoice(
        title = stringResource(id = R.string.pref_double_tap_to_zoom),
        field = doubleTapToZoom,
    )
    AnimatedVisibility(visible = doubleTapToZoom.value) {
        SpinnerChoice(
            title = stringResource(id = R.string.pref_double_tap_zoom_factor),
            entries = arrayOf("2x", "3x"),
            values = listOf(2, 3),
            field = Settings.doubleTapZoomFactor.asMutableState(),
        )
    }
    val longPressToZoom = Settings.longPressToZoom.asMutableState()
    SwitchChoice(
        title = stringResource(id = R.string.pref_long_press_to_zoom),
        summary = stringResource(id = R.string.pref_long_press_to_zoom_summary),
        field = longPressToZoom,
    )
    AnimatedVisibility(visible = longPressToZoom.value) {
        Column {
            SpinnerChoice(
                title = stringResource(id = R.string.pref_long_press_zoom_factor),
                entries = arrayOf("1.75x", "2.25x", "3x"),
                values = listOf(175, 225, 300),
                field = Settings.longPressZoomFactor.asMutableState(),
            )
            SpinnerChoice(
                title = stringResource(id = R.string.pref_long_press_zoom_position),
                entries = stringArrayResource(id = com.hippo.ehviewer.R.array.long_press_zoom_position),
                values = listOf(0, 1),
                field = Settings.longPressZoomPosition.asMutableState(),
            )
        }
    }
    SwitchChoice(
        title = stringResource(id = R.string.pref_read_with_long_tap),
        field = Settings.readerLongTapAction.asMutableState(),
    )
    val fullscreen = Settings.fullscreen.asMutableState()
    SwitchChoice(
        title = stringResource(id = R.string.pref_fullscreen),
        field = fullscreen,
    )
    val view = LocalView.current
    val hasDisplayCutout = remember(view) { isAtLeastP && view.rootWindowInsets.displayCutout != null }
    if (hasDisplayCutout) {
        AnimatedVisibility(visible = fullscreen.value) {
            SwitchChoice(
                title = stringResource(id = R.string.pref_cutout_short),
                field = Settings.cutoutShort.asMutableState(),
            )
        }
    }
    SwitchChoice(
        title = stringResource(id = R.string.pref_reader_auto_switch_gallery),
        field = Settings.readerAutoSwitchGallery.asMutableState(),
    )
    SwitchChoice(
        title = stringResource(id = R.string.pref_page_transitions),
        field = Settings.pageTransitions.asMutableState(),
    )
    SwitchChoice(
        title = stringResource(id = R.string.pref_keep_screen_on),
        field = Settings.keepScreenOn.asMutableState(),
    )
    val volume = Settings.readWithVolumeKeys.asMutableState()
    SwitchChoice(
        title = stringResource(id = R.string.settings_read_volume_page),
        field = volume,
    )
    AnimatedVisibility(visible = volume.value) {
        SwitchChoice(
            title = stringResource(id = R.string.settings_read_reverse_volume),
            field = Settings.readWithVolumeKeysInverted.asMutableState(),
        )
    }
}
