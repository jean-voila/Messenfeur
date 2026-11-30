package fr.messenfeur.app.calls

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Person
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.Ringtone
import android.media.RingtoneManager
import android.media.ToneGenerator
import android.os.Build
import android.os.PowerManager
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.util.Log
import fr.messenfeur.app.MessenfeurApp
import fr.messenfeur.app.R
import fr.messenfeur.core.ffi.CallSignalKind
import fr.messenfeur.core.ffi.CallSignalRecord
import fr.messenfeur.core.ffi.ConversationRef
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.signal.ringrtc.AudioConfig
import org.signal.ringrtc.CallId
import org.signal.ringrtc.CallManager
import org.signal.ringrtc.CallSummary
import org.signal.ringrtc.HttpHeader
import org.signal.ringrtc.NetworkRoute
import org.signal.ringrtc.Remote
import org.signal.ringrtc.VideoConfig
import org.webrtc.EglBase
import org.webrtc.PeerConnection
import org.webrtc.VideoFrame
import org.webrtc.VideoSink
import java.time.Instant
import java.util.UUID
import java.util.concurrent.Executors

/** Where a one-to-one call stands, for the call screen and its notification. */
data class CallState(
    val accountId: String,
    val peer: String,
    val name: String,
    val avatar: String?,
    val incoming: Boolean,
    val video: Boolean,
    val phase: Phase,
    val muted: Boolean = false,
    val speaker: Boolean = video,
    val cameraOn: Boolean = video,
    val remoteVideo: Boolean = false,
    val remoteMuted: Boolean = false,
    val connectedAtMs: Long? = null,
    /** Why it ended, as a string resource, once [Phase.Ended]. */
    val endReason: Int? = null,
) {
    enum class Phase { Starting, Ringing, Connecting, Connected, Reconnecting, Ended }

    val conversation: ConversationRef get() = ConversationRef(accountId, peer)
}

/** The other side of a call: a person on Signal. */
private class Peer(val accountId: String, val aci: String) : Remote {
    override fun recipientEquals(other: Remote?): Boolean = other is Peer && other.accountId == accountId && other.aci == aci
}

/** Hands frames to whatever renderer is attached, so the call outlives its screen. */
class ProxySink : VideoSink {
    @Volatile
    var target: VideoSink? = null

    override fun onFrame(frame: VideoFrame) {
        target?.onFrame(frame)
    }
}

/**
 * One-to-one Signal calls through RingRTC, Signal's calling engine. Signaling (offers,
 * answers, ICE candidates, hangups) travels as Signal messages through the core; media flows
 * between the two devices, through Signal's relays when needed. All engine calls run on one
 * thread, as RingRTC expects.
 */
class SignalCalls private constructor(private val app: MessenfeurApp) : CallManager.Observer {

    companion object {
        private const val TAG = "SignalCalls"
        private const val INCOMING_CHANNEL = "calls_incoming"
        private const val ONGOING_CHANNEL = "calls_ongoing"
        const val NOTIFICATION_ID = 4242

        @Volatile
        private var instance: SignalCalls? = null

        fun get(context: Context): SignalCalls =
            instance ?: synchronized(this) {
                instance ?: SignalCalls(context.applicationContext as MessenfeurApp).also { instance = it }
            }
    }

    private val executor = Executors.newSingleThreadExecutor { runnable -> Thread(runnable, "signal-calls") }
    private val scope = CoroutineScope(SupervisorJob() + executor.asCoroutineDispatcher())
    private val context: Context get() = app

    val eglBase: EglBase by lazy { EglBase.create() }
    val localSink = ProxySink()
    val remoteSink = ProxySink()
    private var camera: CameraController? = null

    private val manager: CallManager by lazy {
        CallManager.initialize(app, RingRtcLogger, emptyMap())
        CallManager.createCallManager(this)!!
    }

    private val mutableState = MutableStateFlow<CallState?>(null)
    val state: StateFlow<CallState?> = mutableState.asStateFlow()

    private var callId: CallId? = null
    private var remote: Peer? = null
    private var localDevice: Int = 1
    private var ownIdentity: ByteArray? = null
    private var peerIdentity: ByteArray? = null
    private var answered = false
    private var declinedHere = false
    private var startedAtMs = 0L

