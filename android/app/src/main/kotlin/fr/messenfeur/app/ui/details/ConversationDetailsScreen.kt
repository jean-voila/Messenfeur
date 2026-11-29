package fr.messenfeur.app.ui.details

import android.content.ActivityNotFoundException
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Logout
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.NotificationsOff
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.PersonAdd
import androidx.compose.material.icons.rounded.PersonRemove
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Tab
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import fr.messenfeur.app.MessenfeurApp
import fr.messenfeur.app.R
import fr.messenfeur.app.ui.common.avatarUrl
import fr.messenfeur.app.ui.common.label
import fr.messenfeur.app.ui.common.securityLabelRes
import fr.messenfeur.app.ui.common.service
import fr.messenfeur.app.ui.common.style
import fr.messenfeur.app.ui.compose.instagramResults
import fr.messenfeur.app.ui.conversation.MediaViewer
import fr.messenfeur.core.ffi.AttachmentRecord
import fr.messenfeur.core.ffi.ContactRecord
import fr.messenfeur.core.ffi.ContentKind
import fr.messenfeur.core.ffi.ConversationKind
import fr.messenfeur.core.ffi.ConversationRef
import fr.messenfeur.core.ffi.MessageContent
import fr.messenfeur.core.ffi.ParticipantRecord
import fr.messenfeur.core.ffi.ServiceKind
import fr.messenfeur.designsystem.ConversationAvatar
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Who the conversation is with and what was shared in it, reached by tapping its title: the
 * picture and name, muting, the group's people, and the photos, videos and links exchanged.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConversationDetailsScreen(app: MessenfeurApp, reference: ConversationRef, onBack: () -> Unit, onLeft: () -> Unit) {
    val messenfeur = app.messenfeur
    val conversation by messenfeur.conversation(reference).collectAsStateWithLifecycle(initialValue = null)
    val context = LocalContext.current
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    val instagram = reference.service == ServiceKind.INSTAGRAM
    var tab by rememberSaveable { mutableStateOf(0) }
    val shared by remember(tab) { messenfeur.sharedContent(reference, links = tab == 1) }.collectAsStateWithLifecycle(initialValue = emptyList())
    var menu by remember { mutableStateOf(false) }
    var confirmLeave by remember { mutableStateOf(false) }
    var blocking by remember { mutableStateOf<ParticipantRecord?>(null) }
    var adding by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf(false) }
    var viewing by remember { mutableStateOf<AttachmentRecord?>(null) }

    fun attempt(action: suspend () -> Unit) {
        scope.launch {
            runCatching { action() }.onFailure { error ->
                Toast.makeText(context, resources.getString(R.string.conversation_action_failed, error.message ?: error.toString()), Toast.LENGTH_LONG).show()
            }
        }
    }

    val current = conversation
    val group = current?.kind == ConversationKind.GROUP
    val person = current?.participants?.singleOrNull()?.takeIf { !group }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {},
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = stringResource(R.string.conversation_back)) }
                },
            )
        },
    ) { padding ->
        if (current == null) return@Scaffold
        LazyVerticalGrid(
            columns = GridCells.Fixed(3),
            contentPadding = PaddingValues(top = padding.calculateTopPadding(), bottom = padding.calculateBottomPadding() + 16.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
            modifier = Modifier.fillMaxSize(),
        ) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp)) {
                    ConversationAvatar(
                        name = current.title,
                        service = current.service.style,
                        isGroup = group,
                        imageUrl = current.avatarUrl,
                        size = 112.dp,
                    )
                    Text(
                        current.title,
                        style = MaterialTheme.typography.headlineSmall,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(top = 16.dp),
                    )
                    Text(
                        when {
                            group -> pluralStringResource(R.plurals.details_people_count, current.participants.size + 1, current.participants.size + 1)
                            else -> person?.handle.orEmpty()
                        } + " · " + stringResource(current.service.securityLabelRes),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(20.dp), modifier = Modifier.padding(vertical = 20.dp)) {
                        if (group && instagram) {
                            RoundAction(Icons.Rounded.PersonAdd, stringResource(R.string.details_add)) { adding = true }
                        }
                        val username = person?.handle?.removePrefix("@")
                        if (instagram && username != null) {
                            RoundAction(Icons.Rounded.Person, stringResource(R.string.details_profile)) {
                                try {
                                    context.startActivity(Intent(Intent.ACTION_VIEW, "https://www.instagram.com/$username/".toUri()))
                                } catch (_: ActivityNotFoundException) {
                                }
                            }
                        }
                        RoundAction(
                            if (current.muted) Icons.Rounded.NotificationsOff else Icons.Rounded.Notifications,
                            stringResource(if (current.muted) R.string.details_unmute else R.string.details_mute),
                        ) { attempt { messenfeur.setMuted(reference, !current.muted) } }
                        if (instagram) {
                            Box {
                                RoundAction(Icons.Rounded.MoreHoriz, stringResource(R.string.details_options)) { menu = true }
                                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                                    if (group) {
                                        DropdownMenuItem(
                                            text = { Text(stringResource(R.string.conversation_rename)) },
                                            leadingIcon = { Icon(Icons.Rounded.Edit, null) },
                                            onClick = { menu = false; renaming = true },
                                        )
                                        DropdownMenuItem(
                                            text = { Text(stringResource(R.string.details_leave), color = MaterialTheme.colorScheme.error) },
                                            leadingIcon = { Icon(Icons.AutoMirrored.Rounded.Logout, null, tint = MaterialTheme.colorScheme.error) },
                                            onClick = { menu = false; confirmLeave = true },
                                        )
                                    } else if (person != null) {
                                        DropdownMenuItem(
                                            text = { Text(stringResource(R.string.details_block), color = MaterialTheme.colorScheme.error) },
                                            leadingIcon = { Icon(Icons.Rounded.Block, null, tint = MaterialTheme.colorScheme.error) },
                                            onClick = { menu = false; blocking = person },
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
            if (group) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Text(
                        stringResource(R.string.details_people),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(start = 24.dp, top = 8.dp, bottom = 4.dp),
                    )
                }
                items(current.participants, key = { "p-" + it.remoteId }, span = { GridItemSpan(maxLineSpan) }) { participant ->
                    PersonRow(
                        participant = participant,
                        canRemove = instagram,
                        onRemove = { attempt { messenfeur.removeFromGroup(reference, participant.remoteId) } },
                        onBlock = { blocking = participant },
                    )
                }
            }
            item(span = { GridItemSpan(maxLineSpan) }) {
                PrimaryTabRow(selectedTabIndex = tab, modifier = Modifier.padding(top = 12.dp)) {
                    Tab(selected = tab == 0, onClick = { tab = 0 }, text = { Text(stringResource(R.string.details_media)) })
                    Tab(selected = tab == 1, onClick = { tab = 1 }, text = { Text(stringResource(R.string.details_links)) })
                }
            }
            if (shared.isEmpty()) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Text(
                        stringResource(if (tab == 0) R.string.details_media_empty else R.string.details_links_empty),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth().padding(32.dp),
                    )
                }
            }
            val attachments = shared.flatMap { message -> (message.content as? MessageContent.Media)?.attachments.orEmpty() }
            if (tab == 0) {
                items(attachments.filter { it.kind != ContentKind.LINK }) { attachment ->
                    MediaTile(attachment) { viewing = attachment }
                }
            } else {
                items(attachments.filter { it.kind == ContentKind.LINK }, span = { GridItemSpan(maxLineSpan) }) { attachment ->
                    LinkRow(attachment)
                }
            }
        }
    }

    viewing?.let { MediaViewer(it, onDismiss = { viewing = null }) }
    if (confirmLeave) {
        AlertDialog(
            onDismissRequest = { confirmLeave = false },
            title = { Text(stringResource(R.string.details_leave_title)) },
            text = { Text(stringResource(R.string.details_leave_body)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmLeave = false
                    attempt { messenfeur.leaveGroup(reference); onLeft() }
                }) { Text(stringResource(R.string.details_leave)) }
            },
            dismissButton = { TextButton(onClick = { confirmLeave = false }) { Text(stringResource(R.string.conversation_cancel)) } },
        )
    }
    blocking?.let { participant ->
        AlertDialog(
            onDismissRequest = { blocking = null },
            title = { Text(stringResource(R.string.details_block_title, participant.label())) },
            text = { Text(stringResource(R.string.details_block_body)) },
            confirmButton = {
                TextButton(onClick = {
                    blocking = null
                    attempt { messenfeur.setBlocked(reference.accountId, participant.remoteId, true) }
                }) { Text(stringResource(R.string.details_block)) }
            },
            dismissButton = { TextButton(onClick = { blocking = null }) { Text(stringResource(R.string.conversation_cancel)) } },
        )
    }
    if (adding) {
        AddPeopleSheet(app, reference, onDone = { adding = false })
    }
    if (renaming) {
        var title by rememberSaveable { mutableStateOf(current?.title.orEmpty()) }
        AlertDialog(
            onDismissRequest = { renaming = false },
            title = { Text(stringResource(R.string.conversation_rename)) },
            text = {
                OutlinedTextField(value = title, onValueChange = { title = it }, label = { Text(stringResource(R.string.conversation_rename_hint)) }, singleLine = true)
            },
            confirmButton = {
                TextButton(enabled = title.isNotBlank(), onClick = {
                    renaming = false
                    attempt { messenfeur.renameGroup(reference, title) }
                }) { Text(stringResource(R.string.conversation_save)) }
            },
            dismissButton = { TextButton(onClick = { renaming = false }) { Text(stringResource(R.string.conversation_cancel)) } },
        )
    }
}

