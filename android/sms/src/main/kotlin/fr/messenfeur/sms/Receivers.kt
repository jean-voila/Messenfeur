package fr.messenfeur.sms

import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.IBinder
import android.provider.Telephony
import fr.messenfeur.core.ffi.ConversationRef
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

private val receiverScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

private val Context.host: SmsHost get() = applicationContext as SmsHost

/** Incoming SMS. Android delivers it only to the default SMS app, which must store it. */
class SmsDeliverReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.SMS_DELIVER_ACTION) return
        val pending = goAsync()
        val host = context.host
        receiverScope.launch {
            try {
                val threadId = host.sms.storeIncoming(intent) ?: return@launch
                host.sms.syncThread(threadId)
                host.onIncomingMessage(ConversationRef(host.sms.accountId, threadId.toString()))
            } finally {
                pending.finish()
            }
        }
    }
}

/**
 * Incoming MMS notification. Downloading the MMS itself (WAP push PDU, then
 * SmsManager.downloadMultimediaMessage) comes with MMS support; until then, an MMS that
 * another app downloaded is still mirrored by the provider synchronization.
 */
class MmsDeliverReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.WAP_PUSH_DELIVER_ACTION) return
        context.host.sms.requestSync()
    }
}

/** Sent and delivered reports for outgoing SMS. */
class SmsStatusReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val messageId = intent.getStringExtra(EXTRA_MESSAGE_ID) ?: return
        val providerId = intent.getLongExtra(EXTRA_PROVIDER_ID, -1).takeIf { it >= 0 } ?: return
        val action = intent.action ?: return
        context.host.sms.onStatus(action, messageId, providerId, resultCode)
    }

    companion object {
        const val ACTION_SENT = "fr.messenfeur.sms.SENT"
        const val ACTION_DELIVERED = "fr.messenfeur.sms.DELIVERED"
        const val ACTION_MMS_SENT = "fr.messenfeur.sms.MMS_SENT"
        const val EXTRA_MESSAGE_ID = "message_id"
        const val EXTRA_PROVIDER_ID = "provider_id"
    }
}

/** "Respond via message" from the incoming call screen. */
class RespondViaMessageService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val address = intent?.data?.schemeSpecificPart?.substringBefore('?')
        val text = intent?.getStringExtra(Intent.EXTRA_TEXT)
        if (address.isNullOrBlank() || text.isNullOrBlank()) {
            stopSelf(startId)
            return START_NOT_STICKY
        }
        val host = applicationContext as SmsHost
        receiverScope.launch {
            try {
                val reference = host.sms.conversationFor(address)
                host.messenfeur.sendText(reference, text)
            } finally {
                stopSelf(startId)
            }
        }
        return START_NOT_STICKY
    }
}
