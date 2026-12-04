package fr.messenfeur.app.media

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import android.content.Context
import coil3.ImageLoader
import coil3.decode.DataSource as CoilDataSource
import coil3.decode.ImageSource
import coil3.fetch.FetchResult
import coil3.fetch.Fetcher
import coil3.fetch.SourceFetchResult
import coil3.request.Options
import fr.messenfeur.core.Messenfeur
import okio.Buffer
import okio.FileSystem
import kotlin.math.min

/**
 * Media a service only hands out encrypted (Signal attachments and profile pictures) are
 * fetched and decrypted by the core, then kept in memory: nothing is written to disk.
 */
object CoreMedia {
    private val schemes = setOf("signal-attachment", "signal-avatar", "signal-group-avatar", "telegram-file", "whatsapp-media", "whatsapp-thumb", "messenger-media", "wallpaper-image")

    fun handles(reference: String?): Boolean = reference != null && reference.substringBefore(':') in schemes

    fun handles(uri: Uri): Boolean = uri.scheme in schemes
}

/** Loads `signal-…` references for Coil, from the core. */
class CoreMediaFetcher(private val reference: String, private val messenfeur: () -> Messenfeur?) : Fetcher {
    override suspend fun fetch(): FetchResult {
        val core = messenfeur() ?: error("The local database is not open")
        val bytes = core.loadMediaBlocking(reference)
        return SourceFetchResult(
            source = ImageSource(Buffer().write(bytes), FileSystem.SYSTEM),
            mimeType = null,
            dataSource = CoilDataSource.NETWORK,
        )
    }

    class Factory(private val messenfeur: () -> Messenfeur?) : Fetcher.Factory<coil3.Uri> {
        override fun create(data: coil3.Uri, options: Options, imageLoader: ImageLoader): Fetcher? {
            val text = data.toString()
            return if (CoreMedia.handles(text)) CoreMediaFetcher(text, messenfeur) else null
        }
    }
}

/**
 * A Media3 data source that plays `signal-…` references from memory and everything else with
 * the default sources (files, content URIs, HTTPS).
 */
@UnstableApi
class CoreMediaDataSource(private val messenfeur: () -> Messenfeur?, private val fallback: DataSource) : BaseDataSource(true) {
    private var bytes: ByteArray? = null
    private var position = 0
    private var remaining = 0
    private var uri: Uri? = null
    private var delegated = false

    override fun open(dataSpec: DataSpec): Long {
        uri = dataSpec.uri
        if (!CoreMedia.handles(dataSpec.uri)) {
            delegated = true
            return fallback.open(dataSpec)
        }
        transferInitializing(dataSpec)
        val core = messenfeur() ?: throw java.io.IOException("The local database is not open")
        val data = try {
            core.loadMediaBlocking(dataSpec.uri.toString())
        } catch (error: Exception) {
            throw java.io.IOException(error)
        }
        bytes = data
        position = dataSpec.position.toInt().coerceIn(0, data.size)
        remaining = if (dataSpec.length == C.LENGTH_UNSET.toLong()) data.size - position else min(dataSpec.length.toInt(), data.size - position)
        transferStarted(dataSpec)
        return remaining.toLong()
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (delegated) return fallback.read(buffer, offset, length)
        if (length == 0) return 0
        if (remaining == 0) return C.RESULT_END_OF_INPUT
        val data = bytes ?: return C.RESULT_END_OF_INPUT
        val count = min(length, remaining)
        System.arraycopy(data, position, buffer, offset, count)
        position += count
        remaining -= count
        bytesTransferred(count)
        return count
    }

    override fun getUri(): Uri? = uri

    override fun close() {
        if (delegated) {
            delegated = false
            fallback.close()
            return
        }
        if (bytes != null) {
            bytes = null
            transferEnded()
        }
        uri = null
    }

    class Factory(private val context: Context, private val messenfeur: () -> Messenfeur?) : DataSource.Factory {
        override fun createDataSource(): DataSource =
            CoreMediaDataSource(messenfeur, DefaultDataSource.Factory(context).createDataSource())
    }
}


/**
 * The photo of the phone's contact with this number, as Signal and WhatsApp show it when the
 * person has no profile picture of their own (or none Messenfeur can read). Read only with the
 * contacts permission; nothing is copied.
 */
object ContactPhotos {
    const val SCHEME = "contact-photo"

