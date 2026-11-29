package fr.messenfeur.app.ui.compose

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Verified
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import fr.messenfeur.app.R
import fr.messenfeur.core.ffi.ContactRecord
import fr.messenfeur.designsystem.ConversationAvatar
import fr.messenfeur.designsystem.ServiceStyle

/**
 * Instagram accounts found by search, in the new message screen. With [selected], each row
 * has a check box: people are being chosen for a group.
 */
fun LazyListScope.instagramResults(results: List<ContactRecord>, selected: Set<String>? = null, onPick: (ContactRecord) -> Unit) {
    items(results, key = { it.id }) { contact ->
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth().clickable { onPick(contact) }.padding(horizontal = 16.dp, vertical = 10.dp),
        ) {
            ConversationAvatar(name = contact.name.ifBlank { contact.username }, service = ServiceStyle.Instagram, isGroup = false, imageUrl = contact.avatarUrl, size = 44.dp)
            Column(Modifier.padding(start = 16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(contact.name.ifBlank { contact.username }, style = MaterialTheme.typography.titleMedium)
                    if (contact.verified) {
                        Icon(Icons.Rounded.Verified, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(start = 4.dp).size(16.dp))
                    }
                }
                Text("@${contact.username}", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (selected != null) {
                Spacer(Modifier.weight(1f))
                Checkbox(checked = contact.id in selected, onCheckedChange = { onPick(contact) })
            }
        }
    }
}

/** First message to someone the account never wrote to: Instagram creates the conversation with it. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FirstMessageSheet(contact: ContactRecord, busy: Boolean, onSend: (String) -> Unit, onDismiss: () -> Unit) {
    var text by remember { mutableStateOf("") }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.padding(horizontal = 24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text(stringResource(R.string.compose_first_message, contact.username), style = MaterialTheme.typography.titleLarge)
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                label = { Text(stringResource(R.string.conversation_message_hint, stringResource(R.string.service_instagram))) },
                shape = MaterialTheme.shapes.large,
                modifier = Modifier.fillMaxWidth(),
            )
            Button(onClick = { onSend(text) }, enabled = text.isNotBlank() && !busy, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.conversation_send))
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}
