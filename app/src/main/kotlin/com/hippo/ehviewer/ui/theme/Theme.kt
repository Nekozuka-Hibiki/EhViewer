package com.hippo.ehviewer.ui.theme

import android.annotation.SuppressLint
import android.app.WallpaperManager
import android.content.Context
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.scrollbar.LocalScrollbarStyle
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import com.ehviewer.core.ui.component.scrollbarStyle
import com.ehviewer.core.util.isAtLeastOMR1
import com.ehviewer.core.util.isAtLeastS
import com.hippo.ehviewer.Settings
import com.hippo.ehviewer.collectAsState
import com.materialkolor.PaletteStyle
import com.materialkolor.dynamicColorScheme
import com.materialkolor.dynamiccolor.ColorSpec

private val DefaultSeedColor = Color(0xFF6750A4)

fun ColorScheme.amoled(amoled: Boolean) = if (amoled) {
    copy(
        surface = Color.Black,
        onSurface = Color.White,
        background = Color.Black,
        onBackground = Color.White,
    )
} else {
    this
}

@Composable
fun EhTheme(useDarkTheme: Boolean, content: @Composable () -> Unit) {
    val amoled by Settings.blackDarkTheme.collectAsState()
    val styleId by Settings.themePaletteStyle.collectAsState()
    val seed = rememberSeedColor()
    val target = remember(seed, useDarkTheme, styleId, amoled) {
        // Generate the scheme through the same 2025 spec on every device instead of
        // taking the platform scheme, so Android 12–15 look the same as Android 16.
        dynamicColorScheme(
            seedColor = seed,
            isDark = useDarkTheme,
            style = paletteStyleOf(styleId),
            specVersion = ColorSpec.SpecVersion.SPEC_2025,
        ).amoled(amoled && useDarkTheme)
    }
    val colors = target.animateAsState()

    MaterialExpressiveTheme(colorScheme = colors, motionScheme = CustomMotionScheme) {
        val scrollbarStyle = scrollbarStyle(color = MaterialTheme.colorScheme.primary)
        CompositionLocalProvider(
            LocalContentColor provides MaterialTheme.colorScheme.onBackground,
            LocalScrollbarStyle provides scrollbarStyle,
            content = content,
        )
    }
}

@Composable
fun Color.scrim() = copy(alpha = if (isSystemInDarkTheme()) 0.5f else 0.9f)

private fun paletteStyleOf(id: Int): PaletteStyle = when (id) {
    1 -> PaletteStyle.Vibrant
    2 -> PaletteStyle.Expressive
    3 -> PaletteStyle.Fidelity
    4 -> PaletteStyle.Monochrome
    else -> PaletteStyle.TonalSpot
}

@Composable
private fun rememberSeedColor(): Color {
    val context = LocalContext.current
    return remember(context) {
        when {
            isAtLeastS -> systemAccentColor(context) ?: DefaultSeedColor
            isAtLeastOMR1 -> wallpaperSeed(context) ?: DefaultSeedColor
            else -> DefaultSeedColor
        }
    }
}

@SuppressLint("InlinedApi")
private fun systemAccentColor(context: Context): Color? =
    runCatching { context.getColor(android.R.color.system_accent1_500) }.getOrNull()?.let { Color(it) }

@SuppressLint("NewApi")
private fun wallpaperSeed(context: Context): Color? = runCatching {
    WallpaperManager.getInstance(context)
        ?.getWallpaperColors(WallpaperManager.FLAG_SYSTEM)
        ?.primaryColor
        ?.toArgb()
}.getOrNull()?.let { Color(it) }

@Composable
private fun ColorScheme.animateAsState(): ColorScheme = copy(
    primary = animateColor(primary),
    onPrimary = animateColor(onPrimary),
    primaryContainer = animateColor(primaryContainer),
    onPrimaryContainer = animateColor(onPrimaryContainer),
    inversePrimary = animateColor(inversePrimary),
    secondary = animateColor(secondary),
    onSecondary = animateColor(onSecondary),
    secondaryContainer = animateColor(secondaryContainer),
    onSecondaryContainer = animateColor(onSecondaryContainer),
    tertiary = animateColor(tertiary),
    onTertiary = animateColor(onTertiary),
    tertiaryContainer = animateColor(tertiaryContainer),
    onTertiaryContainer = animateColor(onTertiaryContainer),
    background = animateColor(background),
    onBackground = animateColor(onBackground),
    surface = animateColor(surface),
    onSurface = animateColor(onSurface),
    surfaceVariant = animateColor(surfaceVariant),
    onSurfaceVariant = animateColor(onSurfaceVariant),
    surfaceTint = animateColor(surfaceTint),
    inverseSurface = animateColor(inverseSurface),
    inverseOnSurface = animateColor(inverseOnSurface),
    error = animateColor(error),
    onError = animateColor(onError),
    errorContainer = animateColor(errorContainer),
    onErrorContainer = animateColor(onErrorContainer),
    outline = animateColor(outline),
    outlineVariant = animateColor(outlineVariant),
    scrim = animateColor(scrim),
    surfaceBright = animateColor(surfaceBright),
    surfaceDim = animateColor(surfaceDim),
    surfaceContainer = animateColor(surfaceContainer),
    surfaceContainerHigh = animateColor(surfaceContainerHigh),
    surfaceContainerHighest = animateColor(surfaceContainerHighest),
    surfaceContainerLow = animateColor(surfaceContainerLow),
    surfaceContainerLowest = animateColor(surfaceContainerLowest),
    primaryFixed = animateColor(primaryFixed),
    primaryFixedDim = animateColor(primaryFixedDim),
    onPrimaryFixed = animateColor(onPrimaryFixed),
    onPrimaryFixedVariant = animateColor(onPrimaryFixedVariant),
    secondaryFixed = animateColor(secondaryFixed),
    secondaryFixedDim = animateColor(secondaryFixedDim),
    onSecondaryFixed = animateColor(onSecondaryFixed),
    onSecondaryFixedVariant = animateColor(onSecondaryFixedVariant),
    tertiaryFixed = animateColor(tertiaryFixed),
    tertiaryFixedDim = animateColor(tertiaryFixedDim),
    onTertiaryFixed = animateColor(onTertiaryFixed),
    onTertiaryFixedVariant = animateColor(onTertiaryFixedVariant),
)

@Composable
private fun animateColor(target: Color): Color = animateColorAsState(
    targetValue = target,
    animationSpec = spring(),
    label = "theme_color",
).value

// https://issuetracker.google.com/363892346
object CustomMotionScheme : MotionScheme by MotionScheme.expressive() {
    override fun <T> defaultSpatialSpec() = defaultEffectsSpec<T>()
}
