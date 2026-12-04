package fr.messenfeur.app.ui.compose

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Verified
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import fr.messenfeur.app.R
import fr.messenfeur.app.ui.common.groupedItemShape
import fr.messenfeur.core.ffi.ContactRecord
import fr.messenfeur.designsystem.ConversationAvatar
import fr.messenfeur.designsystem.ServiceStyle

/**
 * Instagram or Messenger accounts found by search, in the new message screen. With
 * [selected], each row has a check box: people are being chosen for a group.
 */
fun LazyListScope.instagramResults(
    results: List<ContactRecord>,
    selected: Set<String>? = null,
    style: ServiceStyle = ServiceStyle.Instagram,
    onPick: (ContactRecord) -> Unit,
) {
    itemsIndexed(results, key = { _, it -> it.id }) { index, contact ->
        val name = contact.name.ifBlank { contact.username }
        val checked = selected?.contains(contact.id)
        RecipientRow(
            name = name,
            subtitle = contact.username.takeIf(String::isNotBlank)?.let { "@$it" }.orEmpty(),
            shape = groupedItemShape(index == 0, index == results.lastIndex),
            onClick = { onPick(contact) },
            checked = checked,
            verified = contact.verified,
            avatar = {
                ConversationAvatar(name, style, isGroup = false, imageUrl = contact.avatarUrl, size = 44.dp)
            },
        )
    }
}

@Composable
internal fun RecipientRow(
    name: String,
    subtitle: String,
    shape: Shape,
    onClick: () -> Unit,
    checked: Boolean? = null,
    verified: Boolean = false,
    avatar: @Composable () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        color = if (checked == true) colors.secondaryContainer else colors.surfaceContainerLow,
        contentColor = if (checked == true) colors.onSecondaryContainer else colors.onSurface,
        shape = shape,
        modifier = Modifier.fillMaxWidth().padding(bottom = 2.dp).clip(shape)
            .then(
                if (checked == null) Modifier.clickable(onClick = onClick)
                else Modifier.toggleable(value = checked, role = Role.Checkbox, onValueChange = { onClick() }),
            ),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            modifier = Modifier.heightIn(min = 68.dp).padding(horizontal = 14.dp, vertical = 9.dp),
        ) {
            avatar()
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                    if (verified) {
                        Icon(Icons.Rounded.Verified, contentDescription = stringResource(R.string.compose_verified), tint = colors.primary, modifier = Modifier.padding(start = 4.dp).size(16.dp))
                    }
                }
                if (subtitle.isNotBlank()) {
                    Text(subtitle, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            if (checked != null) Checkbox(checked = checked, onCheckedChange = null)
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
                label = { Text(stringResource(R.string.conversation_message_hint)) },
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
