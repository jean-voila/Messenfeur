package fr.messenfeur.app.ui.conversation

import android.content.Context
import android.net.Uri
import androidx.core.content.FileProvider
import java.io.File

/** Files the camera app writes a photo into, shared through the app's file provider. */
internal object CameraCapture {
    fun newFile(context: Context, keep: Collection<Uri> = emptyList()): File {
        val folder = File(context.cacheDir, "camera").apply { mkdirs() }
        // Photos left behind by an interrupted capture are not kept; those waiting in the
        // composer are.
        clean(context, keep)
        return File(folder, "photo-${System.currentTimeMillis()}.jpg")
    }

    /** Deletes the photos taken here, except those in [keep] (waiting in the composer). */
    fun clean(context: Context, keep: Collection<Uri>) {
        val kept = keep.map(Uri::toString).toSet()
        File(context.cacheDir, "camera").listFiles()?.forEach { file ->
            if (uriFor(context, file).toString() !in kept) file.delete()
        }
    }

    fun uriFor(context: Context, file: File): Uri =
        FileProvider.getUriForFile(context, context.packageName + ".files", file)
}
