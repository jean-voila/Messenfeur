package fr.messenfeur.sms

import android.Manifest
import android.app.PendingIntent
import android.app.role.RoleManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.Telephony
import android.telephony.SmsManager
import android.telephony.TelephonyManager
import fr.messenfeur.core.Messenfeur
import fr.messenfeur.core.ffi.AccountStatus
import fr.messenfeur.core.ffi.AttachmentRecord
import fr.messenfeur.core.ffi.ContentKind
import fr.messenfeur.core.ffi.ConversationKind
import fr.messenfeur.core.ffi.ConversationRef
import fr.messenfeur.core.ffi.DeliveryState
import fr.messenfeur.core.ffi.InboxFilterRecord
import fr.messenfeur.core.ffi.MessageContent
import fr.messenfeur.core.ffi.OutgoingRequest
import fr.messenfeur.core.ffi.OutgoingResult
import fr.messenfeur.core.ffi.ParticipantRecord
import fr.messenfeur.core.ffi.PlatformConversation
import fr.messenfeur.core.ffi.PlatformMessage
import fr.messenfeur.core.ffi.PlatformTransport
import fr.messenfeur.core.ffi.ServiceKind
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.Locale

/**
 * SMS and MMS on Android. The system provider stays the source of truth: Messenfeur mirrors
 * it into the core so SMS conversations sit in the same inbox as the other services, and
 * writes to it when it is the default SMS app.
 */
