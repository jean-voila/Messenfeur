package fr.messenfeur.app.calls

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Call
import androidx.compose.material.icons.rounded.CallEnd
import androidx.compose.material.icons.rounded.Cameraswitch
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MicOff
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material.icons.rounded.VideocamOff
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalIconToggleButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import fr.messenfeur.app.MessenfeurApp
import fr.messenfeur.app.R
import fr.messenfeur.designsystem.ConversationAvatar
import fr.messenfeur.designsystem.MessenfeurTheme
import fr.messenfeur.designsystem.ServiceStyle
import kotlinx.coroutines.delay
import org.webrtc.RendererCommon
import org.webrtc.SurfaceViewRenderer

/**
 * The screen of a Signal call, over the lock screen while it rings: who is calling, how long
 * it lasts, the videos, and the controls.
 */
class CallActivity : ComponentActivity() {
    companion object {
        const val ACTION_ANSWER = "fr.messenfeur.call.ANSWER"

        fun intent(context: Context): Intent =
            Intent(context, CallActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)

        /** Calls the other person of a direct Signal conversation. */
        fun call(context: Context, accountId: String, peer: String, video: Boolean, name: String, avatar: String?) {
            SignalCalls.get(context).start(accountId, peer, video, name, avatar)
            context.startActivity(intent(context))
        }
    }

    private val calls get() = SignalCalls.get(this)

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setShowWhenLocked(true)
        setTurnScreenOn(true)
        val app = application as MessenfeurApp
        setContent {
            val colorSource by app.preferences.colorSource.collectAsStateWithLifecycle()
            val typeface by app.preferences.typeface.collectAsStateWithLifecycle()
            val fontWeight by app.preferences.fontWeight.collectAsStateWithLifecycle()
            MessenfeurTheme(colorSource = colorSource, typeface = typeface, fontWeight = fontWeight, darkTheme = true) {
                val state by calls.state.collectAsStateWithLifecycle()
                LaunchedEffect(state == null) { if (state == null) finish() }
                state?.let { CallScreen(it, calls, answerNow = intent?.action == ACTION_ANSWER) }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
    }
}

@Composable
private fun CallScreen(state: CallState, calls: SignalCalls, answerNow: Boolean) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val permissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { granted ->
        if (granted[Manifest.permission.RECORD_AUDIO] == true) calls.accept() else calls.decline()
    }
    fun answer() {
        val needed = buildList {
            if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) add(Manifest.permission.RECORD_AUDIO)
            if (state.video && context.checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) add(Manifest.permission.CAMERA)
        }
        if (needed.isEmpty()) calls.accept() else permissions.launch(needed.toTypedArray())
    }
    LaunchedEffect(answerNow, state.phase) {
        if (answerNow && state.incoming && state.phase == CallState.Phase.Ringing) answer()
    }
    val connected = state.phase == CallState.Phase.Connected || state.phase == CallState.Phase.Reconnecting
    Box(Modifier.fillMaxSize().background(Color(0xFF0D0F14))) {
        // The other person's video fills the screen once it comes.
        AnimatedVisibility(state.remoteVideo && connected, enter = fadeIn(), exit = fadeOut()) {
            VideoRenderer(calls, remote = true, modifier = Modifier.fillMaxSize())
        }
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(24.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.Lock, null, tint = Color.White.copy(alpha = 0.7f), modifier = Modifier.size(14.dp))
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.call_end_to_end), style = MaterialTheme.typography.labelMedium, color = Color.White.copy(alpha = 0.7f))
            }
            Spacer(Modifier.height(if (state.remoteVideo && connected) 12.dp else 56.dp))
            if (!(state.remoteVideo && connected)) {
                val pulse = rememberInfiniteTransition(label = "Ringing")
                val scale by pulse.animateFloat(
                    1f, if (state.phase == CallState.Phase.Ringing) 1.06f else 1f,
                    infiniteRepeatable(tween(900), RepeatMode.Reverse), label = "Pulse",
                )
                ConversationAvatar(state.name, ServiceStyle.Signal, isGroup = false, imageUrl = state.avatar, size = 128.dp, modifier = Modifier.scale(scale))
                Spacer(Modifier.height(20.dp))
            }
            Text(state.name, style = MaterialTheme.typography.headlineMedium, color = Color.White)
            Spacer(Modifier.height(6.dp))
            CallStatus(state)
            Spacer(Modifier.weight(1f))
            AnimatedContent(
                targetState = state.incoming && state.phase == CallState.Phase.Ringing,
                transitionSpec = { (slideInVertically { it / 2 } + fadeIn()) togetherWith (slideOutVertically { it / 2 } + fadeOut()) },
                label = "Controls",
            ) { ringing ->
                if (ringing) IncomingControls(state, onAnswer = ::answer, onDecline = calls::decline)
                else if (state.phase != CallState.Phase.Ended) CallControls(state, calls)
            }
        }
        // The account's own camera, small, in a corner.
        AnimatedVisibility(
            visible = state.cameraOn && state.phase != CallState.Phase.Ended,
            enter = scaleIn() + fadeIn(),
            exit = scaleOut() + fadeOut(),
            modifier = Modifier.align(Alignment.TopEnd).statusBarsPadding().padding(16.dp),
        ) {
            VideoRenderer(
                calls,
                remote = false,
                modifier = Modifier.width(110.dp).aspectRatio(3f / 4f).clip(RoundedCornerShape(18.dp)),
            )
        }
    }
}

