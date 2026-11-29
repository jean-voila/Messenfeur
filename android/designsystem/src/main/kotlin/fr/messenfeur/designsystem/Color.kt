package fr.messenfeur.designsystem

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color

/**
 * Citron, the Messenfeur brand palette: an acid yellow on near-black olive surfaces, with a
 * teal accent. Built from the seed #E4F25A with Material's fidelity scheme, then adjusted so
 * the brand yellow stays the primary color in dark theme.
 */
object Citron {
    val Seed = Color(0xFFE4F25A)
}

val CitronDark: ColorScheme = darkColorScheme(
    primary = Color(0xFFE4F25A),
    onPrimary = Color(0xFF2F3300),
    primaryContainer = Color(0xFF454B00),
    onPrimaryContainer = Color(0xFFDEEC55),
    inversePrimary = Color(0xFF5C6300),
    secondary = Color(0xFFC6CB88),
    onSecondary = Color(0xFF2F3300),
    secondaryContainer = Color(0xFF484C17),
    onSecondaryContainer = Color(0xFFE2E8A2),
    tertiary = Color(0xFF86D2DC),
    onTertiary = Color(0xFF00363C),
    tertiaryContainer = Color(0xFF004F57),
    onTertiaryContainer = Color(0xFFA6EEF9),
    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005),
    errorContainer = Color(0xFF93000A),
    onErrorContainer = Color(0xFFFFDAD6),
    background = Color(0xFF13140B),
    onBackground = Color(0xFFE5E3D3),
    surface = Color(0xFF13140B),
    onSurface = Color(0xFFE5E3D3),
    surfaceVariant = Color(0xFF474835),
    onSurfaceVariant = Color(0xFFC8C8B0),
    surfaceTint = Color(0xFFC2D03A),
    inverseSurface = Color(0xFFE5E3D3),
    inverseOnSurface = Color(0xFF313126),
    outline = Color(0xFF92927C),
    outlineVariant = Color(0xFF474835),
    scrim = Color(0xFF000000),
    surfaceBright = Color(0xFF393A2F),
    surfaceDim = Color(0xFF13140B),
    surfaceContainerLowest = Color(0xFF0E0F06),
    surfaceContainerLow = Color(0xFF1C1C12),
    surfaceContainer = Color(0xFF202016),
    surfaceContainerHigh = Color(0xFF2A2B20),
    surfaceContainerHighest = Color(0xFF35352A),
    primaryFixed = Color(0xFFDEEC55),
    primaryFixedDim = Color(0xFFC2D03A),
    onPrimaryFixed = Color(0xFF1A1D00),
    onPrimaryFixedVariant = Color(0xFF454B00),
)

val CitronLight: ColorScheme = lightColorScheme(
    primary = Color(0xFF5C6300),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFE4F25A),
    onPrimaryContainer = Color(0xFF454B00),
    inversePrimary = Color(0xFFC2D03A),
    secondary = Color(0xFF5D622A),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFE2E8A2),
    onSecondaryContainer = Color(0xFF454A14),
    tertiary = Color(0xFF126872),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFACF4FF),
    onTertiaryContainer = Color(0xFF004F57),
    error = Color(0xFFBA1A1A),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFFDAD6),
    onErrorContainer = Color(0xFF93000A),
    background = Color(0xFFFCFAE9),
    onBackground = Color(0xFF1C1C12),
    surface = Color(0xFFFCFAE9),
    onSurface = Color(0xFF1C1C12),
    surfaceVariant = Color(0xFFE4E4CB),
    onSurfaceVariant = Color(0xFF474835),
    surfaceTint = Color(0xFF5C6300),
    inverseSurface = Color(0xFF313126),
    inverseOnSurface = Color(0xFFF3F1E1),
    outline = Color(0xFF787863),
    outlineVariant = Color(0xFFC8C8B0),
    scrim = Color(0xFF000000),
    surfaceBright = Color(0xFFFCFAE9),
    surfaceDim = Color(0xFFDCDBCB),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF6F4E4),
    surfaceContainer = Color(0xFFF0EEDE),
    surfaceContainerHigh = Color(0xFFEAE9D9),
    surfaceContainerHighest = Color(0xFFE5E3D3),
    primaryFixed = Color(0xFFDEEC55),
    primaryFixedDim = Color(0xFFC2D03A),
    onPrimaryFixed = Color(0xFF1A1D00),
    onPrimaryFixedVariant = Color(0xFF454B00),
)