    /** A reference for this number, or null when it is not a phone number. */
    fun reference(number: String?): String? {
        val digits = number?.filter { it.isDigit() || it == '+' } ?: return null
        if (digits.count(Char::isDigit) < 6 || number.any(Char::isLetter)) return null
        return "$SCHEME:$digits"
    }
}

class ContactPhotoFetcher(private val context: Context, private val number: String) : Fetcher {
    override suspend fun fetch(): FetchResult {
        if (context.checkSelfPermission(android.Manifest.permission.READ_CONTACTS) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            error("No contacts permission")
        }
        val resolver = context.contentResolver
        val lookup = android.provider.ContactsContract.PhoneLookup.CONTENT_FILTER_URI.buildUpon().appendPath(number).build()
        val photo = resolver.query(lookup, arrayOf(android.provider.ContactsContract.PhoneLookup.PHOTO_URI), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        } ?: error("No contact photo")
        val bytes = resolver.openInputStream(android.net.Uri.parse(photo))?.use { it.readBytes() } ?: error("No contact photo")
        return SourceFetchResult(
            source = ImageSource(Buffer().write(bytes), FileSystem.SYSTEM),
            mimeType = null,
            dataSource = CoilDataSource.DISK,
        )
    }

    class Factory(private val context: Context) : Fetcher.Factory<coil3.Uri> {
        override fun create(data: coil3.Uri, options: Options, imageLoader: ImageLoader): Fetcher? {
            val text = data.toString()
            if (!text.startsWith(ContactPhotos.SCHEME + ":")) return null
            return ContactPhotoFetcher(context.applicationContext, text.substringAfter(':'))
        }
    }
}


/**
 * The first frame of a video, for videos that came without a still picture (those sent from
 * this device, some services' own). Local videos are read in place; a service's video is
 * fetched through the core into memory, as playing it would.
 */
object VideoFrames {
    const val SCHEME = "video-frame"

    fun reference(source: String?): String? = source?.let { "$SCHEME:$it" }
}

class VideoFrameFetcher(
    private val context: Context,
    private val source: String,
    private val messenfeur: () -> Messenfeur?,
) : Fetcher {
    override suspend fun fetch(): FetchResult {
        val retriever = android.media.MediaMetadataRetriever()
        try {
            if (CoreMedia.handles(source)) {
                val core = messenfeur() ?: error("The local database is not open")
                val bytes = core.loadMediaBlocking(source)
                retriever.setDataSource(ByteArrayMediaSource(bytes))
            } else {
                retriever.setDataSource(context, android.net.Uri.parse(source))
            }
            val frame = retriever.getScaledFrameAtTime(0, android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 720, 720)
                ?: error("No frame")
            val out = Buffer()
            frame.compress(android.graphics.Bitmap.CompressFormat.JPEG, 85, out.outputStream())
            frame.recycle()
            return SourceFetchResult(source = ImageSource(out, FileSystem.SYSTEM), mimeType = "image/jpeg", dataSource = CoilDataSource.MEMORY)
        } finally {
            retriever.release()
        }
    }

    private class ByteArrayMediaSource(private val bytes: ByteArray) : android.media.MediaDataSource() {
        override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
            if (position >= bytes.size) return -1
            val count = min(size, bytes.size - position.toInt())
            System.arraycopy(bytes, position.toInt(), buffer, offset, count)
            return count
        }

        override fun getSize(): Long = bytes.size.toLong()

        override fun close() {}
    }

    class Factory(private val context: Context, private val messenfeur: () -> Messenfeur?) : Fetcher.Factory<coil3.Uri> {
        override fun create(data: coil3.Uri, options: Options, imageLoader: ImageLoader): Fetcher? {
            val text = data.toString()
            if (!text.startsWith(VideoFrames.SCHEME + ":")) return null
            return VideoFrameFetcher(context.applicationContext, text.substringAfter(':'), messenfeur)
        }
    }
}


/**
 * What the app itself sends, kept in memory while it uploads: picked files can stop being
 * readable once the picker closes, and the service's copy does not exist yet. Keyed by the
 * message's local URI. Photos keep their re-encoded bytes, videos a still frame.
 */
object OutgoingPreviews {
    private val previews = object : android.util.LruCache<String, ByteArray>(48 * 1024 * 1024) {
        override fun sizeOf(key: String, value: ByteArray): Int = value.size
    }

    fun put(localUri: String?, bytes: ByteArray?) {
        if (localUri != null && bytes != null && bytes.isNotEmpty()) previews.put(localUri, bytes)
    }

    fun get(localUri: String?): ByteArray? = localUri?.let(previews::get)
}
