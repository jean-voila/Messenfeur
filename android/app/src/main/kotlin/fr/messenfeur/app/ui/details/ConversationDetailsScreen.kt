package fr.messenfeur.app.ui.details

import android.content.ActivityNotFoundException
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Logout
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.NotificationsOff
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material.icons.rounded.TimerOff
import androidx.compose.material.icons.rounded.PersonAdd
import androidx.compose.material.icons.rounded.PersonRemove
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import fr.messenfeur.app.MessenfeurApp
import fr.messenfeur.app.R
import fr.messenfeur.app.ui.common.BackButton
import fr.messenfeur.app.ui.common.SectionLabel
import fr.messenfeur.app.ui.common.TonalSearchField
import fr.messenfeur.app.ui.common.avatarUrl
import fr.messenfeur.app.ui.common.groupedItemShape
import fr.messenfeur.app.ui.common.label
import fr.messenfeur.app.ui.common.labelRes
import fr.messenfeur.app.ui.common.service
import fr.messenfeur.app.ui.common.style
import fr.messenfeur.app.ui.compose.instagramResults
import fr.messenfeur.app.ui.conversation.ContextActionsMenu
import fr.messenfeur.app.ui.conversation.MediaViewer
import fr.messenfeur.app.ui.conversation.labelRes
import fr.messenfeur.core.ffi.InstagramShareLink
import fr.messenfeur.core.ffi.instagramShareLink
import fr.messenfeur.app.ui.conversation.MessageAction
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
fun ConversationDetailsScreen(
    app: MessenfeurApp,
    reference: ConversationRef,
    onBack: () -> Unit,
    onLeft: () -> Unit,
    onOpenShare: (InstagramShareLink) -> Unit,
) {
    val messenfeur = app.messenfeur
    val conversation by messenfeur.conversation(reference).collectAsStateWithLifecycle(initialValue = null)
    val context = LocalContext.current
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    val instagram = reference.service == ServiceKind.INSTAGRAM
    val signal = reference.service == ServiceKind.SIGNAL
    val timer by remember(reference) { messenfeur.disappearingTimer(reference) }.collectAsStateWithLifecycle(initialValue = 0u)
    var timerMenu by remember { mutableStateOf(false) }
    val pager = rememberPagerState { 2 }
    var menu by remember { mutableStateOf(false) }
    var confirmLeave by remember { mutableStateOf(false) }
    var blocking by remember { mutableStateOf<ParticipantRecord?>(null) }
    var adding by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf(false) }
    var viewing by remember { mutableStateOf<AttachmentRecord?>(null) }
    var viewingProfile by remember { mutableStateOf(false) }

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
        topBar = { TopAppBar(title = {}, navigationIcon = { BackButton(onBack) }) },
    ) { padding ->
        if (current == null) return@Scaffold
        HorizontalPager(
            state = pager,
            modifier = Modifier.fillMaxSize().padding(padding),
        ) { tab ->
            val shared by remember(reference, tab) { messenfeur.sharedContent(reference, links = tab == 1) }
                .collectAsStateWithLifecycle(initialValue = emptyList())
            LazyVerticalGrid(
                columns = GridCells.Fixed(3),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
                modifier = Modifier.fillMaxSize(),
            ) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    val colors = MaterialTheme.colorScheme
                    val profilePhoto = current.avatarUrl.takeUnless { group }
                    val photoLabel = stringResource(R.string.details_view_photo)
                    Surface(
                        shape = MaterialTheme.shapes.large,
                        color = colors.surfaceContainerHigh,
                        contentColor = colors.onSurface,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.padding(14.dp),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                ConversationAvatar(
                                    name = current.title,
                                    service = current.service.style,
                                    isGroup = group,
                                    imageUrl = current.avatarUrl,
                                    size = 58.dp,
                                    badgeOutline = colors.surfaceContainerHigh,
                                    modifier = if (profilePhoto == null) Modifier else Modifier
                                        .clip(androidx.compose.foundation.shape.CircleShape)
                                        .clickable(role = Role.Button, onClickLabel = photoLabel) { viewingProfile = true }
                                        .semantics { contentDescription = photoLabel },
                                )
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Text(current.title, style = MaterialTheme.typography.headlineSmall)
                                    val subtitle = when {
                                        group -> pluralStringResource(R.plurals.details_people_count, current.participants.size + 1, current.participants.size + 1)
                                        else -> person?.handle ?: stringResource(current.service.labelRes)
                                    }
                                    Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
                                }
                            }
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                if (group && instagram) {
                                    ProfileAction(Icons.Rounded.PersonAdd, stringResource(R.string.details_add)) { adding = true }
                                }
                                val username = person?.handle?.removePrefix("@")
                                if (instagram && username != null) {
                                    ProfileAction(Icons.Rounded.Person, stringResource(R.string.details_profile)) {
                                        try {
                                            context.startActivity(Intent(Intent.ACTION_VIEW, "https://www.instagram.com/$username/".toUri()))
                                        } catch (_: ActivityNotFoundException) {
                                        }
                                    }
                                }
                                ProfileAction(
                                    if (current.muted) Icons.Rounded.NotificationsOff else Icons.Rounded.Notifications,
                                    stringResource(if (current.muted) R.string.details_unmute else R.string.details_mute),
                                ) { attempt { messenfeur.setMuted(reference, !current.muted) } }
                                if (signal && person != null) {
                                    Box {
                                        ProfileAction(
                                            if (timer == 0u) Icons.Rounded.TimerOff else Icons.Rounded.Timer,
                                            if (timer == 0u) stringResource(R.string.details_disappearing) else disappearingLabel(resources, timer),
                                        ) { timerMenu = true }
                                        ContextActionsMenu(
                                            expanded = timerMenu,
                                            onDismiss = { timerMenu = false },
                                            actions = DisappearingChoices.map { seconds ->
                                                MessageAction(
                                                    if (seconds == 0u) Icons.Rounded.TimerOff else Icons.Rounded.Timer,
                                                    if (seconds == 0u) stringResource(R.string.details_disappearing_off) else disappearingLabel(resources, seconds),
                                                ) { attempt { messenfeur.setDisappearingTimer(reference, seconds) } }
                                            },
                                        )
                                    }
                                }
                                if ((instagram && (group || person != null)) || (signal && person != null)) {
                                    Box {
                                        ProfileAction(Icons.Rounded.MoreHoriz, stringResource(R.string.details_options)) { menu = true }
                                        ContextActionsMenu(
                                            expanded = menu,
                                            onDismiss = { menu = false },
                                            actions = if (group) listOf(
                                                MessageAction(Icons.Rounded.Edit, stringResource(R.string.conversation_rename)) { renaming = true },
                                                MessageAction(Icons.AutoMirrored.Rounded.Logout, stringResource(R.string.details_leave), destructive = true) { confirmLeave = true },
                                            ) else listOfNotNull(person?.let {
                                                MessageAction(Icons.Rounded.Block, stringResource(R.string.details_block), destructive = true) { blocking = it }
                                            }),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
                if (group) {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        SectionLabel(stringResource(R.string.details_people))
                    }
                    itemsIndexed(current.participants, key = { _, it -> "p-" + it.remoteId }, span = { _, _ -> GridItemSpan(maxLineSpan) }) { index, participant ->
                        PersonRow(
                            participant = participant,
                            shape = groupedItemShape(index == 0, index == current.participants.lastIndex),
                            canRemove = instagram,
                            onRemove = { attempt { messenfeur.removeFromGroup(reference, participant.remoteId) } },
                            onBlock = { blocking = participant },
                        )
                    }
                }
                item(span = { GridItemSpan(maxLineSpan) }) {
                    PrimaryTabRow(selectedTabIndex = pager.currentPage, modifier = Modifier.padding(top = 12.dp)) {
                        Tab(selected = pager.currentPage == 0, onClick = { scope.launch { pager.animateScrollToPage(0) } }, text = { Text(stringResource(R.string.details_media)) })
                        Tab(selected = pager.currentPage == 1, onClick = { scope.launch { pager.animateScrollToPage(1) } }, text = { Text(stringResource(R.string.details_links)) })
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
                        LinkRow(attachment, onOpenShare.takeIf { instagram })
                    }
                }
            }
        }
    }

    viewing?.let { MediaViewer(it, onDismiss = { viewing = null }) }
    if (viewingProfile && !group) {
        current?.avatarUrl?.let { photo -> ProfilePhotoViewer(photo) { viewingProfile = false } }
    }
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
private fun ProfileAction(icon: ImageVector, label: String, onClick: () -> Unit) {
    FilledTonalButton(
        onClick = onClick,
        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
    ) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(17.dp))
        Text(label, style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(start = 5.dp))
    }
}