    // Ringing, audio routing and screen.
    private val audio by lazy { context.getSystemService(AudioManager::class.java) }
    private var ringtone: Ringtone? = null
    private var ringback: ToneGenerator? = null
    private var focus: AudioFocusRequest? = null
    private var proximity: PowerManager.WakeLock? = null

    /** Calls someone. The call screen follows [state]. */
    fun start(accountId: String, peer: String, video: Boolean, name: String, avatar: String?) {
        scope.launch {
            if (mutableState.value != null) return@launch
            mutableState.value = CallState(accountId, peer, name, avatar, incoming = false, video = video, phase = CallState.Phase.Starting)
            val ready = runCatching { prepare(accountId, peer) }.isSuccess
            if (!ready || peerIdentity == null) {
                finish(R.string.call_status_failed)
                return@launch
            }
            val remote = Peer(accountId, peer).also { this@SignalCalls.remote = it }
            startedAtMs = System.currentTimeMillis()
            runCatching {
                manager.call(remote, if (video) CallManager.CallMediaType.VIDEO_CALL else CallManager.CallMediaType.AUDIO_CALL, localDevice)
            }.onFailure {
                Log.w(TAG, "call not started", it)
                finish(R.string.call_status_failed)
            }
        }
    }

    private suspend fun prepare(accountId: String, peer: String) {
        val identities = app.messenfeur.signalCallIdentities(accountId, peer)
        ownIdentity = identities.own
        peerIdentity = identities.peer
        localDevice = identities.localDevice.toInt()
        runCatching { manager.setSelfUuid(UUID.fromString(accountId.substringAfter(':'))) }
    }

    /** Call signaling from the core. */
    fun onSignal(signal: CallSignalRecord) {
        scope.launch { receive(signal) }
    }

    private suspend fun receive(signal: CallSignalRecord) {
        val remote = Peer(signal.accountId, signal.peer)
        val device = signal.device.toInt()
        val callId = CallId(signal.callId.toLong())
        val ageSec = ((signal.receivedMs - signal.serverMs) / 1000).coerceAtLeast(0)
        try {
            when (val kind = signal.kind) {
                is CallSignalKind.Offer -> {
                    // Busy with another call: RingRTC answers busy itself.
                    if (mutableState.value == null) {
                        prepare(signal.accountId, signal.peer)
                        val names = app.messenfeur.conversation(ConversationRef(signal.accountId, signal.peer)).first()
                        mutableState.value = CallState(
                            accountId = signal.accountId,
                            peer = signal.peer,
                            name = names?.title ?: signal.peer,
                            avatar = names?.participants?.singleOrNull()?.avatarUrl,
                            incoming = true,
                            video = kind.video,
                            phase = CallState.Phase.Starting,
                        )
                        this.remote = remote
                    }
                    val senderKey = peerIdentity ?: return
                    val receiverKey = ownIdentity ?: return
                    manager.receivedOffer(
                        callId, remote, device, kind.opaque, ageSec,
                        if (kind.video) CallManager.CallMediaType.VIDEO_CALL else CallManager.CallMediaType.AUDIO_CALL,
                        localDevice, senderKey, receiverKey,
                    )
                }
                is CallSignalKind.Answer -> {
                    val senderKey = peerIdentity ?: return
                    val receiverKey = ownIdentity ?: return
                    manager.receivedAnswer(callId, remote, device, kind.opaque, senderKey, receiverKey)
                }
                is CallSignalKind.Ice -> manager.receivedIceCandidates(callId, remote, device, kind.candidates)
                is CallSignalKind.Hangup -> manager.receivedHangup(
                    callId, remote, device,
                    CallManager.HangupType.entries.getOrElse(kind.kind.toInt()) { CallManager.HangupType.NORMAL },
                    kind.device?.toInt() ?: 0,
                )
                is CallSignalKind.Busy -> manager.receivedBusy(callId, remote, device)
                is CallSignalKind.Opaque -> manager.receivedCallMessage(UUID.fromString(signal.peer), device, localDevice, kind.data, ageSec)
            }
        } catch (error: Exception) {
            Log.w(TAG, "call message not handled", error)
        }
    }

