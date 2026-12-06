package fr.messenfeur.app.media

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import androidx.core.net.toUri
import android.os.Environment
import android.provider.MediaStore
import fr.messenfeur.core.Messenfeur
import fr.messenfeur.core.ffi.AttachmentRecord
import fr.messenfeur.core.ffi.ContentKind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Copies a received photo, video or file into the phone's shared storage: photos to
 * Pictures/Messenfeur, videos to Movies/Messenfeur, everything else to Download/Messenfeur, where
 * the gallery and the files app find them. MediaStore needs no permission for the app's own
 * files. View-once media is never saved.
 */
object SavedMedia {
    private const val FOLDER = "Messenfeur"
    // The demo build's pictures, packaged with the app.
    private const val ASSET_PREFIX = "file:///android_asset/"

    /** Whether [attachment] has bytes Messenfeur can copy. */
    fun canSave(attachment: AttachmentRecord): Boolean =
        (attachment.localUri ?: attachment.remoteRef ?: attachment.previewRef) != null

    /** Saves [attachment]; false when its bytes could not be read or written. */
    suspend fun save(context: Context, messenfeur: Messenfeur?, attachment: AttachmentRecord): Boolean = withContext(Dispatchers.IO) {
        val sources = listOfNotNull(attachment.localUri, attachment.remoteRef, attachment.previewRef).distinct()
        sources.any { source -> runCatching { saveFrom(context, messenfeur, attachment, source) }.getOrDefault(false) }
    }

    private fun saveFrom(context: Context, messenfeur: Messenfeur?, attachment: AttachmentRecord, source: String): Boolean {
        val bytes = read(context, messenfeur, source) ?: return false
        if (bytes.isEmpty()) return false
        val mimeType = attachment.mimeType.takeIf { it.isNotBlank() && it != "application/octet-stream" } ?: sniff(bytes) ?: "application/octet-stream"
        val target = Target.of(attachment.kind, mimeType)
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, fileName(attachment.fileName, mimeType))
            put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
            put(MediaStore.MediaColumns.RELATIVE_PATH, target.directory + File.separator + FOLDER)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val resolver = context.contentResolver
        val uri = resolver.insert(target.collection, values) ?: return false
        return try {
            resolver.openOutputStream(uri)?.use { it.write(bytes) } ?: error("No output")
            resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
            true
        } catch (error: Exception) {
            resolver.delete(uri, null, null)
            false
        }
    }

    private fun read(context: Context, messenfeur: Messenfeur?, source: String): ByteArray? = when {
        CoreMedia.handles(source) -> messenfeur?.loadMediaBlocking(source)
        source.startsWith("https://") || source.startsWith("http://") -> download(source)
        source.startsWith(ASSET_PREFIX) -> context.assets.open(source.removePrefix(ASSET_PREFIX)).use(InputStream::readBytes)
        source.startsWith("/") -> File(source).takeIf(File::isFile)?.readBytes()
        else -> context.contentResolver.openInputStream(source.toUri())?.use(InputStream::readBytes)
    }

    private fun download(url: String): ByteArray? {
        val connection = URL(url).openConnection() as HttpURLConnection
        return try {
            connection.connectTimeout = 20_000
            connection.readTimeout = 60_000
            if (connection.responseCode !in 200..299) null else connection.inputStream.use(InputStream::readBytes)
        } finally {
            connection.disconnect()
        }
    }

    private enum class Target(val collection: Uri, val directory: String) {
        Picture(MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), Environment.DIRECTORY_PICTURES),
        Movie(MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), Environment.DIRECTORY_MOVIES),
        Download(MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), Environment.DIRECTORY_DOWNLOADS);

        companion object {
            fun of(kind: ContentKind, mimeType: String): Target = when {
                mimeType.startsWith("image/") -> Picture
                mimeType.startsWith("video/") -> Movie
                kind == ContentKind.PHOTO -> Picture
                kind == ContentKind.VIDEO -> Movie
                else -> Download
            }
        }
    }

    /** The type of common photo and video files, from their first bytes. */
    internal fun sniff(bytes: ByteArray): String? {
        fun at(offset: Int, vararg expected: Int) =
            bytes.size >= offset + expected.size && expected.indices.all { bytes[offset + it].toInt() and 0xFF == expected[it] }
        return when {
            at(0, 0xFF, 0xD8, 0xFF) -> "image/jpeg"
            at(0, 0x89, 0x50, 0x4E, 0x47) -> "image/png"
            at(0, 0x47, 0x49, 0x46, 0x38) -> "image/gif"
            at(0, 0x52, 0x49, 0x46, 0x46) && at(8, 0x57, 0x45, 0x42, 0x50) -> "image/webp"
            at(4, 0x66, 0x74, 0x79, 0x70) && (at(8, 0x68, 0x65, 0x69, 0x63) || at(8, 0x6D, 0x69, 0x66, 0x31)) -> "image/heic"
            at(4, 0x66, 0x74, 0x79, 0x70) -> "video/mp4"
            at(0, 0x1A, 0x45, 0xDF, 0xA3) -> "video/webm"
            at(0, 0x4F, 0x67, 0x67, 0x53) -> "audio/ogg"
            else -> null
        }
    }

    /** The service's file name when it gave one, else a dated name, with an extension for its type. */
    internal fun fileName(given: String?, mimeType: String): String {
        val base = given?.substringAfterLast('/')?.substringAfterLast('\\')?.trim()?.takeIf { it.isNotEmpty() && it != "." && it != ".." }
        if (base != null && base.contains('.')) return base.take(120)
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.ROOT).format(Date())
        val extension = android.webkit.MimeTypeMap.getSingleton().getExtensionFromMimeType(mimeType)
            ?: mimeType.substringAfter('/', "").takeIf { it.isNotEmpty() && it.all(Char::isLetterOrDigit) }
        return (base ?: "Messenfeur_$stamp").take(100) + (extension?.let { ".$it" } ?: "")
    }
}
