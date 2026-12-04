package fr.messenfeur.designsystem

import androidx.annotation.DrawableRes
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RadialGradientShader
import androidx.compose.ui.graphics.Shader
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.SolidColor

/** The services, as the design system knows them. The app maps its own types onto this. */
enum class ServiceStyle(@DrawableRes val glyph: Int?) {
    Instagram(R.drawable.ic_service_instagram),
    Messenger(R.drawable.ic_service_messenger),
    Signal(R.drawable.ic_service_signal),
    Telegram(R.drawable.ic_service_telegram),
    WhatsApp(R.drawable.ic_service_whatsapp),
    /** SMS has no brand: it uses the Material "sms" symbol and a deep teal. */
    Sms(null),
}

/**
 * Badge fills. Each service keeps the colours people know it by, with a white glyph: the
 * Instagram gradient, Messenger's blue bubble on white, Signal blue, Telegram's sky blue,
 * WhatsApp green, and a deep teal for SMS. They read the same on light and dark surfaces, so both themes share them.
 */
@Immutable
data class ServiceColors(
    val instagram: Brush,
    val messenger: Brush,
    val signal: Brush,
    val telegram: Brush,
    val whatsapp: Brush,
    val sms: Brush,
    val onBadge: Color,
    /** Messenger's mark is its blue bubble on white, not a white glyph. */
    val messengerGlyph: Color,
) {
    fun of(service: ServiceStyle): Brush = when (service) {
        ServiceStyle.Instagram -> instagram
        ServiceStyle.Messenger -> messenger
        ServiceStyle.Signal -> signal
        ServiceStyle.Telegram -> telegram
        ServiceStyle.WhatsApp -> whatsapp
        ServiceStyle.Sms -> sms
    }
}

/**
 * Instagram's current gradient, radial from the lower left like its app icon: yellow, orange,
 * magenta, purple, violet.
 */
private val InstagramGradient = object : ShaderBrush() {
    override fun createShader(size: Size): Shader = RadialGradientShader(
        center = Offset(size.width * 0.28f, size.height * 1.0f),
        radius = size.maxDimension * 1.2f,
        colors = listOf(
            Color(0xFFFFD600),
            Color(0xFFFF7A00),
            Color(0xFFFF0069),
            Color(0xFFD300C5),
            Color(0xFF7638FA),
        ),
        colorStops = listOf(0f, 0.18f, 0.42f, 0.7f, 1f),
    )
}

@Suppress("UNUSED_PARAMETER")
internal fun serviceColors(dark: Boolean) = ServiceColors(
    instagram = InstagramGradient,
    messenger = SolidColor(Color.White),
    signal = SolidColor(Color(0xFF3A76F0)),
    telegram = SolidColor(Color(0xFF2AABEE)),
    whatsapp = SolidColor(Color(0xFF1DAA61)),
    sms = SolidColor(Color(0xFF0E7C86)),
    onBadge = Color.White,
    messengerGlyph = Color(0xFF0084FF),
)

val LocalServiceColors = staticCompositionLocalOf { serviceColors(dark = true) }