    fun accept() = scope.launch {
        val id = callId ?: return@launch
        stopRinging()
        mutableState.update { it?.copy(phase = CallState.Phase.Connecting) }
        CallService.start(context, mutableState.value?.video == true)
        runCatching { manager.acceptCall(id) }.onFailure { Log.w(TAG, "accept", it) }
    }

    fun decline() = scope.launch {
        declinedHere = true
        stopRinging()
        runCatching { manager.hangup() }
    }

    fun hangUp() = scope.launch {
        stopRinging()
        runCatching { manager.hangup() }.onFailure { finish(R.string.call_status_ended) }
    }

    fun toggleMute() = scope.launch {
        val muted = !(mutableState.value?.muted ?: return@launch)
        runCatching { manager.setAudioEnable(!muted) }
        mutableState.update { it?.copy(muted = muted) }
    }

    fun toggleCamera() = scope.launch {
        val on = !(mutableState.value?.cameraOn ?: return@launch)
        runCatching { manager.setVideoEnable(on, true) }
        mutableState.update { it?.copy(cameraOn = on) }
        if (on) setSpeaker(true)
    }

    fun flipCamera() = scope.launch { camera?.flip() }

    fun toggleSpeaker() = scope.launch {
        val speaker = !(mutableState.value?.speaker ?: return@launch)
        setSpeaker(speaker)
    }

    // RingRTC's observer. Each callback moves to the calls thread.

    override fun onStartCall(remote: Remote, callId: CallId, isOutgoing: Boolean, mediaType: CallManager.CallMediaType) {
        scope.launch {
            this@SignalCalls.callId = callId
            val state = mutableState.value ?: return@launch
            val relays = runCatching { app.messenfeur.signalCallRelays(state.accountId) }.getOrDefault(emptyList())
            val iceServers = relays.flatMap { relay ->
                listOf(
                    PeerConnection.IceServer.builder(relay.urls)
                        .setUsername(relay.username)
                        .setPassword(relay.password)
                        .createIceServer(),
                )
            }
            val video = mediaType == CallManager.CallMediaType.VIDEO_CALL
            val controller = CameraController(context, eglBase).also { camera = it }
            try {
                manager.proceed(
                    callId,
                    context,
                    eglBase,
                    AudioConfig().apply { useOboe = true },
                    VideoConfig(),
                    localSink,
                    remoteSink,
                    controller,
                    iceServers,
                    // Calls go through Signal's relays only when needed; the address is
                    // shared with the other device otherwise, as in Signal by default.
                    false,
                    CallManager.DataMode.NORMAL,
                    null,
                    null,
                    video && isOutgoing,
                    null,
                )
                if (isOutgoing) {
                    startCommunicationAudio(video)
                    CallService.start(context, video)
                }
            } catch (error: Exception) {
                Log.w(TAG, "proceed", error)
                runCatching { manager.drop(callId) }
            }
        }
    }

    override fun onCallEvent(remote: Remote, event: CallManager.CallEvent) {
        scope.launch {
            when (event) {
                CallManager.CallEvent.LOCAL_RINGING -> {
                    mutableState.update { it?.copy(phase = CallState.Phase.Ringing) }
                    startRinging()
                    showIncoming()
                }
                CallManager.CallEvent.REMOTE_RINGING -> {
                    mutableState.update { it?.copy(phase = CallState.Phase.Ringing) }
                    startRingback()
                }
                CallManager.CallEvent.LOCAL_CONNECTED, CallManager.CallEvent.REMOTE_CONNECTED -> {
                    answered = true
                    stopRinging()
                    if (mutableState.value?.incoming == true) {
                        startCommunicationAudio(mutableState.value?.video == true)
                        if (mutableState.value?.video == true) runCatching { manager.setVideoEnable(true, true) }
                    }
                    mutableState.update {
                        it?.copy(phase = CallState.Phase.Connected, connectedAtMs = it.connectedAtMs ?: System.currentTimeMillis())
                    }
                    CallService.update(context)
                }
                CallManager.CallEvent.RECONNECTING -> mutableState.update { it?.copy(phase = CallState.Phase.Reconnecting) }
                CallManager.CallEvent.RECONNECTED -> mutableState.update { it?.copy(phase = CallState.Phase.Connected) }
                CallManager.CallEvent.REMOTE_VIDEO_ENABLE -> mutableState.update { it?.copy(remoteVideo = true) }
                CallManager.CallEvent.REMOTE_VIDEO_DISABLE -> mutableState.update { it?.copy(remoteVideo = false) }
                CallManager.CallEvent.REMOTE_AUDIO_ENABLE -> mutableState.update { it?.copy(remoteMuted = false) }
                CallManager.CallEvent.REMOTE_AUDIO_DISABLE -> mutableState.update { it?.copy(remoteMuted = true) }
                else -> {}
            }
        }
    }

