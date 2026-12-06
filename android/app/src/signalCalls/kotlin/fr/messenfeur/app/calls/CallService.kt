package fr.messenfeur.app.calls

import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder

/**
 * Keeps a call going while the screen is off or another app is in front: microphone, and
 * camera for video calls. Started when the call is answered or placed, from the call screen.
 */
class CallService : Service() {
    companion object {
        private const val EXTRA_VIDEO = "video"
        private const val ACTION_UPDATE = "update"

        fun start(context: Context, video: Boolean) {
            context.startForegroundService(Intent(context, CallService::class.java).putExtra(EXTRA_VIDEO, video))
        }

        fun update(context: Context) {
            if (SignalCalls.get(context).state.value != null) {
                runCatching { context.startService(Intent(context, CallService::class.java).setAction(ACTION_UPDATE)) }
            }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, CallService::class.java))
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val calls = SignalCalls.get(this)
        val video = intent?.getBooleanExtra(EXTRA_VIDEO, calls.state.value?.video == true) ?: false
        var types = ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
        if (video && checkSelfPermission(android.Manifest.permission.CAMERA) == android.content.pm.PackageManager.PERMISSION_GRANTED) {
            types = types or ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA
        }
        runCatching { startForeground(SignalCalls.NOTIFICATION_ID, calls.ongoingNotification(), types) }
            .onFailure { stopSelf() }
        return START_NOT_STICKY
    }
}

/** Hang up or decline from the call notification. */
class CallActionReceiver : BroadcastReceiver() {
    companion object {
        const val ACTION_DECLINE = "fr.messenfeur.call.DECLINE"
        const val ACTION_HANG_UP = "fr.messenfeur.call.HANG_UP"
    }

    override fun onReceive(context: Context, intent: Intent) {
        val calls = SignalCalls.get(context)
        when (intent.action) {
            ACTION_DECLINE -> calls.decline()
            ACTION_HANG_UP -> calls.hangUp()
        }
    }
}
