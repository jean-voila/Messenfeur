package fr.messenfeur.app.ui.conversation

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import android.Manifest
import android.net.Uri
import android.os.Build
import android.os.ext.SdkExtensions
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material.icons.automirrored.rounded.Reply
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Undo
import androidx.compose.material3.AlertDialog
import androidx.compose.ui.platform.LocalResources
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextButton
import android.content.ClipData
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import fr.messenfeur.app.MessenfeurApp
import fr.messenfeur.app.R
import fr.messenfeur.app.ui.common.dayLabel
import fr.messenfeur.app.ui.common.label
import fr.messenfeur.app.ui.common.labelRes
import fr.messenfeur.app.ui.common.localDate
import fr.messenfeur.app.ui.common.securityLabelRes
import fr.messenfeur.app.ui.common.style
import fr.messenfeur.app.ui.common.timeOfDay
import fr.messenfeur.core.ffi.ConversationKind
import fr.messenfeur.core.ffi.ConversationRef
import fr.messenfeur.core.ffi.DeliveryState
import fr.messenfeur.core.ffi.MessageContent
import fr.messenfeur.core.ffi.MessageRecord
import fr.messenfeur.core.ffi.ServiceKind
import fr.messenfeur.designsystem.BubbleTextStyle
import fr.messenfeur.app.ui.common.avatarUrl
import fr.messenfeur.core.ffi.AttachmentRecord
import fr.messenfeur.core.ffi.ContentKind
import fr.messenfeur.designsystem.ConversationAvatar
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun ConversationScreen(
    app: MessenfeurApp,
    reference: ConversationRef,
    initialDraft: String?,
    onBack: () -> Unit,
    onDetails: () -> Unit,
) {
    val viewModel = viewModel {
        ConversationViewModel(
            messenfeur = app.messenfeur,
            reference = reference,
            onRead = { read ->
                app.notifications.cancel(read)
                if (read.accountId == app.sms.accountId) read.remoteId.toLongOrNull()?.let(app.sms::markThreadRead)
            },
            deleteFromPlatform = { message ->
                if (reference.accountId == app.sms.accountId) message.remoteId?.let(app.sms::deleteFromProvider)
            },
        )
    }
    val state by viewModel.state.collectAsStateWithLifecycle()
    var draft by rememberSaveable { mutableStateOf(initialDraft.orEmpty()) }
    var actionsFor by remember { mutableStateOf<Pair<MessageRecord, Rect>?>(null) }
    var viewing by remember { mutableStateOf<AttachmentRecord?>(null) }
    var unsendFor by remember { mutableStateOf<MessageRecord?>(null) }
    var renaming by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val replyingTo by viewModel.replyingTo.collectAsStateWithLifecycle()
    val editing by viewModel.editing.collectAsStateWithLifecycle()
    val resources = LocalResources.current
    val recorder = remember { VoiceRecorder(context.applicationContext) }
    var recording by remember { mutableStateOf(false) }
    DisposableEffect(recorder) { onDispose { recorder.cancel() } }
    LaunchedEffect(recording) {
        while (recording) {
            recorder.sampleLevel()
            kotlinx.coroutines.delay(100)
        }
    }
    LaunchedEffect(viewModel) {
        viewModel.failures.collect { reason ->
            Toast.makeText(context, resources.getString(R.string.conversation_action_failed, reason), Toast.LENGTH_LONG).show()
        }
    }
    fun sendPicked(uris: List<Uri>) {
        scope.launch {
            for (uri in uris) {
                runCatching { OutgoingMediaReader.read(context, uri) }
                    .onSuccess(viewModel::sendMedia)
                    .onFailure { error ->
                        val reason = if ((error as? MediaRejected)?.tooLarge == true) R.string.conversation_media_too_large else R.string.conversation_media_unreadable
                        viewModel.fail(resources.getString(reason))
                    }
            }
        }
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(10)) { uris -> sendPicked(uris) }
    var galleryOpen by remember { mutableStateOf(false) }
    var cameraFile by remember { mutableStateOf<Pair<java.io.File, Uri>?>(null) }
    var captured by remember { mutableStateOf<Pair<java.io.File, Uri>?>(null) }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { taken ->
        val file = cameraFile
        cameraFile = null
        if (taken && file != null) captured = file else file?.first?.delete()
    }
    captured?.let { (file, uri) ->
        CaptureSheet(
            photo = uri,
            onSend = {
                captured = null
                scope.launch {
                    runCatching { OutgoingMediaReader.read(context, uri) }
                        .onSuccess(viewModel::sendMedia)
                        .onFailure { viewModel.fail(resources.getString(R.string.conversation_media_unreadable)) }
                    file.delete()
                }
            },
            onDismiss = { captured = null; file.delete() },
        )
    }
    fun startRecording() {
        runCatching { recorder.start() }.onSuccess { recording = true }.onFailure { viewModel.fail(it.message ?: it.toString()) }
    }
    val microphone = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) startRecording() else viewModel.fail(resources.getString(R.string.conversation_microphone_needed))
    }

    DisposableEffect(reference) {
        app.visibleConversation = reference
        onDispose { if (app.visibleConversation == reference) app.visibleConversation = null }
    }
    val unread = state.conversation?.unreadCount ?: 0u
    LaunchedEffect(unread) { if (unread > 0u) viewModel.markRead() }
    // Keep the newest message in view when one arrives while at the bottom.
    val newest = state.messages.firstOrNull()?.id
    LaunchedEffect(newest) { if (listState.firstVisibleItemIndex <= 1) listState.animateScrollToItem(0) }
    LaunchedEffect(listState) {
        snapshotFlow { listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0 }
            .distinctUntilChanged()
            .filter { it >= state.messages.size - 10 }
            .collect { viewModel.loadMore() }
    }

    val conversation = state.conversation
    Box(Modifier.fillMaxSize()) {
    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = stringResource(R.string.conversation_back))
                    }
                },
                title = {
                    if (conversation != null) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.clip(RoundedCornerShape(24.dp)).clickable(onClick = onDetails).padding(end = 8.dp),
                        ) {
                            ConversationAvatar(
                                name = conversation.title,
                                service = viewModel.service.style,
                                isGroup = conversation.kind == ConversationKind.GROUP,
                                imageUrl = conversation.avatarUrl,
                                size = 40.dp,
                            )
                            Column(Modifier.padding(start = 12.dp)) {
                                Text(conversation.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(
                                        if (viewModel.capabilities.endToEndEncrypted) Icons.Rounded.Lock else Icons.Rounded.LockOpen,
                                        contentDescription = null,
                                        modifier = Modifier.size(12.dp),
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    Text(
                                        stringResource(viewModel.service.securityLabelRes),
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(start = 4.dp),
                                    )
                                }
                            }
                        }
                    }
                },
                actions = {
                    if (conversation?.kind == ConversationKind.GROUP && viewModel.service == ServiceKind.INSTAGRAM) {
                        IconButton(onClick = { renaming = true }) {
                            Icon(Icons.Rounded.Edit, contentDescription = stringResource(R.string.conversation_rename))
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
            )
        },
        bottomBar = {
            val names = conversation?.participants?.associate { it.remoteId to it.label() }.orEmpty()
            if (conversation?.request == true) {
                RequestBar(
                    name = conversation.title,
                    onAccept = viewModel::acceptRequest,
                    onDelete = { viewModel.declineRequest(onBack) },
                )
            } else if (
                galleryOpen && Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE &&
                SdkExtensions.getExtensionVersion(Build.VERSION_CODES.UPSIDE_DOWN_CAKE) >= 15
            ) {
                GalleryPanel(onSend = ::sendPicked, onClose = { galleryOpen = false })
            } else ComposerBar(
                text = draft,
                onTextChange = { draft = it },
                hint = stringResource(R.string.conversation_message_hint, stringResource(viewModel.service.labelRes)),
                mode = when {
                    editing != null -> ComposerMode.Editing
                    replyingTo != null -> replyingTo!!.let { to ->
                        ComposerMode.Replying(to, to.senderRemoteId?.let { names[it] ?: it } ?: stringResource(R.string.conversation_you))
                    }
                    else -> ComposerMode.Typing
                },
                onCancelMode = {
                    if (editing != null) draft = ""
                    viewModel.editing.value = null
                    viewModel.replyingTo.value = null
                },
                canAttach = viewModel.capabilities.media && viewModel.service == ServiceKind.INSTAGRAM,
                canRecord = viewModel.capabilities.voiceMessages && viewModel.service == ServiceKind.INSTAGRAM,
                recording = recording,
                recordingElapsedMs = { recorder.elapsedMs },
                onCamera = {
                    val (file, uri) = newCameraFile(context)
                    cameraFile = file to uri
                    camera.launch(uri)
                },
                onGallery = {
                    if (embeddedPickerAvailable) galleryOpen = true
                    else picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo))
                },
                onRecord = {
                    if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) startRecording()
                    else microphone.launch(Manifest.permission.RECORD_AUDIO)
                },
                onDiscardRecording = { recorder.cancel(); recording = false },
                onSendRecording = {
                    recording = false
                    recorder.stop()?.let(viewModel::sendMedia)
                },
                onSend = {
                    viewModel.send(draft)
                    draft = ""
                },
            )
        },
    ) { padding ->
        if (state.loading) {
            Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) { LoadingIndicator() }
        } else {
            val isGroup = conversation?.kind == ConversationKind.GROUP
            val names = conversation?.participants?.associate { it.remoteId to it.label() }.orEmpty()
            LazyColumn(
                state = listState,
                reverseLayout = true,
                contentPadding = PaddingValues(
                    top = padding.calculateTopPadding() + 8.dp,
                    bottom = padding.calculateBottomPadding() + 8.dp,
                    start = 12.dp,
                    end = 12.dp,
                ),
                modifier = Modifier.fillMaxSize(),
            ) {
                itemsIndexed(state.messages, key = { _, message -> message.id }) { index, message ->
                    val newer = state.messages.getOrNull(index - 1)
                    val older = state.messages.getOrNull(index + 1)
                    val day = localDate(message.sentAtMs)
                    val startsDay = older == null || localDate(older.sentAtMs) != day
                    var bounds by remember { mutableStateOf(Rect.Zero) }
                    Column(Modifier.animateItem()) {
                        if (startsDay) DaySeparator(dayLabel(LocalContext.current, day))
                        val notice = message.content as? MessageContent.Notice
                        if (notice != null) NoticeRow(notice.text) else MessageBubble(
                            modifier = Modifier.onGloballyPositioned { bounds = it.boundsInRoot() },
                            message = message,
                            senderName = if (isGroup && message.senderRemoteId != null && (older == null || !sameRun(older, message))) names[message.senderRemoteId] ?: message.senderRemoteId else null,
                            joinedAbove = older != null && !startsDay && sameRun(older, message),
                            joinedBelow = newer != null && sameRun(message, newer) && localDate(newer.sentAtMs) == day,
                            showState = message.senderRemoteId == null && (index == 0 || message.state is DeliveryState.Failed),
                            onRetry = { viewModel.retry(message) },
                            onLongClick = { actionsFor = message to bounds },
                            onOpenMedia = { viewing = it },
                            nameOf = { id -> id?.let { names[it] ?: it } ?: resources.getString(R.string.conversation_you) },
                            onReact = { emoji -> viewModel.react(message, emoji) },
                        )
                    }
                }
            }
        }
    }

    actionsFor?.let { (message, anchor) ->
        val close = { actionsFor = null }
        val onService = message.remoteId != null && viewModel.service == ServiceKind.INSTAGRAM
        val mine = message.senderRemoteId == null
        val text = (message.content as? MessageContent.Text)?.text ?: (message.content as? MessageContent.Media)?.caption
        val clipboard = LocalClipboard.current
        val actions = buildList {
            if (onService && viewModel.capabilities.replies) {
                add(MessageAction(Icons.AutoMirrored.Rounded.Reply, stringResource(R.string.conversation_reply)) {
                    viewModel.editing.value = null
                    viewModel.replyingTo.value = message
                    close()
                })
            }
            if (!text.isNullOrBlank()) {
                add(MessageAction(Icons.Rounded.ContentCopy, stringResource(R.string.conversation_copy)) {
                    scope.launch { clipboard.setClipEntry(ClipEntry(ClipData.newPlainText("message", text))) }
                    Toast.makeText(context, R.string.conversation_copied, Toast.LENGTH_SHORT).show()
                    close()
                })
            }
            if (onService && mine && viewModel.capabilities.edit && message.content is MessageContent.Text) {
                add(MessageAction(Icons.Rounded.Edit, stringResource(R.string.conversation_edit)) {
                    viewModel.replyingTo.value = null
                    viewModel.editing.value = message
                    draft = (message.content as MessageContent.Text).text
                    close()
                })
            }
            if (message.state is DeliveryState.Failed) {
                add(MessageAction(Icons.Rounded.Refresh, stringResource(R.string.conversation_retry)) { viewModel.retry(message); close() })
            }
            if (onService && mine && viewModel.capabilities.unsend) {
                add(MessageAction(Icons.Rounded.Undo, stringResource(R.string.conversation_unsend), destructive = true) { unsendFor = message; close() })
            }
            add(MessageAction(Icons.Rounded.Delete, stringResource(R.string.conversation_delete_local), destructive = true) {
                viewModel.deleteLocally(message)
                close()
            })
        }
        MessageActionsOverlay(
            anchor = anchor,
            alignEnd = mine,
            currentReaction = message.reactions.firstOrNull { it.senderRemoteId == null }?.emoji,
            onReact = if (onService && viewModel.capabilities.reactions) { emoji -> viewModel.react(message, emoji); close() } else null,
            actions = actions,
            onDismiss = close,
        )
    }
    }
    unsendFor?.let { message ->
        AlertDialog(
            onDismissRequest = { unsendFor = null },
            title = { Text(stringResource(R.string.conversation_unsend_title)) },
            text = { Text(stringResource(R.string.conversation_unsend_body)) },
            confirmButton = { TextButton(onClick = { viewModel.unsend(message); unsendFor = null }) { Text(stringResource(R.string.conversation_unsend)) } },
            dismissButton = { TextButton(onClick = { unsendFor = null }) { Text(stringResource(R.string.conversation_cancel)) } },
        )
    }
    if (renaming) {
        RenameDialog(
            current = conversation?.title.orEmpty(),
            onRename = { title -> viewModel.rename(title); renaming = false },
            onDismiss = { renaming = false },
        )
    }
    viewing?.let { attachment -> MediaViewer(attachment, onDismiss = { viewing = null }) }
}

