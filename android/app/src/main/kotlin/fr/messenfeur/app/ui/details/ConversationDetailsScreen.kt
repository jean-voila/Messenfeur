package fr.messenfeur.app.ui.details

import androidx.compose.ui.input.nestedscroll.nestedScroll
import fr.messenfeur.app.ui.common.ConfirmButton
import fr.messenfeur.app.ui.common.avatarIcon
import fr.messenfeur.app.ui.common.shownTitle
import android.content.ActivityNotFoundException
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Logout
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Workspaces
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.AddPhotoAlternate
import androidx.compose.material.icons.rounded.AdminPanelSettings
import androidx.compose.material.icons.rounded.HideImage
import androidx.compose.material.icons.rounded.Notes
import androidx.compose.runtime.mutableIntStateOf
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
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
import fr.messenfeur.app.ui.common.photoUrl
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
    onAppearance: () -> Unit = {},
) {
    val messenfeur = app.messenfeur
    var choosingSpace by remember { mutableStateOf(false) }
    val conversation by messenfeur.conversation(reference).collectAsStateWithLifecycle(initialValue = null)
    val context = LocalContext.current
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    val instagram = reference.service == ServiceKind.INSTAGRAM
    // Instagram and Messenger groups go through the same client.
    val meta = instagram || reference.service == ServiceKind.MESSENGER
    val signal = reference.service == ServiceKind.SIGNAL
    val whatsapp = reference.service == ServiceKind.WHATS_APP
    // Services whose groups have roles the core reads and changes.
    val managed = signal || whatsapp || reference.service == ServiceKind.TELEGRAM
    val timer by remember(reference) { messenfeur.disappearingTimer(reference) }.collectAsStateWithLifecycle(initialValue = 0u)
    var timerMenu by remember { mutableStateOf(false) }
    // Media and links: a pager whose pages are both loaded, so the next one is there as soon as
    // a swipe starts. The details above collapse before the pages scroll.
    val pager = androidx.compose.foundation.pager.rememberPagerState { 2 }
    val gridState = rememberLazyGridState()
    var gridHeight by remember { mutableIntStateOf(0) }
    val collapseFirst = remember(gridState) {
        object : androidx.compose.ui.input.nestedscroll.NestedScrollConnection {
            override fun onPreScroll(available: androidx.compose.ui.geometry.Offset, source: androidx.compose.ui.input.nestedscroll.NestedScrollSource): androidx.compose.ui.geometry.Offset {
                if (available.y >= 0f || !gridState.canScrollForward) return androidx.compose.ui.geometry.Offset.Zero
                val consumed = gridState.dispatchRawDelta(-available.y)
                return androidx.compose.ui.geometry.Offset(0f, -consumed)
            }
        }
    }
    var menu by remember { mutableStateOf(false) }
    var confirmLeave by remember { mutableStateOf(false) }
    var blocking by remember { mutableStateOf<ParticipantRecord?>(null) }
    var adding by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf(false) }
    var viewing by remember { mutableStateOf<AttachmentRecord?>(null) }
    var viewingProfile by remember { mutableStateOf(false) }
    var describing by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf<fr.messenfeur.core.ffi.GroupMemberRecord?>(null) }
    var transferring by remember { mutableStateOf<fr.messenfeur.core.ffi.GroupMemberRecord?>(null) }
    // A Signal group's members and roles, read from the account's copy of the group.
    var signalGroup by remember { mutableStateOf<fr.messenfeur.core.ffi.GroupDetailsRecord?>(null) }
    var groupRevision by remember { mutableIntStateOf(0) }
    val photoPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            scope.launch {
                runCatching {
                    val bytes = withContext(Dispatchers.IO) { groupPhoto(context, uri) }
                    messenfeur.editGroup(reference, fr.messenfeur.core.ffi.GroupChangeRecord.Avatar(bytes))
                    groupRevision++
                }.onFailure { error ->
                    Toast.makeText(context, resources.getString(R.string.conversation_action_failed, error.message ?: error.toString()), Toast.LENGTH_LONG).show()
                }
            }
        }
    }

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
    LaunchedEffect(managed, group, current?.title, current?.participants?.size, groupRevision) {
        if (managed && group) signalGroup = runCatching { messenfeur.groupDetails(reference) }.getOrNull() ?: signalGroup
    }
    fun editGroup(change: fr.messenfeur.core.ffi.GroupChangeRecord) = attempt {
        messenfeur.editGroup(reference, change)
        groupRevision++
    }
    val details = signalGroup.takeIf { managed && group }

    Scaffold(
        topBar = { TopAppBar(title = {}, navigationIcon = { BackButton(onBack) }) },
    ) { padding ->
        if (current == null) return@Scaffold
        run {
            val media by remember(reference) { messenfeur.sharedContent(reference, links = false) }
                .collectAsStateWithLifecycle(initialValue = emptyList())
            val links by remember(reference) { messenfeur.sharedContent(reference, links = true) }
                .collectAsStateWithLifecycle(initialValue = emptyList())
            LazyVerticalGrid(
                state = gridState,
                columns = GridCells.Fixed(3),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
                modifier = Modifier.fillMaxSize().padding(padding).onSizeChanged { gridHeight = it.height },
            ) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    val colors = MaterialTheme.colorScheme
                    val profilePhoto = current.avatarUrl.takeUnless { group || !fr.messenfeur.designsystem.LocalShowProfilePhotos.current }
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
                                    icon = current.avatarIcon,
                                    size = 58.dp,
                                    badgeOutline = colors.surfaceContainerHigh,
                                    // Not clipped: the service badge sits over the circle's edge.
                                    modifier = if (profilePhoto == null) Modifier else Modifier
                                        .clickable(
                                            interactionSource = null,
                                            indication = androidx.compose.material3.ripple(bounded = false, radius = 29.dp),
                                            role = Role.Button,
                                            onClickLabel = photoLabel,
                                        ) { viewingProfile = true }
                                        .semantics { contentDescription = photoLabel },
                                )
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Text(current.shownTitle, style = MaterialTheme.typography.headlineSmall)
                                    val subtitle = when {
                                        group -> pluralStringResource(R.plurals.details_people_count, current.participants.size + 1, current.participants.size + 1)
                                        else -> person?.handle ?: stringResource(current.service.labelRes)
                                    }
                                    Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
                                    details?.description?.let { description ->
                                        Text(description, style = MaterialTheme.typography.bodyMedium)
                                    }
                                }
                            }
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                if (group && (meta || details?.canAdd == true)) {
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
                                ProfileAction(Icons.Rounded.Palette, stringResource(R.string.appearance_title), onAppearance)
                                ProfileAction(Icons.Rounded.Workspaces, stringResource(R.string.spaces_action)) { choosingSpace = true }
                                ProfileAction(
                                    if (current.muted) Icons.Rounded.NotificationsOff else Icons.Rounded.Notifications,
                                    stringResource(if (current.muted) R.string.details_unmute else R.string.details_mute),
                                ) { attempt { messenfeur.setMuted(reference, !current.muted) } }
                                if ((signal || whatsapp) && (person != null || details?.canEdit == true)) {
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
                                if ((meta && group) || (instagram && person != null) || (managed && (person != null || group))) {
                                    Box {
                                        ProfileAction(Icons.Rounded.MoreHoriz, stringResource(R.string.details_options)) { menu = true }
                                        ContextActionsMenu(
                                            expanded = menu,
                                            onDismiss = { menu = false },
                                            actions = if (group && managed) listOfNotNull(
                                                MessageAction(Icons.Rounded.Edit, stringResource(R.string.conversation_rename)) { renaming = true }
                                                    .takeIf { details?.canEdit == true },
                                                MessageAction(Icons.Rounded.Notes, stringResource(R.string.details_description)) { describing = true }
                                                    .takeIf { details?.canEdit == true },
                                                MessageAction(Icons.Rounded.AddPhotoAlternate, stringResource(R.string.details_change_photo)) {
                                                    photoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                                                }.takeIf { details?.canEdit == true },
                                                MessageAction(Icons.Rounded.HideImage, stringResource(R.string.details_remove_photo)) {
                                                    editGroup(fr.messenfeur.core.ffi.GroupChangeRecord.Avatar(null))
                                                }.takeIf { details?.canEdit == true && current.avatarUrl != null },
                                                MessageAction(Icons.AutoMirrored.Rounded.Logout, stringResource(R.string.details_leave), destructive = true) { confirmLeave = true },
                                            ) else if (group) listOf(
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
                if (details != null) {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        SectionLabel(stringResource(R.string.details_people))
                    }
                    itemsIndexed(details.members, key = { _, it -> "m-" + it.id }, span = { _, _ -> GridItemSpan(maxLineSpan) }) { index, member ->
                        SignalMemberRow(
                            member = member,
                            shape = groupedItemShape(index == 0, index == details.members.lastIndex),
                            manage = details.canManage && !member.me && !member.owner,
                            onAdmin = { editGroup(fr.messenfeur.core.ffi.GroupChangeRecord.Admin(member.id, !member.admin)) },
                            onRemove = { removing = member },
                            onOwner = { transferring = member }.takeIf { details.canTransfer && !member.me },
                            onBlock = {
                                blocking = ParticipantRecord(member.id, member.name, member.phoneNumber, member.avatarUrl)
                            },
                        )
                    }
                } else if (group) {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        SectionLabel(stringResource(R.string.details_people))
                    }
                    itemsIndexed(current.participants, key = { _, it -> "p-" + it.remoteId }, span = { _, _ -> GridItemSpan(maxLineSpan) }) { index, participant ->
                        PersonRow(
                            participant = participant,
                            shape = groupedItemShape(index == 0, index == current.participants.lastIndex),
                            canRemove = meta,
                            onRemove = { attempt { messenfeur.removeFromGroup(reference, participant.remoteId) } },
                            onBlock = { blocking = participant },
                        )
                    }
                }
                item(key = TabsKey, span = { GridItemSpan(maxLineSpan) }) {
                    val density = androidx.compose.ui.platform.LocalDensity.current
                    // The pages fill the screen once the details above have scrolled away.
                    Column(
                        Modifier.fillMaxWidth()
                            .height(with(density) { gridHeight.toDp() }.coerceAtLeast(320.dp) - 16.dp)
                            .nestedScroll(collapseFirst),
                    ) {
                        PrimaryTabRow(selectedTabIndex = pager.currentPage, modifier = Modifier.padding(top = 12.dp)) {
                            Tab(
                                selected = pager.currentPage == 0,
                                onClick = { scope.launch { pager.animateScrollToPage(0) } },
                                text = { Text(stringResource(R.string.details_media)) },
                                selectedContentColor = MaterialTheme.colorScheme.primary,
                                unselectedContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Tab(
                                selected = pager.currentPage == 1,
                                onClick = { scope.launch { pager.animateScrollToPage(1) } },
                                text = { Text(stringResource(R.string.details_links)) },
                                selectedContentColor = MaterialTheme.colorScheme.primary,
                                unselectedContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        androidx.compose.foundation.pager.HorizontalPager(
                            state = pager,
                            beyondViewportPageCount = 1,
                            verticalAlignment = Alignment.Top,
                            modifier = Modifier.fillMaxWidth().weight(1f),
                        ) { page ->
                            val attachments = (if (page == 0) media else links)
                                .flatMap { message -> (message.content as? MessageContent.Media)?.attachments.orEmpty() }
                                .filter { (it.kind == ContentKind.LINK) == (page == 1) }
                            if (attachments.isEmpty()) {
                                Text(
                                    stringResource(if (page == 0) R.string.details_media_empty else R.string.details_links_empty),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    textAlign = TextAlign.Center,
                                    modifier = Modifier.fillMaxWidth().padding(32.dp),
                                )
                            } else {
                                LazyVerticalGrid(
                                    columns = GridCells.Fixed(if (page == 0) 3 else 1),
                                    contentPadding = PaddingValues(top = 8.dp, bottom = 16.dp),
                                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                                    verticalArrangement = Arrangement.spacedBy(2.dp),
                                    modifier = Modifier.fillMaxSize(),
                                ) {
                                    items(attachments, contentType = { page }) { attachment ->
                                        if (page == 0) MediaTile(attachment) { viewing = attachment }
                                        else LinkRow(attachment, onOpenShare.takeIf { instagram })
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    viewing?.let { MediaViewer(it, onDismiss = { viewing = null }) }
    if (viewingProfile && !group) {
        current?.avatarUrl?.let { photo -> ProfilePhotoViewer(photo) { viewingProfile = false } }
    }
    removing?.let { member ->
        val name = member.name ?: member.phoneNumber ?: member.id
        AlertDialog(
            onDismissRequest = { removing = null },
            text = { Text(stringResource(R.string.details_remove_member_confirm, name)) },
            confirmButton = {
                ConfirmButton(destructive = true, onClick = {
                    removing = null
                    editGroup(fr.messenfeur.core.ffi.GroupChangeRecord.Remove(member.id))
                }) { Text(stringResource(R.string.details_remove_member)) }
            },
            dismissButton = { TextButton(onClick = { removing = null }) { Text(stringResource(R.string.conversation_cancel)) } },
        )
    }
    transferring?.let { member ->
        var password by remember { mutableStateOf("") }
        val name = member.name ?: member.phoneNumber ?: member.id
        AlertDialog(
            onDismissRequest = { transferring = null },
            title = { Text(stringResource(R.string.details_make_owner)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(stringResource(R.string.details_make_owner_body, name))
                    OutlinedTextField(
                        value = password,
                        onValueChange = { password = it },
                        label = { Text(stringResource(R.string.details_make_owner_password)) },
                        singleLine = true,
                        visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Password),
                    )
                }
            },
            confirmButton = {
                ConfirmButton(destructive = false, enabled = password.isNotEmpty(), onClick = {
                    transferring = null
                    editGroup(fr.messenfeur.core.ffi.GroupChangeRecord.Owner(member.id, password))
                }) { Text(stringResource(R.string.details_make_owner_confirm)) }
            },
            dismissButton = { TextButton(onClick = { transferring = null }) { Text(stringResource(R.string.conversation_cancel)) } },
        )
    }
    if (describing) {
        var text by remember { mutableStateOf(signalGroup?.description.orEmpty()) }
        AlertDialog(
            onDismissRequest = { describing = false },
            title = { Text(stringResource(R.string.details_description)) },
            text = {
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it.take(480) },
                    label = { Text(stringResource(R.string.details_description_hint)) },
                    minLines = 3,
                )
            },
            confirmButton = {
                ConfirmButton(destructive = false, onClick = {
                    describing = false
                    editGroup(fr.messenfeur.core.ffi.GroupChangeRecord.Description(text))
                }) { Text(stringResource(R.string.conversation_save)) }
            },
            dismissButton = { TextButton(onClick = { describing = false }) { Text(stringResource(R.string.conversation_cancel)) } },
        )
    }
    if (confirmLeave) {
        AlertDialog(
            onDismissRequest = { confirmLeave = false },
            title = { Text(stringResource(R.string.details_leave_title)) },
            text = { Text(stringResource(R.string.details_leave_body)) },
            confirmButton = {
                ConfirmButton(destructive = true, onClick = {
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
                ConfirmButton(destructive = true, onClick = {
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
                ConfirmButton(destructive = false, enabled = title.isNotBlank(), onClick = {
                    renaming = false
                    attempt { messenfeur.renameGroup(reference, title) }
                }) { Text(stringResource(R.string.conversation_save)) }
            },
            dismissButton = { TextButton(onClick = { renaming = false }) { Text(stringResource(R.string.conversation_cancel)) } },
        )
    }
    if (choosingSpace) {
        fr.messenfeur.app.ui.spaces.MoveToSpaceSheet(app, reference, conversation?.spaceId, onDismiss = { choosingSpace = false })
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

/** A member of a Signal group with their role; admins manage the others from the row. */
@Composable
private fun SignalMemberRow(
    member: fr.messenfeur.core.ffi.GroupMemberRecord,
    shape: androidx.compose.ui.graphics.Shape,
    manage: Boolean,
    onAdmin: () -> Unit,
    onRemove: () -> Unit,
    onBlock: () -> Unit,
    onOwner: (() -> Unit)? = null,
) {
    var menu by remember { mutableStateOf(false) }
    val name = if (member.me) stringResource(R.string.details_you) else member.name ?: member.phoneNumber ?: member.id
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().clip(shape).background(MaterialTheme.colorScheme.surfaceContainerLow)
            .clickable(enabled = !member.me) { menu = true }.heightIn(min = 64.dp).padding(horizontal = 14.dp, vertical = 8.dp),
    ) {
        ConversationAvatar(name = name, service = null, isGroup = false, imageUrl = member.avatarUrl ?: fr.messenfeur.app.media.ContactPhotos.reference(member.phoneNumber), size = 44.dp)
        Column(Modifier.weight(1f).padding(start = 16.dp)) {
            Text(name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            member.phoneNumber?.takeIf { !member.me && member.name != null }?.let {
                Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (member.admin || member.pending) {
            Surface(
                shape = androidx.compose.foundation.shape.CircleShape,
                color = if (member.owner) MaterialTheme.colorScheme.tertiaryContainer else MaterialTheme.colorScheme.secondaryContainer,
            ) {
                Text(
                    stringResource(
                        when {
                            member.owner -> R.string.details_owner
                            member.admin -> R.string.details_admin
                            else -> R.string.details_invited
                        },
                    ),
                    style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                )
            }
        }
        Box {
            ContextActionsMenu(
                expanded = menu,
                onDismiss = { menu = false },
                actions = listOfNotNull(
                    MessageAction(Icons.Rounded.AdminPanelSettings, stringResource(if (member.admin) R.string.details_remove_admin else R.string.details_make_admin), onClick = onAdmin)
                        .takeIf { manage && !member.pending },
                    MessageAction(Icons.Rounded.PersonRemove, stringResource(R.string.details_remove_member), onClick = onRemove).takeIf { manage },
                    onOwner?.let { MessageAction(Icons.Rounded.AdminPanelSettings, stringResource(R.string.details_make_owner), onClick = it) },
                    MessageAction(Icons.Rounded.Block, stringResource(R.string.details_block), destructive = true, onClick = onBlock),
                ),
            )
        }
    }
}

/** A group picture as Signal expects it: a square JPEG, at most 512 pixels. */
private fun groupPhoto(context: android.content.Context, uri: android.net.Uri): ByteArray {
    val source = android.graphics.ImageDecoder.createSource(context.contentResolver, uri)
    val bitmap = android.graphics.ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
        val side = minOf(info.size.width, info.size.height)
        val scale = minOf(1f, 512f / side)
        decoder.setTargetSize((info.size.width * scale).toInt().coerceAtLeast(1), (info.size.height * scale).toInt().coerceAtLeast(1))
        decoder.allocator = android.graphics.ImageDecoder.ALLOCATOR_SOFTWARE
    }
    val side = minOf(bitmap.width, bitmap.height)
    val square = android.graphics.Bitmap.createBitmap(bitmap, (bitmap.width - side) / 2, (bitmap.height - side) / 2, side, side)
    return java.io.ByteArrayOutputStream().use { out ->
        square.compress(android.graphics.Bitmap.CompressFormat.JPEG, 88, out)
        out.toByteArray()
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
        ConversationAvatar(name = participant.label(), service = null, isGroup = false, imageUrl = participant.photoUrl, size = 44.dp)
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
    val signal = reference.service == ServiceKind.SIGNAL
    var signalContacts by remember { mutableStateOf(emptyList<ContactRecord>()) }
    LaunchedEffect(signal) {
        if (signal) signalContacts = runCatching { app.messenfeur.signalContacts(reference.accountId) }.getOrDefault(emptyList())
    }
    LaunchedEffect(query, signalContacts) {
        if (signal) {
            val words = query.trim().lowercase()
            val known = signalContacts.filter { words.isEmpty() || it.name.lowercase().contains(words) || it.username.contains(words) }
            results = known
            // A phone number or username not among the contacts is looked up on Signal.
            if (known.isEmpty() && words.length >= 3 && (words.startsWith("+") || (words.contains('.') && words.any(Char::isDigit)))) {
                delay(500)
                results = listOfNotNull(runCatching { app.messenfeur.signalFind(reference.accountId, query.trim()) }.getOrNull())
            }
            return@LaunchedEffect
        }
        if (reference.service == ServiceKind.WHATS_APP) {
            if (query.isNotBlank()) delay(300)
            results = runCatching { app.messenfeur.whatsappSearch(reference.accountId, query.trim()) }.getOrDefault(emptyList())
            return@LaunchedEffect
        }
        if (query.isBlank()) { results = emptyList(); return@LaunchedEffect }
        delay(350)
        results = try {
            if (reference.service == ServiceKind.TELEGRAM) app.messenfeur.telegramSearch(reference.accountId, query.trim())
            else app.messenfeur.instagramSearch(reference.accountId, query.trim())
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
                label = stringResource(
                    when (reference.service) {
                        ServiceKind.SIGNAL -> R.string.compose_search_signal
                        ServiceKind.WHATS_APP -> R.string.compose_search_whatsapp
                        ServiceKind.TELEGRAM -> R.string.compose_search_telegram
                        ServiceKind.MESSENGER -> R.string.compose_search_messenger
                        else -> R.string.compose_search_instagram
                    },
                ),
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

private const val TabsKey = "tabs"
