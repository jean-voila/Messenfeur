package fr.messenfeur.app.ui.conversation

import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.ext.SdkExtensions
import android.widget.photopicker.EmbeddedPhotoPickerFeatureInfo
import androidx.annotation.RequiresApi
import androidx.annotation.RequiresExtension
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.photopicker.compose.EmbeddedPhotoPicker
import androidx.photopicker.compose.ExperimentalPhotoPickerComposeApi
import androidx.photopicker.compose.rememberEmbeddedPhotoPickerState
import coil3.compose.AsyncImage
import fr.messenfeur.app.R
import java.io.File

/** Whether the system can show its photo picker inside Messenfeur (Android 14 extension 15+). */
internal val embeddedPickerAvailable: Boolean
    get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE &&
        SdkExtensions.getExtensionVersion(Build.VERSION_CODES.UPSIDE_DOWN_CAKE) >= 15

/**
 * The photos and videos of the device, rising from the bottom of the conversation like in
 * Instagram. It is the system's picker: Messenfeur only receives what the person chooses.
 */
@RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
@RequiresExtension(extension = Build.VERSION_CODES.UPSIDE_DOWN_CAKE, version = 15)
@OptIn(ExperimentalPhotoPickerComposeApi::class)
@Composable
internal fun GalleryPanel(onSend: (List<Uri>) -> Unit, onClose: () -> Unit) {
    val chosen = remember { mutableStateListOf<Uri>() }
    val state = rememberEmbeddedPhotoPickerState(
        onUriPermissionGranted = { uris -> chosen.addAll(uris.filterNot(chosen::contains)) },
        onUriPermissionRevoked = { uris -> chosen.removeAll(uris) },
        onSelectionComplete = {
            if (chosen.isNotEmpty()) onSend(chosen.toList())
            onClose()
        },
    )
    val features = remember {
        EmbeddedPhotoPickerFeatureInfo.Builder()
            .setMaxSelectionLimit(10)
            .setOrderedSelection(true)
            .build()
    }
    Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding()) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(start = 8.dp, end = 16.dp)) {
                IconButton(onClick = onClose) { Icon(Icons.Rounded.Close, contentDescription = stringResource(R.string.conversation_media_close)) }
                Text(stringResource(R.string.conversation_gallery), style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                Button(onClick = { onSend(chosen.toList()); onClose() }, enabled = chosen.isNotEmpty()) {
                    Text(stringResource(R.string.conversation_gallery_send, chosen.size))
                }
            }
            EmbeddedPhotoPicker(
                state = state,
                embeddedPhotoPickerFeatureInfo = features,
                modifier = Modifier.fillMaxWidth().height(380.dp),
            )
        }
    }
}

/** How long a photo taken with the camera stays visible to the others. */
internal enum class ViewMode { Once, Replay, Keep }

/**
 * A photo just taken, before sending, with Instagram's three ways of sharing it. Only "keep in
 * chat" can be sent for now: the view-once protocol is not built yet, and Messenfeur says so
 * instead of pretending.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CaptureSheet(photo: Uri, onSend: () -> Unit, onDismiss: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.padding(horizontal = 24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            AsyncImage(
                model = photo,
                contentDescription = stringResource(R.string.content_photo),
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxWidth().aspectRatio(3f / 4f).clip(RoundedCornerShape(20.dp)),
            )
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                val modes = listOf(ViewMode.Once to R.string.capture_view_once, ViewMode.Replay to R.string.capture_allow_replay, ViewMode.Keep to R.string.capture_keep)
                modes.forEachIndexed { index, (mode, label) ->
                    SegmentedButton(
                        selected = mode == ViewMode.Keep,
                        onClick = {},
                        enabled = mode == ViewMode.Keep,
                        shape = SegmentedButtonDefaults.itemShape(index, modes.size),
                        label = { Text(stringResource(label), maxLines = 1) },
                    )
                }
            }
            Text(
                stringResource(R.string.capture_ephemeral_unavailable),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Button(onClick = onSend, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.capture_send)) }
            Spacer(Modifier.height(16.dp))
        }
    }
}

/** A private file the camera app writes the photo into, and the URI it is given. */
internal fun newCameraFile(context: Context): Pair<File, Uri> {
    val directory = File(context.cacheDir, "camera").apply { mkdirs() }
    val file = File(directory, "photo-${System.nanoTime()}.jpg")
    return file to FileProvider.getUriForFile(context, "${context.packageName}.files", file)
}
