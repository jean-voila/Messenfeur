package fr.messenfeur.app.ui.conversation

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.window.SecureFlagPolicy
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import fr.messenfeur.core.ffi.EphemeralViewMode
import fr.messenfeur.core.ffi.MessageContent
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.height
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.text.TextStyle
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
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import fr.messenfeur.app.media.Waveforms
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
                .combinedClickable(onClick = onOpen, onLongClick = onLongClick),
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

/** Speeds a voice message can play at, in the order the speed button cycles through. */
private val VoiceSpeeds = listOf(1f, 1.5f, 2f, 0.5f)

/** The speed chosen last, shared by every voice message until the app closes. */
private object VoiceSpeed {
    var value by mutableFloatStateOf(1f)
}

/**
 * A voice message or sound file: play button, a progress line that can be tapped or dragged to
 * move through the message, its length, and the playback speed. One player per bubble.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun VoiceAttachment(attachment: AttachmentRecord, bubbleColor: Color, messageId: String? = null, position: Int = 0) {
    val context = LocalContext.current
    // The waveform the core has, or the one measured here once the audio is reachable; it is
    // then stored in the core for next time.
    var levels by remember(attachment.waveform) { mutableStateOf(attachment.waveform) }
    LaunchedEffect(attachment.source, levels == null) {
        if (levels != null) return@LaunchedEffect
        val source = attachment.source ?: return@LaunchedEffect
        val app = context.applicationContext as fr.messenfeur.app.MessenfeurApp
        val measured = Waveforms.measure(context, source, app.readyMessenfeur()) ?: return@LaunchedEffect
        levels = measured
        if (messageId != null) runCatching { app.readyMessenfeur()?.setWaveform(messageId, position, measured) }
    }
    var player by remember { mutableStateOf<ExoPlayer?>(null) }
    var playing by remember { mutableStateOf(false) }
    var progress by remember { mutableFloatStateOf(0f) }
    var position by remember { mutableLongStateOf(0L) }
    var length by remember { mutableLongStateOf(attachment.durationMs?.toLong() ?: 0L) }
    // While a finger is on the progress line: where it points, from 0 to 1.
    var scrub by remember { mutableStateOf<Float?>(null) }
    var failed by remember { mutableStateOf(false) }
    val speed = VoiceSpeed.value

    DisposableEffect(attachment.source) {
        onDispose { player?.release(); player = null }
    }
    LaunchedEffect(player, speed) { player?.setPlaybackSpeed(speed) }
    LaunchedEffect(playing) {
        while (playing) {
            player?.let { active ->
                position = active.currentPosition
                active.duration.takeIf { it > 0 }?.let { length = it }
                progress = if (length > 0) (position.toFloat() / length).coerceIn(0f, 1f) else 0f
            }
            delay(50)
        }
    }

    fun preparedPlayer(): ExoPlayer? {
        player?.let { return it }
        val source = attachment.source ?: return null
        return ExoPlayer.Builder(context).setMediaSourceFactory((context.applicationContext as fr.messenfeur.app.MessenfeurApp).mediaSourceFactory()).build().also { created ->
            created.setMediaItem(MediaItem.fromUri(source))
            created.setPlaybackSpeed(VoiceSpeed.value)
            created.addListener(object : Player.Listener {
                override fun onIsPlayingChanged(isPlaying: Boolean) {
                    playing = isPlaying
                }

                override fun onPlaybackStateChanged(state: Int) {
                    if (state == Player.STATE_READY) created.duration.takeIf { it > 0 }?.let { length = it }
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
    }

    fun toggle() {
        val active = preparedPlayer() ?: return
        if (active.isPlaying) active.pause() else active.play()
    }

    fun seek(fraction: Float) {
        val target = fraction.coerceIn(0f, 1f)
        progress = target
        position = (target * length).toLong()
        preparedPlayer()?.seekTo(position)
    }

    val accent = LocalContentColor.current
    val enabled = attachment.source != null && !failed
    val shown = scrub ?: progress
    val shownPosition = scrub?.let { (it * length).toLong() } ?: position
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.widthIn(min = 220.dp, max = 280.dp)) {
        FilledIconButton(
            onClick = ::toggle,
            enabled = enabled,
            colors = IconButtonDefaults.filledIconButtonColors(
                containerColor = accent,
                contentColor = bubbleColor,
            ),
            modifier = Modifier.size(40.dp),
        ) {
            Icon(
                if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                contentDescription = stringResource(if (playing) R.string.conversation_pause else R.string.conversation_play),
            )
        }
        Column(Modifier.padding(start = 10.dp).weight(1f)) {
            val seekLabel = stringResource(R.string.conversation_voice_position)
            val canSeek = enabled && length > 0
            // A taller touch target than the line itself, so the line is easy to grab.
            Box(
                contentAlignment = Alignment.CenterStart,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(32.dp)
                    .semantics {
                        contentDescription = seekLabel
                        progressBarRangeInfo = ProgressBarRangeInfo(shown, 0f..1f)
                        if (canSeek) setProgress { value -> seek(value); true }
                    }
                    .pointerInput(canSeek) {
                        if (!canSeek) return@pointerInput
                        detectTapGestures { offset -> seek(offset.x / size.width) }
                    }
                    .pointerInput(canSeek) {
                        if (!canSeek) return@pointerInput
                        detectHorizontalDragGestures(
                            onDragStart = { offset -> scrub = (offset.x / size.width).coerceIn(0f, 1f) },
                            onDragEnd = { scrub?.let(::seek); scrub = null },
                            onDragCancel = { scrub = null },
                            onHorizontalDrag = { change, _ ->
                                change.consume()
                                scrub = (change.position.x / size.width).coerceIn(0f, 1f)
                            },
                        )
                    },
            ) {
                VoiceWaveform(
                    levels = levels,
                    progress = shown,
                    color = accent,
                    modifier = Modifier.fillMaxWidth().height(28.dp),
                )
                if (scrub != null) {
                    // Where the finger is.
                    BoxWithConstraints(Modifier.fillMaxWidth()) {
                        Box(
                            Modifier
                                .padding(start = (maxWidth - 3.dp) * shown)
                                .size(width = 3.dp, height = 28.dp)
                                .background(accent, CircleShape),
                        )
                    }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    when {
                        failed -> stringResource(R.string.conversation_media_failed)
                        playing || shownPosition > 0 -> formatDuration(shownPosition)
                        length > 0 -> formatDuration(length)
                        else -> stringResource(attachment.kind.labelRes)
                    },
                    style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.weight(1f),
                )
                val speedLabel = stringResource(R.string.conversation_voice_speed, speedText(speed))
                Surface(
                    onClick = {
                        VoiceSpeed.value = VoiceSpeeds[(VoiceSpeeds.indexOf(speed) + 1) % VoiceSpeeds.size]
                    },
                    enabled = enabled,
                    shape = CircleShape,
                    color = accent.copy(alpha = 0.16f),
                    contentColor = accent,
                    modifier = Modifier.semantics { contentDescription = speedLabel },
                ) {
                    AnimatedContent(
                        targetState = speed,
                        transitionSpec = {
                            (slideInVertically { it / 2 } + fadeIn()) togetherWith (slideOutVertically { -it / 2 } + fadeOut())
                        },
                        label = "Voice speed",
                    ) { shownSpeed ->
                        Text(
                            speedText(shownSpeed) + "×",
                            style = MaterialTheme.typography.labelMedium.merge(TextStyle(fontFeatureSettings = "tnum")),
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp),
                        )
                    }
                }
            }
        }
    }
}

/**
 * The waveform of a voice message as rounded bars, the part already played in full color. Until
 * the levels are known the bars lie flat; they rise into place once measured.
 */
