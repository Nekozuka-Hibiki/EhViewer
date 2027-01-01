package com.hippo.ehviewer.ui.reader

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.integerArrayResource
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.ehviewer.core.i18n.R
import com.hippo.ehviewer.Settings
import com.hippo.ehviewer.asMutableState
import eu.kanade.tachiyomi.ui.reader.viewer.ViewerNavigation
import eu.kanade.tachiyomi.ui.reader.setting.OrientationType
import eu.kanade.tachiyomi.ui.reader.setting.ReadingModeType

private const val MAX_PAGE_SPACING = Settings.MAX_PAGE_SPACING

@Composable
fun ReaderModeSetting(isWebtoon: Boolean) = Column(modifier = Modifier.verticalScroll(rememberScrollState()).navigationBarsPadding()) {
    SpinnerChoice(
        title = stringResource(id = R.string.pref_category_reading_mode),
        entries = stringArrayResource(id = com.hippo.ehviewer.R.array.viewers_selector),
        values = ReadingModeType.entries.map { it.prefValue },
        field = Settings.readingMode.asMutableState(),
    )
    SpinnerChoice(
        title = stringResource(id = R.string.rotation_type),
        entries = stringArrayResource(id = com.hippo.ehviewer.R.array.rotation_type),
        values = OrientationType.entries.map { it.prefValue },
        field = Settings.orientationMode.asMutableState(),
    )
    Spacer(modifier = Modifier.size(16.dp))
    Crossfade(targetState = isWebtoon, label = "Setting") { webtoon ->
        if (webtoon) {
            WebtoonSetting()
        } else {
            PagerSetting()
        }
    }
}

