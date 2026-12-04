package fr.messenfeur.app.ui

import fr.messenfeur.app.ui.common.ConfirmButton
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.LockReset
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import fr.messenfeur.app.R
import fr.messenfeur.app.ui.common.EmptyState

/** Shown when the database key can no longer be decrypted. */
@Composable
fun DatabaseErrorScreen(onReset: () -> Unit) {
    var confirm by rememberSaveable { mutableStateOf(false) }
    Surface(Modifier.fillMaxSize()) {
        Column(
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.systemBarsPadding().verticalScroll(rememberScrollState()).padding(bottom = 24.dp),
        ) {
            EmptyState(
                Icons.Rounded.LockReset,
                stringResource(R.string.error_database_title),
                body = stringResource(R.string.error_database_body),
            )
            Button(onClick = { confirm = true }) { Text(stringResource(R.string.settings_reset)) }
        }
    }
    if (confirm) {
        AlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text(stringResource(R.string.settings_reset)) },
            text = { Text(stringResource(R.string.settings_reset_body)) },
            dismissButton = {
                TextButton(onClick = { confirm = false }) { Text(stringResource(R.string.settings_cancel)) }
            },
            confirmButton = {
                ConfirmButton(destructive = true, onClick = { confirm = false; onReset() }) { Text(stringResource(R.string.settings_reset_confirm)) }
            },
        )
    }
}
