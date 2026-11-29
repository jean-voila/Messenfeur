package fr.messenfeur.sms

import android.content.ContentResolver
import android.database.Cursor
import android.net.Uri
import android.provider.Telephony
import androidx.core.net.toUri

/** A thread of the Android SMS/MMS provider. */
internal data class ProviderThread(
    val id: Long,
    val dateMs: Long,
    val addresses: List<String>,
)

/** One SMS or MMS, as stored by Android. */
internal data class ProviderMessage(
    /** `sms:<id>` or `mms:<id>`: SMS and MMS ids are counted separately. */
    val remoteId: String,
    val threadId: Long,
    /** Sender address for incoming messages, null for the phone's own. */
    val from: String?,
    val dateMs: Long,
    val text: String?,
    val parts: List<ProviderPart>,
    val state: ProviderState,
    val read: Boolean,
)

internal data class ProviderPart(val uri: String, val mimeType: String, val fileName: String?)

internal enum class ProviderState { Received, Sending, Sent, Delivered, Failed }

/**
 * Reads the provider Android keeps for SMS and MMS. Only the default SMS app may write to it;
 * any app holding READ_SMS may read it.
 */
internal class TelephonyReader(private val resolver: ContentResolver) {

    fun threads(): List<ProviderThread> {
        val addresses = canonicalAddresses()
        val threads = mutableListOf<ProviderThread>()
        resolver.query(
            "content://mms-sms/conversations?simple=true".toUri(),
            arrayOf(Telephony.Threads._ID, Telephony.Threads.DATE, Telephony.Threads.RECIPIENT_IDS, Telephony.Threads.MESSAGE_COUNT),
            null, null, "${Telephony.Threads.DATE} DESC",
        )?.use { cursor ->
            while (cursor.moveToNext()) {
                if (cursor.getInt(3) == 0) continue
                val recipients = cursor.getString(2).orEmpty().split(' ').mapNotNull { it.toLongOrNull()?.let(addresses::get) }
                if (recipients.isEmpty()) continue
                threads += ProviderThread(id = cursor.getLong(0), dateMs = cursor.getLong(1), addresses = recipients)
            }
        }
        return threads
    }

    /** Unread incoming messages per thread. */
    fun unreadCounts(): Map<Long, Int> {
        val counts = mutableMapOf<Long, Int>()
        fun count(uri: Uri, selection: String) {
            resolver.query(uri, arrayOf("thread_id"), selection, null, null)?.use { cursor ->
                while (cursor.moveToNext()) counts.merge(cursor.getLong(0), 1, Int::plus)
            }
        }
        count(Telephony.Sms.Inbox.CONTENT_URI, "${Telephony.Sms.READ} = 0")
        count(Telephony.Mms.Inbox.CONTENT_URI, "${Telephony.Mms.READ} = 0")
        return counts
    }

    /** Messages of a thread dated at or after [sinceMs], oldest first. */
    fun messages(threadId: Long, sinceMs: Long): List<ProviderMessage> =
        (sms(threadId, sinceMs) + mms(threadId, sinceMs)).sortedBy(ProviderMessage::dateMs)

    fun sms(threadId: Long, sinceMs: Long): List<ProviderMessage> {
        val messages = mutableListOf<ProviderMessage>()
        resolver.query(
            Telephony.Sms.CONTENT_URI,
            arrayOf(
                Telephony.Sms._ID, Telephony.Sms.ADDRESS, Telephony.Sms.DATE, Telephony.Sms.BODY,
                Telephony.Sms.TYPE, Telephony.Sms.STATUS, Telephony.Sms.READ,
            ),
            "${Telephony.Sms.THREAD_ID} = ? AND ${Telephony.Sms.DATE} >= ? AND ${Telephony.Sms.TYPE} != ?",
            arrayOf(threadId.toString(), sinceMs.toString(), Telephony.Sms.MESSAGE_TYPE_DRAFT.toString()),
            "${Telephony.Sms.DATE} ASC",
        )?.use { cursor ->
            while (cursor.moveToNext()) {
                val type = cursor.getInt(4)
                val state = when (type) {
                    Telephony.Sms.MESSAGE_TYPE_INBOX -> ProviderState.Received
                    Telephony.Sms.MESSAGE_TYPE_FAILED -> ProviderState.Failed
                    Telephony.Sms.MESSAGE_TYPE_OUTBOX, Telephony.Sms.MESSAGE_TYPE_QUEUED -> ProviderState.Sending
                    else -> when (cursor.getInt(5)) {
                        Telephony.Sms.STATUS_COMPLETE -> ProviderState.Delivered
                        Telephony.Sms.STATUS_FAILED -> ProviderState.Failed
                        else -> ProviderState.Sent
                    }
                }
                messages += ProviderMessage(
                    remoteId = "sms:${cursor.getLong(0)}",
                    threadId = threadId,
                    from = if (state == ProviderState.Received) cursor.getString(1) else null,
                    dateMs = cursor.getLong(2),
                    text = cursor.getString(3),
                    parts = emptyList(),
                    state = state,
                    read = cursor.getInt(6) != 0,
                )
            }
        }
        return messages
    }

