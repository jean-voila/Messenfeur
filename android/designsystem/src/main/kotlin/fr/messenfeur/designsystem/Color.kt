package fr.messenfeur.designsystem

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color

/**
 * Nuit, the Messenfeur brand palette: an acid night blue. Dark surfaces are the night blues of
 * the Feur family (`#05061C` to `#1A1D4A`), the brand color is an electric periwinkle that keeps
 * 7.5:1 on the background, and an acid lime is the one accent. Tokens and rules are in
 * `design/IDENTITY.md`.
 */
object Nuit {
    /** Electric ultramarine: logo base, filled shapes. */
    val Ultramarine = Color(0xFF2B2FD6)
    /** Brand color on dark backgrounds. */
    val Acid = Color(0xFF8C96FF)
    /** The single accent. */
    val Lime = Color(0xFFD6FF3D)
    val Night = Color(0xFF05061C)
}

val NuitDark: ColorScheme = darkColorScheme(
    primary = Color(0xFF8C96FF),
    onPrimary = Color(0xFF0A0C5C),
    primaryContainer = Color(0xFF2B2FD6),
    onPrimaryContainer = Color(0xFFE3E5FF),
    inversePrimary = Color(0xFF3437E0),
    secondary = Color(0xFFB7BBDD),
    onSecondary = Color(0xFF1F2350),
    secondaryContainer = Color(0xFF262A63),
    onSecondaryContainer = Color(0xFFDADDFF),
    tertiary = Color(0xFFD6FF3D),
    onTertiary = Color(0xFF1E2600),
    tertiaryContainer = Color(0xFF3B4A00),
    onTertiaryContainer = Color(0xFFE8FF9A),
    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005),
    errorContainer = Color(0xFF93000A),
    onErrorContainer = Color(0xFFFFDAD6),
    background = Color(0xFF05061C),
    onBackground = Color(0xFFECEEFB),
    surface = Color(0xFF05061C),
    onSurface = Color(0xFFECEEFB),
    surfaceVariant = Color(0xFF2C3170),
    onSurfaceVariant = Color(0xFFB7BBDD),
    surfaceTint = Color(0xFF8C96FF),
    inverseSurface = Color(0xFFECEEFB),
    inverseOnSurface = Color(0xFF1A1D4A),
    outline = Color(0xFF6A6FA6),
    outlineVariant = Color(0xFF2C3170),
    scrim = Color(0xFF000000),
    surfaceBright = Color(0xFF2A2E62),
    surfaceDim = Color(0xFF05061C),
    surfaceContainerLowest = Color(0xFF020311),
    surfaceContainerLow = Color(0xFF0A0C2A),
    surfaceContainer = Color(0xFF0D0F33),
    surfaceContainerHigh = Color(0xFF151848),
    surfaceContainerHighest = Color(0xFF1F2358),
    primaryFixed = Color(0xFFDFE1FF),
    primaryFixedDim = Color(0xFFBCC2FF),
    onPrimaryFixed = Color(0xFF000569),
    onPrimaryFixedVariant = Color(0xFF2B2FD6),
)

val NuitLight: ColorScheme = lightColorScheme(
    primary = Color(0xFF3437E0),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFDFE1FF),
    onPrimaryContainer = Color(0xFF10137A),
    inversePrimary = Color(0xFFBCC2FF),
    secondary = Color(0xFF4F5385),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFDEE0FA),
    onSecondaryContainer = Color(0xFF1A1D4A),
    tertiary = Color(0xFF4E6100),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFD6FF3D),
    onTertiaryContainer = Color(0xFF1E2600),
    error = Color(0xFFBA1A1A),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFFDAD6),
    onErrorContainer = Color(0xFF93000A),
    background = Color(0xFFF6F6FF),
    onBackground = Color(0xFF0B0D2E),
    surface = Color(0xFFF6F6FF),
    onSurface = Color(0xFF0B0D2E),
    surfaceVariant = Color(0xFFE1E2F5),
    onSurfaceVariant = Color(0xFF45486A),
    surfaceTint = Color(0xFF3437E0),
    inverseSurface = Color(0xFF1A1D4A),
    inverseOnSurface = Color(0xFFECEEFB),
    outline = Color(0xFF75789C),
    outlineVariant = Color(0xFFC5C7E3),
    scrim = Color(0xFF000000),
    surfaceBright = Color(0xFFF6F6FF),
    surfaceDim = Color(0xFFD7D8EE),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFEFF0FF),
    surfaceContainer = Color(0xFFE9EAFB),
    surfaceContainerHigh = Color(0xFFE3E4F6),
    surfaceContainerHighest = Color(0xFFDDDEF2),
    primaryFixed = Color(0xFFDFE1FF),
    primaryFixedDim = Color(0xFFBCC2FF),
    onPrimaryFixed = Color(0xFF000569),
    onPrimaryFixedVariant = Color(0xFF2B2FD6),
)