    override fun onCallEnded(remote: Remote, reason: CallManager.CallEndReason, summary: CallSummary) {
        scope.launch {
            val ended = when (reason) {
                CallManager.CallEndReason.REMOTE_HANGUP_ACCEPTED -> R.string.call_status_answered_elsewhere
                CallManager.CallEndReason.REMOTE_HANGUP_DECLINED ->
                    if (mutableState.value?.incoming == true) R.string.call_status_declined_elsewhere else R.string.call_status_declined
                CallManager.CallEndReason.REMOTE_BUSY, CallManager.CallEndReason.REMOTE_HANGUP_BUSY -> R.string.call_status_busy
                CallManager.CallEndReason.TIMEOUT -> R.string.call_status_no_answer
                CallManager.CallEndReason.LOCAL_HANGUP, CallManager.CallEndReason.REMOTE_HANGUP -> R.string.call_status_ended
                else -> R.string.call_status_failed
            }
            record(declined = declinedHere || reason == CallManager.CallEndReason.REMOTE_HANGUP_DECLINED)
            finish(ended)
        }
    }

    override fun onCallConcluded(remote: Remote) {
        scope.launch {
            camera?.release()
            camera = null
            callId = null
            this@SignalCalls.remote = null
        }
    }

    override fun onSendOffer(callId: CallId, remote: Remote, recipientDeviceId: Int, broadcast: Boolean, opaque: ByteArray, mediaType: CallManager.CallMediaType) =
        send(callId, remote, recipientDeviceId, broadcast, CallSignalKind.Offer(mediaType == CallManager.CallMediaType.VIDEO_CALL, opaque))

    override fun onSendAnswer(callId: CallId, remote: Remote, recipientDeviceId: Int, broadcast: Boolean, opaque: ByteArray) =
        send(callId, remote, recipientDeviceId, broadcast, CallSignalKind.Answer(opaque))

    override fun onSendIceCandidates(callId: CallId, remote: Remote, recipientDeviceId: Int, broadcast: Boolean, candidates: MutableList<ByteArray>) =
        send(callId, remote, recipientDeviceId, broadcast, CallSignalKind.Ice(candidates.toList()))

    override fun onSendHangup(callId: CallId, remote: Remote, recipientDeviceId: Int, broadcast: Boolean, type: CallManager.HangupType, deviceId: Int) =
        send(callId, remote, recipientDeviceId, broadcast, CallSignalKind.Hangup(type.ordinal.toUInt(), deviceId.takeIf { it != 0 }?.toUInt()))

    override fun onSendBusy(callId: CallId, remote: Remote, recipientDeviceId: Int, broadcast: Boolean) =
        send(callId, remote, recipientDeviceId, broadcast, CallSignalKind.Busy)

    private fun send(callId: CallId, remote: Remote, device: Int, broadcast: Boolean, kind: CallSignalKind) {
        val peer = remote as? Peer ?: return
        scope.launch {
            runCatching {
                app.messenfeur.signalCallSend(peer.accountId, peer.aci, if (broadcast) null else device.toUInt(), callId.longValue().toULong(), kind)
            }.onSuccess {
                runCatching { manager.messageSent(callId) }
            }.onFailure {
                Log.w(TAG, "call message not sent", it)
                runCatching { manager.messageSendFailure(callId) }
            }
        }
    }

    override fun onSendCallMessage(recipient: UUID, message: ByteArray, urgency: CallManager.CallMessageUrgency) {
        val accountId = mutableState.value?.accountId ?: return
        scope.launch {
            runCatching {
                app.messenfeur.signalCallSend(
                    accountId, recipient.toString(), null, 0u,
                    CallSignalKind.Opaque(message, urgency == CallManager.CallMessageUrgency.HANDLE_IMMEDIATELY),
                )
            }
        }
    }