class SmsService(
    private val context: Context,
    private val messenfeur: Messenfeur,
    private val scope: CoroutineScope,
) : PlatformTransport {

    private val reader = TelephonyReader(context.contentResolver)
    private val mms = MmsSender(context)
    private val contacts = ContactNames(context)
    private val syncLock = Mutex()
    private var pendingSync: Job? = null
    private var observer: ContentObserver? = null

    val accountId: String = "sms:$ACCOUNT_LOCAL_ID"

    private val countryIso: String
        get() {
            val telephony = context.getSystemService(TelephonyManager::class.java)
            return telephony?.networkCountryIso?.takeIf(String::isNotEmpty)
                ?: telephony?.simCountryIso?.takeIf(String::isNotEmpty)
                ?: Locale.getDefault().country
        }

    // Role and permissions

    val isDefaultSmsApp: Boolean
        get() = context.getSystemService(RoleManager::class.java)?.isRoleHeld(RoleManager.ROLE_SMS) == true

    val canRead: Boolean
        get() = context.checkSelfPermission(Manifest.permission.READ_SMS) == PackageManager.PERMISSION_GRANTED

    /** The system dialog that makes Messenfeur the default SMS app. */
    fun defaultAppRequest(): Intent? = context.getSystemService(RoleManager::class.java)
        ?.takeIf { it.isRoleAvailable(RoleManager.ROLE_SMS) }
        ?.createRequestRoleIntent(RoleManager.ROLE_SMS)

    // Synchronization

    /** Starts mirroring the provider: registers the transport, observes changes, syncs now. */
    fun start() {
        messenfeur.registerTransport(ServiceKind.SMS, this)
        if (!canRead) return
        if (observer == null) {
            observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
                override fun onChange(selfChange: Boolean) = requestSync()
            }.also { context.contentResolver.registerContentObserver(Telephony.MmsSms.CONTENT_URI, true, it) }
        }
        scope.launch {
            sync()
            messenfeur.resumeOutgoing()
        }
    }

    /** Coalesces bursts of provider changes into one synchronization. */
    fun requestSync() {
        pendingSync?.cancel()
        pendingSync = scope.launch {
            delay(SYNC_DEBOUNCE_MS)
            sync()
        }
    }

    /**
     * Mirrors the provider into the core. New threads are imported in full; known threads
     * re-read a recent window, which picks up delivery reports and late MMS downloads.
     */
    suspend fun sync() = syncLock.withLock {
        if (!canRead) return@withLock
        ensureAccount()
        val country = countryIso
        val known = messenfeur.inboxSnapshot(InboxFilterRecord.Service(ServiceKind.SMS))
            .associate { it.reference.remoteId to it.lastActivityMs }
        val threads = reader.threads()
        val unread = reader.unreadCounts()
        messenfeur.importConversations(accountId, threads.map { thread -> thread.toConversation(country, unread[thread.id] ?: 0) })
        for (thread in threads) {
            val lastKnown = known[thread.id.toString()]
            if (lastKnown != null && thread.dateMs < lastKnown) continue
            val since = lastKnown?.minus(RESCAN_WINDOW_MS) ?: 0L
            importThread(thread.id, since, country)
        }
    }

    private suspend fun importThread(threadId: Long, sinceMs: Long, country: String) {
        val messages = reader.messages(threadId, sinceMs).map { it.toPlatformMessage(country) }
        if (messages.isNotEmpty()) {
            messenfeur.importMessages(ConversationRef(accountId, threadId.toString()), messages)
        }
    }

    private suspend fun ensureAccount() {
        val status = if (isDefaultSmsApp) AccountStatus.Active
        else AccountStatus.NeedsAttention(context.getString(R.string.sms_not_default))
        messenfeur.upsertPlatformAccount(ServiceKind.SMS, ACCOUNT_LOCAL_ID, context.getString(R.string.sms_account_name), null, status)
    }

    /** The conversation with [address], created in the provider if needed. */
    suspend fun conversationFor(address: String): ConversationRef {
        val threadId = Telephony.Threads.getOrCreateThreadId(context, address)
        ensureAccount()
        val country = countryIso
        val normalized = PhoneNumbers.normalize(address, country)
        val existing = reader.threads().firstOrNull { it.id == threadId }
        val conversation = existing?.toConversation(country, 0) ?: PlatformConversation(
            remoteId = threadId.toString(),
            kind = ConversationKind.DIRECT,
            title = null,
            participants = listOf(participant(normalized, address, country)),
            unreadCount = 0u,
            lastActivityMs = 0,
        )
        messenfeur.importConversations(accountId, listOf(conversation))
        importThread(threadId, 0, country)
        return ConversationRef(accountId, threadId.toString())
    }

    // Receiving

    /** Stores an incoming SMS in the provider. Only the default SMS app receives SMS_DELIVER. */
    internal fun storeIncoming(intent: Intent): Long? {
        val parts = Telephony.Sms.Intents.getMessagesFromIntent(intent) ?: return null
        val first = parts.firstOrNull() ?: return null
        val address = first.displayOriginatingAddress ?: return null
        val body = parts.joinToString("") { it.displayMessageBody.orEmpty() }
        val values = ContentValues().apply {
            put(Telephony.Sms.ADDRESS, address)
            put(Telephony.Sms.BODY, body)
            put(Telephony.Sms.DATE, System.currentTimeMillis())
            put(Telephony.Sms.DATE_SENT, first.timestampMillis)
            put(Telephony.Sms.READ, 0)
            put(Telephony.Sms.SEEN, 0)
            put(Telephony.Sms.TYPE, Telephony.Sms.MESSAGE_TYPE_INBOX)
            intent.getIntExtra("subscription", -1).takeIf { it >= 0 }?.let { put(Telephony.Sms.SUBSCRIPTION_ID, it) }
        }
        val uri = context.contentResolver.insert(Telephony.Sms.Inbox.CONTENT_URI, values) ?: return null
        context.contentResolver.query(uri, arrayOf(Telephony.Sms.THREAD_ID), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) return cursor.getLong(0)
        }
        return null
    }

    /** Imports a thread right after an incoming message, without waiting for the debounce. */
    internal suspend fun syncThread(threadId: Long) = syncLock.withLock {
        ensureAccount()
        val country = countryIso
        val thread = reader.threads().firstOrNull { it.id == threadId } ?: return@withLock
        val unread = reader.unreadCounts()[threadId] ?: 0
        messenfeur.importConversations(accountId, listOf(thread.toConversation(country, unread)))
        importThread(threadId, System.currentTimeMillis() - RESCAN_WINDOW_MS, country)
    }

    /** Marks a thread's incoming messages as read in the provider, like the core does. */
    fun markThreadRead(threadId: Long) {
        if (!isDefaultSmsApp) return
        val values = ContentValues().apply {
            put(Telephony.Sms.READ, 1)
            put(Telephony.Sms.SEEN, 1)
        }
        context.contentResolver.update(Telephony.Sms.Inbox.CONTENT_URI, values, "${Telephony.Sms.THREAD_ID} = ? AND ${Telephony.Sms.READ} = 0", arrayOf(threadId.toString()))
        context.contentResolver.update(Telephony.Mms.Inbox.CONTENT_URI, values, "${Telephony.Mms.THREAD_ID} = ? AND ${Telephony.Mms.READ} = 0", arrayOf(threadId.toString()))
    }

    /**
     * Deletes an SMS or MMS from the provider. The provider is where SMS live on Android, so
     * deleting one only from Messenfeur's copy would bring it back at the next sync.
     */
    fun deleteFromProvider(remoteId: String): Boolean {
        if (!isDefaultSmsApp) return false
        val (kind, id) = remoteId.split(':', limit = 2).takeIf { it.size == 2 } ?: return false
        val base = when (kind) {
            "sms" -> Telephony.Sms.CONTENT_URI
            "mms" -> Telephony.Mms.CONTENT_URI
            else -> return false
        }
        val providerId = id.toLongOrNull() ?: return false
        return context.contentResolver.delete(android.content.ContentUris.withAppendedId(base, providerId), null, null) > 0
    }

    // Sending

    override fun send(request: OutgoingRequest) {
        val content = request.content
        val failure = when {
            !isDefaultSmsApp -> context.getString(R.string.sms_send_needs_default)
            request.recipients.isEmpty() -> context.getString(R.string.sms_send_failed)
            content is MessageContent.Media && request.media == null -> context.getString(R.string.sms_send_mms_unsupported)
            content !is MessageContent.Text && content !is MessageContent.Media -> context.getString(R.string.sms_send_mms_unsupported)
            else -> null
        }
        if (failure != null) {
            messenfeur.reportOutgoing(request.messageId, OutgoingResult.Failed(failure))
            return
        }
        // Media and group messages go as MMS; a text to one person as SMS.
        if (content is MessageContent.Media || request.recipients.size > 1) sendMms(request) else sendSms(request, (content as MessageContent.Text).text)
    }

    private fun sendSms(request: OutgoingRequest, text: String) {
        val address = request.recipients.single()
        val threadId = request.conversation.remoteId.toLong()
        val subscription = sendingSubscription(context, threadId)
        try {
            val values = ContentValues().apply {
                put(Telephony.Sms.ADDRESS, address)
                put(Telephony.Sms.BODY, text)
                put(Telephony.Sms.DATE, System.currentTimeMillis())
                put(Telephony.Sms.READ, 1)
                put(Telephony.Sms.SEEN, 1)
                put(Telephony.Sms.TYPE, Telephony.Sms.MESSAGE_TYPE_OUTBOX)
                put(Telephony.Sms.THREAD_ID, threadId)
                subscription?.let { put(Telephony.Sms.SUBSCRIPTION_ID, it) }
            }
            val uri = context.contentResolver.insert(Telephony.Sms.CONTENT_URI, values)
                ?: error(context.getString(R.string.sms_send_refused))
            val providerId = uri.lastPathSegment!!.toLong()
            messenfeur.linkOutgoing(request.messageId, "sms:$providerId")

            val manager = smsManager(context, subscription)
            val parts = manager.divideMessage(text)
            val sent = ArrayList<PendingIntent?>(parts.size)
            val delivered = ArrayList<PendingIntent?>(parts.size)
            parts.indices.forEach { index ->
                val last = index == parts.lastIndex
                sent += if (last) statusIntent(SmsStatusReceiver.ACTION_SENT, request.messageId, providerId) else null
                delivered += if (last) statusIntent(SmsStatusReceiver.ACTION_DELIVERED, request.messageId, providerId) else null
            }
            manager.sendMultipartTextMessage(address, null, parts, sent, delivered)
        } catch (error: Exception) {
            messenfeur.reportOutgoing(request.messageId, OutgoingResult.Failed(error.message ?: context.getString(R.string.sms_send_failed)))
        }
    }

    private fun sendMms(request: OutgoingRequest) {
        try {
            val (attachment, text) = when (val content = request.content) {
                is MessageContent.Media -> content.attachments.firstOrNull() to content.caption
                is MessageContent.Text -> null to content.text
                else -> null to null
            }
            val parts = mms.parts(request.media, attachment?.mimeType, attachment?.fileName, text)
            val outgoing = mms.prepare(request.conversation.remoteId.toLong(), request.recipients, parts)
            messenfeur.linkOutgoing(request.messageId, "mms:${outgoing.providerId}")
            mms.send(outgoing, sendingSubscription(context, request.conversation.remoteId.toLong()), statusIntent(SmsStatusReceiver.ACTION_MMS_SENT, request.messageId, outgoing.providerId))
        } catch (_: MmsSender.TooLarge) {
            messenfeur.reportOutgoing(request.messageId, OutgoingResult.Failed(context.getString(R.string.sms_send_too_large)))
        } catch (error: Exception) {
            messenfeur.reportOutgoing(request.messageId, OutgoingResult.Failed(error.message ?: context.getString(R.string.sms_send_failed)))
        }
    }

    /** Called by [SmsStatusReceiver] when the radio reports on a message. */
    internal fun onStatus(action: String, messageId: String, providerId: Long, resultCode: Int) {
        if (action == SmsStatusReceiver.ACTION_MMS_SENT) {
            val sent = resultCode == android.app.Activity.RESULT_OK
            mms.finish(providerId, sent)
            val result = if (sent) OutgoingResult.Sent("mms:$providerId") else OutgoingResult.Failed(mmsFailureReason(resultCode))
            runCatching { messenfeur.reportOutgoing(messageId, result) }
            return
        }
        val uri = android.content.ContentUris.withAppendedId(Telephony.Sms.CONTENT_URI, providerId)
        val result = when (action) {
            SmsStatusReceiver.ACTION_SENT -> if (resultCode == android.app.Activity.RESULT_OK) {
                updateProvider(uri) { put(Telephony.Sms.TYPE, Telephony.Sms.MESSAGE_TYPE_SENT) }
                OutgoingResult.Sent("sms:$providerId")
            } else {
                updateProvider(uri) { put(Telephony.Sms.TYPE, Telephony.Sms.MESSAGE_TYPE_FAILED) }
                OutgoingResult.Failed(sendFailureReason(resultCode))
            }
            else -> {
                updateProvider(uri) { put(Telephony.Sms.STATUS, Telephony.Sms.STATUS_COMPLETE) }
                OutgoingResult.Delivered
            }
        }
        runCatching { messenfeur.reportOutgoing(messageId, result) }
    }

    private fun updateProvider(uri: android.net.Uri, values: ContentValues.() -> Unit) {
        runCatching { context.contentResolver.update(uri, ContentValues().apply(values), null, null) }
    }

    private fun statusIntent(action: String, messageId: String, providerId: Long): PendingIntent {
        val intent = Intent(action, null, context, SmsStatusReceiver::class.java)
            .putExtra(SmsStatusReceiver.EXTRA_MESSAGE_ID, messageId)
            .putExtra(SmsStatusReceiver.EXTRA_PROVIDER_ID, providerId)
        val requestCode = (providerId * 4 + when (action) {
            SmsStatusReceiver.ACTION_SENT -> 0
            SmsStatusReceiver.ACTION_DELIVERED -> 1
            else -> 2
        }).toInt()
        return PendingIntent.getBroadcast(context, requestCode, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    private fun mmsFailureReason(resultCode: Int) = when (resultCode) {
        SmsManager.MMS_ERROR_NO_DATA_NETWORK, SmsManager.MMS_ERROR_UNABLE_CONNECT_MMS -> context.getString(R.string.sms_error_mms_data)
        else -> context.getString(R.string.sms_error_mms_code, resultCode)
    }

    private fun sendFailureReason(resultCode: Int) = when (resultCode) {
        SmsManager.RESULT_ERROR_NO_SERVICE -> context.getString(R.string.sms_error_no_service)
        SmsManager.RESULT_ERROR_RADIO_OFF -> context.getString(R.string.sms_error_radio_off)
        SmsManager.RESULT_ERROR_NULL_PDU, SmsManager.RESULT_ERROR_GENERIC_FAILURE -> context.getString(R.string.sms_error_refused)
        else -> context.getString(R.string.sms_error_code, resultCode)
    }

    // Mapping

    private fun mmsKind(mimeType: String) = when {
        mimeType == "image/gif" -> ContentKind.GIF
        mimeType.startsWith("image/") -> ContentKind.PHOTO
        mimeType.startsWith("video/") -> ContentKind.VIDEO
        mimeType.startsWith("audio/") -> ContentKind.AUDIO
        else -> ContentKind.FILE
    }

    private fun participant(normalized: String, raw: String, country: String) = ParticipantRecord(
        remoteId = normalized,
        displayName = contacts.lookup(raw),
        handle = PhoneNumbers.display(raw, country),
        avatarUrl = contacts.photo(raw),
    )

    private fun ProviderThread.toConversation(country: String, unread: Int) = PlatformConversation(
        remoteId = id.toString(),
        kind = if (addresses.size > 1) ConversationKind.GROUP else ConversationKind.DIRECT,
        title = null,
        participants = addresses.map { participant(PhoneNumbers.normalize(it, country), it, country) },
        unreadCount = unread.toUInt(),
        lastActivityMs = dateMs,
    )

    private fun ProviderMessage.toPlatformMessage(country: String): PlatformMessage {
        val content = if (parts.isEmpty()) {
            MessageContent.Text(text.orEmpty())
        } else {
            MessageContent.Media(
                attachments = parts.map { part ->
                    AttachmentRecord(
                        kind = mmsKind(part.mimeType),
                        mimeType = part.mimeType,
                        fileName = part.fileName,
                        sizeBytes = null,
                        width = null,
                        height = null,
                        durationMs = null,
                        localUri = part.uri,
                        remoteRef = null,
                        previewRef = null,
                    )
                },
                caption = text,
            )
        }
        return PlatformMessage(
            remoteId = remoteId,
            senderRemoteId = from?.let { PhoneNumbers.normalize(it, country) },
            sentAtMs = dateMs,
            content = content,
            state = when (state) {
                ProviderState.Received -> DeliveryState.Received
                ProviderState.Sending -> DeliveryState.Sending
                ProviderState.Sent -> DeliveryState.Sent
                ProviderState.Delivered -> DeliveryState.Delivered
                ProviderState.Failed -> DeliveryState.Failed(context.getString(R.string.sms_not_sent))
            },
        )
    }

    companion object {
        const val ACCOUNT_LOCAL_ID = "device"
        private const val SYNC_DEBOUNCE_MS = 400L
        private const val RESCAN_WINDOW_MS = 7L * 24 * 60 * 60 * 1000
    }
}
