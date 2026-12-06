package fr.messenfeur.app.update

import android.content.Intent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import fr.messenfeur.app.R
import fr.messenfeur.app.ui.common.ConfirmButton

/** Offers a newer version found on GitHub: update now (downloads in the background) or later. */
@Composable
fun UpdateDialog() {
    if (!Updater.enabled) return
    val context = LocalContext.current
    val release by Updater.prompt.collectAsStateWithLifecycle()
    val offered = release ?: return
    AlertDialog(
        onDismissRequest = { Updater.dismiss(context) },
        icon = { Icon(Icons.Rounded.SystemUpdate, contentDescription = null) },
        title = { Text(stringResource(R.string.update_available)) },
        text = {
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.update_version, offered.version))
                // The release's notes, on GitHub.
                TextButton(onClick = {
                    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, offered.url.toUri())) }
                }) { Text(stringResource(R.string.update_notes)) }
            }
        },
        confirmButton = {
            ConfirmButton(onClick = { Updater.download(context, offered) }) { Text(stringResource(R.string.update_install)) }
        },
        dismissButton = {
            TextButton(onClick = { Updater.dismiss(context) }) { Text(stringResource(R.string.update_later)) }
        },
    )
}