    // Group calls are not offered: these stay unused.
    override fun onSendCallMessageToGroup(groupId: ByteArray, message: ByteArray, urgency: CallManager.CallMessageUrgency, overrideRecipients: MutableList<UUID>) = Unit
    override fun onSendCallMessageToAdhocGroup(message: ByteArray, urgency: CallManager.CallMessageUrgency, expiration: Instant, recipients: MutableMap<UUID, ByteArray>) = Unit
    override fun onSendHttpRequest(requestId: Long, url: String, method: CallManager.HttpMethod, headers: MutableList<HttpHeader>?, body: ByteArray?) {
        scope.launch { runCatching { manager.httpRequestFailed(requestId) } }
    }
    override fun onGroupCallRingUpdate(groupId: ByteArray, ringId: Long, sender: UUID, update: CallManager.RingUpdate) = Unit
    override fun onNetworkRouteChanged(remote: Remote, route: NetworkRoute) = Unit
    override fun onAudioLevels(remote: Remote, captured: Int, received: Int) = Unit
    override fun onLowBandwidthForVideo(remote: Remote, recovered: Boolean) = Unit

    private suspend fun record(declined: Boolean) {
        val state = mutableState.value ?: return
        val id = callId ?: return
        runCatching {
            app.messenfeur.signalRecordCall(
                state.accountId, state.peer, id.longValue().toULong(), state.video, state.incoming,
                answered, declined && !answered, if (startedAtMs > 0) startedAtMs else System.currentTimeMillis(),
            )
        }
    }

    private fun finish(reason: Int) {
        stopRinging()
        stopCommunicationAudio()
        mutableState.update { it?.copy(phase = CallState.Phase.Ended, endReason = reason) }
        context.getSystemService(NotificationManager::class.java).cancel(NOTIFICATION_ID)
        CallService.stop(context)
        answered = false
        declinedHere = false
        startedAtMs = 0
        // The screen shows how it ended for a moment, then the call is gone.
        scope.launch {
            kotlinx.coroutines.delay(1500)
            if (mutableState.value?.phase == CallState.Phase.Ended) mutableState.value = null
        }
    }

    // Sound.