@Composable
private fun RoundAction(icon: ImageVector, label: String, onClick: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        FilledTonalIconButton(onClick = onClick, modifier = Modifier.size(56.dp)) { Icon(icon, contentDescription = null) }
        Text(label, style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(top = 6.dp))
    }
}

@Composable
private fun PersonRow(participant: ParticipantRecord, canRemove: Boolean, onRemove: () -> Unit, onBlock: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().clickable(enabled = canRemove) { menu = true }.padding(horizontal = 24.dp, vertical = 8.dp),
    ) {
        ConversationAvatar(name = participant.label(), service = null, isGroup = false, imageUrl = participant.avatarUrl, size = 44.dp)
        Column(Modifier.weight(1f).padding(start = 16.dp)) {
            Text(participant.label(), style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            participant.handle?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        Box {
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.details_remove)) },
                    leadingIcon = { Icon(Icons.Rounded.PersonRemove, null) },
                    onClick = { menu = false; onRemove() },
                )
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.details_block), color = MaterialTheme.colorScheme.error) },
                    leadingIcon = { Icon(Icons.Rounded.Block, null, tint = MaterialTheme.colorScheme.error) },
                    onClick = { menu = false; onBlock() },
                )
            }
        }
    }
}

@Composable
private fun MediaTile(attachment: AttachmentRecord, onOpen: () -> Unit) {
    val picture = if (attachment.kind == ContentKind.VIDEO) attachment.previewRef else attachment.localUri ?: attachment.remoteRef ?: attachment.previewRef
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier.aspectRatio(1f).background(MaterialTheme.colorScheme.surfaceContainerHigh).clickable(onClick = onOpen),
    ) {
        AsyncImage(model = picture, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        if (attachment.kind == ContentKind.VIDEO) Icon(Icons.Rounded.PlayArrow, contentDescription = null, tint = Color.White, modifier = Modifier.size(32.dp))
    }
}

