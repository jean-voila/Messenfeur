package fr.messenfeur.app.ui.conversation

import android.media.MediaDataSource
import android.media.MediaPlayer
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import kotlinx.coroutines.delay
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitLongPressOrCancellation
import androidx.compose.foundation.layout.offset
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import fr.messenfeur.app.R
import fr.messenfeur.core.ffi.OutgoingMedia

internal enum class VoiceRecording { Holding, Locked }

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun VoiceHoldButton(
    mode: VoiceRecording?,
    level: Float,
    onStart: () -> Boolean,
    onLock: () -> Unit,
    onStop: () -> Unit,
    onCancel: () -> Unit,
) {
    val start by rememberUpdatedState(onStart)
    val lock by rememberUpdatedState(onLock)
    val stop by rememberUpdatedState(onStop)
    val cancel by rememberUpdatedState(onCancel)
    val currentMode by rememberUpdatedState(mode)
    val feedback = LocalHapticFeedback.current
    val label = stringResource(if (mode == null) R.string.conversation_hold_record else R.string.conversation_stop_recording)
    val colors = MaterialTheme.colorScheme
    val motion = MaterialTheme.motionScheme
    var lockProgress by remember { mutableFloatStateOf(0f) }
    val container by animateColorAsState(
        if (mode == null) colors.secondaryContainer else colors.error,
        motion.fastEffectsSpec(),
        label = "Record color",
    )
    val foreground by animateColorAsState(
        if (mode == null) colors.onSecondaryContainer else colors.onError,
        motion.fastEffectsSpec(),
        label = "Record icon color",
    )
    val scale by animateFloatAsState(
        if (mode == null) 1f else 1.10f + level * 0.13f,
        motion.fastSpatialSpec(),
        label = "Recording response",
    )
    val toggle = {
        if (mode != null) stop()
        else if (start()) lock()
        true
    }
    Box(
        modifier = Modifier.size(48.dp)
            .semantics {
                role = Role.Button
                contentDescription = label
                onClick(action = toggle)
            }
            .onKeyEvent { event ->
                if (event.type == KeyEventType.KeyUp && event.key in setOf(Key.Enter, Key.Spacebar, Key.DirectionCenter)) toggle()
                else false
            }
            .focusable()
            .pointerInput(feedback) {
                val cancelDistance = 56.dp.toPx()
                val lockDistance = 64.dp.toPx()
                awaitEachGesture {
                    val down = awaitFirstDown()
                    if (currentMode == VoiceRecording.Locked) return@awaitEachGesture
                    val hold = awaitLongPressOrCancellation(down.id) ?: return@awaitEachGesture
                    if (!start()) return@awaitEachGesture
                    feedback.performHapticFeedback(HapticFeedbackType.LongPress)
                    hold.consume()
                    var finished = false
                    try {
                        while (true) {
                            val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                            if (change.isConsumed) break
                            change.consume()
                            val left = (hold.position.x - change.position.x).coerceAtLeast(0f)
                            val up = (hold.position.y - change.position.y).coerceAtLeast(0f)
                            lockProgress = if (up > left) (up / lockDistance).coerceIn(0f, 1f) else 0f
                            if (left >= cancelDistance && left >= up) {
                                feedback.performHapticFeedback(HapticFeedbackType.Reject)
                                break
                            }
                            if (up >= lockDistance && up > left) {
                                finished = true
                                lock()
                                feedback.performHapticFeedback(HapticFeedbackType.Confirm)
                                break
                            }
                            if (!change.pressed) {
                                finished = true
                                stop()
                                break
                            }
                        }
                    } finally {
                        lockProgress = 0f
                        if (!finished) cancel()
                    }
                }
            }
            .then(if (mode == VoiceRecording.Locked) Modifier.clickable(onClick = onStop) else Modifier),
    ) {
        Surface(
            shape = CircleShape,
            color = container,
            contentColor = foreground,
            modifier = Modifier.matchParentSize().graphicsLayer { scaleX = scale; scaleY = scale },
        ) {
            Box(contentAlignment = Alignment.Center) {
                AnimatedContent(targetState = mode == VoiceRecording.Locked, label = "Recording control") { locked ->
                    Icon(if (locked) Icons.Rounded.Stop else Icons.Rounded.Mic, contentDescription = null)
                }
            }
        }
        AnimatedVisibility(
            visible = mode == VoiceRecording.Holding,
            enter = fadeIn() + scaleIn(initialScale = 0.70f),
            exit = fadeOut() + scaleOut(targetScale = 0.80f),
            modifier = Modifier.align(Alignment.TopCenter).offset(y = (-51).dp)
                .graphicsLayer { translationY = -10.dp.toPx() * lockProgress },
        ) {
            Surface(shape = MaterialTheme.shapes.large, color = colors.inverseSurface, contentColor = colors.inverseOnSurface) {
                androidx.compose.foundation.layout.Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                ) {
                    Icon(Icons.Rounded.Lock, contentDescription = stringResource(R.string.conversation_slide_lock), modifier = Modifier.size(16.dp))
                    Icon(Icons.Rounded.ArrowUpward, contentDescription = null, modifier = Modifier.size(12.dp))
                }
            }
        }
    }
}