@Composable
internal fun VoiceWaveform(levels: ByteArray?, progress: Float, color: Color, modifier: Modifier = Modifier) {
    val rise = remember { Animatable(if (levels != null) 1f else 0f) }
    val riseSpec = MaterialTheme.motionScheme.slowSpatialSpec<Float>()
    LaunchedEffect(levels != null) {
        if (levels != null) rise.animateTo(1f, riseSpec) else rise.snapTo(0f)
    }
    val played by animateFloatAsState(progress, MaterialTheme.motionScheme.fastEffectsSpec(), label = "Played")
    Canvas(modifier) {
        val count = levels?.size?.takeIf { it > 0 } ?: Waveforms.BARS
        val gap = 2.dp.toPx()
        val bar = ((size.width - gap * (count - 1)) / count).coerceAtLeast(1f)
        val minimum = bar
        for (index in 0 until count) {
            val level = levels?.let { (it[index].toInt() and 0xFF) / 255f } ?: 0f
            val height = minimum + (size.height - minimum) * level * rise.value
            val x = index * (bar + gap)
            val done = (index + 0.5f) / count <= played
            drawRoundRect(
                color = if (done) color else color.copy(alpha = 0.35f),
                topLeft = Offset(x, (size.height - height) / 2),
                size = Size(bar, height),
                cornerRadius = CornerRadius(bar / 2, bar / 2),
            )
        }
    }
}