/** Two consecutive messages from the same sender, close in time, are drawn as one block. */
private fun sameRun(first: MessageRecord, second: MessageRecord) =
    first.senderRemoteId == second.senderRemoteId && second.sentAtMs - first.sentAtMs < 3 * 60 * 1000

@Composable
private fun DaySeparator(label: String) {
    Box(Modifier.fillMaxWidth().padding(vertical = 12.dp), contentAlignment = Alignment.Center) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MessageBubble(
    modifier: Modifier,
    message: MessageRecord,
    senderName: String?,
    joinedAbove: Boolean,
    joinedBelow: Boolean,
    showState: Boolean,
    onRetry: () -> Unit,
    onLongClick: () -> Unit,
    onOpenMedia: (AttachmentRecord) -> Unit,
    nameOf: (String?) -> String,
    onReact: (String) -> Unit,
) {
    val mine = message.senderRemoteId == null
    val context = LocalContext.current
    val large = 22.dp
    val small = 6.dp
    val shape = if (mine) {
        RoundedCornerShape(topStart = large, topEnd = if (joinedAbove) small else large, bottomEnd = if (joinedBelow) small else large, bottomStart = large)
    } else {
        RoundedCornerShape(topStart = if (joinedAbove) small else large, topEnd = large, bottomEnd = large, bottomStart = if (joinedBelow) small else large)
    }
    val failed = message.state is DeliveryState.Failed
    val container = when {
        failed -> MaterialTheme.colorScheme.errorContainer
        mine -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.surfaceContainerHighest
    }
    val content = when {
        failed -> MaterialTheme.colorScheme.onErrorContainer
        mine -> MaterialTheme.colorScheme.onPrimary
        else -> MaterialTheme.colorScheme.onSurface
    }
    Column(
        horizontalAlignment = if (mine) Alignment.End else Alignment.Start,
        modifier = Modifier.fillMaxWidth().padding(top = if (joinedAbove) 2.dp else 8.dp),
    ) {
        if (senderName != null) {
            Text(senderName, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 12.dp, bottom = 2.dp))
        }
        // The message itself, without the sender's name or reactions: what a long press lifts.
        Column(horizontalAlignment = if (mine) Alignment.End else Alignment.Start, modifier = modifier) {
            message.replyTo?.let { reply -> ReplyQuote(reply, nameOf, mine) }
            val body = message.content
            val alone = (body as? MessageContent.Media)?.attachments?.filter { it.standsAlone }.orEmpty()
            alone.forEachIndexed { index, attachment ->
                StandaloneMedia(
                    attachment = attachment,
                    shape = shape,
                    onOpen = { onOpenMedia(attachment) },
                    onLongClick = onLongClick,
                )
                if (index < alone.lastIndex) Spacer(Modifier.height(2.dp))
            }
            val inBubble = (body as? MessageContent.Media)?.attachments?.filterNot { it.standsAlone }.orEmpty()
            val caption = (body as? MessageContent.Media)?.caption?.takeIf(String::isNotBlank)
            if (body !is MessageContent.Media || inBubble.isNotEmpty() || caption != null) {
                if (alone.isNotEmpty()) Spacer(Modifier.height(2.dp))
                Surface(
                    color = container,
                    contentColor = content,
                    shape = shape,
                    modifier = Modifier
                        .widthIn(max = 320.dp)
                        .clip(shape)
                        .combinedClickable(onClick = { if (failed) onRetry() }, onLongClick = onLongClick),
                ) {
                    Column(Modifier.padding(horizontal = 14.dp, vertical = 9.dp)) {
                        when (body) {
                            is MessageContent.Text -> Text(body.text, style = BubbleTextStyle)
                            is MessageContent.Media -> {
                                inBubble.forEach { attachment ->
                                    when (attachment.kind) {
                                        ContentKind.VOICE, ContentKind.AUDIO -> VoiceAttachment(attachment, mine && !failed)
                                        ContentKind.LINK -> LinkAttachment(attachment)
                                        else -> FileAttachment(attachment)
                                    }
                                }
                                caption?.let { Text(it, style = BubbleTextStyle, modifier = Modifier.padding(top = if (inBubble.isEmpty()) 0.dp else 6.dp)) }
                            }
                            is MessageContent.Ephemeral -> EphemeralNotice(body.video)
                    is MessageContent.Notice -> Text(body.text, style = MaterialTheme.typography.bodyMedium)
                            is MessageContent.Unsupported -> Text(
                                body.description.takeIf(String::isNotBlank) ?: stringResource(R.string.conversation_unsupported),
                                style = MaterialTheme.typography.bodyMedium,
                            )
                        }
                    }
                }
            }
        }
        ReactionChips(message.reactions, onReact)
        if (showState) {
            Text(
                text = stateLabel(message.state) + " · " + timeOfDay(context, message.sentAtMs),
                style = MaterialTheme.typography.labelSmall,
                color = if (failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp, end = 8.dp).then(if (failed) Modifier.clickable(onClick = onRetry) else Modifier),
            )
        }
    }
}

