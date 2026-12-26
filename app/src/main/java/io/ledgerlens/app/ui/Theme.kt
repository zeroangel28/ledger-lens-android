package io.ledgerlens.app.ui

import android.app.Activity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

// Every role is set on purpose: an omitted one falls back to Material's purple baseline (switch tracks, sheets, cards).
private val light = lightColorScheme(
    primary = Color(0xFF3346C2), onPrimary = Color.White, primaryContainer = Color(0xFFDFE3FF), onPrimaryContainer = Color(0xFF101C66), inversePrimary = Color(0xFFB3BFFF),
    secondary = Color(0xFF4F587F), onSecondary = Color.White, secondaryContainer = Color(0xFFDCE1FA), onSecondaryContainer = Color(0xFF17204D),
    tertiary = Color(0xFF7A4B00), onTertiary = Color.White, tertiaryContainer = Color(0xFFFBECCB), onTertiaryContainer = Color(0xFF3D2500),
    error = Color(0xFFB3261E), onError = Color.White, errorContainer = Color(0xFFFCE4E1), onErrorContainer = Color(0xFF5F1412),
    background = Color(0xFFF5F6FB), onBackground = Color(0xFF151929), surface = Color(0xFFF5F6FB), onSurface = Color(0xFF151929),
    surfaceVariant = Color(0xFFE6E9F3), onSurfaceVariant = Color(0xFF4A5169), surfaceTint = Color(0xFF3346C2), inverseSurface = Color(0xFF2A2F42), inverseOnSurface = Color(0xFFF1F3FA),
    outline = Color(0xFF737A95), outlineVariant = Color(0xFFCCD1E1), surfaceBright = Color(0xFFFBFBFE), surfaceDim = Color(0xFFD6DAE7),
    surfaceContainerLowest = Color.White, surfaceContainerLow = Color(0xFFFBFBFE), surfaceContainer = Color(0xFFECEEF7), surfaceContainerHigh = Color(0xFFF1F3FA), surfaceContainerHighest = Color(0xFFE0E4F0)
)
private val dark = darkColorScheme(
    primary = Color(0xFFB3BFFF), onPrimary = Color(0xFF16236F), primaryContainer = Color(0xFF2D3C99), onPrimaryContainer = Color(0xFFE0E4FF), inversePrimary = Color(0xFF3346C2),
    secondary = Color(0xFFC1C7E4), onSecondary = Color(0xFF2A3152), secondaryContainer = Color(0xFF2E3763), onSecondaryContainer = Color(0xFFE0E4FF),
    tertiary = Color(0xFFFFD08A), onTertiary = Color(0xFF422C00), tertiaryContainer = Color(0xFF4A3510), onTertiaryContainer = Color(0xFFFFE3B8),
    error = Color(0xFFFFB4AB), onError = Color(0xFF5F1412), errorContainer = Color(0xFF6E1D18), onErrorContainer = Color(0xFFFFDAD5),
    background = Color(0xFF0F111A), onBackground = Color(0xFFE9EBF6), surface = Color(0xFF0F111A), onSurface = Color(0xFFE9EBF6),
    surfaceVariant = Color(0xFF242839), onSurfaceVariant = Color(0xFFBEC3D9), surfaceTint = Color(0xFFB3BFFF), inverseSurface = Color(0xFFE9EBF6), inverseOnSurface = Color(0xFF2A2F42),
    outline = Color(0xFF8389A5), outlineVariant = Color(0xFF373C52), surfaceBright = Color(0xFF343950), surfaceDim = Color(0xFF0F111A),
    surfaceContainerLowest = Color(0xFF0A0C13), surfaceContainerLow = Color(0xFF161924), surfaceContainer = Color(0xFF1A1D2A), surfaceContainerHigh = Color(0xFF222637), surfaceContainerHighest = Color(0xFF2C3144)
)

/** Meanings Material has no role for. Success is never the brand color, so a status cannot be mistaken for decoration. */
@Immutable internal data class LensColors(val hero: Color, val onHero: Color, val heroMuted: Color, val success: Color, val warning: Color,
    /** Market moves only. Which one means "up" is the user's choice, so the sign is always written out too. */
    val red: Color, val green: Color, val heroRed: Color, val heroGreen: Color)
private val lightExtra = LensColors(Color(0xFF1B2457), Color.White, Color(0xFFC3CBF3), Color(0xFF1A6B45), Color(0xFF7A4B00), Color(0xFFC0202B), Color(0xFF0B7340), Color(0xFFFFA8A2), Color(0xFF86E3B0))
private val darkExtra = LensColors(Color(0xFF222C6B), Color.White, Color(0xFFC3CBF3), Color(0xFF83D6A8), Color(0xFFFFD08A), Color(0xFFFF9A94), Color(0xFF6FDCA2), Color(0xFFFFA8A2), Color(0xFF86E3B0))
internal val LocalLensColors = staticCompositionLocalOf { lightExtra }

internal fun isLensDark(mode: String?, systemDark: Boolean): Boolean =
    mode == "dark" || (mode != "light" && systemDark)

@Composable fun LensTheme(mode: String, content: @Composable () -> Unit) {
    val isDark = isLensDark(mode, isSystemInDarkTheme())
    val view = LocalView.current
    if (!view.isInEditMode) SideEffect {
        (view.context as? Activity)?.let { activity ->
            WindowCompat.getInsetsController(activity.window, view).apply {
                isAppearanceLightStatusBars = !isDark
                isAppearanceLightNavigationBars = !isDark
            }
        }
    }
    CompositionLocalProvider(LocalLensColors provides if (isDark) darkExtra else lightExtra) { MaterialTheme(colorScheme = if (isDark) dark else light, typography = Typography(
        headlineLarge = androidx.compose.ui.text.TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.SemiBold, fontSize = 34.sp, lineHeight = 42.sp),
        titleLarge = androidx.compose.ui.text.TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 22.sp, lineHeight = 30.sp),
        bodyLarge = androidx.compose.ui.text.TextStyle(fontSize = 16.sp, lineHeight = 24.sp),
        bodyMedium = androidx.compose.ui.text.TextStyle(fontSize = 14.sp, lineHeight = 21.sp),
        labelLarge = androidx.compose.ui.text.TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 14.sp, lineHeight = 20.sp)
    ), content = content) }
}