@Composable
private fun CallStatus(state: CallState) {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(state.connectedAtMs) {
        while (state.connectedAtMs != null) {
            now = System.currentTimeMillis()
            delay(1000)
        }
    }
    val text = when (state.phase) {
        CallState.Phase.Starting -> stringResource(if (state.incoming) R.string.call_status_connecting else R.string.call_status_calling)
        CallState.Phase.Ringing -> stringResource(
            if (state.incoming) (if (state.video) R.string.call_incoming_video else R.string.call_incoming_voice) else R.string.call_status_ringing,
        )
        CallState.Phase.Connecting -> stringResource(R.string.call_status_connecting)
        CallState.Phase.Reconnecting -> stringResource(R.string.call_status_reconnecting)
        CallState.Phase.Connected -> state.connectedAtMs?.let { start ->
            val seconds = ((now - start) / 1000).coerceAtLeast(0)
            if (seconds >= 3600) "%d:%02d:%02d".format(seconds / 3600, seconds / 60 % 60, seconds % 60) else "%d:%02d".format(seconds / 60, seconds % 60)
        }.orEmpty()
        CallState.Phase.Ended -> stringResource(state.endReason ?: R.string.call_status_ended)
    }
    AnimatedContent(text, transitionSpec = { fadeIn() togetherWith fadeOut() }, label = "Status") { shown ->
        Text(shown, style = MaterialTheme.typography.titleMedium, color = Color.White.copy(alpha = 0.8f))
    }
    if (state.remoteMuted && state.phase == CallState.Phase.Connected) {
        Text(stringResource(R.string.call_remote_muted, state.name), style = MaterialTheme.typography.bodyMedium, color = Color.White.copy(alpha = 0.7f))
    }
}

@Composable
private fun IncomingControls(state: CallState, onAnswer: () -> Unit, onDecline: () -> Unit) {
    Row(horizontalArrangement = Arrangement.SpaceEvenly, modifier = Modifier.fillMaxWidth().padding(bottom = 24.dp)) {
        RoundAction(Icons.Rounded.CallEnd, stringResource(R.string.call_decline), Color(0xFFE5484D), onDecline)
        RoundAction(
            if (state.video) Icons.Rounded.Videocam else Icons.Rounded.Call,
            stringResource(if (state.video) R.string.call_answer_video else R.string.call_answer),
            Color(0xFF30A46C),
            onAnswer,
        )
    }
}

@Composable
private fun CallControls(state: CallState, calls: SignalCalls) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(bottom = 16.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Toggle(state.speaker, Icons.Rounded.VolumeUp, stringResource(R.string.call_speaker)) { calls.toggleSpeaker() }
            Toggle(
                state.cameraOn,
                if (state.cameraOn) Icons.Rounded.Videocam else Icons.Rounded.VideocamOff,
                stringResource(if (state.cameraOn) R.string.call_camera_off else R.string.call_camera_on),
            ) { calls.toggleCamera() }
            AnimatedVisibility(state.cameraOn) {
                Toggle(false, Icons.Rounded.Cameraswitch, stringResource(R.string.call_flip)) { calls.flipCamera() }
            }
            Toggle(
                state.muted,
                if (state.muted) Icons.Rounded.MicOff else Icons.Rounded.Mic,
                stringResource(if (state.muted) R.string.call_unmute else R.string.call_mute),
            ) { calls.toggleMute() }
        }
        Spacer(Modifier.height(22.dp))
        RoundAction(Icons.Rounded.CallEnd, stringResource(R.string.call_hang_up), Color(0xFFE5484D)) { calls.hangUp() }
    }
}

@Composable
private fun Toggle(checked: Boolean, icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, onToggle: () -> Unit) {
    FilledTonalIconToggleButton(
        checked = checked,
        onCheckedChange = { onToggle() },
        shapes = IconButtonDefaults.toggleableShapes(),
        modifier = Modifier.size(56.dp),
    ) {
        Icon(icon, label)
    }
}

@Composable
private fun RoundAction(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, color: Color, onClick: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        FilledIconButton(
            onClick = onClick,
            shapes = IconButtonDefaults.shapes(),
            colors = IconButtonDefaults.filledIconButtonColors(containerColor = color, contentColor = Color.White),
            modifier = Modifier.size(72.dp),
        ) {
            Icon(icon, label, modifier = Modifier.size(32.dp))
        }
        Spacer(Modifier.height(8.dp))
        Text(label, style = MaterialTheme.typography.labelLarge, color = Color.White)
    }
}

/** A WebRTC renderer attached to the call's video while on screen. */
@Composable
private fun VideoRenderer(calls: SignalCalls, remote: Boolean, modifier: Modifier) {
    val sink = if (remote) calls.remoteSink else calls.localSink
    AndroidView(
        factory = { context ->
            SurfaceViewRenderer(context).apply {
                init(calls.eglBase.eglBaseContext, null)
                setScalingType(if (remote) RendererCommon.ScalingType.SCALE_ASPECT_FILL else RendererCommon.ScalingType.SCALE_ASPECT_FILL)
                setMirror(!remote)
                setZOrderMediaOverlay(!remote)
                setEnableHardwareScaler(true)
                sink.target = this
            }
        },
        modifier = modifier,
        onRelease = { view ->
            if (sink.target === view) sink.target = null
            view.release()
        },
    )
}