@Composable
internal fun VoicePreviewBar(media: OutgoingMedia, onDiscard: () -> Unit, onSend: () -> Unit, onError: () -> Unit) {
    var player by remember(media) { mutableStateOf<MediaPlayer?>(null) }
    var playing by remember(media) { mutableStateOf(false) }
    var preparing by remember(media) { mutableStateOf(false) }
    var progress by remember(media) { mutableFloatStateOf(0f) }
    LaunchedEffect(playing) {
        while (playing) {
            player?.let {
                progress = (it.currentPosition.toFloat() / it.duration.coerceAtLeast(1)).coerceIn(0f, 1f)
            }
            delay(45)
        }
    }
    val error by rememberUpdatedState(onError)
    DisposableEffect(media) {
        onDispose { player?.release() }
    }
    fun togglePlayback() {
        val current = player
        if (current != null) {
            if (playing) current.pause() else current.start()
            playing = !playing
            return
        }
        val created = MediaPlayer()
        player = created
        preparing = true
        try {
            created.setDataSource(VoicePreviewSource(media.data))
            created.setOnPreparedListener {
                preparing = false
                it.start()
                playing = true
            }
            created.setOnCompletionListener {
                it.seekTo(0)
                progress = 0f
                playing = false
            }
            created.setOnErrorListener { failed, _, _ ->
                failed.release()
                player = null
                preparing = false
                playing = false
                error()
                true
            }
            created.prepareAsync()
        } catch (_: Exception) {
            created.release()
            player = null
            preparing = false
            error()
        }
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            modifier = Modifier.weight(1f).heightIn(min = 52.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 2.dp)) {
                FilledTonalIconButton(onClick = ::togglePlayback, enabled = !preparing) {
                    Icon(
                        if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                        stringResource(if (playing) R.string.conversation_pause else R.string.conversation_play),
                    )
                }
                val progressColor = MaterialTheme.colorScheme.primary
                val trackColor = MaterialTheme.colorScheme.outline
                Canvas(Modifier.weight(1f).height(26.dp).padding(horizontal = 7.dp)) {
                    val bars = 25
                    val samples = media.waveform
                    repeat(bars) { index ->
                        val level = samples.getOrNull(index * samples.size / bars) ?: 0f
                        val length = (3.dp.toPx() + level * size.height).coerceAtMost(size.height)
                        val x = (index + 0.5f) * size.width / bars
                        drawLine(
                            color = if (index.toFloat() / bars < progress) progressColor else trackColor,
                            start = Offset(x, (size.height - length) / 2f),
                            end = Offset(x, (size.height + length) / 2f),
                            strokeWidth = 2.dp.toPx(),
                            cap = StrokeCap.Round,
                        )
                    }
                }
                Text(formatDuration(media.durationMs?.toLong() ?: 0L), style = MaterialTheme.typography.labelLarge)
                IconButton(onClick = onDiscard) {
                    Icon(Icons.Rounded.Close, stringResource(R.string.conversation_recording_cancel))
                }
            }
        }
        FilledIconButton(onClick = onSend, modifier = Modifier.size(48.dp)) {
            Icon(Icons.AutoMirrored.Rounded.Send, stringResource(R.string.conversation_send))
        }
    }
}

private class VoicePreviewSource(private val audio: ByteArray) : MediaDataSource() {
    override fun getSize() = audio.size.toLong()

    override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
        if (size == 0) return 0
        if (position < 0 || position >= audio.size.toLong()) return -1
        val start = position.toInt()
        val length = minOf(size, audio.size - start)
        audio.copyInto(buffer, offset, start, start + length)
        return length
    }

    override fun close() = Unit
}
