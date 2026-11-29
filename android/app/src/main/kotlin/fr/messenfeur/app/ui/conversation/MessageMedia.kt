package fr.messenfeur.app.ui.conversation

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AttachFile
import androidx.compose.material.icons.rounded.BrokenImage
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Gif
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.net.toUri
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.compose.PlayerSurface
import coil3.compose.AsyncImage
import fr.messenfeur.app.R
import fr.messenfeur.app.ui.common.labelRes
import fr.messenfeur.core.ffi.AttachmentRecord
import fr.messenfeur.core.ffi.ContentKind
import kotlinx.coroutines.delay

/** Kinds drawn on their own, outside the coloured bubble, like the services' own apps do. */
internal val AttachmentRecord.standsAlone: Boolean
    get() = kind == ContentKind.PHOTO || kind == ContentKind.VIDEO || kind == ContentKind.GIF || kind == ContentKind.STICKER

/** Where the bytes come from: on the device when they are there, else the service's URL. */
private val AttachmentRecord.source: String?
    get() = localUri ?: remoteRef

private val MaxMediaWidth = 240.dp

/** Width-over-height ratio, kept within reason so a very tall picture does not fill the screen. */
private fun AttachmentRecord.ratio(): Float {
    val w = width?.toFloat() ?: return 1f
    val h = height?.toFloat()?.takeIf { it > 0f } ?: return 1f
    return (w / h).coerceIn(0.5f, 2f)
}

