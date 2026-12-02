package com.landpoint.app.ui.theme

import android.app.Activity
import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import com.landpoint.app.data.SettingsRepository

// Every role is named. Six were named before, and the rest came from
// lightColorScheme()'s purple defaults — which is why cards, outlines and
// containers never looked like they belonged to the same app as the buttons.

private val LightColors = lightColorScheme(
    primary = Green40,
    onPrimary = Color.White,
    primaryContainer = Green90,
    onPrimaryContainer = Green10,
    secondary = Brown40,
    onSecondary = Color.White,
    secondaryContainer = Brown90,
    onSecondaryContainer = Brown10,
    tertiary = Sand40,
    onTertiary = Color.White,
    tertiaryContainer = Sand90,
    onTertiaryContainer = Sand10,
    error = ErrorRed,
    onError = Color.White,
    errorContainer = ErrorContainer,
    onErrorContainer = OnErrorContainer,
    background = Neutral98,
    onBackground = Neutral10,
    surface = Neutral98,
    onSurface = Neutral10,
    surfaceVariant = Neutral92,
    onSurfaceVariant = Neutral30,
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Neutral96,
    surfaceContainer = Neutral94,
    surfaceContainerHigh = Neutral92,
    surfaceContainerHighest = Neutral90,
    surfaceTint = Green40,
    inverseSurface = Neutral20,
    inverseOnSurface = Neutral96,
    inversePrimary = Green80,
    outline = Outline,
    outlineVariant = OutlineVariant,
    scrim = Color.Black
)

private val DarkColors = darkColorScheme(
    primary = Green80,
    onPrimary = Green20,
    primaryContainer = Green30,
    onPrimaryContainer = Green90,
    secondary = Brown80,
    onSecondary = Brown20,
    secondaryContainer = Brown30,
    onSecondaryContainer = Brown90,
    tertiary = Sand80,
    onTertiary = Sand20,
    tertiaryContainer = Sand30,
    onTertiaryContainer = Sand90,
    error = ErrorRedDark,
    onError = OnErrorDark,
    errorContainer = ErrorContainerDark,
    onErrorContainer = OnErrorContainerDark,
    background = Neutral6,
    onBackground = Neutral90,
    surface = Neutral6,
    onSurface = Neutral90,
    surfaceVariant = Neutral30,
    onSurfaceVariant = Neutral80,
    surfaceContainerLowest = Color.Black,
    surfaceContainerLow = Neutral10,
    surfaceContainer = Neutral12,
    surfaceContainerHigh = Neutral17,
    surfaceContainerHighest = Neutral22,
    surfaceTint = Green80,
    inverseSurface = Neutral90,
    inverseOnSurface = Neutral20,
    inversePrimary = Green40,
    outline = OutlineDark,
    outlineVariant = OutlineVariantDark,
    scrim = Color.Black
)

/**
 * Roles the Material 3 scheme has no slot for: the semantic feedback triple
 * and the map-overlay tokens (docs/DESIGN_SYSTEM.md §2.1). Provided alongside
 * `MaterialTheme.colorScheme` through [LocalLandColors]; components read both.
 */
data class LandExtendedColors(
    val success: Color,
    val onSuccess: Color,
    val successContainer: Color,
    val warning: Color,
    val onWarning: Color,
    val warningContainer: Color,
    val info: Color,
    /** Middle step of a quality/signal ramp (see Color.kt); no container pair. */
    val fair: Color,
    val accent: Color,
    val mapOverlayFill: Color,
    val mapOverlayLine: Color,
    val mapOverlayVertex: Color,
    val mapOverlayVertexRing: Color,
    val mapOverlayVertexActive: Color,
    val mapOverlayAccuracy: Color,
    val mapOverlayCrosshair: Color
)

/** Light-theme extended colors; [accent] aliases the scheme's primary. */
fun lightLandExtendedColors(scheme: ColorScheme = LightColors): LandExtendedColors = LandExtendedColors(
    success = Success,
    onSuccess = OnSuccess,
    successContainer = SuccessContainer,
    warning = Warning,
    onWarning = OnWarning,
    warningContainer = WarningContainer,
    info = Info,
    fair = Fair,
    accent = scheme.primary,
    mapOverlayFill = MapOverlayFill,
    mapOverlayLine = MapOverlayLine,
    mapOverlayVertex = MapOverlayVertex,
    mapOverlayVertexRing = MapOverlayVertexRing,
    mapOverlayVertexActive = MapOverlayVertexActive,
    mapOverlayAccuracy = MapOverlayAccuracy,
    mapOverlayCrosshair = MapOverlayCrosshair
)

/** Dark-theme (OLED) extended colors; same aliasing rule for [accent]. */
fun darkLandExtendedColors(scheme: ColorScheme = DarkColors): LandExtendedColors = LandExtendedColors(
    success = SuccessDark,
    onSuccess = OnSuccessDark,
    successContainer = SuccessContainerDark,
    warning = WarningDark,
    onWarning = OnWarningDark,
    warningContainer = WarningContainerDark,
    info = InfoDark,
    fair = FairDark,
    accent = scheme.primary,
    mapOverlayFill = MapOverlayFillDark,
    mapOverlayLine = MapOverlayLineDark,
    mapOverlayVertex = MapOverlayVertexDark,
    mapOverlayVertexRing = MapOverlayVertexRingDark,
    mapOverlayVertexActive = MapOverlayVertexActiveDark,
    mapOverlayAccuracy = MapOverlayAccuracyDark,
    mapOverlayCrosshair = MapOverlayCrosshairDark
)

/**
 * The extended roles, theme-resolved. Defaults to the light set so previews
 * and tests that never enter [LandPointTheme] still resolve.
 */
val LocalLandColors = staticCompositionLocalOf { lightLandExtendedColors() }

@Composable
fun LandPointTheme(
    darkMode: SettingsRepository.DarkMode = SettingsRepository.DarkMode.SYSTEM,
    dynamicColor: Boolean = false,
    content: @Composable () -> Unit
) {
    val darkTheme = when (darkMode) {
        SettingsRepository.DarkMode.SYSTEM -> isSystemInDarkTheme()
        SettingsRepository.DarkMode.LIGHT -> false
        SettingsRepository.DarkMode.DARK -> true
    }

    val context = LocalContext.current
    val colorScheme = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }
        darkTheme -> DarkColors
        else -> LightColors
    }

    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as Activity).window
            val controller = WindowCompat.getInsetsController(window, view)
            controller.isAppearanceLightStatusBars = !darkTheme
            // The bottom bar puts content directly behind the system navigation
            // bar, so its icons have to follow the theme too or they vanish.
            controller.isAppearanceLightNavigationBars = !darkTheme
        }
    }

    val landColors = if (darkTheme) {
        darkLandExtendedColors(colorScheme)
    } else {
        lightLandExtendedColors(colorScheme)
    }

    CompositionLocalProvider(LocalLandColors provides landColors) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = LandPointTypography,
            shapes = LandPointShapes,
            content = content
        )
    }
}
