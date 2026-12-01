package fr.messenfeur.app.ui.conversation

import fr.messenfeur.app.ui.common.avatarIcon
import fr.messenfeur.app.ui.common.shownTitle
import android.Manifest
import android.content.ClipData
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.ext.SdkExtensions
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Reply
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.DoneAll
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Forum
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material.icons.rounded.Call
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Poll
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.NotificationsOff
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.SyncProblem
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import fr.messenfeur.app.MessenfeurApp
import fr.messenfeur.app.R
import fr.messenfeur.app.ui.common.BackButton
import fr.messenfeur.app.ui.common.EmptyState
import fr.messenfeur.app.ui.common.avatarUrl
import fr.messenfeur.app.ui.common.dayLabel
import fr.messenfeur.app.ui.common.label
import fr.messenfeur.app.ui.common.labelRes
import fr.messenfeur.app.ui.common.localDate
import fr.messenfeur.app.ui.common.sendsThroughCore
import fr.messenfeur.app.ui.common.style
import fr.messenfeur.app.ui.common.timeOfDay
import fr.messenfeur.core.ffi.AttachmentRecord
import fr.messenfeur.core.ffi.ContentKind
import fr.messenfeur.core.ffi.ConversationKind
import fr.messenfeur.core.ffi.ConversationRef
import fr.messenfeur.core.ffi.DeliveryState
import fr.messenfeur.core.ffi.MessageContent
import fr.messenfeur.core.ffi.MessageRecord
import fr.messenfeur.core.ffi.OutgoingMedia
import fr.messenfeur.core.ffi.ServiceKind
import fr.messenfeur.core.ffi.InstagramShareLink
import fr.messenfeur.core.ffi.instagramShareLink
import fr.messenfeur.core.ffi.instagramSharesInText
import fr.messenfeur.designsystem.BubbleTextStyle
import fr.messenfeur.designsystem.ConversationAvatar
import java.io.File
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
    onOpenShare: (InstagramShareLink) -> Unit,
    /** Starts a Signal call with the other person of a direct conversation. */
    onCall: ((video: Boolean) -> Unit)? = null,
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
    val typing by viewModel.typing.collectAsStateWithLifecycle()
    val draft = rememberTextFieldState(initialDraft.orEmpty())
    LaunchedEffect(draft) {
        // The other side sees "typing" while there is a draft, as in Signal.
        snapshotFlow { draft.text.isNotBlank() }.collect { composing -> viewModel.composing(composing) }
    }
    var draftBeforeEdit by rememberSaveable { mutableStateOf<String?>(null) }
    var composerFocusRequest by remember { mutableIntStateOf(0) }
    var conversationMenu by remember { mutableStateOf(false) }
    var actionsFor by remember { mutableStateOf<Pair<MessageRecord, Rect>?>(null) }
    var actionsVisible by remember { mutableStateOf(false) }
    var viewing by remember { mutableStateOf<AttachmentRecord?>(null) }
    // Ephemeral media shown once: kept only while on screen.
    var viewingEphemeral by remember { mutableStateOf<AttachmentRecord?>(null) }
    var unsendFor by remember { mutableStateOf<MessageRecord?>(null) }
    val listState = rememberLazyListState()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val replyingTo by viewModel.replyingTo.collectAsStateWithLifecycle()
    val editing by viewModel.editing.collectAsStateWithLifecycle()
    val resources = LocalResources.current
    val recorder = remember { VoiceRecorder(context.applicationContext) }
    var recordingMode by remember { mutableStateOf<VoiceRecording?>(null) }
    val recording = recordingMode != null
    var recordingLevel by remember { mutableFloatStateOf(0f) }
    var voicePreview by remember { mutableStateOf<OutgoingMedia?>(null) }
    fun discardVoice() {
        recorder.cancel()
        recordingMode = null
        recordingLevel = 0f
        voicePreview = null
    }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) {
        if (recording || voicePreview != null) discardVoice()
        // An opened ephemeral is not kept for later: leaving the app closes it.
        viewingEphemeral = null
    }
    BackHandler(enabled = recording || voicePreview != null) { discardVoice() }
    DisposableEffect(recorder) { onDispose { recorder.cancel() } }
    LaunchedEffect(recording) {
        while (recording) {
            recordingLevel = recorder.sampleLevel()
            kotlinx.coroutines.delay(100)
        }
    }
    LaunchedEffect(viewModel) {
        viewModel.failures.collect { reason ->
            Toast.makeText(context, resources.getString(R.string.conversation_action_failed, reason), Toast.LENGTH_LONG).show()
        }
    }
    fun sendPicked(uris: List<Uri>, afterRead: () -> Unit = {}) {
        scope.launch {
            try {
                for (uri in uris) {
                    runCatching { OutgoingMediaReader.read(context, uri) }
                        .onSuccess(viewModel::sendMedia)
                        .onFailure { error ->
                            val reason = if ((error as? MediaRejected)?.tooLarge == true) R.string.conversation_media_too_large else R.string.conversation_media_unreadable
                            viewModel.fail(resources.getString(reason))
                        }
                }
            } finally {
                afterRead()
            }
        }
    }
    // A photo taken with the camera app: written to a private file for the time it takes to
    // read it, then deleted; only the core keeps the message.
    var cameraFile by rememberSaveable { mutableStateOf<String?>(null) }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { taken ->
        val file = cameraFile?.let(::File) ?: return@rememberLauncherForActivityResult
        cameraFile = null
        if (taken && file.length() > 0) sendPicked(listOf(CameraCapture.uriFor(context, file))) { file.delete() }
        else file.delete()
    }
    fun openCamera() {
        val file = CameraCapture.newFile(context)
        cameraFile = file.path
        runCatching { camera.launch(CameraCapture.uriFor(context, file)) }.onFailure {
            file.delete()
            cameraFile = null
            viewModel.fail(resources.getString(R.string.conversation_camera_unavailable))
        }
    }
    val cameraPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) openCamera() else viewModel.fail(resources.getString(R.string.conversation_camera_needed))
    }
    fun takePhoto() {
        // The app declares the camera for video calls, so the camera app may only be asked once it is granted.
        if (context.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) openCamera()
        else cameraPermission.launch(Manifest.permission.CAMERA)
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(10)) { uris -> sendPicked(uris) }
    var galleryOpen by remember { mutableStateOf(false) }
    var pollOpen by remember { mutableStateOf(false) }
    var stickersOpen by remember { mutableStateOf(false) }
    val launchSystemPicker = {
        picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo))
    }
    fun startRecording(): Boolean {
        if (recording) return false
        return runCatching { recorder.start() }.fold(
            onSuccess = {
                recordingMode = VoiceRecording.Holding
                true
            },
            onFailure = { viewModel.fail(resources.getString(R.string.conversation_voice_error)); false },
        )
    }
    fun stopRecording() {
        if (!recording) return
        recordingMode = null
        recordingLevel = 0f
        runCatching { recorder.stop() }
            .onSuccess { voicePreview = it }
            .onFailure { viewModel.fail(resources.getString(R.string.conversation_voice_error)) }
    }
    val microphone = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (!granted) viewModel.fail(resources.getString(R.string.conversation_microphone_needed))
    }
    // Calls need the microphone, and the camera for video; asked when calling.
    var pendingCall by remember { mutableStateOf<Boolean?>(null) }
    val callPermissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { granted ->
        val video = pendingCall ?: return@rememberLauncherForActivityResult
        pendingCall = null
        if (granted[Manifest.permission.RECORD_AUDIO] == false) viewModel.fail(resources.getString(R.string.call_permission_microphone))
        else onCall?.invoke(video && granted[Manifest.permission.CAMERA] != false)
    }
    val startCall: ((Boolean) -> Unit)? = onCall?.let { call ->
        { video ->
            val needed = buildList {
                if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) add(Manifest.permission.RECORD_AUDIO)
                if (video && context.checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) add(Manifest.permission.CAMERA)
            }
            if (needed.isEmpty()) call(video) else { pendingCall = video; callPermissions.launch(needed.toTypedArray()) }
        }
    }

    DisposableEffect(reference) {
        app.visibleConversation = reference
        onDispose { if (app.visibleConversation == reference) app.visibleConversation = null }
    }
    val unread = state.conversation?.unreadCount ?: 0u
    LaunchedEffect(unread) { if (unread > 0u) viewModel.markRead() }
    val newest = state.messages.firstOrNull()?.id
    var previousTranscript by remember(reference) { mutableStateOf<List<MessageRecord>?>(null) }
    val arrivals = remember(newest) { arrivingMessageIds(previousTranscript, state.messages) }
    SideEffect { if (!state.loading) previousTranscript = state.messages }
    // Keep insertions in view while the reader is near the latest message.
    LaunchedEffect(newest) {
        if (arrivals.isNotEmpty() && listState.firstVisibleItemIndex <= 1) listState.requestScrollToItem(0)
    }
    LaunchedEffect(listState) {
        snapshotFlow {
            val layout = listState.layoutInfo
            val oldestVisible = layout.visibleItemsInfo.lastOrNull()?.index ?: -1
            layout.totalItemsCount.takeIf { it > 0 && oldestVisible >= it - 6 }
        }.collect { if (it != null) viewModel.loadMore() }
    }
    val awayFromLatest by remember {
        derivedStateOf { listState.firstVisibleItemIndex > 1 || listState.firstVisibleItemScrollOffset > 96 }
    }
    val conversation = state.conversation
    val names = remember(conversation?.participants) {
        conversation?.participants?.associate { it.remoteId to it.label() }.orEmpty()
    }
    fun startReply(message: MessageRecord) {
        draftBeforeEdit?.let(draft::setTextAndPlaceCursorAtEnd)
        draftBeforeEdit = null
        viewModel.editing.value = null
        viewModel.replyingTo.value = message
        composerFocusRequest++
    }

    Box(Modifier.fillMaxSize()) {
        Scaffold(
            containerColor = MaterialTheme.colorScheme.surface,
            topBar = {
                TopAppBar(
                    navigationIcon = { BackButton(onBack) },
                    title = {
                        if (conversation != null) {
                            val details = stringResource(R.string.conversation_details)
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.fillMaxWidth()
                                    .clip(MaterialTheme.shapes.large)
                                    .clickable(onClickLabel = details, role = Role.Button, onClick = onDetails)
                                    .heightIn(min = 48.dp)
                                    .padding(end = 8.dp),
                            ) {
                                ConversationAvatar(
                                    name = conversation.title,
                                    service = viewModel.service.style,
                                    isGroup = conversation.kind == ConversationKind.GROUP,
                                    imageUrl = conversation.avatarUrl,
                                    icon = conversation.avatarIcon,
                                    size = 42.dp,
                                )
                                Column(Modifier.padding(start = 12.dp)) {
                                    Text(
                                        conversation.shownTitle,
                                        style = MaterialTheme.typography.titleMediumEmphasized,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    val typingNames = typing.map { id -> conversation.participants.firstOrNull { it.remoteId == id }?.let { it.displayName ?: it.handle } ?: "" }
                                    val status = when {
                                        typing.isEmpty() -> null
                                        conversation.kind == ConversationKind.GROUP && typingNames.size == 1 && typingNames[0].isNotBlank() ->
                                            stringResource(R.string.conversation_typing_named, typingNames[0])
                                        else -> stringResource(R.string.conversation_typing)
                                    }
                                    val motion = MaterialTheme.motionScheme
                                    AnimatedVisibility(
                                        visible = status != null,
                                        enter = fadeIn(motion.defaultEffectsSpec()) + expandVertically(motion.defaultSpatialSpec()),
                                        exit = fadeOut(motion.fastEffectsSpec()) + shrinkVertically(motion.fastSpatialSpec()),
                                    ) {
                                        var shown by remember { mutableStateOf("") }
                                        if (status != null) shown = status
                                        Text(
                                            shown,
                                            style = MaterialTheme.typography.labelMedium,
                                            color = MaterialTheme.colorScheme.primary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                            }
                        }
                    },
                    actions = {
                        // Nobody to call in Note to Self.
                        val canCall = startCall != null && viewModel.service == ServiceKind.SIGNAL &&
                            conversation?.kind == ConversationKind.DIRECT && conversation.request != true && !conversation.noteToSelf
                        if (canCall && startCall != null) {
                            // Voice and video side by side, as one connected group.
                            Surface(shape = CircleShape, color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                                Row {
                                    IconButton(onClick = { startCall(false) }, shapes = IconButtonDefaults.shapes()) {
                                        Icon(Icons.Rounded.Call, stringResource(R.string.call_start_voice))
                                    }
                                    IconButton(onClick = { startCall(true) }, shapes = IconButtonDefaults.shapes()) {
                                        Icon(Icons.Rounded.Videocam, stringResource(R.string.call_start_video))
                                    }
                                }
                            }
                        }
                        if (conversation != null && !conversation.request) {
                            Box(Modifier.padding(start = 4.dp, end = 6.dp)) {
                                IconButton(onClick = { conversationMenu = true }, shapes = IconButtonDefaults.shapes()) {
                                    Icon(Icons.Rounded.MoreVert, stringResource(R.string.inbox_conversation_actions))
                                }
                                ContextActionsMenu(
                                    expanded = conversationMenu,
                                    onDismiss = { conversationMenu = false },
                                    actions = buildList {
                                        add(
                                            MessageAction(
                                                Icons.Rounded.PushPin,
                                                stringResource(if (conversation.pinned) R.string.conversation_unpin else R.string.conversation_pin),
                                            ) { viewModel.togglePin() },
                                        )
                                        add(
                                            MessageAction(
                                                if (conversation.muted) Icons.Rounded.Notifications else Icons.Rounded.NotificationsOff,
                                                stringResource(if (conversation.muted) R.string.conversation_unmute else R.string.conversation_mute),
                                            ) { viewModel.toggleMute() },
                                        )
                                        if (viewModel.service == ServiceKind.SIGNAL) {
                                            add(MessageAction(Icons.Rounded.Poll, stringResource(R.string.poll_new_title)) { pollOpen = true })
                                        }
                                    },
                                )
                            }
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.surface,
                        scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                    ),
                )
            },
            bottomBar = {
                if (conversation?.request == true) {
                    RequestBar(
                        name = conversation.title,
                        onAccept = viewModel::acceptRequest,
                        onDelete = { viewModel.declineRequest(onBack) },
                        onBlock = if (viewModel.service == ServiceKind.SIGNAL) ({ viewModel.blockRequest(onBack) }) else null,
                    )
                } else ComposerBar(
                    draft = draft,
                    focusRequest = composerFocusRequest,
                    onFocusHandled = { composerFocusRequest = 0 },
                    hint = stringResource(R.string.conversation_message_hint, stringResource(viewModel.service.labelRes)),
                    mode = when {
                        editing != null -> ComposerMode.Editing
                        replyingTo != null -> replyingTo!!.let { to ->
                            ComposerMode.Replying(to, to.senderRemoteId?.let { names[it] ?: it } ?: stringResource(R.string.conversation_you))
                        }
                        else -> ComposerMode.Typing
                    },
                    onCancelMode = {
                        if (editing != null) draft.setTextAndPlaceCursorAtEnd(draftBeforeEdit.orEmpty())
                        draftBeforeEdit = null
                        viewModel.editing.value = null
                        viewModel.replyingTo.value = null
                    },
                    canAttach = viewModel.capabilities.media && viewModel.service.sendsThroughCore,
                    canRecord = viewModel.capabilities.voiceMessages && viewModel.service.sendsThroughCore,
                    recordingMode = recordingMode,
                    recordingLevel = recordingLevel,
                    voicePreview = voicePreview,
                    recordingElapsedMs = { recorder.elapsedMs },
                    onCamera = ::takePhoto,
                    onGallery = {
                        if (embeddedPickerAvailable) galleryOpen = true
                        else launchSystemPicker()
                    },
                    onStickers = if (viewModel.service == ServiceKind.INSTAGRAM && viewModel.capabilities.media) {
                        { viewModel.loadStickers(); stickersOpen = true }
                    } else null,
                    onStartRecording = {
                        if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                            startRecording()
                        } else {
                            microphone.launch(Manifest.permission.RECORD_AUDIO)
                            false
                        }
                    },
                    onLockRecording = {
                        if (recordingMode == VoiceRecording.Holding) recordingMode = VoiceRecording.Locked
                    },
                    onStopRecording = ::stopRecording,
                    onDiscardRecording = ::discardVoice,
                    onVoicePlaybackError = { viewModel.fail(resources.getString(R.string.conversation_voice_error)) },
                    onSendRecording = {
                        voicePreview?.let(viewModel::sendMedia)
                        voicePreview = null
                        if (awayFromLatest) scope.launch { listState.scrollToItem(0) }
                    },
                    onSend = {
                        viewModel.send(draft.text.toString())
                        draft.setTextAndPlaceCursorAtEnd(if (editing != null) draftBeforeEdit.orEmpty() else "")
                        draftBeforeEdit = null
                        if (awayFromLatest) scope.launch { listState.scrollToItem(0) }
                    },
                )
            },
        ) { padding ->
            Box(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding)) {
                when {
                    state.loading -> LoadingIndicator(modifier = Modifier.align(Alignment.Center))
                    state.messages.isEmpty() -> EmptyState(
                        Icons.Rounded.Forum,
                        stringResource(R.string.conversation_empty),
                        modifier = Modifier.align(Alignment.Center),
                    )
                    else -> {
                        val isGroup = conversation?.kind == ConversationKind.GROUP
                        val replyEnabled = viewModel.capabilities.replies && viewModel.service.sendsThroughCore &&
                            conversation?.request != true && !recording && voicePreview == null
                        val visibleMessageIndices = remember(state.messages) {
                            state.messages.mapIndexedNotNull { index, message -> message.remoteId?.let { it to index } }.toMap()
                        }
                        LazyColumn(
                            state = listState,
                            reverseLayout = true,
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
                            modifier = Modifier.fillMaxSize(),
                        ) {
                            itemsIndexed(state.messages, key = { _, message -> message.id }) { index, message ->
                                val newer = state.messages.getOrNull(index - 1)
                                val older = state.messages.getOrNull(index + 1)
                                val day = localDate(message.sentAtMs)
                                val startsDay = older == null || localDate(older.sentAtMs) != day
                                val joinsAbove = older != null && !startsDay && sameRun(older, message)
                                val joinsBelow = newer != null && sameRun(message, newer) && localDate(newer.sentAtMs) == day
                                val sender = message.senderRemoteId
                                val canReply = replyEnabled && message.remoteId != null
                                val quotedIndex = message.replyTo?.remoteId?.let(visibleMessageIndices::get)
                                var bounds by remember { mutableStateOf(Rect.Zero) }
                                Column(Modifier.animateItem(fadeInSpec = null)) {
                                    if (startsDay) DaySeparator(dayLabel(context, day))
                                    val notice = message.content as? MessageContent.Notice
                                    if (notice != null) {
                                        NoticeRow(notice.text)
                                    } else {
                                        val onReply = if (canReply) ({ startReply(message) }) else null
                                        MessageEntrance(message.id, message.id in arrivals, outgoing = sender == null) {
                                            SwipeReply(onReply) {
                                                MessageBubble(
                                                    modifier = Modifier.onGloballyPositioned { bounds = it.boundsInRoot() },
                                                    message = message,
                                                    senderName = sender?.takeIf { isGroup && !joinsAbove }?.let { names[it] ?: it },
                                                    joinedAbove = joinsAbove,
                                                    joinedBelow = joinsBelow,
                                                    showState = sender == null && (index == 0 || message.state is DeliveryState.Failed),
                                                    onRetry = { viewModel.retry(message) },
                                                    onLongClick = {
                                                        actionsFor = message to bounds
                                                        actionsVisible = true
                                                    },
                                                    onReply = onReply,
                                                    onJumpToQuote = quotedIndex?.let { target ->
                                                        { scope.launch { listState.scrollToItem(target) } }
                                                    },
                                                    onOpenMedia = { viewing = it },
                                                    onOpenEphemeral = { opened ->
                                                        viewModel.openEphemeral(opened) { media ->
                                                            if (media != null) viewingEphemeral = media
                                                            else viewModel.fail(resources.getString(R.string.conversation_ephemeral_unavailable))
                                                        }
                                                    },
                                                    onOpenShare = onOpenShare.takeIf { viewModel.service == ServiceKind.INSTAGRAM },
                                                    nameOf = { id -> id?.let { names[it] ?: it } ?: resources.getString(R.string.conversation_you) },
                                                    onReact = { emoji -> viewModel.react(message, emoji) },
                                                    onVote = { options -> viewModel.vote(message, options) },
                                                    onEndPoll = { viewModel.endPoll(message) },
                                                    onCall = startCall.takeIf { conversation?.kind == ConversationKind.DIRECT },
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        AnimatedVisibility(
                            visible = awayFromLatest,
                            enter = scaleIn(MaterialTheme.motionScheme.fastSpatialSpec(), initialScale = 0.4f) + fadeIn(MaterialTheme.motionScheme.fastEffectsSpec()),
                            exit = scaleOut(MaterialTheme.motionScheme.fastSpatialSpec(), targetScale = 0.4f) + fadeOut(MaterialTheme.motionScheme.fastEffectsSpec()),
                            modifier = Modifier.align(Alignment.BottomEnd).padding(end = 14.dp, bottom = 12.dp),
                        ) {
                            FilledTonalIconButton(
                                onClick = { scope.launch { listState.animateScrollToItem(0) } },
                                shapes = IconButtonDefaults.shapes(),
                                modifier = Modifier.size(48.dp),
                            ) {
                                Icon(Icons.Rounded.KeyboardArrowDown, stringResource(R.string.conversation_latest))
                            }
                        }
                    }
                }
            }
        }

        actionsFor?.let { (message, anchor) ->
            val close = { actionsVisible = false }
            val onService = message.remoteId != null && viewModel.service.sendsThroughCore
            val mine = message.senderRemoteId == null
            val body = message.content
            val text = (body as? MessageContent.Text)?.text ?: (body as? MessageContent.Media)?.caption
            val clipboard = LocalClipboard.current
            val actions = buildList {
                if (onService && viewModel.capabilities.replies && conversation?.request != true && !recording && voicePreview == null) {
                    add(MessageAction(Icons.AutoMirrored.Rounded.Reply, stringResource(R.string.conversation_reply)) {
                        close()
                        startReply(message)
                    })
                }
                if (!text.isNullOrBlank()) {
                    add(MessageAction(Icons.Rounded.ContentCopy, stringResource(R.string.conversation_copy)) {
                        scope.launch { clipboard.setClipEntry(ClipEntry(ClipData.newPlainText("message", text))) }
                        Toast.makeText(context, R.string.conversation_copied, Toast.LENGTH_SHORT).show()
                        close()
                    })
                }
                if (onService && mine && viewModel.capabilities.edit && body is MessageContent.Text && !recording) {
                    add(MessageAction(Icons.Rounded.Edit, stringResource(R.string.conversation_edit)) {
                        if (editing == null) draftBeforeEdit = draft.text.toString()
                        viewModel.replyingTo.value = null
                        viewModel.editing.value = message
                        draft.setTextAndPlaceCursorAtEnd(body.text)
                        close()
                        composerFocusRequest++
                    })
                }
                if (message.state is DeliveryState.Failed) {
                    add(MessageAction(Icons.Rounded.Refresh, stringResource(R.string.conversation_retry)) { viewModel.retry(message); close() })
                }
                if (onService && mine && viewModel.capabilities.unsend) {
                    add(MessageAction(Icons.AutoMirrored.Rounded.Undo, stringResource(R.string.conversation_unsend), destructive = true) { unsendFor = message; close() })
                }
                add(MessageAction(Icons.Rounded.Delete, stringResource(R.string.conversation_delete_local), destructive = true) {
                    viewModel.deleteLocally(message)
                    close()
                })
            }
            key(message.id) {
                MessageActionsOverlay(
                    anchor = anchor,
                    alignEnd = mine,
                    currentReaction = message.reactions.firstOrNull { it.senderRemoteId == null }?.emoji,
                    onReact = if (onService && viewModel.capabilities.reactions) { emoji -> viewModel.react(message, emoji); close() } else null,
                    actions = actions,
                    visible = actionsVisible,
                    onDismiss = close,
                    onDismissed = { if (!actionsVisible) actionsFor = null },
                )
            }
        }
    }
    if (
        galleryOpen && Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE &&
        SdkExtensions.getExtensionVersion(Build.VERSION_CODES.UPSIDE_DOWN_CAKE) >= 15
    ) {
        GalleryPanel(
            onSend = ::sendPicked,
            onClose = { galleryOpen = false },
            onFallback = launchSystemPicker,
        )
    }
    if (pollOpen) {
        PollComposerSheet(
            onDismiss = { pollOpen = false },
            onSend = { question, options, multiple ->
                pollOpen = false
                viewModel.sendPoll(question, options, multiple)
                if (awayFromLatest) scope.launch { listState.scrollToItem(0) }
            },
        )
    }
    if (stickersOpen) {
        val packs by viewModel.stickerPacks.collectAsStateWithLifecycle()
        val failed by viewModel.stickersFailed.collectAsStateWithLifecycle()
        StickerTray(
            packs = packs,
            failed = failed,
            onRetry = viewModel::loadStickers,
            onSend = { sticker ->
                viewModel.sendSticker(sticker)
                if (awayFromLatest) scope.launch { listState.scrollToItem(0) }
            },
            onDismiss = { stickersOpen = false },
        )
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
    viewing?.let { attachment -> MediaViewer(attachment, onDismiss = { viewing = null }) }
    viewingEphemeral?.let { attachment -> MediaViewer(attachment, onDismiss = { viewingEphemeral = null }, secure = true) }
}

/** Two consecutive messages from the same sender, close in time, are drawn as one block. */
private fun sameRun(first: MessageRecord, second: MessageRecord) =
    first.content !is MessageContent.Notice && second.content !is MessageContent.Notice &&
        first.senderRemoteId == second.senderRemoteId && second.sentAtMs - first.sentAtMs in 0 until 3 * 60 * 1000

@Composable
private fun DaySeparator(label: String) {
    Box(Modifier.fillMaxWidth().padding(top = 16.dp, bottom = 8.dp), contentAlignment = Alignment.Center) {
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        ) {
            Text(label, style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(horizontal = 13.dp, vertical = 5.dp))
        }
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
    onReply: (() -> Unit)?,
    onJumpToQuote: (() -> Unit)?,
    onOpenMedia: (AttachmentRecord) -> Unit,
    onOpenEphemeral: (MessageRecord) -> Unit,
    onOpenShare: ((InstagramShareLink) -> Unit)?,
    nameOf: (String?) -> String,
    onReact: (String) -> Unit,
    onVote: (List<Int>) -> Unit = {},
    onEndPoll: () -> Unit = {},
    onCall: ((Boolean) -> Unit)? = null,
) {
    val mine = message.senderRemoteId == null
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val large = 24.dp
    val small = 7.dp
    val tail = 11.dp
    val shape = if (mine) {
        RoundedCornerShape(topStart = large, topEnd = if (joinedAbove) small else large, bottomEnd = if (joinedBelow) small else tail, bottomStart = large)
    } else {
        RoundedCornerShape(topStart = if (joinedAbove) small else large, topEnd = large, bottomEnd = large, bottomStart = if (joinedBelow) small else tail)
    }
    val failed = message.state is DeliveryState.Failed
    val container = when {
        failed -> colors.errorContainer
        mine -> colors.primaryContainer
        else -> colors.surfaceContainerHighest
    }
    val content = when {
        failed -> colors.onErrorContainer
        mine -> colors.onPrimaryContainer
        else -> colors.onSurface
    }
    Column(
        horizontalAlignment = if (mine) Alignment.End else Alignment.Start,
        modifier = Modifier.fillMaxWidth().padding(top = if (joinedAbove) 2.dp else 10.dp),
    ) {
        if (senderName != null) {
            Text(senderName, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 12.dp, bottom = 2.dp))
        }
        // The message itself, without the sender's name or reactions: what a long press lifts.
        val replyLabel = stringResource(R.string.conversation_reply)
        val actionsLabel = stringResource(R.string.conversation_message_actions)
        Column(
            horizontalAlignment = if (mine) Alignment.End else Alignment.Start,
            modifier = if (onReply == null) modifier else modifier.semantics {
                customActions = listOf(CustomAccessibilityAction(replyLabel) { onReply(); true })
            },
        ) {
            message.replyTo?.let { reply -> ReplyQuote(reply, nameOf, onJumpToQuote) }
            val body = message.content
            val alone = (body as? MessageContent.Media)?.attachments?.filter { it.standsAlone }.orEmpty()
            alone.forEachIndexed { index, attachment ->
                StandaloneMedia(
                    attachment = attachment,
                    shape = shape,
                    // A failed one is sent again, as its "tap to retry" says; stickers do not open.
                    onOpen = when {
                        failed -> onRetry
                        attachment.kind == ContentKind.STICKER -> ({})
                        else -> ({ onOpenMedia(attachment) })
                    },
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
                        .padding(start = if (mine) 46.dp else 0.dp, end = if (mine) 0.dp else 46.dp)
                        .widthIn(max = 460.dp)
                        .clip(shape)
                        // A tap does nothing on a sent message (only a failed one retries): the
                        // actions and reactions open on a long press.
                        .combinedClickable(
                            onClick = { if (failed) onRetry() },
                            onLongClick = onLongClick,
                            onClickLabel = if (failed) stringResource(R.string.conversation_retry) else null,
                            onLongClickLabel = actionsLabel,
                        ),
                ) {
                    Column(Modifier.padding(horizontal = 14.dp, vertical = 9.dp)) {
                        when (body) {
                            is MessageContent.Text -> SharedMessageText(body.text, onOpenShare, onLongClick)
                            is MessageContent.Media -> {
                                inBubble.forEach { attachment ->
                                    when (attachment.kind) {
                                        ContentKind.VOICE, ContentKind.AUDIO -> VoiceAttachment(
                                            attachment,
                                            container,
                                            messageId = message.id,
                                            position = body.attachments.indexOf(attachment),
                                        )
                                        ContentKind.LINK -> {
                                            val share = remember(attachment.remoteRef, onOpenShare != null) {
                                                if (onOpenShare != null) attachment.remoteRef?.let(::instagramShareLink) else null
                                            }
                                            if (share != null && onOpenShare != null) {
                                                InstagramShareCard(share, attachment, { onOpenShare(share) }, onLongClick)
                                            } else {
                                                LinkAttachment(attachment, onLongClick)
                                            }
                                        }
                                        else -> FileAttachment(attachment)
                                    }
                                }
                                caption?.let {
                                    val attachedLinks = inBubble.mapNotNull { item -> item.remoteRef }
                                    Box(Modifier.padding(top = if (inBubble.isEmpty()) 0.dp else 6.dp)) {
                                        SharedMessageText(it, onOpenShare, onLongClick, attachedLinks)
                                    }
                                }
                            }
                            is MessageContent.Ephemeral -> EphemeralAttachment(body, mine) { onOpenEphemeral(message) }
                            is MessageContent.Notice -> Text(body.text, style = MaterialTheme.typography.bodyMedium)
                            is MessageContent.Poll -> PollBubble(body, mine, onVote, onEndPoll)
                            is MessageContent.Call -> CallBubble(body, mine, onCall?.let { call -> { call(body.video) } })
                            is MessageContent.Payment -> PaymentBubble(body, mine)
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
            if (!joinedBelow || showState) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                modifier = Modifier.padding(start = 8.dp, end = 8.dp, top = 3.dp),
            ) {
                val time = timeOfDay(context, message.sentAtMs)
                Text(
                    text = if (failed) stringResource(R.string.conversation_state_failed) + " · " + time else time,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (failed) colors.error else colors.onSurfaceVariant,
                )
                if (showState && !failed) {
                    val icon = when (message.state) {
                        DeliveryState.Read, DeliveryState.Delivered -> Icons.Rounded.DoneAll
                        DeliveryState.Queued, DeliveryState.Sending -> Icons.Rounded.Schedule
                        DeliveryState.Uncertain -> Icons.Rounded.SyncProblem
                        else -> Icons.Rounded.Check
                    }
                    Icon(
                        icon,
                        contentDescription = stateLabel(message.state),
                        tint = if (message.state == DeliveryState.Read) colors.primary else colors.onSurfaceVariant,
                        modifier = Modifier.size(15.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun SharedMessageText(
    text: String,
    onOpenShare: ((InstagramShareLink) -> Unit)?,
    onLongClick: () -> Unit,
    attachedLinks: List<String> = emptyList(),
) {
    val links = remember(text, onOpenShare != null) {
        if (onOpenShare != null) instagramSharesInText(text).distinctBy { it.url } else emptyList()
    }
    if (links.singleOrNull()?.url != text.trim()) {
        Text(text, style = BubbleTextStyle)
    }
    if (onOpenShare != null) {
        for (link in links.filterNot { it.url in attachedLinks }) {
            InstagramShareCard(link, null, { onOpenShare(link) }, onLongClick)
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
