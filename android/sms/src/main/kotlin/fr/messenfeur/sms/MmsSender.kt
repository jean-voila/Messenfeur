package fr.messenfeur.sms

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.provider.Telephony
import android.telephony.SmsManager
import android.telephony.SubscriptionManager
import androidx.core.content.FileProvider
import androidx.core.net.toUri
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.math.max

/**
 * Sends MMS as the default SMS app: the message goes into the provider's outbox first (the
 * provider is where SMS and MMS live), then its PDU goes to the system's MMS service.
 */
internal class MmsSender(private val context: Context) {

    class Outgoing(val providerId: Long, val pdu: File)

    /** Largest message the carrier accepts, with room for the headers and the layout. */
    private val maxBytes: Int
        get() = (runCatching { smsManager(context).carrierConfigValues.getInt(SmsManager.MMS_CONFIG_MAX_MESSAGE_SIZE) }.getOrNull()
            ?.takeIf { it > 0 } ?: DEFAULT_MAX_BYTES) - 8_000

    /** Builds the parts to send: the media (pictures shrunk to fit) and the text, if any. */
    fun parts(media: ByteArray?, mimeType: String?, fileName: String?, text: String?): List<MmsPdu.Part> {
        val parts = mutableListOf<MmsPdu.Part>()
        if (media != null && mimeType != null) {
            val (data, type) = fit(media, mimeType)
            parts += MmsPdu.Part(type, MmsPdu.partName(0, type, fileName.takeIf { type == mimeType }), data)
        }
        text?.takeIf(String::isNotBlank)?.let { parts += MmsPdu.Part("text/plain", "text.txt", it.toByteArray()) }
        val total = parts.sumOf { it.data.size }
        if (total > maxBytes) throw TooLarge()
        return parts
    }

    class TooLarge : Exception()

    /** Writes the message to the provider's outbox and its PDU to a file the MMS service reads. */
    fun prepare(threadId: Long, recipients: List<String>, parts: List<MmsPdu.Part>): Outgoing {
        val resolver = context.contentResolver
        val transactionId = "T${System.currentTimeMillis().toString(16)}"
        val values = ContentValues().apply {
            put(Telephony.Mms.THREAD_ID, threadId)
            put(Telephony.Mms.DATE, System.currentTimeMillis() / 1000)
            put(Telephony.Mms.READ, 1)
            put(Telephony.Mms.SEEN, 1)
            put(Telephony.Mms.MESSAGE_BOX, Telephony.Mms.MESSAGE_BOX_OUTBOX)
            put(Telephony.Mms.MESSAGE_TYPE, M_SEND_REQ)
            put(Telephony.Mms.MMS_VERSION, MMS_VERSION_1_2)
            put(Telephony.Mms.CONTENT_TYPE, "application/vnd.wap.multipart.related")
            put(Telephony.Mms.MESSAGE_CLASS, "personal")
            put(Telephony.Mms.TRANSACTION_ID, transactionId)
            put(Telephony.Mms.TEXT_ONLY, if (parts.all { it.isText }) 1 else 0)
        }
        val uri = resolver.insert(Telephony.Mms.Outbox.CONTENT_URI, values) ?: error("refused")
        val id = ContentUris.parseId(uri)
        try {
            parts.forEachIndexed { index, part ->
                val partValues = ContentValues().apply {
                    put(Telephony.Mms.Part.SEQ, index)
                    put(Telephony.Mms.Part.CONTENT_TYPE, part.mimeType)
                    put(Telephony.Mms.Part.NAME, part.name)
                    put(Telephony.Mms.Part.CONTENT_ID, "<${part.name}>")
                    put(Telephony.Mms.Part.CONTENT_LOCATION, part.name)
                    if (part.isText) {
                        put(Telephony.Mms.Part.CHARSET, UTF_8)
                        put(Telephony.Mms.Part.TEXT, String(part.data))
                    }
                }
                val partUri = resolver.insert("content://mms/$id/part".toUri(), partValues) ?: error("part refused")
                if (!part.isText) resolver.openOutputStream(partUri)?.use { it.write(part.data) } ?: error("part refused")
            }
            fun address(value: String, type: Int) = ContentValues().apply {
                put(Telephony.Mms.Addr.ADDRESS, value)
                put(Telephony.Mms.Addr.TYPE, type)
                put(Telephony.Mms.Addr.CHARSET, UTF_8)
            }
            resolver.insert("content://mms/$id/addr".toUri(), address("insert-address-token", ADDR_FROM))
            recipients.forEach { resolver.insert("content://mms/$id/addr".toUri(), address(it, ADDR_TO)) }

            val directory = File(context.cacheDir, "mms").apply { mkdirs() }
            val pdu = File(directory, "$id.pdu")
            pdu.writeBytes(MmsPdu.sendRequest(recipients, parts, transactionId))
            return Outgoing(id, pdu)
        } catch (error: Exception) {
            resolver.delete(uri, null, null)
            throw error
        }
    }