@Composable
private fun PagerSetting() = Column {
    Text(
        text = stringResource(id = R.string.pager_viewer),
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    val pagerNav = Settings.readerPagerNav.asMutableState()
    SpinnerChoice(
        title = stringResource(id = R.string.pref_viewer_nav),
        entries = stringArrayResource(id = com.hippo.ehviewer.R.array.pager_nav),
        values = listOf(0, 1, 2, 3, 4, 5),
        field = pagerNav,
        preview = { NavZonePreview(value = it, isVertical = false) },
    )
    AnimatedVisibility(visible = pagerNav.value != 5) {
        Column {
            SpinnerChoice(
                title = stringResource(id = R.string.pref_read_with_tapping_inverted),
                entries = stringArrayResource(id = com.hippo.ehviewer.R.array.invert_tapping_mode),
                values = listOf(0, 1, 2, 3),
                field = Settings.readerPagerNavInverted.asMutableState(),
            )
            SwitchChoice(
                title = stringResource(id = R.string.pref_navigate_pan),
                field = Settings.navigateToPan.asMutableState(),
            )
        }
    }
    val doublePageMode = Settings.doublePageMode.asMutableState()
    SpinnerChoice(
        title = stringResource(id = R.string.settings_read_double_page),
        entries = stringArrayResource(id = com.hippo.ehviewer.R.array.double_page_entries),
        values = listOf(0, 1, 2),
        field = doublePageMode,
    )
    AnimatedVisibility(visible = doublePageMode.value != 0) {
        Column {
            SwitchChoice(
                title = stringResource(id = R.string.settings_read_double_page_offset),
                field = Settings.doublePageOffset.asMutableState(),
            )
            val doublePageSpacing = Settings.readerDoublePageSpacing.asMutableState()
            SliderSetting(
                title = stringResource(id = R.string.pref_double_page_spacing),
                summary = stringResource(R.string.pref_page_spacing_default, Settings.DEFAULT_DOUBLE_PAGE_SPACING),
                valueText = "${doublePageSpacing.value} dp",
                range = 0..MAX_PAGE_SPACING,
                field = doublePageSpacing,
            )
        }
    }
    val scaleType = Settings.imageScaleType.asMutableState()
    SpinnerChoice(
        title = stringResource(id = R.string.pref_image_scale_type),
        entries = stringArrayResource(id = com.hippo.ehviewer.R.array.image_scale_type),
        values = listOf(1, 2, 3, 4, 5, 6),
        field = scaleType,
    )
    AnimatedVisibility(visible = scaleType.value == 1) {
        SwitchChoice(
            title = stringResource(id = R.string.pref_landscape_zoom),
            field = Settings.landscapeZoom.asMutableState(),
        )
    }
    SpinnerChoice(
        title = stringResource(id = R.string.pref_zoom_start),
        entries = stringArrayResource(id = com.hippo.ehviewer.R.array.zoom_start),
        values = listOf(1, 2, 3, 4),
        field = Settings.zoomStart.asMutableState(),
    )
    SwitchChoice(
        title = stringResource(id = R.string.pref_crop_borders),
        field = Settings.cropBorder.asMutableState(),
    )
}

@Composable
private fun WebtoonSetting() = Column {
    Text(
        text = stringResource(id = R.string.webtoon_viewer),
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    val webtoonNav = Settings.readerWebtoonNav.asMutableState()
    SpinnerChoice(
        title = stringResource(id = R.string.pref_viewer_nav),
        entries = stringArrayResource(id = com.hippo.ehviewer.R.array.webtoon_nav),
        values = listOf(0, 1, 2, 3, 4, 5),
        field = webtoonNav,
        preview = { NavZonePreview(value = it, isVertical = true) },
    )
    AnimatedVisibility(visible = webtoonNav.value != 5) {
        SpinnerChoice(
            title = stringResource(id = R.string.pref_read_with_tapping_inverted),
            entries = stringArrayResource(id = com.hippo.ehviewer.R.array.invert_tapping_mode),
            values = listOf(0, 1, 2, 3),
            field = Settings.readerWebtoonNavInverted.asMutableState(),
        )
    }
    SpinnerChoice(
        title = stringResource(id = R.string.pref_webtoon_side_padding),
        entries = stringArrayResource(id = com.hippo.ehviewer.R.array.webtoon_side_padding),
        values = integerArrayResource(id = com.hippo.ehviewer.R.array.webtoon_side_padding_values).toList(),
        field = Settings.webtoonSidePadding.asMutableState(),
    )
    val readingMode = Settings.readingMode.asMutableState()
    AnimatedVisibility(
        visible = readingMode.value == ReadingModeType.DEFAULT.prefValue ||
            readingMode.value == ReadingModeType.CONTINUOUS_VERTICAL.prefValue,
    ) {
        val pageSpacing = Settings.readerPageSpacing.asMutableState()
        SliderSetting(
            title = stringResource(id = R.string.pref_page_spacing),
            summary = stringResource(R.string.pref_page_spacing_default, Settings.DEFAULT_WEBTOON_PAGE_SPACING),
            valueText = "${pageSpacing.value} dp",
            range = 0..MAX_PAGE_SPACING,
            field = pageSpacing,
        )
    }
    SwitchChoice(
        title = stringResource(id = R.string.pref_crop_borders),
        field = Settings.cropBorder.asMutableState(),
    )
}

@Composable
private fun NavZonePreview(value: Int, isVertical: Boolean) {
    val regions = remember(value, isVertical) {
        ViewerNavigation.fromPreference(value, isVertical).regions()
    }
    val shape = RoundedCornerShape(4.dp)
    BoxWithConstraints(
        modifier = Modifier.size(width = 22.dp, height = 32.dp)
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape),
    ) {
        regions.forEach { region ->
            val rect = region.rect
            Box(
                modifier = Modifier.size(
                    width = maxWidth * rect.width,
                    height = maxHeight * rect.height,
                ).offset(
                    x = maxWidth * rect.left,
                    y = maxHeight * rect.top,
                ).background(colorResource(region.type.colorRes)),
            )
        }
    }
}