/** A photo, video, GIF or sticker. A tap opens photos and videos in the viewer. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun StandaloneMedia(attachment: AttachmentRecord, shape: Shape, onOpen: () -> Unit, onLongClick: () -> Unit) {
    val label = stringResource(attachment.kind.labelRes)
    val description = attachment.fileName?.takeIf(String::isNotBlank) ?: label
    val broken = rememberVectorPainter(Icons.Rounded.BrokenImage)
    if (attachment.kind == ContentKind.STICKER) {
        AsyncImage(
            model = attachment.source,
            contentDescription = description,
            error = broken,
            contentScale = ContentScale.Fit,
            modifier = Modifier
                .size(144.dp)
                .combinedClickable(onClick = {}, onLongClick = onLongClick),
        )
        return
    }
    val animatedVideo = attachment.kind == ContentKind.GIF && attachment.mimeType.startsWith("video/")
    val picture = when {
        attachment.kind == ContentKind.VIDEO || animatedVideo -> attachment.previewRef
        else -> attachment.source ?: attachment.previewRef
    }
    Box(
        modifier = Modifier
            .width(MaxMediaWidth)
            .aspectRatio(attachment.ratio())
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .combinedClickable(onClick = onOpen, onLongClick = onLongClick, onClickLabel = label),
        contentAlignment = Alignment.Center,
    ) {
        AsyncImage(
            model = picture,
            contentDescription = description,
            error = broken,
            fallback = broken,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
        )
        when {
            attachment.kind == ContentKind.VIDEO -> PlayMark()
            animatedVideo -> Icon(Icons.Rounded.Gif, contentDescription = null, tint = Color.White, modifier = Modifier.size(40.dp))
        }
        attachment.durationMs?.takeIf { attachment.kind == ContentKind.VIDEO }?.let { duration ->
            Text(
                formatDuration(duration.toLong()),
                style = MaterialTheme.typography.labelMedium,
                color = Color.White,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(8.dp)
                    .background(Color.Black.copy(alpha = 0.5f), RoundedCornerShape(8.dp))
                    .padding(horizontal = 6.dp, vertical = 2.dp),
            )
        }
    }
}

@Composable
private fun PlayMark() {
    Box(
        modifier = Modifier.size(52.dp).background(Color.Black.copy(alpha = 0.45f), CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Icon(Icons.Rounded.PlayArrow, contentDescription = null, tint = Color.White, modifier = Modifier.size(32.dp))
    }
}

/** A voice message or sound file: play button, progress, and length. One player per bubble. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun VoiceAttachment(attachment: AttachmentRecord, mine: Boolean) {
    val context = LocalContext.current
    var player by remember { mutableStateOf<ExoPlayer?>(null) }
    var playing by remember { mutableStateOf(false) }
    var progress by remember { mutableFloatStateOf(0f) }
    var position by remember { mutableLongStateOf(0L) }
    var failed by remember { mutableStateOf(false) }
    val total = attachment.durationMs?.toLong()

    DisposableEffect(attachment.source) {
        onDispose { player?.release(); player = null }
    }
    LaunchedEffect(playing) {
        while (playing) {
            player?.let { active ->
                position = active.currentPosition
                val length = active.duration.takeIf { it > 0 } ?: total ?: 0L
                progress = if (length > 0) (position.toFloat() / length).coerceIn(0f, 1f) else 0f
            }
            delay(100)
        }
    }

    fun toggle() {
        val source = attachment.source ?: return
        val active = player ?: ExoPlayer.Builder(context).build().also { created ->
            created.setMediaItem(MediaItem.fromUri(source))
            created.addListener(object : Player.Listener {
                override fun onIsPlayingChanged(isPlaying: Boolean) {
                    playing = isPlaying
                }

                override fun onPlaybackStateChanged(state: Int) {
                    if (state == Player.STATE_ENDED) {
                        created.pause()
                        created.seekTo(0)
                        progress = 0f
                        position = 0
                    }
                }

                override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                    failed = true
                    playing = false
                }
            })
            created.prepare()
            player = created
        }
        if (active.isPlaying) active.pause() else active.play()
    }

    val accent = LocalContentColor.current
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.widthIn(min = 200.dp, max = 260.dp)) {
        FilledIconButton(
            onClick = ::toggle,
            enabled = attachment.source != null && !failed,
            colors = IconButtonDefaults.filledIconButtonColors(
                containerColor = accent,
                contentColor = if (mine) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHighest,
            ),
            modifier = Modifier.size(40.dp),
        ) {
            Icon(
                if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                contentDescription = stringResource(if (playing) R.string.conversation_pause else R.string.conversation_play),
            )
        }
        Column(Modifier.padding(start = 10.dp).weight(1f)) {
            LinearWavyProgressIndicator(
                progress = { progress },
                color = accent,
                trackColor = accent.copy(alpha = 0.3f),
                modifier = Modifier.fillMaxWidth(),
            )
            Text(
                when {
                    failed -> stringResource(R.string.conversation_media_failed)
                    playing || position > 0 -> formatDuration(position)
                    total != null -> formatDuration(total)
                    else -> stringResource(attachment.kind.labelRes)
                },
                style = MaterialTheme.typography.labelSmall,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
    }
}

/** A shared post, reel, profile or page: its picture and title; a tap opens it. */
@Composable
internal fun LinkAttachment(attachment: AttachmentRecord) {
    val context = LocalContext.current
    Column(
        modifier = Modifier
            .widthIn(max = MaxMediaWidth)
            .clip(RoundedCornerShape(14.dp))
            .clickable(enabled = attachment.remoteRef != null) { attachment.remoteRef?.let { open(context, it) } }
            .padding(bottom = 4.dp),
    ) {
        attachment.previewRef?.let { picture ->
            AsyncImage(
                model = picture,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .width(MaxMediaWidth)
                    .aspectRatio(attachment.ratio())
                    .clip(RoundedCornerShape(14.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh),
            )
        }
        Text(
            attachment.fileName?.takeIf(String::isNotBlank) ?: stringResource(R.string.content_link),
            style = MaterialTheme.typography.labelLarge,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 6.dp),
        )
    }
}

/** A file Messenfeur has no player for: its name, and a tap hands it to another app. */
@Composable
internal fun FileAttachment(attachment: AttachmentRecord) {
    val context = LocalContext.current
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .clickable(enabled = attachment.source != null) { attachment.source?.let { open(context, it) } }
            .padding(vertical = 4.dp),
    ) {
        Icon(Icons.Rounded.AttachFile, contentDescription = null, modifier = Modifier.size(20.dp))
        Text(
            attachment.fileName?.takeIf(String::isNotBlank) ?: stringResource(attachment.kind.labelRes),
            style = MaterialTheme.typography.labelLarge,
            modifier = Modifier.padding(start = 8.dp),
        )
    }
}

