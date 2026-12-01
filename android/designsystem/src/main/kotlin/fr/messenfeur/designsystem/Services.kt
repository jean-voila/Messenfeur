package fr.messenfeur.designsystem

import androidx.annotation.DrawableRes
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor

/** The services, as the design system knows them. The app maps its own types onto this. */
enum class ServiceStyle(@DrawableRes val glyph: Int?) {
    Instagram(R.drawable.ic_service_instagram),
    Signal(R.drawable.ic_service_signal),
    Telegram(R.drawable.ic_service_telegram),
    /** SMS has no brand: it uses the Material "sms" symbol and a deep teal. */
    Sms(null),
}

/**
 * Badge fills. Each service keeps the colours people know it by, with a white glyph: the
 * Instagram gradient, Signal blue, Telegram's sky blue, and a deep teal for SMS. They read the same on light and
 * dark surfaces, so both themes share them.
 */
@Immutable
data class ServiceColors(
    val instagram: Brush,
    val signal: Brush,
    val telegram: Brush,
    val sms: Brush,
    val onBadge: Color,
) {
    fun of(service: ServiceStyle): Brush = when (service) {
        ServiceStyle.Instagram -> instagram
        ServiceStyle.Signal -> signal
        ServiceStyle.Telegram -> telegram
        ServiceStyle.Sms -> sms
    }
}

/** Instagram's brand gradient, from the lower left (yellow) to the upper right (violet). */
private val InstagramGradient = Brush.linearGradient(
    0f to Color(0xFFFFD25E),
    0.25f to Color(0xFFFA7E1E),
    0.55f to Color(0xFFD62976),
    0.8f to Color(0xFF962FBF),
    1f to Color(0xFF4F5BD5),
    start = Offset(0f, Float.POSITIVE_INFINITY),
    end = Offset(Float.POSITIVE_INFINITY, 0f),
)

@Suppress("UNUSED_PARAMETER")
internal fun serviceColors(dark: Boolean) = ServiceColors(
    instagram = InstagramGradient,
    signal = SolidColor(Color(0xFF3A76F0)),
    telegram = SolidColor(Color(0xFF2AABEE)),
    sms = SolidColor(Color(0xFF0E7C86)),
    onBadge = Color.White,
)

val LocalServiceColors = staticCompositionLocalOf { serviceColors(dark = true) }
