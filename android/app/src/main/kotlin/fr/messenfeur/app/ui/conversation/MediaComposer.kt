package fr.messenfeur.app.ui.conversation

import android.content.res.Configuration
import android.net.Uri
import android.os.Build
import android.os.ext.SdkExtensions
import android.widget.photopicker.EmbeddedPhotoPickerFeatureInfo
import androidx.annotation.RequiresApi
import androidx.annotation.RequiresExtension
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.SheetValue
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.photopicker.compose.EmbeddedPhotoPicker
import androidx.photopicker.compose.ExperimentalPhotoPickerComposeApi
import androidx.photopicker.compose.rememberEmbeddedPhotoPickerState
import fr.messenfeur.app.R
import kotlinx.coroutines.launch

/** Whether the system can show its photo picker inside Messenfeur (Android 14 extension 15+). */
internal val embeddedPickerAvailable: Boolean
    get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE &&
        SdkExtensions.getExtensionVersion(Build.VERSION_CODES.UPSIDE_DOWN_CAKE) >= 15

@RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
@RequiresExtension(extension = Build.VERSION_CODES.UPSIDE_DOWN_CAKE, version = 15)
@OptIn(ExperimentalPhotoPickerComposeApi::class, ExperimentalMaterial3Api::class)
@Composable
internal fun GalleryPanel(onSend: (List<Uri>) -> Unit, onClose: () -> Unit, onFallback: () -> Unit) {
    val scope = rememberCoroutineScope()
    val sheet = rememberBottomSheetState(SheetValue.Hidden, setOf(SheetValue.Hidden, SheetValue.Expanded))
    val chosen = remember { mutableStateListOf<Uri>() }
    var closing by remember { mutableStateOf(false) }
    fun close(send: Boolean = false, fallback: Boolean = false) {
        if (closing) return
        closing = true
        val selection = chosen.toList()
        scope.launch {
            sheet.hide()
            onClose()
            if (send && selection.isNotEmpty()) onSend(selection)
            if (fallback) onFallback()
        }
    }
    val state = rememberEmbeddedPhotoPickerState(
        initialExpandedValue = true,
        onSessionError = { close(fallback = true) },
        onUriPermissionGranted = { uris -> chosen.addAll(uris.filterNot(chosen::contains)) },
        onUriPermissionRevoked = { uris -> chosen.removeAll(uris) },
        onSelectionComplete = { close(send = true) },
    )
    // The picker draws itself in the system's theme unless told otherwise: in a dark
    // Messenfeur on a light phone, its search bar showed white. It follows the app's theme.
    val dark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    val accent = MaterialTheme.colorScheme.primary
    val features = remember(dark, accent) {
        val builder = EmbeddedPhotoPickerFeatureInfo.Builder()
            .setMaxSelectionLimit(10)
            .setOrderedSelection(true)
            .setThemeNightMode(if (dark) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO)
        // The picker refuses accents it cannot read on its surfaces; its own then stays.
        runCatching { builder.setAccentColor(accent.copy(alpha = 1f).toArgb().toLong() and 0xFFFFFFFFL) }
        builder.build()
    }

    ModalBottomSheet(
        onDismissRequest = onClose,
        sheetState = sheet,
        sheetGesturesEnabled = false,
        dragHandle = null,
    ) {
        Column(Modifier.fillMaxWidth().fillMaxHeight(0.72f)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxWidth().padding(start = 12.dp, end = 14.dp, top = 8.dp, bottom = 4.dp),
            ) {
                FilledTonalIconButton(onClick = { close() }) {
                    Icon(Icons.Rounded.Close, contentDescription = stringResource(R.string.conversation_media_close))
                }
                Text(stringResource(R.string.conversation_gallery), style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                Button(onClick = { close(send = true) }, enabled = chosen.isNotEmpty() && !closing) {
                    Text(stringResource(R.string.conversation_gallery_send, chosen.size))
                }
            }
            EmbeddedPhotoPicker(
                state = state,
                embeddedPhotoPickerFeatureInfo = features,
                modifier = Modifier.fillMaxWidth().weight(1f),
            )
        }
    }
}
