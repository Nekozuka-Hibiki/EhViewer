package com.hippo.ehviewer.ui.settings

import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Material 3 interpolates list item shape changes with the fast spatial spring (damping 0.6),
 * which can overshoot a zero-radius corner when a press is reversed quickly. Use a tween for the
 * item shape morph only, scoped to these preference rows. Same workaround as InstallerX-Revived's
 * ListItemMotion.
 */
private class ListItemMotionScheme(delegate: MotionScheme) : MotionScheme by delegate {
    override fun <T> fastSpatialSpec(): FiniteAnimationSpec<T> = tween(durationMillis = 180)
}

@Composable
internal fun ListItemMotion(content: @Composable () -> Unit) {
    val motionScheme = MaterialTheme.motionScheme
    val listItemMotionScheme = remember(motionScheme) { ListItemMotionScheme(motionScheme) }
    MaterialTheme(motionScheme = listItemMotionScheme, content = content)
}

/** M3 list items keep a fixed 56/72 dp minimum height that does not follow the system font scale. */
@Composable
internal fun adaptiveListItemMinHeight(hasSummary: Boolean): Dp {
    val base = if (hasSummary) 72.dp else 56.dp
    return (base * LocalDensity.current.fontScale).coerceAtLeast(48.dp)
}

/**
 * M3 Expressive row backing every preference item.
 *
 * Backed by [ListItem] so the row gets the expressive container shape morph on press,
 * the M3 list item rhythm (56/72 dp minimum height that follows font scale) and standard
 * ripple, while keeping the previous title/summary typography from the old preference theme.
 */
@Composable
fun Preference(
    title: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    icon: @Composable (() -> Unit)? = null,
    summary: @Composable (() -> Unit)? = null,
    widgetContainer: @Composable (() -> Unit)? = null,
    onClick: (() -> Unit)? = null,
) {
    val headline: @Composable () -> Unit = {
        ProvideTextStyle(value = MaterialTheme.typography.titleMedium) {
            title()
        }
    }
    val rowModifier = modifier.heightIn(min = adaptiveListItemMinHeight(summary != null))
    ListItemMotion {
        if (onClick != null) {
            ListItem(
                onClick = onClick,
                modifier = rowModifier,
                enabled = enabled,
                leadingContent = icon,
                trailingContent = widgetContainer,
                supportingContent = summary,
                content = headline,
            )
        } else {
            ListItem(
                modifier = rowModifier,
                enabled = enabled,
                leadingContent = icon,
                trailingContent = widgetContainer,
                supportingContent = summary,
                content = headline,
            )
        }
    }
}
