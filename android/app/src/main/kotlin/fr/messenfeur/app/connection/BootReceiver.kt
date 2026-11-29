package fr.messenfeur.app.connection

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Starting the process is enough: the Application reopens the sessions and the service. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED && intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
    }
}
