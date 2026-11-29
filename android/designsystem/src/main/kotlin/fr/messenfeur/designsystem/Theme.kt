package fr.messenfeur.designsystem

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalContext

/** Where the interface colors come from. */
enum class ColorSource {
    /** The Citron brand palette. */
    Brand,
    /** The wallpaper colors chosen by Android (Material You), from Android 12. */
    Wallpaper,
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun MessenfeurTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    colorSource: ColorSource = ColorSource.Brand,
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val colorScheme = when {
        colorSource == ColorSource.Wallpaper && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ->
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        darkTheme -> CitronDark
        else -> CitronLight
    }
    CompositionLocalProvider(LocalServiceColors provides serviceColors(darkTheme)) {
        MaterialExpressiveTheme(
            colorScheme = colorScheme,
            motionScheme = MotionScheme.expressive(),
            typography = MessenfeurTypography,
            content = content,
        )
    }
}