/** View-once or replayable media: named, never opened here, since viewing it is reported. */
@Composable
internal fun EphemeralNotice(video: Boolean) {
    Column(Modifier.widthIn(max = 260.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.Timer, contentDescription = null, modifier = Modifier.size(20.dp))
            Text(
                stringResource(if (video) R.string.content_ephemeral_video else R.string.content_ephemeral_photo),
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.padding(start = 8.dp),
            )
        }
        Text(
            stringResource(R.string.conversation_ephemeral_hint),
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(top = 4.dp),
        )
    }
}

/** Full-screen photo (pinch to zoom, double tap to reset) or video with sound. */
@Composable
fun MediaViewer(attachment: AttachmentRecord, onDismiss: () -> Unit) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Surface(color = Color.Black, contentColor = Color.White, modifier = Modifier.fillMaxSize()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                val playable = attachment.kind == ContentKind.VIDEO || attachment.mimeType.startsWith("video/")
                if (playable) {
                    VideoPlayer(attachment, loop = attachment.kind == ContentKind.GIF)
                } else {
                    ZoomableImage(attachment)
                }
                IconButton(onClick = onDismiss, modifier = Modifier.align(Alignment.TopStart).safeDrawingPadding().padding(8.dp)) {
                    Icon(Icons.Rounded.Close, contentDescription = stringResource(R.string.conversation_media_close))
                }
            }
        }
    }
}

@Composable
private fun ZoomableImage(attachment: AttachmentRecord) {
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    AsyncImage(
        model = attachment.source ?: attachment.previewRef,
        contentDescription = attachment.fileName ?: stringResource(attachment.kind.labelRes),
        error = rememberVectorPainter(Icons.Rounded.BrokenImage),
        contentScale = ContentScale.Fit,
        modifier = Modifier
            .fillMaxSize()
            .pointerInput(Unit) {
                detectTransformGestures { _, pan, zoom, _ ->
                    scale = (scale * zoom).coerceIn(1f, 5f)
                    offset = if (scale == 1f) Offset.Zero else offset + pan
                }
            }
            .pointerInput(Unit) { detectTapGestures(onDoubleTap = { scale = 1f; offset = Offset.Zero }) }
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                translationX = offset.x
                translationY = offset.y
            },
    )
}

@androidx.annotation.OptIn(UnstableApi::class)
@Composable
private fun VideoPlayer(attachment: AttachmentRecord, loop: Boolean) {
    val context = LocalContext.current
    val source = attachment.source ?: return
    val player = remember(source) {
        ExoPlayer.Builder(context).build().apply {
            setMediaItem(MediaItem.fromUri(source))
            repeatMode = if (loop) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
            playWhenReady = true
            prepare()
        }
    }
    var playing by remember { mutableStateOf(true) }
    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                playing = isPlaying
            }
        }
        player.addListener(listener)
        onDispose {
            player.removeListener(listener)
            player.release()
        }
    }
    val pauseLabel = stringResource(if (playing) R.string.conversation_pause else R.string.conversation_play)
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(attachment.ratio())
            .semantics { contentDescription = pauseLabel }
            .clickable {
                if (player.playbackState == Player.STATE_ENDED) player.seekTo(0)
                if (player.isPlaying) player.pause() else player.play()
            },
    ) {
        PlayerSurface(player = player, modifier = Modifier.fillMaxSize())
        if (!playing) PlayMark()
    }
}

private fun open(context: Context, target: String) {
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, target.toUri()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (_: ActivityNotFoundException) {
        // Nothing on the device opens it; the bubble stays as it is.
    }
}

internal fun formatDuration(milliseconds: Long): String {
    val seconds = milliseconds / 1000
    return "%d:%02d".format(seconds / 60, seconds % 60)
}
