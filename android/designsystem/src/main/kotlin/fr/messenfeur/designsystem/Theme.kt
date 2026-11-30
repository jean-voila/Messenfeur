package fr.messenfeur.designsystem

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

private val MessenfeurShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(32.dp),
)

/** Where the interface colors come from. */
enum class ColorSource {
    /** The Nuit palette (night blue). */
    Brand,
    /** The wallpaper colors chosen by Android (Material You), from Android 12. */
    Wallpaper,
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun MessenfeurTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    colorSource: ColorSource = ColorSource.Brand,
    typeface: TypefaceChoice = TypefaceChoice.GoogleSansFlex,
    fontWeight: Int = 400,
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val colorScheme = when {
        colorSource == ColorSource.Wallpaper && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ->
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        darkTheme -> NuitDark
        else -> NuitLight
    }
    CompositionLocalProvider(
        LocalServiceColors provides serviceColors(darkTheme),
        LocalBubbleTextStyle provides remember(typeface, fontWeight) { bubbleTextStyle(typeface, fontWeight) },
    ) {
        MaterialExpressiveTheme(
            colorScheme = colorScheme,
            motionScheme = MotionScheme.expressive(),
            typography = remember(typeface, fontWeight) { messenfeurTypography(typeface, fontWeight) },
            shapes = MessenfeurShapes,
            content = content,
        )
    }
}
