package fr.messenfeur.app.ui.compose

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.provider.ContactsContract
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Dialpad
import androidx.compose.material.icons.rounded.GroupAdd
import androidx.compose.material.icons.rounded.PersonSearch
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.InputChip
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import fr.messenfeur.app.MessenfeurApp
import fr.messenfeur.app.R
import fr.messenfeur.app.ui.common.EmptyState
import fr.messenfeur.app.ui.common.ScreenHeader
import fr.messenfeur.app.ui.common.TonalSearchField
import fr.messenfeur.app.ui.common.groupedItemShape
import fr.messenfeur.app.ui.common.labelRes
import fr.messenfeur.app.ui.common.style
import fr.messenfeur.core.ffi.AccountStatus
import fr.messenfeur.core.ffi.ContactRecord
import fr.messenfeur.core.ffi.ConversationRef
import fr.messenfeur.core.ffi.ServiceKind
import fr.messenfeur.designsystem.ConversationAvatar
import fr.messenfeur.designsystem.ServiceBadge
import fr.messenfeur.designsystem.ServiceStyle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private data class ContactPhone(val name: String, val number: String, val type: String)

/** Pick an SMS recipient, an Instagram account, or members for an Instagram group. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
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
    val messenger = accounts.firstOrNull { it.service == ServiceKind.MESSENGER && it.status is AccountStatus.Active }
    val signal = accounts.firstOrNull { it.service == ServiceKind.SIGNAL && it.status is AccountStatus.Active }
    val telegram = accounts.firstOrNull { it.service == ServiceKind.TELEGRAM && it.status is AccountStatus.Active }
    val whatsapp = accounts.firstOrNull { it.service == ServiceKind.WHATS_APP && it.status is AccountStatus.Active }
    var service by rememberSaveable { mutableStateOf<ServiceKind?>(null) }
    val selected = service ?: when {
        instagram != null && !app.sms.isDefaultSmsApp -> ServiceKind.INSTAGRAM
        signal != null -> ServiceKind.SIGNAL
        whatsapp != null -> ServiceKind.WHATS_APP
        telegram != null -> ServiceKind.TELEGRAM
        messenger != null && !app.sms.isDefaultSmsApp -> ServiceKind.MESSENGER
        else -> ServiceKind.SMS
    }
    // Instagram and Messenger share their search, conversations and groups.
    val meta = when (selected) {
        ServiceKind.MESSENGER -> messenger
        ServiceKind.INSTAGRAM -> instagram
        else -> null
    }
    var people by remember { mutableStateOf(emptyList<ContactRecord>()) }
    var firstMessageTo by remember { mutableStateOf<ContactRecord?>(null) }
    var groupMode by rememberSaveable { mutableStateOf(false) }
    var members by remember { mutableStateOf(emptyList<ContactRecord>()) }
    var sending by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var searching by remember { mutableStateOf(false) }
    var signalContacts by remember { mutableStateOf<List<ContactRecord>?>(null) }
    LaunchedEffect(signal?.id, selected) {
        if (selected == ServiceKind.SIGNAL && signal != null && signalContacts == null) {
            signalContacts = runCatching { app.messenfeur.signalContacts(signal.id) }
                .onFailure { failure -> error = (failure as? fr.messenfeur.core.ffi.CoreException)?.let(::readable) ?: failure.message }
                .getOrDefault(emptyList())
        }
    }
    val signalMatches = remember(signalContacts, query) {
        val words = query.trim().lowercase()
        signalContacts.orEmpty().filter { contact ->
            words.isEmpty() || contact.name.lowercase().contains(words) ||
                contact.username.filter(Char::isDigit).contains(words.filter(Char::isDigit).ifEmpty { "\u0000" })
        }
    }
    val resources = androidx.compose.ui.platform.LocalResources.current
    var groupName by rememberSaveable { mutableStateOf("") }
    var finding by remember { mutableStateOf(false) }
    fun openSignal(contact: ContactRecord) {
        val account = signal ?: return
        if (groupMode) {
            members = if (members.any { it.id == contact.id }) members.filterNot { it.id == contact.id } else members + contact
            return
        }
        scope.launch {
            runCatching { app.messenfeur.signalConversationWith(account.id, contact) }
                .onSuccess(onOpen)
                .onFailure { error = it.message }
        }
    }

    LaunchedEffect(query, hasContacts, selected, meta?.id, telegram?.id, whatsapp?.id) {
        error = null
        if (selected == ServiceKind.WHATS_APP && whatsapp != null) {
            contacts = emptyList()
            searching = true
            try {
                if (query.isNotBlank()) delay(350)
                people = app.messenfeur.whatsappSearch(whatsapp.id, query.trim())
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                error = (failure as? fr.messenfeur.core.ffi.CoreException)?.let(::readable) ?: failure.message
            } finally {
                searching = false
            }
        } else if (selected == ServiceKind.TELEGRAM && telegram != null) {
            contacts = emptyList()
            searching = true
            try {
                // Nothing typed: the account's contacts.
                if (query.isNotBlank()) delay(400)
                people = app.messenfeur.telegramSearch(telegram.id, query.trim())
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                error = failure.message
            } finally {
                searching = false
            }
        } else if (meta != null) {
            contacts = emptyList()
            people = emptyList()
            // Nothing typed: Messenger lists the people of recent conversations; Instagram waits for a name.
            if (query.isBlank() && selected == ServiceKind.INSTAGRAM) {
                searching = false
                return@LaunchedEffect
            }
            searching = true
            try {
                if (query.isNotBlank()) delay(300)
                people = app.messenfeur.instagramSearch(meta.id, query.trim())
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                error = failure.message
            } finally {
                searching = false
            }
        } else {
            searching = false
            people = emptyList()
            contacts = if (hasContacts) withContext(Dispatchers.IO) { searchContacts(context, query) } else emptyList()
        }
    }

    fun pick(contact: ContactRecord) {
        val account = meta ?: return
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
    fun openWhatsApp(contact: ContactRecord) {
        val account = whatsapp ?: return
        if (groupMode) {
            members = if (members.any { it.id == contact.id }) members.filterNot { it.id == contact.id } else members + contact
            return
        }
        scope.launch {
            runCatching { app.messenfeur.whatsappConversationWith(account.id, contact) }
                .onSuccess(onOpen)
                .onFailure { error = it.message }
        }
    }
    fun openTelegram(contact: ContactRecord) {
        val account = telegram ?: return
        if (groupMode) {
            // Only people can be added to a group, not other groups.
            if ((contact.id.toLongOrNull() ?: 0L) <= 0L) return
            members = if (members.any { it.id == contact.id }) members.filterNot { it.id == contact.id } else members + contact
            return
        }
        scope.launch {
            runCatching { app.messenfeur.telegramConversationWith(account.id, contact) }
                .onSuccess(onOpen)
                .onFailure { error = it.message }
        }
    }
    LaunchedEffect(groupMode) { if (groupMode) focus.requestFocus() }

    fun leaveGroupMode() {
        groupMode = false
        members = emptyList()
    }
    BackHandler(enabled = groupMode) { leaveGroupMode() }

    fun createGroup() {
        sending = true
        scope.launch {
            runCatching {
                if (selected == ServiceKind.SIGNAL) {
                    app.messenfeur.signalCreateGroup(signal!!.id, groupName.trim(), members, null)
                } else if (selected == ServiceKind.WHATS_APP) {
                    app.messenfeur.whatsappCreateGroup(whatsapp!!.id, groupName.trim(), members)
                } else if (selected == ServiceKind.TELEGRAM) {
                    app.messenfeur.telegramCreateGroup(telegram!!.id, groupName.trim(), members)
                } else {
                    app.messenfeur.instagramCreateGroup(meta!!.id, members)
                }
            }
                .onSuccess(onOpen)
                .onFailure { failure -> error = (failure as? fr.messenfeur.core.ffi.CoreException)?.let(::readable) ?: failure.message }
            sending = false
        }
    }

    // A phone number or a username: Signal is asked, privately for numbers.
    fun findOnSignal() {
        val account = signal ?: return
        val typed = query.trim()
        finding = true
        error = null
        scope.launch {
            runCatching { app.messenfeur.signalFind(account.id, typed) }
                .onSuccess { found ->
                    if (found == null) error = resources.getString(R.string.new_signal_not_found, typed)
                    else {
                        signalContacts = (signalContacts.orEmpty() + found).distinctBy { it.id }
                        openSignal(found)
                        if (groupMode) query = ""
                    }
                }
                .onFailure { failure -> error = (failure as? fr.messenfeur.core.ffi.CoreException)?.let(::readable) ?: failure.message }
            finding = false
        }
    }

    fun open(number: String) {
        scope.launch { onOpen(app.sms.conversationFor(number)) }
    }

    Scaffold(
        topBar = {
            ScreenHeader(
                title = stringResource(if (groupMode) R.string.compose_new_group else R.string.compose_title),
                onBack = { if (groupMode) leaveGroupMode() else onBack() },
            )
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding).imePadding()) {
            if ((instagram != null || messenger != null || signal != null || telegram != null || whatsapp != null) && !groupMode) {
                // Scrolls sideways when the services do not fit: a squeezed chip wrapped its
                // label one letter per line.
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    listOfNotNull(
                        ServiceKind.INSTAGRAM.takeIf { instagram != null },
                        ServiceKind.SIGNAL.takeIf { signal != null },
                        ServiceKind.WHATS_APP.takeIf { whatsapp != null },
                        ServiceKind.TELEGRAM.takeIf { telegram != null },
                        ServiceKind.MESSENGER.takeIf { messenger != null },
                        ServiceKind.SMS,
                    ).forEach { kind ->
                        FilterChip(
                            selected = selected == kind,
                            onClick = { if (selected != kind) { service = kind; query = "" } },
                            label = { Text(stringResource(kind.labelRes), maxLines = 1, softWrap = false) },
                            leadingIcon = { ServiceBadge(kind.style, size = FilterChipDefaults.IconSize) },
                            shape = CircleShape,
                        )
                    }
                }
            }
            TonalSearchField(
                query = query,
                onQueryChange = { query = it },
                label = stringResource(
                    when (selected) {
                        ServiceKind.INSTAGRAM -> R.string.compose_search_instagram
                        ServiceKind.MESSENGER -> R.string.compose_search_messenger
                        ServiceKind.SIGNAL -> R.string.compose_search_signal
                        ServiceKind.TELEGRAM -> R.string.compose_search_telegram
                        ServiceKind.WHATS_APP -> R.string.compose_search_whatsapp
                        ServiceKind.SMS -> R.string.compose_search
                    },
                ),
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp).focusRequester(focus),
            )
            if (groupMode) {
                if (members.isEmpty()) {
                    Text(
                        // Signal, WhatsApp and Telegram groups may start with one other person.
                        stringResource(
                            if (selected == ServiceKind.SIGNAL || selected == ServiceKind.WHATS_APP || selected == ServiceKind.TELEGRAM) R.string.compose_group_hint_one
                            else R.string.compose_group_hint,
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
                    )
                } else {
                    LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(members, key = { it.id }) { member ->
                            val name = member.name.ifBlank { member.username }
                            InputChip(
                                selected = true,
                                onClick = {
                                    when (selected) {
                                        ServiceKind.SIGNAL -> openSignal(member)
                                        ServiceKind.WHATS_APP -> openWhatsApp(member)
                                        ServiceKind.TELEGRAM -> openTelegram(member)
                                        else -> pick(member)
                                    }
                                },
                                label = { Text(name) },
                                trailingIcon = { Icon(Icons.Rounded.Close, contentDescription = stringResource(R.string.compose_remove_person, name), modifier = Modifier.size(18.dp)) },
                            )
                        }
                    }
                }
            }
            error?.let {
                Surface(
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.errorContainer,
                    contentColor = MaterialTheme.colorScheme.onErrorContainer,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                ) { Text(it, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(14.dp)) }
            }
            LazyColumn(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 12.dp),
            ) {
                if (meta != null) {
                    if (!groupMode && query.isBlank()) {
                        item(key = "new-group") {
                            ComposerShortcut(Icons.Rounded.GroupAdd, stringResource(R.string.compose_new_group)) { groupMode = true }
                        }
                    }
                    if (searching) {
                        item(key = "searching") {
                            Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) { LoadingIndicator() }
                        }
                    } else if (people.isEmpty() && query.isNotBlank() && error == null) {
                        item(key = "no-instagram-recipients") {
                            EmptyState(Icons.Rounded.PersonSearch, stringResource(R.string.compose_no_results))
                        }
                    }
                    instagramResults(people, selected = if (groupMode) members.mapTo(mutableSetOf()) { it.id } else null, style = selected.style, onPick = ::pick)
                } else if (selected == ServiceKind.WHATS_APP && whatsapp != null) {
                    if (!groupMode && query.isBlank()) {
                        item(key = "whatsapp-new-group") {
                            ComposerShortcut(Icons.Rounded.GroupAdd, stringResource(R.string.compose_new_group)) { groupMode = true }
                        }
                    }
                    if (searching && people.isEmpty()) {
                        item(key = "whatsapp-searching") {
                            Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) { LoadingIndicator() }
                        }
                    } else if (people.isEmpty() && query.isNotBlank() && error == null) {
                        item(key = "no-whatsapp-recipients") {
                            EmptyState(Icons.Rounded.PersonSearch, stringResource(R.string.compose_no_results))
                        }
                    }
                    itemsIndexed(people, key = { _, contact -> "whatsapp/" + contact.id }) { index, contact ->
                        RecipientRow(
                            name = contact.name.ifBlank { contact.username },
                            subtitle = contact.username,
                            shape = groupedItemShape(index == 0, index == people.lastIndex),
                            onClick = { openWhatsApp(contact) },
                            avatar = {
                                ConversationAvatar(contact.name, ServiceStyle.WhatsApp, isGroup = false, imageUrl = contact.avatarUrl ?: fr.messenfeur.app.media.ContactPhotos.reference(contact.username), size = 44.dp)
                            },
                            checked = if (groupMode) members.any { it.id == contact.id } else null,
                        )
                    }
                } else if (selected == ServiceKind.TELEGRAM && telegram != null) {
                    if (!groupMode && query.isBlank()) {
                        item(key = "telegram-new-group") {
                            ComposerShortcut(Icons.Rounded.GroupAdd, stringResource(R.string.compose_new_group)) { groupMode = true }
                        }
                    }
                    if (searching && people.isEmpty()) {
                        item(key = "telegram-searching") {
                            Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) { LoadingIndicator() }
                        }
                    } else if (people.isEmpty() && query.isNotBlank() && error == null) {
                        item(key = "no-telegram-recipients") {
                            EmptyState(Icons.Rounded.PersonSearch, stringResource(R.string.compose_no_results))
                        }
                    }
                    val shownPeople = if (groupMode) people.filter { (it.id.toLongOrNull() ?: 0L) > 0L } else people
                    itemsIndexed(shownPeople, key = { _, contact -> "telegram/" + contact.id }) { index, contact ->
                        RecipientRow(
                            name = contact.name.ifBlank { contact.username },
                            subtitle = contact.username.takeIf { it.isNotBlank() }?.let { "@$it" }.orEmpty(),
                            shape = groupedItemShape(index == 0, index == shownPeople.lastIndex),
                            onClick = { openTelegram(contact) },
                            avatar = {
                                ConversationAvatar(contact.name, ServiceStyle.Telegram, isGroup = false, imageUrl = contact.avatarUrl, size = 44.dp)
                            },
                            checked = if (groupMode) members.any { it.id == contact.id } else null,
                        )
                    }
                } else if (selected == ServiceKind.SIGNAL && signal != null) {
                    if (!groupMode && query.isBlank()) {
                        item(key = "signal-new-group") {
                            ComposerShortcut(Icons.Rounded.GroupAdd, stringResource(R.string.compose_new_group)) { groupMode = true }
                        }
                    }
                    val typed = query.trim()
                    val findable = typed.length >= 3 && (typed.startsWith("+") || (typed.contains('.') && typed.any(Char::isDigit)))
                    if (findable) {
                        item(key = "signal-find") {
                            if (finding) {
                                Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) { LoadingIndicator() }
                            } else {
                                ComposerShortcut(Icons.Rounded.PersonSearch, stringResource(R.string.new_signal_find) + " · " + typed) { findOnSignal() }
                            }
                        }
                    } else if (query.isNotBlank() && signalMatches.isEmpty()) {
                        item(key = "signal-find-explanation") {
                            Text(
                                stringResource(R.string.new_signal_find_explanation),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 8.dp),
                            )
                        }
                    }
                    when {
                        signalContacts == null -> item(key = "signal-loading") {
                            Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) { LoadingIndicator() }
                        }
                        signalMatches.isEmpty() && !findable && query.isBlank() -> item(key = "no-signal-recipients") {
                            EmptyState(Icons.Rounded.PersonSearch, stringResource(R.string.compose_no_results))
                        }
                    }
                    itemsIndexed(signalMatches, key = { _, contact -> "signal/" + contact.id }) { index, contact ->
                        val picked = groupMode && members.any { it.id == contact.id }
                        RecipientRow(
                            name = contact.name.ifBlank { contact.username },
                            subtitle = contact.username,
                            shape = groupedItemShape(index == 0, index == signalMatches.lastIndex),
                            onClick = { openSignal(contact) },
                            avatar = {
                                ConversationAvatar(contact.name, ServiceStyle.Signal, isGroup = false, imageUrl = contact.avatarUrl ?: fr.messenfeur.app.media.ContactPhotos.reference(contact.username), size = 44.dp)
                            },
                            checked = if (groupMode) picked else null,
                        )
                    }
                } else if (selected == ServiceKind.SMS) {
                    if (!app.sms.isDefaultSmsApp) {
                        item(key = "sms-status") {
                            Text(
                                stringResource(R.string.compose_needs_sms),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 8.dp),
                            )
                        }
                    }
                    val typedNumber = query.filter { it.isDigit() || it == '+' }
                    if (typedNumber.count(Char::isDigit) >= 3 && query.none(Char::isLetter)) {
                        item(key = "dial") {
                            ComposerShortcut(Icons.Rounded.Dialpad, stringResource(R.string.compose_send_to, query)) { open(query) }
                        }
                    }
                    if (!hasContacts) {
                        item(key = "contacts-permission") {
                            Surface(color = MaterialTheme.colorScheme.surfaceContainerLow, shape = MaterialTheme.shapes.large) {
                                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 16.dp, end = 6.dp, top = 8.dp, bottom = 8.dp)) {
                                    Text(stringResource(R.string.compose_contacts_permission), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                                    TextButton(onClick = { permission.launch(Manifest.permission.READ_CONTACTS) }) { Text(stringResource(R.string.compose_allow)) }
                                }
                            }
                        }
                    }
                    itemsIndexed(contacts, key = { index, contact -> "${contact.name}/${contact.number}/$index" }) { index, contact ->
                        RecipientRow(
                            name = contact.name,
                            subtitle = "${contact.number} · ${contact.type}",
                            shape = groupedItemShape(index == 0, index == contacts.lastIndex),
                            onClick = { open(contact.number) },
                            avatar = { ConversationAvatar(name = contact.name, service = null, isGroup = false, imageUrl = fr.messenfeur.app.media.ContactPhotos.reference(contact.number), size = 44.dp) },
                        )
                    }
                }
            }
            if (groupMode && (selected == ServiceKind.SIGNAL || selected == ServiceKind.WHATS_APP || selected == ServiceKind.TELEGRAM)) {
                if (selected == ServiceKind.SIGNAL) Text(
                    stringResource(R.string.new_signal_group_invited),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 24.dp, vertical = 4.dp),
                )
                androidx.compose.material3.OutlinedTextField(
                    value = groupName,
                    onValueChange = { groupName = it.take(32) },
                    label = { Text(stringResource(R.string.new_signal_group_name)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                )
                FilledTonalButton(
                    onClick = ::createGroup,
                    enabled = members.isNotEmpty() && groupName.isNotBlank() && !sending,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                ) { Text(stringResource(R.string.new_signal_group_create)) }
            } else if (groupMode) {
                FilledTonalButton(
                    onClick = ::createGroup,
                    enabled = members.size >= 2 && !sending,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                ) { Text(stringResource(R.string.compose_create_group)) }
            }
        }
    }

    FirstMessage(
        contact = firstMessageTo,
        sending = sending,
        onSend = { contact, text ->
            val account = meta ?: return@FirstMessage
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
private fun ComposerShortcut(icon: ImageVector, title: String, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        shape = MaterialTheme.shapes.large,
        modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            modifier = Modifier.padding(16.dp),
        ) {
            Icon(icon, contentDescription = null)
            Text(title, style = MaterialTheme.typography.titleMedium)
        }
    }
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

/** The explanation inside a core error, without the binding's field names. */
private fun readable(error: fr.messenfeur.core.ffi.CoreException): String? = when (error) {
    is fr.messenfeur.core.ffi.CoreException.Network -> error.detail
    is fr.messenfeur.core.ffi.CoreException.Service -> error.detail
    is fr.messenfeur.core.ffi.CoreException.Login -> error.detail
    is fr.messenfeur.core.ffi.CoreException.NotFound -> error.detail
    is fr.messenfeur.core.ffi.CoreException.InvalidArgument -> error.detail
    else -> error.message
}
