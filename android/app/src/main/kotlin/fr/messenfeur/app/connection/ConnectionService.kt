package fr.messenfeur.app.connection

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.net.ConnectivityManager
import android.net.Network
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import fr.messenfeur.app.MainActivity
import fr.messenfeur.app.MessenfeurApp
import fr.messenfeur.app.R

/**
 * Keeps the services connected while the app is closed. Messenfeur has no server and the
 * services keep their push channels for their own apps, so a running process with an open
 * connection is the only way to receive messages in time. Android requires a visible
 * notification for it.
 */
class ConnectionService : Service() {

    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            (application as MessenfeurApp).readyMessenfeur()?.reconnect()
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, getString(R.string.connection_channel), NotificationManager.IMPORTANCE_MIN)
                .apply { description = getString(R.string.connection_channel_description); setShowBadge(false) },
        )
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val notification = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(getString(R.string.connection_notification))
            .setContentIntent(open)
            .setOngoing(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .build()
        // The special use type exists from Android 14; before it, the manifest's type applies.
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0
        ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, type)
        getSystemService(ConnectivityManager::class.java).registerDefaultNetworkCallback(networkCallback)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_STICKY

    override fun onDestroy() {
        runCatching { getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(networkCallback) }
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL = "connection"
        private const val NOTIFICATION_ID = 1

        /** Starts or stops the service. Starting can be refused while the app is in the background. */
        fun update(context: Context, needed: Boolean) {
            val intent = Intent(context, ConnectionService::class.java)
            if (needed) {
                runCatching { context.startForegroundService(intent) }
                    .onFailure { Log.w("Messenfeur", "The connection service could not start now", it) }
            } else {
                context.stopService(intent)
            }
        }
    }
}