    fun send(outgoing: Outgoing, subscription: Int?, sent: android.app.PendingIntent) {
        val uri: Uri = FileProvider.getUriForFile(context, "${context.packageName}.files", outgoing.pdu)
        smsManager(context, subscription).sendMultimediaMessage(context, uri, null, null, sent)
    }

    /** Moves the message to the sent or failed box once the MMS service reports. */
    fun finish(providerId: Long, sent: Boolean) {
        File(File(context.cacheDir, "mms"), "$providerId.pdu").delete()
        val values = ContentValues().apply {
            put(Telephony.Mms.MESSAGE_BOX, if (sent) Telephony.Mms.MESSAGE_BOX_SENT else Telephony.Mms.MESSAGE_BOX_FAILED)
        }
        runCatching { context.contentResolver.update(ContentUris.withAppendedId(Telephony.Mms.CONTENT_URI, providerId), values, null, null) }
    }

    /** Shrinks a picture until it fits the carrier's limit; other media are sent as they are. */
    private fun fit(data: ByteArray, mimeType: String): Pair<ByteArray, String> {
        val limit = maxBytes
        if (data.size <= limit || !mimeType.startsWith("image/") || mimeType == "image/gif") return data to mimeType
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(data, 0, data.size, bounds)
        var side = MAX_SIDE
        while (side >= MIN_SIDE) {
            val sample = Integer.highestOneBit(max(1, max(bounds.outWidth, bounds.outHeight) / side))
            val bitmap = BitmapFactory.decodeByteArray(data, 0, data.size, BitmapFactory.Options().apply { inSampleSize = sample })
                ?: return data to mimeType
            val scale = side.toFloat() / max(bitmap.width, bitmap.height)
            val scaled = if (scale < 1f) Bitmap.createScaledBitmap(bitmap, (bitmap.width * scale).toInt(), (bitmap.height * scale).toInt(), true) else bitmap
            for (quality in intArrayOf(85, 70, 55)) {
                val out = ByteArrayOutputStream()
                scaled.compress(Bitmap.CompressFormat.JPEG, quality, out)
                if (out.size() <= limit) return out.toByteArray() to "image/jpeg"
            }
            side = side * 3 / 4
        }
        return data to mimeType
    }

    companion object {
        private const val DEFAULT_MAX_BYTES = 300 * 1024
        private const val MAX_SIDE = 1600
        private const val MIN_SIDE = 320
        private const val M_SEND_REQ = 128
        private const val MMS_VERSION_1_2 = 18
        private const val UTF_8 = 106
        private const val ADDR_FROM = 137
        private const val ADDR_TO = 151
    }
}

/**
 * The SMS manager for [subscription] when one is known, else for the default SMS SIM. Without an
 * explicit SIM, a dual-SIM phone set to "ask every time" has no default, and some (Xiaomi's among
 * them) then refuse every message with a generic failure.
 */
internal fun smsManager(context: Context, subscription: Int? = null): SmsManager {
    val id = subscription?.takeIf(SubscriptionManager::isValidSubscriptionId)
    return when {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> context.getSystemService(SmsManager::class.java).let { if (id != null) it.createForSubscriptionId(id) else it }
        id != null -> @Suppress("DEPRECATION") SmsManager.getSmsManagerForSubscriptionId(id)
        else -> @Suppress("DEPRECATION") SmsManager.getDefault()
    }
}

/**
 * The SIM to send from: the one the conversation last used, when it is still in the phone, else
 * the default SMS SIM, else the phone's only or first active SIM. Null when none can be told.
 */
internal fun sendingSubscription(context: Context, threadId: Long?): Int? {
    val active = activeSubscriptions(context)
    fun usable(id: Int) = SubscriptionManager.isValidSubscriptionId(id) && (active == null || id in active)
    val lastUsed = threadId?.let { thread ->
        runCatching {
            context.contentResolver.query(
                android.provider.Telephony.Sms.CONTENT_URI,
                arrayOf(android.provider.Telephony.Sms.SUBSCRIPTION_ID),
                "${android.provider.Telephony.Sms.THREAD_ID} = ? AND ${android.provider.Telephony.Sms.SUBSCRIPTION_ID} >= 0",
                arrayOf(thread.toString()),
                "${android.provider.Telephony.Sms.DATE} DESC LIMIT 1",
            )?.use { cursor -> if (cursor.moveToFirst()) cursor.getInt(0) else null }
        }.getOrNull()
    }
    return listOfNotNull(lastUsed, SubscriptionManager.getDefaultSmsSubscriptionId(), SubscriptionManager.getDefaultSubscriptionId())
        .firstOrNull(::usable)
        ?: active?.firstOrNull()
}

/** The ids of the active SIMs, or null without the phone permission to list them. */
private fun activeSubscriptions(context: Context): List<Int>? {
    if (context.checkSelfPermission(android.Manifest.permission.READ_PHONE_STATE) != android.content.pm.PackageManager.PERMISSION_GRANTED) return null
    return runCatching {
        context.getSystemService(SubscriptionManager::class.java)?.activeSubscriptionInfoList.orEmpty()
            .sortedBy { it.simSlotIndex }
            .map { it.subscriptionId }
    }.getOrNull()
}
