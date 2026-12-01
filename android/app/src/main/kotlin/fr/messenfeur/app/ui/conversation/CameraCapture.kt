package fr.messenfeur.app.ui.conversation

import android.content.Context
import android.net.Uri
import androidx.core.content.FileProvider
import java.io.File

/** Files the camera app writes a photo into, shared through the app's file provider. */
internal object CameraCapture {
    fun newFile(context: Context): File {
        val folder = File(context.cacheDir, "camera").apply { mkdirs() }
        // Photos left behind by an interrupted capture are not kept.
        folder.listFiles()?.forEach { it.delete() }
        return File(folder, "photo-${System.currentTimeMillis()}.jpg")
    }

    fun uriFor(context: Context, file: File): Uri =
        FileProvider.getUriForFile(context, context.packageName + ".files", file)
}