    private fun startRinging() {
        if (startedAtMs == 0L) startedAtMs = System.currentTimeMillis()
        val mode = audio.ringerMode
        if (mode == AudioManager.RINGER_MODE_NORMAL) {
            ringtone = RingtoneManager.getRingtone(context, RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE))?.apply {
                audioAttributes = AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
                isLooping = true
                play()
            }
        }
        if (mode != AudioManager.RINGER_MODE_SILENT) {
            vibrator()?.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 1000, 1000), 0))
        }
    }

    private fun startRingback() {
        if (ringback != null) return
        ringback = runCatching { ToneGenerator(AudioManager.STREAM_VOICE_CALL, 80) }.getOrNull()?.apply {
            startTone(ToneGenerator.TONE_SUP_RINGTONE)
        }
    }

    private fun stopRinging() {
        ringtone?.stop()
        ringtone = null
        ringback?.stopTone()
        ringback?.release()
        ringback = null
        vibrator()?.cancel()
    }

    private fun vibrator(): Vibrator? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) context.getSystemService(VibratorManager::class.java)?.defaultVibrator
        else @Suppress("DEPRECATION") context.getSystemService(Vibrator::class.java)

    @SuppressLint("WakelockTimeout")
    private fun startCommunicationAudio(video: Boolean) {
        val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
            .setAudioAttributes(
                AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build(),
            )
            .build()
        focus = request
        audio.requestAudioFocus(request)
        audio.mode = AudioManager.MODE_IN_COMMUNICATION
        setSpeaker(video)
        if (!video) {
            // The screen turns off against the ear during voice calls.
            proximity = context.getSystemService(PowerManager::class.java)
                .newWakeLock(PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK, "messenfeur:call")
                .apply { acquire() }
        }
    }

    private fun stopCommunicationAudio() {
        proximity?.let { if (it.isHeld) it.release() }
        proximity = null
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) audio.clearCommunicationDevice()
        audio.mode = AudioManager.MODE_NORMAL
        focus?.let(audio::abandonAudioFocusRequest)
        focus = null
    }

    private fun setSpeaker(on: Boolean) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val wanted = if (on) AudioDeviceInfo.TYPE_BUILTIN_SPEAKER else AudioDeviceInfo.TYPE_BUILTIN_EARPIECE
            audio.availableCommunicationDevices.firstOrNull { it.type == wanted }?.let(audio::setCommunicationDevice)
        } else {
            @Suppress("DEPRECATION")
            audio.isSpeakerphoneOn = on
        }
        mutableState.update { it?.copy(speaker = on) }
    }

    // Notifications.

    fun ensureChannels() {
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(INCOMING_CHANNEL, context.getString(R.string.call_channel_incoming), NotificationManager.IMPORTANCE_HIGH).apply {
                // The ringtone plays from the app, with the call's audio attributes.
                setSound(null, null)
                enableVibration(false)
            },
        )
        manager.createNotificationChannel(
            NotificationChannel(ONGOING_CHANNEL, context.getString(R.string.call_channel_ongoing), NotificationManager.IMPORTANCE_LOW),
        )
    }

    private fun showIncoming() {
        val state = mutableState.value ?: return
        ensureChannels()
        val screen = PendingIntent.getActivity(
            context, 1, CallActivity.intent(context), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val answer = PendingIntent.getActivity(
            context, 2, CallActivity.intent(context).setAction(CallActivity.ACTION_ANSWER), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val decline = PendingIntent.getBroadcast(
            context, 3, Intent(context, CallActionReceiver::class.java).setAction(CallActionReceiver.ACTION_DECLINE),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val caller = Person.Builder().setName(state.name).setImportant(true).build()
        val notification = Notification.Builder(context, INCOMING_CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(state.name)
            .setContentText(context.getString(if (state.video) R.string.call_incoming_video else R.string.call_incoming_voice))
            .setCategory(Notification.CATEGORY_CALL)
            .setOngoing(true)
            .setFullScreenIntent(screen, true)
            .setContentIntent(screen)
            .apply {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) setStyle(Notification.CallStyle.forIncomingCall(caller, decline, answer))
                else {
                    addAction(Notification.Action.Builder(null, context.getString(R.string.call_decline), decline).build())
                    addAction(Notification.Action.Builder(null, context.getString(R.string.call_answer), answer).build())
                }
            }
            .build()
        context.getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification)
    }

    fun ongoingNotification(): Notification {
        ensureChannels()
        val state = mutableState.value
        val screen = PendingIntent.getActivity(context, 1, CallActivity.intent(context), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val hangUp = PendingIntent.getBroadcast(
            context, 4, Intent(context, CallActionReceiver::class.java).setAction(CallActionReceiver.ACTION_HANG_UP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val caller = Person.Builder().setName(state?.name ?: context.getString(R.string.call_ongoing)).setImportant(true).build()
        return Notification.Builder(context, ONGOING_CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(state?.name ?: context.getString(R.string.call_ongoing))
            .setContentText(context.getString(R.string.call_ongoing))
            .setCategory(Notification.CATEGORY_CALL)
            .setOngoing(true)
            .setContentIntent(screen)
            .apply {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) setStyle(Notification.CallStyle.forOngoingCall(caller, hangUp))
                else addAction(Notification.Action.Builder(null, context.getString(R.string.call_hang_up), hangUp).build())
            }
            .apply { state?.connectedAtMs?.let { setWhen(it).setUsesChronometer(true) } }
            .build()
    }
}

/** RingRTC's and WebRTC's log, without message contents. */
private object RingRtcLogger : org.signal.ringrtc.Log.Logger {
    override fun v(tag: String?, message: String?, t: Throwable?) = Unit
    override fun d(tag: String?, message: String?, t: Throwable?) = Unit
    override fun i(tag: String?, message: String?, t: Throwable?) { Log.i(tag ?: "RingRTC", message.orEmpty(), t) }
    override fun w(tag: String?, message: String?, t: Throwable?) { Log.w(tag ?: "RingRTC", message.orEmpty(), t) }
    override fun e(tag: String?, message: String?, t: Throwable?) { Log.e(tag ?: "RingRTC", message.orEmpty(), t) }
}