@Composable
private fun stateLabel(state: DeliveryState): String = stringResource(
    when (state) {
        DeliveryState.Queued -> R.string.conversation_state_queued
        DeliveryState.Sending -> R.string.conversation_state_sending
        DeliveryState.Uncertain -> R.string.conversation_state_uncertain
        DeliveryState.Sent -> R.string.conversation_state_sent
        DeliveryState.Delivered -> R.string.conversation_state_delivered
        DeliveryState.Read -> R.string.conversation_state_read
        is DeliveryState.Failed -> R.string.conversation_state_failed
        DeliveryState.Received -> R.string.conversation_state_delivered
    },
)

@Composable
private fun RenameDialog(current: String, onRename: (String) -> Unit, onDismiss: () -> Unit) {
    var title by rememberSaveable { mutableStateOf(current) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.conversation_rename)) },
        text = {
            OutlinedTextField(
                value = title,
                onValueChange = { title = it },
                label = { Text(stringResource(R.string.conversation_rename_hint)) },
                singleLine = true,
            )
        },
        confirmButton = { TextButton(onClick = { onRename(title) }, enabled = title.isNotBlank()) { Text(stringResource(R.string.conversation_save)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.conversation_cancel)) } },
    )
}

@Composable
private fun SheetRow(icon: ImageVector, label: String, onClick: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 24.dp, vertical = 16.dp),
    ) {
        Icon(icon, contentDescription = null)
        Spacer(Modifier.width(20.dp))
        Text(label, style = MaterialTheme.typography.bodyLarge)
    }
}
