package fr.messenfeur.app.ui.compose

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.GroupAdd
import androidx.compose.material3.InputChip
import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.provider.ContactsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import fr.messenfeur.app.ui.common.labelRes
import fr.messenfeur.app.ui.common.style
import fr.messenfeur.core.ffi.AccountStatus
import fr.messenfeur.core.ffi.ContactRecord
import fr.messenfeur.core.ffi.ServiceKind
import fr.messenfeur.designsystem.ServiceBadge
import kotlinx.coroutines.delay
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Dialpad
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import fr.messenfeur.app.MessenfeurApp
import fr.messenfeur.app.R
import fr.messenfeur.core.ffi.ConversationRef
import fr.messenfeur.designsystem.ConversationAvatar
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private data class ContactPhone(val name: String, val number: String, val type: String)

/** Start a conversation. SMS is the only service that can start one for now. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NewConversationScreen(app: MessenfeurApp, onBack: () -> Unit, onOpen: (ConversationRef) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var query by rememberSaveable { mutableStateOf("") }
    var hasContacts by remember { mutableStateOf(context.checkSelfPermission(Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { hasContacts = it }
    var contacts by remember { mutableStateOf(emptyList<ContactPhone>()) }
    val focus = remember { FocusRequester() }

    val accounts by app.messenfeur.accounts.collectAsStateWithLifecycle(initialValue = emptyList())
    val instagram = accounts.firstOrNull { it.service == ServiceKind.INSTAGRAM && it.status is AccountStatus.Active }
    var service by rememberSaveable { mutableStateOf<ServiceKind?>(null) }
    val selected = service ?: if (instagram != null && !app.sms.isDefaultSmsApp) ServiceKind.INSTAGRAM else ServiceKind.SMS
    var people by remember { mutableStateOf(emptyList<ContactRecord>()) }
    var firstMessageTo by remember { mutableStateOf<ContactRecord?>(null) }
    var groupMode by rememberSaveable { mutableStateOf(false) }
    var members by remember { mutableStateOf(emptyList<ContactRecord>()) }
    var sending by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(query, hasContacts, selected) {
        if (selected == ServiceKind.INSTAGRAM && instagram != null) {
            contacts = emptyList()
            if (query.isBlank()) { people = emptyList(); return@LaunchedEffect }
            delay(350)
            people = try {
                app.messenfeur.instagramSearch(instagram.id, query.trim()).also { error = null }
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                error = failure.message
                emptyList()
            }
        } else {
            people = emptyList()
            contacts = if (hasContacts) withContext(Dispatchers.IO) { searchContacts(context, query) } else emptyList()
        }
    }

    fun pick(contact: ContactRecord) {
        val account = instagram ?: return
        if (groupMode) {
            members = if (members.any { it.id == contact.id }) members.filterNot { it.id == contact.id } else members + contact
            return
        }
        scope.launch {
            runCatching { app.messenfeur.instagramConversationWith(account.id, contact) }
                .onSuccess { reference -> if (reference != null) onOpen(reference) else firstMessageTo = contact }
                .onFailure { error = it.message }
        }
    }
    LaunchedEffect(Unit) { focus.requestFocus() }

    fun leaveGroupMode() {
        groupMode = false
        members = emptyList()
    }
    BackHandler(enabled = groupMode) { leaveGroupMode() }

    fun createGroup() {
        val account = instagram ?: return
        sending = true
        scope.launch {
            runCatching { app.messenfeur.instagramCreateGroup(account.id, members) }
                .onSuccess(onOpen)
                .onFailure { error = it.message }
            sending = false
        }
    }

    fun open(number: String) {
        scope.launch { onOpen(app.sms.conversationFor(number)) }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(if (groupMode) R.string.compose_new_group else R.string.compose_title)) },
                actions = {
                    if (groupMode) {
                        TextButton(onClick = ::createGroup, enabled = members.size >= 2 && !sending) {
                            Text(stringResource(R.string.compose_create_group))
                        }
                    }
                },
                navigationIcon = {
                    IconButton(onClick = { if (groupMode) leaveGroupMode() else onBack() }) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = stringResource(R.string.conversation_back))
                    }
                },
            )
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            if (instagram != null) {
                Row(Modifier.padding(horizontal = 16.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(ServiceKind.INSTAGRAM, ServiceKind.SMS).forEach { kind ->
                        FilterChip(
                            selected = selected == kind,
                            onClick = { service = kind },
                            label = { Text(stringResource(kind.labelRes)) },
                            leadingIcon = { ServiceBadge(kind.style, size = FilterChipDefaults.IconSize) },
                        )
                    }
                }
            }
            error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 24.dp)) }
            if (selected == ServiceKind.SMS && !app.sms.isDefaultSmsApp) {
                Text(
                    stringResource(R.string.compose_needs_sms),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
                )
            }
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                label = { Text(stringResource(R.string.compose_search)) },
                singleLine = true,
                shape = MaterialTheme.shapes.extraLarge,
                keyboardOptions = KeyboardOptions(keyboardType = if (query.firstOrNull()?.isDigit() == true || query.startsWith("+")) KeyboardType.Phone else KeyboardType.Text),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).focusRequester(focus),
            )
            if (groupMode) {
                if (members.isEmpty()) {
                    Text(
                        stringResource(R.string.compose_group_hint),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
                    )
                }
                LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(members, key = { it.id }) { member ->
                        val name = member.name.ifBlank { member.username }
                        InputChip(
                            selected = true,
                            onClick = { pick(member) },
                            label = { Text(name) },
                            trailingIcon = { Icon(Icons.Rounded.Close, contentDescription = stringResource(R.string.compose_remove_person, name), modifier = Modifier.size(18.dp)) },
                        )
                    }
                }
            }
            LazyColumn(Modifier.fillMaxSize().padding(top = 8.dp)) {
                if (selected == ServiceKind.INSTAGRAM && instagram != null && !groupMode) {
                    item {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth().clickable { groupMode = true }.padding(horizontal = 24.dp, vertical = 16.dp),
                        ) {
                            Icon(Icons.Rounded.GroupAdd, contentDescription = null)
                            Spacer(Modifier.width(20.dp))
                            Text(stringResource(R.string.compose_new_group), style = MaterialTheme.typography.bodyLarge)
                        }
                    }
                }
                instagramResults(people, selected = if (groupMode) members.map { it.id }.toSet() else null, onPick = ::pick)
                val typedNumber = query.filter { it.isDigit() || it == '+' }
                if (selected == ServiceKind.SMS && typedNumber.length >= 3 && query.none(Char::isLetter)) {
                    item {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth().clickable { open(query) }.padding(horizontal = 24.dp, vertical = 16.dp),
                        ) {
                            Icon(Icons.Rounded.Dialpad, contentDescription = null)
                            Spacer(Modifier.width(20.dp))
                            Text(stringResource(R.string.compose_send_to, query), style = MaterialTheme.typography.bodyLarge)
                        }
                    }
                }
                if (selected == ServiceKind.SMS && !hasContacts) {
                    item {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 24.dp, vertical = 12.dp)) {
                            Text(stringResource(R.string.compose_contacts_permission), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                            TextButton(onClick = { permission.launch(Manifest.permission.READ_CONTACTS) }) { Text(stringResource(R.string.compose_allow)) }
                        }
                    }
                }
                items(contacts, key = { it.name + it.number }) { contact ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth().clickable { open(contact.number) }.padding(horizontal = 16.dp, vertical = 10.dp),
                    ) {
                        ConversationAvatar(name = contact.name, service = null, isGroup = false, size = 44.dp)
                        Column(Modifier.padding(start = 16.dp)) {
                            Text(contact.name, style = MaterialTheme.typography.titleMedium)
                            Text("${contact.number} · ${contact.type}", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    }

    FirstMessage(
        contact = firstMessageTo,
        sending = sending,
        onSend = { contact, text ->
            val account = instagram ?: return@FirstMessage
            sending = true
            scope.launch {
                runCatching { app.messenfeur.instagramStartConversation(account.id, contact, text.trim()) }
                    .onSuccess { reference -> firstMessageTo = null; onOpen(reference) }
                    .onFailure { error = it.message }
                sending = false
            }
        },
        onDismiss = { firstMessageTo = null },
    )
}

@Composable
private fun FirstMessage(
    contact: ContactRecord?,
    sending: Boolean,
    onSend: (ContactRecord, String) -> Unit,
    onDismiss: () -> Unit,
) {
    contact?.let { FirstMessageSheet(it, sending, onSend = { text -> onSend(it, text) }, onDismiss = onDismiss) }
}

private fun searchContacts(context: Context, query: String): List<ContactPhone> {
    val uri = if (query.isBlank()) ContactsContract.CommonDataKinds.Phone.CONTENT_URI
    else ContactsContract.CommonDataKinds.Phone.CONTENT_FILTER_URI.buildUpon().appendPath(query).build()
    val results = mutableListOf<ContactPhone>()
    context.contentResolver.query(
        uri,
        arrayOf(
            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME_PRIMARY,
            ContactsContract.CommonDataKinds.Phone.NUMBER,
            ContactsContract.CommonDataKinds.Phone.TYPE,
            ContactsContract.CommonDataKinds.Phone.LABEL,
        ),
        null, null,
        "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME_PRIMARY} COLLATE LOCALIZED ASC",
    )?.use { cursor ->
        while (cursor.moveToNext() && results.size < 200) {
            val name = cursor.getString(0) ?: continue
            val number = cursor.getString(1) ?: continue
            val type = ContactsContract.CommonDataKinds.Phone.getTypeLabel(context.resources, cursor.getInt(2), cursor.getString(3)).toString()
            results += ContactPhone(name, number, type)
        }
    }
    return results.distinctBy { it.name to it.number.filter(Char::isDigit) }
}