@Composable
private fun LinkRow(attachment: AttachmentRecord) {
    val context = LocalContext.current
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = attachment.remoteRef != null) {
                attachment.remoteRef?.let { target ->
                    try {
                        context.startActivity(Intent(Intent.ACTION_VIEW, target.toUri()))
                    } catch (_: ActivityNotFoundException) {
                    }
                }
            }
            .padding(horizontal = 24.dp, vertical = 10.dp),
    ) {
        Box(Modifier.size(56.dp).clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh), contentAlignment = Alignment.Center) {
            if (attachment.previewRef != null) {
                AsyncImage(model = attachment.previewRef, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            } else {
                Icon(Icons.Rounded.Link, contentDescription = null)
            }
        }
        Text(
            attachment.fileName?.takeIf(String::isNotBlank) ?: stringResource(R.string.content_link),
            style = MaterialTheme.typography.bodyLarge,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(start = 16.dp),
        )
    }
}

/** Search and choose people to add to the group. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AddPeopleSheet(app: MessenfeurApp, reference: ConversationRef, onDone: () -> Unit) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf(emptyList<ContactRecord>()) }
    var chosen by remember { mutableStateOf(emptyList<ContactRecord>()) }
    LaunchedEffect(query) {
        if (query.isBlank()) { results = emptyList(); return@LaunchedEffect }
        delay(350)
        results = try {
            app.messenfeur.instagramSearch(reference.accountId, query.trim())
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            emptyList()
        }
    }
    ModalBottomSheet(onDismissRequest = onDone) {
        Column(Modifier.fillMaxWidth()) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 24.dp)) {
                Text(stringResource(R.string.details_add_people), style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                Button(
                    enabled = chosen.isNotEmpty(),
                    onClick = {
                        scope.launch {
                            runCatching { app.messenfeur.addToGroup(reference, chosen) }
                                .onFailure { Toast.makeText(context, resources.getString(R.string.conversation_action_failed, it.message ?: it.toString()), Toast.LENGTH_LONG).show() }
                            onDone()
                        }
                    },
                ) { Text(stringResource(R.string.details_add_confirm, chosen.size)) }
            }
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                label = { Text(stringResource(R.string.compose_search)) },
                singleLine = true,
                shape = MaterialTheme.shapes.extraLarge,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            )
            androidx.compose.foundation.lazy.LazyColumn(Modifier.fillMaxWidth().height(420.dp)) {
                instagramResults(results, selected = chosen.map { it.id }.toSet()) { contact ->
                    chosen = if (chosen.any { it.id == contact.id }) chosen.filterNot { it.id == contact.id } else chosen + contact
                }
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}
