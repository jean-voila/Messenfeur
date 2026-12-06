package fr.messenfeur.app.ui.appearance

import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import fr.messenfeur.app.R
import fr.messenfeur.app.ui.common.CircleIconButton
import java.io.ByteArrayOutputStream
import kotlin.math.roundToInt

/** The part of a picture kept as a wallpaper, in the picture's pixels. */
internal data class WallpaperCrop(val left: Int, val top: Int, val width: Int, val height: Int)

/**
 * Frames a photo for a conversation's wallpaper: the photo moves and zooms under a frame with the
 * screen's proportions, and only the framed part is kept.
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun WallpaperCropper(picture: Bitmap, onCancel: () -> Unit, onDone: (WallpaperCrop) -> Unit) {
    val window = LocalWindowInfo.current.containerSize
    val aspect = if (window.width > 0 && window.height > 0) window.width.toFloat() / window.height else 9f / 19.5f
    val image = remember(picture) { picture.asImageBitmap() }
    val width = picture.width.toFloat()
    val height = picture.height.toFloat()
    val description = stringResource(R.string.appearance_crop_title)
    Dialog(
        onDismissRequest = onCancel,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Surface(color = Color.Black, contentColor = Color.White, modifier = Modifier.fillMaxSize()) {
            BoxWithConstraints(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
                val density = LocalDensity.current
                // The frame: as large as fits between the top button and the bottom one.
                val frame = with(density) {
                    val areaWidth = maxWidth.toPx() - 48.dp.toPx()
                    val areaTop = 88.dp.toPx()
                    val areaHeight = maxHeight.toPx() - areaTop - 104.dp.toPx()
                    val frameWidth = minOf(areaWidth, areaHeight * aspect)
                    val frameHeight = frameWidth / aspect
                    val left = (maxWidth.toPx() - frameWidth) / 2f
                    val top = areaTop + (areaHeight - frameHeight) / 2f
                    Rect(left, top, left + frameWidth, top + frameHeight)
                }
                val fill = maxOf(frame.width / width, frame.height / height)
                var scale by remember(picture, frame) { mutableFloatStateOf(fill) }
                var offset by remember(picture, frame) {
                    mutableStateOf(Offset(frame.center.x - width * fill / 2f, frame.center.y - height * fill / 2f))
                }
                fun place(newScale: Float, newOffset: Offset) {
                    val shown = newScale.coerceIn(fill, fill * 6f)
                    scale = shown
                    offset = Offset(
                        keepCovering(newOffset.x, frame.left, frame.right, width * shown),
                        keepCovering(newOffset.y, frame.top, frame.bottom, height * shown),
                    )
                }
                val corner = with(density) { 28.dp.toPx() }
                val stroke = with(density) { 2.dp.toPx() }
                Canvas(
                    Modifier.fillMaxSize()
                        .semantics { contentDescription = description }
                        .pointerInput(picture, frame) {
                            detectTransformGestures { centroid, pan, zoom, _ ->
                                val next = (scale * zoom).coerceIn(fill, fill * 6f)
                                val ratio = next / scale
                                place(next, centroid - (centroid - offset) * ratio + pan)
                            }
                        }
                        .pointerInput(picture, frame) {
                            // A double tap goes back to the whole frame filled.
                            detectTapGestures(onDoubleTap = {
                                place(fill, Offset(frame.center.x - width * fill / 2f, frame.center.y - height * fill / 2f))
                            })
                        },
                ) {
                    drawImage(
                        image,
                        dstOffset = IntOffset(offset.x.roundToInt(), offset.y.roundToInt()),
                        dstSize = IntSize((width * scale).roundToInt(), (height * scale).roundToInt()),
                        filterQuality = FilterQuality.Medium,
                    )
                    val outside = Path.combine(
                        PathOperation.Difference,
                        Path().apply { addRect(Rect(Offset.Zero, Size(size.width, size.height))) },
                        Path().apply { addRoundRect(RoundRect(frame, CornerRadius(corner))) },
                    )
                    drawPath(outside, Color.Black.copy(alpha = 0.62f))
                    drawRoundRect(
                        Color.White,
                        topLeft = frame.topLeft,
                        size = frame.size,
                        cornerRadius = CornerRadius(corner),
                        style = Stroke(stroke),
                    )
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 16.dp),
                ) {
                    CircleIconButton(onClick = onCancel, container = Color.White.copy(alpha = 0.16f), contentColor = Color.White) {
                        Icon(Icons.Rounded.Close, stringResource(R.string.conversation_cancel))
                    }
                    Text(description, style = MaterialTheme.typography.titleLarge)
                }
                Button(
                    onClick = {
                        val left = ((frame.left - offset.x) / scale).roundToInt().coerceIn(0, picture.width - 1)
                        val top = ((frame.top - offset.y) / scale).roundToInt().coerceIn(0, picture.height - 1)
                        val cropWidth = (frame.width / scale).roundToInt().coerceIn(1, picture.width - left)
                        val cropHeight = (frame.height / scale).roundToInt().coerceIn(1, picture.height - top)
                        onDone(WallpaperCrop(left, top, cropWidth, cropHeight))
                    },
                    shapes = ButtonDefaults.shapes(),
                    colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color(0xFF111114)),
                    modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 28.dp),
                ) {
                    Text(stringResource(R.string.appearance_crop_done))
                }
            }
        }
    }
}

/**
 * The picture's start along one axis, kept so that it covers the frame from [start] to [end].
 * At the smallest zoom the picture is exactly as large as the frame, and rounding can leave it a
 * fraction of a pixel smaller: it is then centred instead of clamped to an empty range.
 */
internal fun keepCovering(position: Float, start: Float, end: Float, extent: Float): Float {
    val lowest = end - extent
    return if (lowest <= start) position.coerceIn(lowest, start) else (start + end - extent) / 2f
}

/** A photo from the picker, at most 2400 pixels on its longest side, ready to frame. */
internal fun wallpaperPicture(context: android.content.Context, uri: Uri): Bitmap {
    val source = ImageDecoder.createSource(context.contentResolver, uri)
    return ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
        val longest = maxOf(info.size.width, info.size.height)
        if (longest > 2400) {
            val scale = 2400f / longest
            decoder.setTargetSize((info.size.width * scale).toInt(), (info.size.height * scale).toInt())
        }
        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
    }
}

/** The framed part of [picture] as a wallpaper: at most 2000 pixels tall, as JPEG. */
internal fun croppedWallpaper(picture: Bitmap, crop: WallpaperCrop): ByteArray {
    val shrink = minOf(1f, 2000f / crop.height)
    val matrix = android.graphics.Matrix().apply { setScale(shrink, shrink) }
    val part = Bitmap.createBitmap(picture, crop.left, crop.top, crop.width, crop.height, matrix, true)
    return ByteArrayOutputStream().use { output ->
        part.compress(Bitmap.CompressFormat.JPEG, 88, output)
        if (part !== picture) part.recycle()
        output.toByteArray()
    }
}