    fun mms(threadId: Long, sinceMs: Long): List<ProviderMessage> {
        val messages = mutableListOf<ProviderMessage>()
        // MMS dates are in seconds.
        resolver.query(
            Telephony.Mms.CONTENT_URI,
            arrayOf(Telephony.Mms._ID, Telephony.Mms.DATE, Telephony.Mms.MESSAGE_BOX, Telephony.Mms.READ),
            "${Telephony.Mms.THREAD_ID} = ? AND ${Telephony.Mms.DATE} >= ? AND ${Telephony.Mms.MESSAGE_BOX} != ?",
            arrayOf(threadId.toString(), (sinceMs / 1000).toString(), Telephony.Mms.MESSAGE_BOX_DRAFTS.toString()),
            "${Telephony.Mms.DATE} ASC",
        )?.use { cursor ->
            while (cursor.moveToNext()) {
                val id = cursor.getLong(0)
                val box = cursor.getInt(2)
                val state = when (box) {
                    Telephony.Mms.MESSAGE_BOX_INBOX -> ProviderState.Received
                    Telephony.Mms.MESSAGE_BOX_OUTBOX -> ProviderState.Sending
                    Telephony.Mms.MESSAGE_BOX_FAILED -> ProviderState.Failed
                    else -> ProviderState.Sent
                }
                val (text, parts) = mmsParts(id)
                messages += ProviderMessage(
                    remoteId = "mms:$id",
                    threadId = threadId,
                    from = if (state == ProviderState.Received) mmsSender(id) else null,
                    dateMs = cursor.getLong(1) * 1000,
                    text = text,
                    parts = parts,
                    state = state,
                    read = cursor.getInt(3) != 0,
                )
            }
        }
        return messages
    }

    private fun mmsParts(messageId: Long): Pair<String?, List<ProviderPart>> {
        val texts = mutableListOf<String>()
        val parts = mutableListOf<ProviderPart>()
        resolver.query(
            "content://mms/part".toUri(),
            arrayOf(Telephony.Mms.Part._ID, Telephony.Mms.Part.CONTENT_TYPE, Telephony.Mms.Part.TEXT, Telephony.Mms.Part.NAME, Telephony.Mms.Part.CONTENT_LOCATION),
            "${Telephony.Mms.Part.MSG_ID} = ?",
            arrayOf(messageId.toString()),
            Telephony.Mms.Part.SEQ,
        )?.use { cursor ->
            while (cursor.moveToNext()) {
                val type = cursor.getString(1).orEmpty().lowercase()
                when {
                    type == "text/plain" -> cursor.getString(2)?.takeIf(String::isNotBlank)?.let(texts::add)
                    type == "application/smil" -> Unit
                    else -> parts += ProviderPart(
                        uri = "content://mms/part/${cursor.getLong(0)}",
                        mimeType = type,
                        fileName = cursor.stringOrNull(3) ?: cursor.stringOrNull(4),
                    )
                }
            }
        }
        return texts.joinToString("\n").ifEmpty { null } to parts
    }

    private fun mmsSender(messageId: Long): String? {
        resolver.query(
            "content://mms/$messageId/addr".toUri(),
            arrayOf(Telephony.Mms.Addr.ADDRESS),
            "${Telephony.Mms.Addr.TYPE} = 137", // PduHeaders.FROM
            null, null,
        )?.use { cursor -> if (cursor.moveToFirst()) return cursor.getString(0) }
        return null
    }

    private fun canonicalAddresses(): Map<Long, String> {
        val addresses = mutableMapOf<Long, String>()
        resolver.query("content://mms-sms/canonical-addresses".toUri(), arrayOf("_id", "address"), null, null, null)
            ?.use { cursor ->
                while (cursor.moveToNext()) {
                    cursor.getString(1)?.let { addresses[cursor.getLong(0)] = it }
                }
            }
        return addresses
    }

    private fun Cursor.stringOrNull(index: Int): String? = if (isNull(index)) null else getString(index)
}
