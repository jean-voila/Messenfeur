package fr.messenfeur.designsystem

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color

/**
 * Nuit, the Messenfeur palette: an acid night blue. The identity's tokens are below and in
 * `design/IDENTITY.md`. In the app, the dark scheme sets the brand blue on neutral graphite
 * surfaces (no blue background), with a deeper periwinkle and the account's own bubbles in a
 * dark ultramarine.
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
    // Light periwinkle with dark navy on it (Material's tone 80 and 20): selected controls and
    // filled buttons stay crisp on graphite.
    primary = Color(0xFFBCC2FF),
    onPrimary = Color(0xFF0E1477),
    primaryContainer = Color(0xFF2125AE),
    onPrimaryContainer = Color(0xFFE3E5FF),
    inversePrimary = Color(0xFF2A2DC0),
    secondary = Color(0xFFC3C5DD),
    onSecondary = Color(0xFF2C2F42),
    secondaryContainer = Color(0xFF2B2D3D),
    onSecondaryContainer = Color(0xFFDFE1F9),
    tertiary = Color(0xFFD6FF3D),
    onTertiary = Color(0xFF1E2600),
    tertiaryContainer = Color(0xFF3B4A00),
    onTertiaryContainer = Color(0xFFE8FF9A),
    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005),
    errorContainer = Color(0xFF93000A),
    onErrorContainer = Color(0xFFFFDAD6),
    background = Color(0xFF111114),
    onBackground = Color(0xFFE5E4EA),
    surface = Color(0xFF111114),
    onSurface = Color(0xFFE5E4EA),
    surfaceVariant = Color(0xFF45464F),
    onSurfaceVariant = Color(0xFFC6C5D0),
    surfaceTint = Color(0xFFBCC2FF),
    inverseSurface = Color(0xFFE5E4EA),
    inverseOnSurface = Color(0xFF2F3036),
    outline = Color(0xFF90909A),
    outlineVariant = Color(0xFF45464F),
    scrim = Color(0xFF000000),
    surfaceBright = Color(0xFF37373D),
    surfaceDim = Color(0xFF111114),
    surfaceContainerLowest = Color(0xFF0C0C0F),
    surfaceContainerLow = Color(0xFF19191D),
    surfaceContainer = Color(0xFF1D1D22),
    surfaceContainerHigh = Color(0xFF28282D),
    surfaceContainerHighest = Color(0xFF333338),
    primaryFixed = Color(0xFFDFE1FF),
    primaryFixedDim = Color(0xFFBCC2FF),
    onPrimaryFixed = Color(0xFF000569),
    onPrimaryFixedVariant = Color(0xFF2125AE),
)

val NuitLight: ColorScheme = lightColorScheme(
    primary = Color(0xFF2A2DC0),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFD2D5FF),
    onPrimaryContainer = Color(0xFF0C0F66),
    inversePrimary = Color(0xFFAEB5FF),
    secondary = Color(0xFF4F5385),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFD5D8F5),
    onSecondaryContainer = Color(0xFF1A1D4A),
    tertiary = Color(0xFF4E6100),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFD6FF3D),
    onTertiaryContainer = Color(0xFF1E2600),
    error = Color(0xFFBA1A1A),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFFDAD6),
    onErrorContainer = Color(0xFF93000A),
    background = Color(0xFFF3F4FD),
    onBackground = Color(0xFF0B0D2E),
    surface = Color(0xFFF3F4FD),
    onSurface = Color(0xFF0B0D2E),
    surfaceVariant = Color(0xFFE1E2F5),
    onSurfaceVariant = Color(0xFF45486A),
    surfaceTint = Color(0xFF2A2DC0),
    inverseSurface = Color(0xFF1A1D4A),
    inverseOnSurface = Color(0xFFECEEFB),
    outline = Color(0xFF75789C),
    outlineVariant = Color(0xFFC5C7E3),
    scrim = Color(0xFF000000),
    surfaceBright = Color(0xFFF3F4FD),
    surfaceDim = Color(0xFFD2D4EB),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFECEDFB),
    surfaceContainer = Color(0xFFE5E7F8),
    surfaceContainerHigh = Color(0xFFDFE1F4),
    surfaceContainerHighest = Color(0xFFD9DBF0),
    primaryFixed = Color(0xFFDFE1FF),
    primaryFixedDim = Color(0xFFBCC2FF),
    onPrimaryFixed = Color(0xFF000569),
    onPrimaryFixedVariant = Color(0xFF2125AE),
)