/** 0.5 → "0.5" or "0,5" in French; whole numbers without decimals. */
private fun speedText(speed: Float): String =
    java.text.NumberFormat.getNumberInstance().apply { maximumFractionDigits = 1; minimumFractionDigits = 0 }.format(speed)

/** A shared post, reel, profile or page: its picture and title; a tap opens it. */
@Composable
internal fun LinkAttachment(attachment: AttachmentRecord, onLongClick: () -> Unit) {
    val context = LocalContext.current
    Column(
        modifier = Modifier
            .widthIn(max = MaxMediaWidth)
            .clip(RoundedCornerShape(14.dp))
            .combinedClickable(
                onClick = { attachment.remoteRef?.let { open(context, it) } },
                onLongClick = onLongClick,
                onLongClickLabel = stringResource(R.string.conversation_message_actions),
            )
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

/**
 * View-once, replayable or kept media. A tap opens it, as many times as the sender allowed;
 * the core counts the openings, so a view-once photo cannot be opened again here.
 */
@Composable
internal fun EphemeralAttachment(content: MessageContent.Ephemeral, mine: Boolean, onOpen: () -> Unit) {
    val openable = content.canOpen && !mine
    val label = stringResource(if (content.video) R.string.content_ephemeral_video else R.string.content_ephemeral_photo)
    val status = stringResource(
        when {
            mine -> R.string.conversation_ephemeral_sent
            openable && content.views > 0u -> R.string.conversation_ephemeral_replay
            openable -> R.string.conversation_ephemeral_tap
            content.views > 0u -> R.string.conversation_ephemeral_opened
            else -> R.string.conversation_ephemeral_unavailable
        },
    )
    val mode = stringResource(
        when (content.view) {
            EphemeralViewMode.ONCE -> R.string.conversation_ephemeral_once
            EphemeralViewMode.REPLAY -> R.string.conversation_ephemeral_replayable
            EphemeralViewMode.KEEP -> R.string.conversation_ephemeral_kept
        },
    )
    val accent = LocalContentColor.current
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .widthIn(min = 200.dp, max = 280.dp)
            .clip(RoundedCornerShape(14.dp))
            .clickable(enabled = openable, onClickLabel = status, role = Role.Button, onClick = onOpen)
            .padding(vertical = 2.dp),
    ) {
        Box(
            Modifier
                .size(40.dp)
                .background(if (openable) accent else accent.copy(alpha = 0.18f), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                when {
                    !openable -> Icons.Rounded.Timer
                    content.video -> Icons.Rounded.PlayArrow
                    else -> Icons.Rounded.Visibility
                },
                contentDescription = null,
                tint = if (openable) MaterialTheme.colorScheme.surface else accent,
                modifier = Modifier.size(22.dp),
            )
        }
        Column(Modifier.padding(start = 12.dp)) {
            Text(label, style = MaterialTheme.typography.labelLarge)
            Text(
                "$status · $mode",
                style = MaterialTheme.typography.bodySmall,
                color = accent.copy(alpha = 0.78f),
            )
        }
    }
}

/**
 * Full-screen photo (pinch to zoom, double tap to reset) or video with sound. An ephemeral
 * one is [secure]: screenshots and recordings show nothing, and it is not kept in memory.
 */
@Composable
fun MediaViewer(attachment: AttachmentRecord, onDismiss: () -> Unit, secure: Boolean = false) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
            securePolicy = if (secure) SecureFlagPolicy.SecureOn else SecureFlagPolicy.Inherit,
        ),
    ) {
        Surface(color = Color.Black, contentColor = Color.White, modifier = Modifier.fillMaxSize()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                val playable = attachment.kind == ContentKind.VIDEO || attachment.mimeType.startsWith("video/")
                if (playable) {
                    VideoPlayer(attachment, loop = attachment.kind == ContentKind.GIF)
                } else {
                    ZoomableImage(attachment, cached = !secure)
                }
                IconButton(onClick = onDismiss, modifier = Modifier.align(Alignment.TopStart).safeDrawingPadding().padding(8.dp)) {
                    Icon(Icons.Rounded.Close, contentDescription = stringResource(R.string.conversation_media_close))
                }
            }
        }
    }
}

@Composable
private fun ZoomableImage(attachment: AttachmentRecord, cached: Boolean) {
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    val context = LocalContext.current
    val source = attachment.source ?: attachment.previewRef
    val model = remember(source, cached) {
        if (cached) source else ImageRequest.Builder(context).data(source).memoryCachePolicy(CachePolicy.DISABLED).build()
    }
    AsyncImage(
        model = model,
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
        ExoPlayer.Builder(context).setMediaSourceFactory((context.applicationContext as fr.messenfeur.app.MessenfeurApp).mediaSourceFactory()).build().apply {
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
