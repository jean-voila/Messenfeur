package fr.messenfeur.app.ui.appearance

import androidx.compose.animation.Crossfade
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalContext
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade
import fr.messenfeur.core.Messenfeur
import fr.messenfeur.core.ffi.BubbleColorsRecord
import fr.messenfeur.core.ffi.ConversationAppearanceRecord
import fr.messenfeur.core.ffi.LookRecord
import fr.messenfeur.core.ffi.WallpaperRecord
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal fun UInt.color() = Color(toInt())

/** Whether the interface is dark, from its surface. */
@Composable
internal fun isDarkInterface(): Boolean = MaterialTheme.colorScheme.surface.luminance() < 0.5f

/** The look of this appearance (light or dark). */
@Composable
internal fun ConversationAppearanceRecord.current(): LookRecord = if (isDarkInterface()) dark else light

/**
 * The area the account's bubble gradient spans, in window coordinates: the screen in a
 * conversation, the card in a preview. A bubble shows the part of the gradient behind it, so
 * colors move as messages scroll, as on Instagram.
 */
internal val LocalGradientFrame = compositionLocalOf<MutableState<Rect>?> { null }

/** Messages are drawn over a wallpaper: small text sits on a veil to stay readable. */
internal val LocalOnWallpaper = compositionLocalOf { false }

/** The account's bubble colors in a themed conversation; `null` for the app's own. */
internal val LocalOutgoingColors = compositionLocalOf<List<Color>?> { null }

/** Marks this element as the frame bubble gradients span. */
@Composable
internal fun Modifier.gradientFrame(frame: MutableState<Rect>): Modifier =
    onGloballyPositioned { frame.value = it.boundsInWindow() }

@Composable
internal fun rememberGradientFrame(): MutableState<Rect> = remember { mutableStateOf(Rect.Zero) }

/**
 * Fills [shape] with the account's bubble colors: one color, or the part of the gradient that
 * lies behind the bubble in its frame.
 */
@Composable
internal fun Modifier.bubbleFill(colors: List<Color>, shape: Shape): Modifier {
    if (colors.size < 2) return background(colors.firstOrNull() ?: Color.Transparent, shape)
    val frame = LocalGradientFrame.current
    val top = remember { androidx.compose.runtime.mutableFloatStateOf(0f) }
    return onGloballyPositioned { top.floatValue = it.positionInWindow().y }
        .drawWithCache {
            val area = frame?.value?.takeIf { it.height > 0f }
            val start = (area?.top ?: top.floatValue) - top.floatValue
            val end = (area?.bottom ?: (top.floatValue + size.height)) - top.floatValue
            val brush = Brush.verticalGradient(colors, startY = start, endY = end)
            val outline = shape.createOutline(size, layoutDirection, this)
            onDrawBehind { drawOutline(outline, brush) }
        }
}

/**
 * The interface's colors for a conversation with [bubbles]: the account's bubbles, the other
 * people's, and the accent of the send button, links and marks.
 */
internal fun ColorScheme.withBubbles(bubbles: BubbleColorsRecord?): ColorScheme {
    if (bubbles == null) return this
    val accent = bubbles.accent.color()
    val onAccent = if (accent.luminance() > 0.45f) Color(0xFF111114) else Color.White
    return copy(
        primary = accent,
        onPrimary = onAccent,
        primaryFixedDim = accent,
        onPrimaryFixed = onAccent,
        primaryContainer = bubbles.outgoing.firstOrNull()?.color() ?: primaryContainer,
        onPrimaryContainer = bubbles.outgoingText.color(),
        surfaceContainerHighest = bubbles.incoming.color(),
    )
}

/** Picture references from the core, as Coil loads them. */
internal fun pictureData(reference: String): String = when {
    reference.startsWith("asset:") -> "file:///android_asset/" + reference.removePrefix("asset:")
    else -> reference
}

/**
 * Draws a wallpaper behind the messages, as the theme gives it or under a veil with [dim].
 * Theme backgrounds from a link are kept by the core once loaded.
 */
@Composable
internal fun ChatWallpaper(wallpaper: WallpaperRecord?, messenfeur: Messenfeur?, modifier: Modifier = Modifier, dim: Boolean = false) {
    val dark = isDarkInterface()
    Crossfade(wallpaper, label = "Wallpaper", modifier = modifier) { shown ->
        Box(Modifier.fillMaxSize()) {
            when (shown) {
                null -> Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface))
                is WallpaperRecord.Color -> Box(Modifier.fillMaxSize().background(shown.color.color()))
                is WallpaperRecord.Gradient -> Box(Modifier.fillMaxSize().background(Brush.verticalGradient(shown.colors.map { it.color() })))
                is WallpaperRecord.Picture -> {
                    Box(Modifier.fillMaxSize().background(shown.color.color()))
                    val context = LocalContext.current
                    AsyncImage(
                        model = ImageRequest.Builder(context).data(pictureData(shown.reference)).crossfade(true).build(),
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                    if (dim) {
                        Box(Modifier.fillMaxSize().background(if (dark) Color.Black.copy(alpha = 0.5f) else Color.White.copy(alpha = 0.3f)))
                    }
                    val keep = shown.keepAs
                    if (keep != null && messenfeur != null && shown.reference.startsWith("https://")) {
                        LaunchedEffect(keep, shown.reference) { keepPicture(messenfeur, keep, shown.reference) }
                    }
                }
            }
        }
    }
}

/** Downloads a theme background once and hands it to the core, which keeps it encrypted. */
private suspend fun keepPicture(messenfeur: Messenfeur, id: String, link: String) {
    withContext(Dispatchers.IO) {
        runCatching {
            val connection = java.net.URL(link).openConnection() as java.net.HttpURLConnection
            try {
                connection.connectTimeout = 15_000
                connection.readTimeout = 30_000
                if (connection.responseCode in 200..299) {
                    val bytes = connection.inputStream.use { it.readBytes() }
                    if (bytes.isNotEmpty()) messenfeur.keepWallpaperImage(id, bytes, connection.contentType ?: "image/jpeg")
                }
            } finally {
                connection.disconnect()
            }
        }
    }
}
