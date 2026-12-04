package fr.messenfeur.app.media

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import fr.messenfeur.core.Messenfeur
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Opens a received file in another app. Files the core keeps as service references (Signal,
 * Telegram, WhatsApp, Messenger) are decrypted into a private folder for the other app to read
 * through the file provider, and deleted at the next start of Messenfeur.
 */
object OpenedFiles {
    private const val FOLDER = "opened"

    /** Removes the files opened during an earlier run. */
    fun clean(context: Context) {
        File(context.cacheDir, FOLDER).listFiles()?.forEach { it.delete() }
    }

    /** Opens [reference]; false when it could not be read or nothing on the device opens it. */
    suspend fun open(context: Context, messenfeur: Messenfeur?, reference: String, mimeType: String, fileName: String?): Boolean {
        val uri = when {
            CoreMedia.handles(reference) -> {
                val core = messenfeur ?: return false
                val file = withContext(Dispatchers.IO) {
                    runCatching {
                        val bytes = core.loadMediaBlocking(reference)
                        val folder = File(context.cacheDir, FOLDER).apply { mkdirs() }
                        File(folder, safeName(fileName, mimeType)).apply { writeBytes(bytes) }
                    }.getOrNull()
                } ?: return false
                FileProvider.getUriForFile(context, context.packageName + ".files", file)
            }
            else -> android.net.Uri.parse(reference)
        }
        val intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, mimeType.takeIf { it.isNotBlank() && it != "application/octet-stream" } ?: "*/*")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        return try {
            context.startActivity(Intent.createChooser(intent, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            true
        } catch (_: ActivityNotFoundException) {
            false
        }
    }

    /** A file name without path separators, with an extension for its type. */
    private fun safeName(fileName: String?, mimeType: String): String {
        val base = fileName?.substringAfterLast('/')?.substringAfterLast('\\')?.trim()?.takeIf { it.isNotEmpty() && it != "." && it != ".." }
        if (base != null && base.contains('.')) return base.take(120)
        val extension = android.webkit.MimeTypeMap.getSingleton().getExtensionFromMimeType(mimeType)
        return (base ?: "file") .take(100) + (extension?.let { ".$it" } ?: "")
    }
}