@Composable
private fun ProfilePhotoViewer(photo: String, onDismiss: () -> Unit) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(color = MaterialTheme.colorScheme.scrim, modifier = Modifier.fillMaxSize()) {
            Box(Modifier.systemBarsPadding().padding(12.dp)) {
                AsyncImage(
                    model = photo,
                    contentDescription = stringResource(R.string.details_profile_photo),
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize().padding(vertical = 56.dp),
                )
                FilledTonalIconButton(onClick = onDismiss, modifier = Modifier.align(Alignment.TopEnd)) {
                    Icon(Icons.Rounded.Close, stringResource(R.string.conversation_media_close))
                }
            }
        }
    }
}

@Composable
private fun PersonRow(participant: ParticipantRecord, shape: androidx.compose.ui.graphics.Shape, canRemove: Boolean, onRemove: () -> Unit, onBlock: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().clip(shape).background(MaterialTheme.colorScheme.surfaceContainerLow)
            .clickable(enabled = canRemove) { menu = true }.heightIn(min = 64.dp).padding(horizontal = 14.dp, vertical = 8.dp),
    ) {
        ConversationAvatar(name = participant.label(), service = null, isGroup = false, imageUrl = participant.avatarUrl, size = 44.dp)
        Column(Modifier.weight(1f).padding(start = 16.dp)) {
            Text(participant.label(), style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            participant.handle?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        Box {
            ContextActionsMenu(
                expanded = menu,
                onDismiss = { menu = false },
                actions = listOf(
                    MessageAction(Icons.Rounded.PersonRemove, stringResource(R.string.details_remove), onClick = onRemove),
                    MessageAction(Icons.Rounded.Block, stringResource(R.string.details_block), destructive = true, onClick = onBlock),
                ),
            )
        }
    }
}

@Composable
private fun MediaTile(attachment: AttachmentRecord, onOpen: () -> Unit) {
    val picture = if (attachment.kind == ContentKind.VIDEO) attachment.previewRef else attachment.localUri ?: attachment.remoteRef ?: attachment.previewRef
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier.aspectRatio(1f).clip(MaterialTheme.shapes.small)
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .clickable(onClick = onOpen),
    ) {
        AsyncImage(model = picture, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        if (attachment.kind == ContentKind.VIDEO) Icon(Icons.Rounded.PlayArrow, contentDescription = null, tint = Color.White, modifier = Modifier.size(32.dp))
    }
}

@Composable
private fun LinkRow(attachment: AttachmentRecord, onOpenShare: ((InstagramShareLink) -> Unit)?) {
    val share = remember(attachment.remoteRef, onOpenShare != null) {
        if (onOpenShare != null) attachment.remoteRef?.let(::instagramShareLink) else null
    }
    val context = LocalContext.current
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = attachment.remoteRef != null) {
                if (share != null && onOpenShare != null) onOpenShare(share)
                else attachment.remoteRef?.let { target ->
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
            attachment.fileName?.takeIf(String::isNotBlank) ?: stringResource(share?.kind?.labelRes ?: R.string.content_link),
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
            TonalSearchField(
                query = query,
                onQueryChange = { query = it },
                label = stringResource(R.string.compose_search_instagram),
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            )
            androidx.compose.foundation.lazy.LazyColumn(
                modifier = Modifier.fillMaxWidth().heightIn(max = 420.dp),
                contentPadding = PaddingValues(horizontal = 16.dp),
            ) {
                instagramResults(results, selected = chosen.map { it.id }.toSet()) { contact ->
                    chosen = if (chosen.any { it.id == contact.id }) chosen.filterNot { it.id == contact.id } else chosen + contact
                }
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}

/** Timers Signal offers for disappearing messages, in seconds. */
private val DisappearingChoices = listOf(0u, 30u, 300u, 3_600u, 28_800u, 86_400u, 604_800u, 2_419_200u)

private fun disappearingLabel(resources: android.content.res.Resources, seconds: UInt): String {
    val value = seconds.toInt()
    return when {
        value % 604_800 == 0 -> resources.getQuantityString(R.plurals.duration_weeks, value / 604_800, value / 604_800)
        value % 86_400 == 0 -> resources.getQuantityString(R.plurals.duration_days, value / 86_400, value / 86_400)
        value % 3_600 == 0 -> resources.getQuantityString(R.plurals.duration_hours, value / 3_600, value / 3_600)
        value % 60 == 0 -> resources.getQuantityString(R.plurals.duration_minutes, value / 60, value / 60)
        else -> resources.getQuantityString(R.plurals.duration_seconds, value, value)
    }
}
