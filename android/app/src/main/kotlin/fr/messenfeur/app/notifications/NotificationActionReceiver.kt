package fr.messenfeur.app.notifications

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.RemoteInput
import fr.messenfeur.app.MessenfeurApp
import fr.messenfeur.core.ffi.ConversationRef
import fr.messenfeur.app.ui.common.service
import fr.messenfeur.core.ffi.ServiceKind
import kotlinx.coroutines.launch

/** Reply and mark-as-read, straight from the notification. */
class NotificationActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext as MessenfeurApp
        val reference = ConversationRef(
            accountId = intent.getStringExtra(EXTRA_ACCOUNT) ?: return,
            remoteId = intent.getStringExtra(EXTRA_CONVERSATION) ?: return,
        )
        val pending = goAsync()
        app.scope.launch {
            try {
                when (intent.action) {
                    ACTION_REPLY -> {
                        val text = RemoteInput.getResultsFromIntent(intent)?.getCharSequence(KEY_REPLY)?.toString()
                        if (!text.isNullOrBlank()) app.messenfeur.sendText(reference, text)
                        markRead(app, reference)
                    }
                    ACTION_MARK_READ -> markRead(app, reference)
                }
                app.notifications.cancel(reference)
            } finally {
                pending.finish()
            }
        }
    }

    private suspend fun markRead(app: MessenfeurApp, reference: ConversationRef) {
        app.messenfeur.markRead(reference)
        if (reference.service == ServiceKind.SMS) {
            reference.remoteId.toLongOrNull()?.let(app.sms::markThreadRead)
        }
    }

    companion object {
        const val ACTION_REPLY = "fr.messenfeur.notification.REPLY"
        const val ACTION_MARK_READ = "fr.messenfeur.notification.MARK_READ"
        const val KEY_REPLY = "reply"
        const val EXTRA_ACCOUNT = "account"
        const val EXTRA_CONVERSATION = "conversation"
    }
}
