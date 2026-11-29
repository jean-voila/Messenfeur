package fr.messenfeur.app.notifications

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.Person
import androidx.core.app.RemoteInput
import fr.messenfeur.app.MainActivity
import fr.messenfeur.app.R
import fr.messenfeur.app.ui.common.label
import fr.messenfeur.app.ui.common.previewText
import fr.messenfeur.core.Messenfeur
import fr.messenfeur.core.ffi.ConversationKind
import fr.messenfeur.core.ffi.ConversationRef
import fr.messenfeur.core.ffi.DeliveryState

/** One notification per conversation, in the messaging style, with reply and mark-as-read. */
class MessageNotifications(private val context: Context) {

    init {
        val channel = NotificationChannel(CHANNEL_MESSAGES, context.getString(R.string.notification_channel_messages), NotificationManager.IMPORTANCE_HIGH)
            .apply { description = context.getString(R.string.notification_channel_messages_description) }
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    suspend fun show(messenfeur: Messenfeur, reference: ConversationRef) {
        if (context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val conversation = messenfeur.conversationSnapshot(reference) ?: return
        if (conversation.muted || conversation.unreadCount == 0u) return
        val unread = messenfeur.latestMessages(reference, conversation.unreadCount.coerceAtMost(MAX_LINES))
            .filter { it.state == DeliveryState.Received }
            .reversed()
        if (unread.isEmpty()) return

        val me = Person.Builder().setName(context.getString(R.string.notification_me)).build()
        val style = NotificationCompat.MessagingStyle(me)
            .setConversationTitle(if (conversation.kind == ConversationKind.GROUP) conversation.title else null)
            .setGroupConversation(conversation.kind == ConversationKind.GROUP)
        for (message in unread) {
            val sender = conversation.participants.firstOrNull { it.remoteId == message.senderRemoteId }
            val person = Person.Builder()
                .setName(sender?.label() ?: message.senderRemoteId ?: conversation.title)
                .setKey(message.senderRemoteId)
                .build()
            style.addMessage(message.content.previewText(context), message.sentAtMs, person)
        }

        val id = notificationId(reference)
        val open = PendingIntent.getActivity(
            context, id,
            MainActivity.conversationIntent(context, reference),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val reply = NotificationCompat.Action.Builder(
            R.drawable.ic_notification,
            context.getString(R.string.notification_reply),
            actionIntent(NotificationActionReceiver.ACTION_REPLY, reference, id, mutable = true),
        )
            .addRemoteInput(RemoteInput.Builder(NotificationActionReceiver.KEY_REPLY).setLabel(context.getString(R.string.notification_reply)).build())
            .setSemanticAction(NotificationCompat.Action.SEMANTIC_ACTION_REPLY)
            .setShowsUserInterface(false)
            .build()
        val markRead = NotificationCompat.Action.Builder(
            R.drawable.ic_notification,
            context.getString(R.string.notification_mark_read),
            actionIntent(NotificationActionReceiver.ACTION_MARK_READ, reference, id, mutable = false),
        )
            .setSemanticAction(NotificationCompat.Action.SEMANTIC_ACTION_MARK_AS_READ)
            .setShowsUserInterface(false)
            .build()

        val notification = NotificationCompat.Builder(context, CHANNEL_MESSAGES)
            .setSmallIcon(R.drawable.ic_notification)
            .setStyle(style)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setContentIntent(open)
            .setAutoCancel(true)
            .setOnlyAlertOnce(false)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .addAction(reply)
            .addAction(markRead)
            .build()
        NotificationManagerCompat.from(context).notify(id, notification)
    }

    fun cancel(reference: ConversationRef) = NotificationManagerCompat.from(context).cancel(notificationId(reference))

    private fun actionIntent(action: String, reference: ConversationRef, id: Int, mutable: Boolean): PendingIntent {
        val intent = Intent(action, null, context, NotificationActionReceiver::class.java)
            .putExtra(NotificationActionReceiver.EXTRA_ACCOUNT, reference.accountId)
            .putExtra(NotificationActionReceiver.EXTRA_CONVERSATION, reference.remoteId)
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or if (mutable) PendingIntent.FLAG_MUTABLE else PendingIntent.FLAG_IMMUTABLE
        return PendingIntent.getBroadcast(context, id * 4 + action.hashCode().mod(4), intent, flags)
    }

    private fun notificationId(reference: ConversationRef) = "${reference.accountId}/${reference.remoteId}".hashCode()

    private companion object {
        const val CHANNEL_MESSAGES = "messages"
        const val MAX_LINES = 8u
    }
}
