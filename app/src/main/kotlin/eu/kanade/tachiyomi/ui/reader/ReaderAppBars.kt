package eu.kanade.tachiyomi.ui.reader

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsIgnoringVisibility
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material3.BottomAppBarDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.ehviewer.core.i18n.R
import com.hippo.ehviewer.ui.main.NavigationIcon
import com.ramcosta.composedestinations.navigation.DestinationsNavigator
import eu.kanade.tachiyomi.ui.reader.setting.ReaderNavPosition

private val animationSpec = tween<IntOffset>(200)

@Composable
context(navigator: DestinationsNavigator)
fun BoxScope.ReaderAppBars(
    visible: Boolean,
    title: String,
    isRtl: Boolean,
    showSeekBar: Boolean,
    navPosition: ReaderNavPosition,
    navHeight: Int,
    currentPage: Int,
    totalPages: Int,
    onSliderValueChange: (Int) -> Unit,
    onClickSettings: () -> Unit,
    thumbnailBar: (@Composable () -> Unit)? = null,
    autoPlay: Boolean = false,
    onToggleAutoPlay: () -> Unit = {},
    autoInterval: Int = 5,
    onAdjustAutoInterval: (Int) -> Unit = {},
    onClickPageActions: (() -> Unit)? = null,
) {
    val backgroundColor = BottomAppBarDefaults.containerColor.copy(alpha = if (isSystemInDarkTheme()) 0.9f else 0.95f)
    var topBarHeight by remember { mutableIntStateOf(0) }
    var bottomBarHeight by remember { mutableIntStateOf(0) }
    val topBarHeightDp = with(LocalDensity.current) { topBarHeight.toDp() }
    val bottomBarHeightDp = with(LocalDensity.current) { bottomBarHeight.toDp() }

    AnimatedVisibility(
        visible = visible,
        modifier = Modifier.windowInsetsPadding(WindowInsets.systemBarsIgnoringVisibility.only(WindowInsetsSides.Horizontal)).align(Alignment.TopStart),
        enter = slideInVertically(initialOffsetY = { -it }, animationSpec = animationSpec),
        exit = slideOutVertically(targetOffsetY = { -it }, animationSpec = animationSpec),
    ) {
        TopAppBar(
            modifier = Modifier.onSizeChanged { topBarHeight = it.height },
            title = { Text(text = title, maxLines = 2, overflow = TextOverflow.Ellipsis) },
            colors = TopAppBarDefaults.topAppBarColors(containerColor = backgroundColor),
            navigationIcon = { NavigationIcon() },
            actions = {
                if (onClickPageActions != null) {
                    IconButton(onClick = onClickPageActions, shapes = IconButtonDefaults.shapes()) {
                        Icon(
                            imageVector = Icons.Default.MoreVert,
                            contentDescription = stringResource(id = R.string.page_actions),
                        )
                    }
                }
            },
            // Keep the measured height constant while system bars animate in/out,
            // otherwise the vertical navigator recomputes its height mid-transition.
            windowInsets = WindowInsets.systemBarsIgnoringVisibility.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
        )
    }

    if (showSeekBar && totalPages > 1 && navPosition.isVertical) {
        val isLeft = navPosition == ReaderNavPosition.LEFT
        // Mirror Mihon's vertical navigator proportions: the percentage applies to a unit made
        // of a 40dp top button + card + 40dp bottom button with 8dp outer padding; we have no
        // chapter buttons, so reserve 24dp on each end as spacing to keep the same feel.
        val reserved = 24.dp
        AnimatedVisibility(
            visible = visible,
            modifier = Modifier
                .windowInsetsPadding(WindowInsets.systemBarsIgnoringVisibility.only(WindowInsetsSides.Horizontal))
                .padding(
                    start = 8.dp,
                    end = 8.dp,
                    top = topBarHeightDp + reserved,
                    bottom = bottomBarHeightDp + reserved,
                )
                .align(if (isLeft) Alignment.BottomStart else Alignment.BottomEnd),
            enter = slideInHorizontally(initialOffsetX = { if (isLeft) -it else it }, animationSpec = animationSpec),
            exit = slideOutHorizontally(targetOffsetX = { if (isLeft) -it else it }, animationSpec = animationSpec),
        ) {
            BoxWithConstraints {
                val fraction = navHeight.coerceIn(75, 100) / 100f
                val cardHeight = ((maxHeight + reserved * 2) * fraction - reserved * 2)
                    .coerceAtLeast(120.dp)
                VerticalChapterNavigator(
                    currentPage = currentPage,
                    totalPages = totalPages,
                    onSliderValueChange = onSliderValueChange,
                    containerColor = backgroundColor,
                    modifier = Modifier.height(cardHeight),
                )
            }
        }
    }

    AnimatedVisibility(
        visible = visible,
        modifier = Modifier.windowInsetsPadding(WindowInsets.systemBarsIgnoringVisibility.only(WindowInsetsSides.Horizontal)).align(Alignment.BottomStart),
        enter = slideInVertically(initialOffsetY = { it }, animationSpec = animationSpec),
        exit = slideOutVertically(targetOffsetY = { it }, animationSpec = animationSpec),
    ) {
        Column(
            modifier = Modifier.onSizeChanged { bottomBarHeight = it.height },
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            thumbnailBar?.invoke()
            if (showSeekBar && totalPages > 1 && !navPosition.isVertical) {
                ChapterNavigator(
                    isRtl = isRtl,
                    currentPage = currentPage,
                    totalPages = totalPages,
                    onSliderValueChange = onSliderValueChange,
                    containerColor = backgroundColor,
                )
            }
            BottomReaderBar(
                onClickSettings = onClickSettings,
                containerColor = backgroundColor,
                autoPlay = autoPlay,
                onToggleAutoPlay = onToggleAutoPlay,
            )
        }
    }

    // Compact speed pill right below the top bar while auto page turning / scroll is
    // active and the reader menu is open. Kept out of the bottom Column so it never
    // changes measured bottomBarHeight (and thus never jolts the vertical navigator).
    AnimatedVisibility(
        visible = visible && autoPlay,
        modifier = Modifier
            .align(Alignment.TopCenter)
            .windowInsetsPadding(WindowInsets.systemBarsIgnoringVisibility.only(WindowInsetsSides.Horizontal))
            .padding(top = topBarHeightDp + 8.dp),
    ) {
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = backgroundColor,
            tonalElevation = 4.dp,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(horizontal = 4.dp),
            ) {
                IconButton(
                    onClick = { onAdjustAutoInterval(-1) },
                    enabled = autoInterval > 1,
                    modifier = Modifier.size(36.dp),
                    shapes = IconButtonDefaults.shapes(),
                ) {
                    Icon(
                        imageVector = Icons.Default.Remove,
                        contentDescription = stringResource(id = R.string.auto_speed_faster),
                    )
                }
                Text(
                    text = stringResource(id = R.string.auto_page_turning_interval_value, autoInterval),
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.padding(horizontal = 6.dp),
                )
                IconButton(
                    onClick = { onAdjustAutoInterval(1) },
                    enabled = autoInterval < 30,
                    modifier = Modifier.size(36.dp),
                    shapes = IconButtonDefaults.shapes(),
                ) {
                    Icon(
                        imageVector = Icons.Default.Add,
                        contentDescription = stringResource(id = R.string.auto_speed_slower),
                    )
                }
            }
        }
    }
}
