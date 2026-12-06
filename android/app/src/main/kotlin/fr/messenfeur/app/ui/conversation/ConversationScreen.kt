package fr.messenfeur.app.ui.conversation

import androidx.compose.ui.draw.shadow
import fr.messenfeur.app.ui.common.ConfirmButton
import androidx.compose.runtime.mutableStateListOf
import fr.messenfeur.app.ui.common.text
import fr.messenfeur.app.ui.common.service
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
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.foundation.background
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import fr.messenfeur.app.ui.appearance.ChatWallpaper
import fr.messenfeur.app.ui.appearance.LocalGradientFrame
import fr.messenfeur.app.ui.appearance.LocalOutgoingColors
import fr.messenfeur.app.ui.appearance.LocalOnWallpaper
import fr.messenfeur.app.ui.appearance.bubbleFill
import fr.messenfeur.app.ui.appearance.color
import fr.messenfeur.app.ui.appearance.current
import fr.messenfeur.app.ui.appearance.gradientFrame
import fr.messenfeur.app.ui.appearance.rememberGradientFrame
import fr.messenfeur.app.ui.appearance.withBubbles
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
import androidx.compose.material.icons.rounded.Download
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
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import fr.messenfeur.app.ui.appearance.isDarkInterface
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.draw.drawWithContent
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
    /** Opens the conversation's appearance. */
    onAppearance: () -> Unit = {},
    /** Starts a Signal call with the other person of a direct conversation. */
    onCall: ((video: Boolean) -> Unit)? = null,
) {
    val appearance by app.messenfeur.appearance(reference).collectAsStateWithLifecycle(initialValue = null)
    val look = appearance?.current()
    LaunchedEffect(reference) {
        // The shared theme of an Instagram conversation is read when it is opened, at most
        // every few hours (the core decides).
        try {
            app.messenfeur.refreshSharedTheme(reference)
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: Exception) {
        }
    }
    val gradientFrame = rememberGradientFrame()
    MaterialTheme(colorScheme = MaterialTheme.colorScheme.withBubbles(look?.bubbles)) {
        CompositionLocalProvider(
            LocalGradientFrame provides gradientFrame,
            LocalOutgoingColors provides look?.bubbles?.outgoing?.map { it.color() },
            LocalOnWallpaper provides (look?.wallpaper != null),
        ) {
            ConversationContent(app, reference, initialDraft, onBack, onDetails, onOpenShare, onAppearance, onCall, look, gradientFrame, appearance?.dim == true)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ConversationContent(
    app: MessenfeurApp,
    reference: ConversationRef,
    initialDraft: String?,
    onBack: () -> Unit,
    onDetails: () -> Unit,
    onOpenShare: (InstagramShareLink) -> Unit,
    onAppearance: () -> Unit,
    onCall: ((video: Boolean) -> Unit)?,
    look: fr.messenfeur.core.ffi.LookRecord?,
    gradientFrame: androidx.compose.runtime.MutableState<androidx.compose.ui.geometry.Rect>,
    dimWallpaper: Boolean,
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
    var actionsFor by remember { mutableStateOf<Pair<MessageRecord, List<LitPart>>?>(null) }
    var actionsVisible by remember { mutableStateOf(false) }
    var viewing by remember { mutableStateOf<AttachmentRecord?>(null) }
    // Ephemeral media shown once: kept only while on screen.
    var viewingEphemeral by remember { mutableStateOf<AttachmentRecord?>(null) }
    var unsendFor by remember { mutableStateOf<MessageRecord?>(null) }
    // Group admins may delete others' messages for everyone on WhatsApp and Telegram.
    var deletesOthers by remember(reference) { mutableStateOf(false) }
    LaunchedEffect(reference) {
        if (reference.service == ServiceKind.WHATS_APP || reference.service == ServiceKind.TELEGRAM) {
            val summary = app.messenfeur.conversationSnapshot(reference)
            if (summary?.kind == ConversationKind.GROUP) {
                deletesOthers = runCatching { app.messenfeur.groupDetails(reference).canDeleteOthers }.getOrDefault(false)
            }
        }
    }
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
        if (recordingMode != null || voicePreview != null) discardVoice()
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
    // Photos and videos picked from the gallery wait in the composer until the send button.
    // They are read at once: the picker's access to them may end with its session.
    val attachments = remember { mutableStateListOf<DraftAttachment>() }
    // A waiting photo or video opened full screen.
    var previewing by remember { mutableStateOf<DraftAttachment?>(null) }
    fun attach(uris: List<Uri>) {
        scope.launch {
            for (uri in uris) {
                if (attachments.size >= MAX_DRAFT_ATTACHMENTS || attachments.any { it.uri == uri }) continue
                runCatching { OutgoingMediaReader.read(context, uri) }
                    .onSuccess { attachments += DraftAttachment(uri, it) }
                    .onFailure { error ->
                        val reason = if ((error as? MediaRejected)?.tooLarge == true) R.string.conversation_media_too_large else R.string.conversation_media_unreadable
                        viewModel.fail(resources.getString(reason))
                    }
            }
        }
    }
    // A photo taken with the camera app: written to a private file while it waits in the
    // composer, deleted once sent or removed; only the core keeps the message.
    var cameraFile by rememberSaveable { mutableStateOf<String?>(null) }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { taken ->
        val file = cameraFile?.let(::File) ?: return@rememberLauncherForActivityResult
        cameraFile = null
        // Like a photo from the gallery, it waits in the composer until the send button.
        if (taken && file.length() > 0) attach(listOf(CameraCapture.uriFor(context, file))) else file.delete()
    }
    fun openCamera() {
        val file = CameraCapture.newFile(context, keep = attachments.map { it.uri })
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
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(MAX_DRAFT_ATTACHMENTS)) { uris -> attach(uris) }
    var galleryOpen by remember { mutableStateOf(false) }
    var pollOpen by remember { mutableStateOf(false) }
    var stickersOpen by remember { mutableStateOf(false) }
    val launchSystemPicker = {
        picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo))
    }
    // These read the recording state when called, not when the screen was composed: the hold
    // button may still hold an earlier instance of them.
    fun startRecording(): Boolean {
        if (recordingMode != null) return false
        val opus = reference.service == ServiceKind.TELEGRAM || reference.service == ServiceKind.WHATS_APP
        return runCatching { recorder.start(opus) }.fold(
            onSuccess = {
                recordingMode = VoiceRecording.Holding
                true
            },
            onFailure = { viewModel.fail(resources.getString(R.string.conversation_voice_error)); false },
        )
    }
    fun stopRecording() {
        if (recordingMode == null) return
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

    val wallpaper = look?.wallpaper
    // Every conversation has floating bars: controls on their own surfaces, messages scrolling
    // under them, over the wallpaper when there is one.
    val floating = true
    Box(Modifier.fillMaxSize().gradientFrame(gradientFrame)) {
        if (wallpaper != null) ChatWallpaper(wallpaper, app.messenfeur, Modifier.fillMaxSize(), dim = dimWallpaper)
        Scaffold(
            containerColor = if (wallpaper != null) Color.Transparent else MaterialTheme.colorScheme.surface,
            topBar = {
                // The bar has no band: its controls float on their own translucent surfaces,
                // as Instagram's themed conversations do.
                val chrome = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = if (floating) 0.9f else 1f)
                // Floating controls cast a shadow to stand apart from the wallpaper.
                val lift = if (floating) 14.dp else 0.dp
                TopAppBar(
                    navigationIcon = { BackButton(onBack, container = chrome, elevation = lift) },
                    title = {
                        if (conversation != null) {
                            val details = stringResource(R.string.conversation_details)
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = (if (floating) Modifier.shadow(lift, CircleShape, clip = false, ambientColor = Color.Black, spotColor = Color.Black) else Modifier.fillMaxWidth())
                                    .clip(if (floating) CircleShape else MaterialTheme.shapes.large)
                                    .then(if (floating) Modifier.background(chrome) else Modifier)
                                    .clickable(onClickLabel = details, role = Role.Button, onClick = onDetails)
                                    .heightIn(min = 48.dp)
                                    .padding(start = if (floating) 4.dp else 0.dp, end = if (floating) 16.dp else 8.dp),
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
                            Surface(shape = CircleShape, color = chrome, modifier = Modifier.shadow(lift, CircleShape, clip = false, ambientColor = Color.Black, spotColor = Color.Black)) {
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
                                fr.messenfeur.app.ui.common.CircleIconButton(
                                    onClick = { conversationMenu = true },
                                    container = chrome,
                                    modifier = Modifier.shadow(lift, CircleShape, clip = false, ambientColor = Color.Black, spotColor = Color.Black),
                                ) {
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
                                        add(MessageAction(Icons.Rounded.Palette, stringResource(R.string.appearance_title)) { onAppearance() })
                                    },
                                )
                            }
                        }
                    },
                    colors = if (floating) {
                        TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent, scrolledContainerColor = Color.Transparent)
                    } else {
                        TopAppBarDefaults.topAppBarColors(
                            containerColor = MaterialTheme.colorScheme.surface,
                            scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                        )
                    },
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
                    hint = stringResource(R.string.conversation_message_hint),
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
                    // SMS sends pictures and videos as MMS through the SMS transport.
                    canAttach = viewModel.capabilities.media && (viewModel.service.sendsThroughCore || viewModel.service == ServiceKind.SMS),
                    canRecord = viewModel.capabilities.voiceMessages && viewModel.service.sendsThroughCore,
                    recordingMode = recordingMode,
                    recordingLevel = recordingLevel,
                    voicePreview = voicePreview,
                    attachments = attachments,
                    onRemoveAttachment = {
                        attachments.remove(it)
                        CameraCapture.clean(context, attachments.map { pending -> pending.uri })
                    },
                    onOpenAttachment = { previewing = it },
                    recordingElapsedMs = { recorder.elapsedMs },
                    onCamera = ::takePhoto,
                    onGallery = {
                        if (embeddedPickerAvailable) galleryOpen = true
                        else launchSystemPicker()
                    },
                    onStickers = if (viewModel.service in StickerServices && viewModel.capabilities.media) {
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
                    overWallpaper = floating,
                    onSend = {
                        if (editing == null && attachments.isNotEmpty()) {
                            viewModel.sendDraft(attachments.map { it.media }, draft.text.toString())
                            attachments.clear()
                            CameraCapture.clean(context, emptyList())
                        } else {
                            viewModel.send(draft.text.toString())
                        }
                        draft.setTextAndPlaceCursorAtEnd(if (editing != null) draftBeforeEdit.orEmpty() else "")
                        draftBeforeEdit = null
                        if (awayFromLatest) scope.launch { listState.scrollToItem(0) }
                    },
                )
            },
        ) { padding ->
            // Over a wallpaper, messages scroll under the bars.
            val behindBars = floating
            // Smoke at the top, under the status bar and the floating bar, and at the bottom, under
            // the composer: messages fade as they pass under them.
            val smoke = if (isDarkInterface()) Color(0xFF101014) else MaterialTheme.colorScheme.surface
            val smokeStops = arrayOf(0f to smoke.copy(alpha = 0.92f), 0.45f to smoke.copy(alpha = 0.6f), 1f to smoke.copy(alpha = 0f))
            val topSmoke = padding.calculateTopPadding() + 36.dp
            val bottomSmoke = padding.calculateBottomPadding() + 24.dp
            val smokeModifier = Modifier.drawWithContent {
                drawContent()
                val top = topSmoke.toPx()
                drawRect(Brush.verticalGradient(*smokeStops, startY = 0f, endY = top), size = androidx.compose.ui.geometry.Size(size.width, top))
                val bottom = bottomSmoke.toPx()
                drawRect(
                    Brush.verticalGradient(*smokeStops.map { (stop, colour) -> 1f - stop to colour }.reversed().toTypedArray(), startY = size.height - bottom, endY = size.height),
                    topLeft = androidx.compose.ui.geometry.Offset(0f, size.height - bottom),
                    size = androidx.compose.ui.geometry.Size(size.width, bottom),
                )
            }
            Box(if (behindBars) Modifier.fillMaxSize().consumeWindowInsets(padding).then(smokeModifier) else Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding)) {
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
                            contentPadding = if (behindBars) {
                                PaddingValues(start = 14.dp, end = 14.dp, top = padding.calculateTopPadding() + 12.dp, bottom = padding.calculateBottomPadding() + 12.dp)
                            } else {
                                PaddingValues(horizontal = 14.dp, vertical = 12.dp)
                            },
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
                                Column(Modifier.animateItem(fadeInSpec = null)) {
                                    if (startsDay) DaySeparator(dayLabel(context, day))
                                    val notice = when (val content = message.content) {
                                        is MessageContent.Notice -> if (reference.service == ServiceKind.INSTAGRAM) withoutInstagramAction(content.text) else content.text
                                        is MessageContent.Event -> content.text(context, sender == null, sender?.let { names[it] }, reference.service)
                                        else -> null
                                    }
                                    if (notice != null) {
                                        NoticeRow(notice)
                                    } else {
                                        val onReply = if (canReply) ({ startReply(message) }) else null
                                        MessageEntrance(message.id, message.id in arrivals, outgoing = sender == null) {
                                            SwipeReply(onReply) {
                                                MessageBubble(
                                                    message = message,
                                                    senderName = sender?.takeIf { isGroup && !joinsAbove }?.let { names[it] ?: it },
                                                    joinedAbove = joinsAbove,
                                                    joinedBelow = joinsBelow,
                                                    showState = sender == null && (index == 0 || message.state is DeliveryState.Failed),
                                                    onRetry = { viewModel.retry(message) },
                                                    onLongClick = { parts ->
                                                        actionsFor = message to parts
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
                            modifier = Modifier.align(Alignment.BottomEnd)
                                .padding(end = 14.dp, bottom = 12.dp + if (behindBars) padding.calculateBottomPadding() else 0.dp),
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

        actionsFor?.let { (message, parts) ->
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
                val savable = (body as? MessageContent.Media)?.attachments.orEmpty().filter(fr.messenfeur.app.media.SavedMedia::canSave)
                if (savable.isNotEmpty()) {
                    add(MessageAction(Icons.Rounded.Download, stringResource(R.string.conversation_save)) {
                        close()
                        scope.launch { saveAttachments(context, savable) }
                    })
                }
                if (message.state is DeliveryState.Failed) {
                    add(MessageAction(Icons.Rounded.Refresh, stringResource(R.string.conversation_retry)) { viewModel.retry(message); close() })
                }
                if (onService && mine && viewModel.capabilities.unsend) {
                    add(MessageAction(Icons.AutoMirrored.Rounded.Undo, stringResource(R.string.conversation_unsend), destructive = true) { unsendFor = message; close() })
                } else if (onService && !mine && deletesOthers && message.remoteId != null) {
                    add(MessageAction(Icons.Rounded.Delete, stringResource(R.string.conversation_delete_for_everyone_admin), destructive = true) { unsendFor = message; close() })
                }
                add(MessageAction(Icons.Rounded.Delete, stringResource(R.string.conversation_delete_local), destructive = true) {
                    viewModel.deleteLocally(message)
                    close()
                })
            }
            key(message.id) {
                MessageActionsOverlay(
                    anchor = parts.map { it.bounds }.reduceOrNull { all, part -> Rect(minOf(all.left, part.left), minOf(all.top, part.top), maxOf(all.right, part.right), maxOf(all.bottom, part.bottom)) } ?: Rect.Zero,
                    parts = parts,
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
            onSend = ::attach,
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
            confirmButton = { ConfirmButton(destructive = true, onClick = { viewModel.unsend(message); unsendFor = null }) { Text(stringResource(R.string.conversation_unsend)) } },
            dismissButton = { TextButton(onClick = { unsendFor = null }) { Text(stringResource(R.string.conversation_cancel)) } },
        )
    }
    viewing?.let { attachment -> MediaViewer(attachment, onDismiss = { viewing = null }) }
    previewing?.let { pending ->
        val record = remember(pending) {
            AttachmentRecord(
                kind = pending.media.kind,
                mimeType = pending.media.mimeType,
                fileName = pending.media.fileName,
                sizeBytes = pending.media.data.size.toULong(),
                width = pending.media.width,
                height = pending.media.height,
                durationMs = pending.media.durationMs,
                localUri = pending.uri.toString(),
                remoteRef = null,
                previewRef = null,
                waveform = null,
            )
        }
        MediaViewer(record, onDismiss = { previewing = null }, saveable = false)
    }
    viewingEphemeral?.let { attachment -> MediaViewer(attachment, onDismiss = { viewingEphemeral = null }, secure = true) }
}

/** Services whose stickers Messenfeur can send. */
private val StickerServices = setOf(ServiceKind.INSTAGRAM, ServiceKind.TELEGRAM, ServiceKind.WHATS_APP)

/** Two consecutive messages from the same sender, close in time, are drawn as one block. */
private fun sameRun(first: MessageRecord, second: MessageRecord) =
    first.content !is MessageContent.Notice && second.content !is MessageContent.Notice &&
        first.content !is MessageContent.Event && second.content !is MessageContent.Event &&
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
    message: MessageRecord,
    senderName: String?,
    joinedAbove: Boolean,
    joinedBelow: Boolean,
    showState: Boolean,
    onRetry: () -> Unit,
    /** Opens the actions, with where the message's visible parts are (quote, media, bubble). */
    onLongClick: (List<LitPart>) -> Unit,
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
    // Where each visible part is, so a long press lights exactly the message and nothing around it.
    val parts = remember { mutableStateMapOf<Int, LitPart>() }
    val onLongClick = { onLongClick(parts.values.filter { !it.bounds.isEmpty }) }
    fun Modifier.part(index: Int, partShape: androidx.compose.ui.graphics.Shape = shape) = onGloballyPositioned { parts[index] = LitPart(it.boundsInRoot(), partShape) }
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
            modifier = Modifier.padding(start = if (mine) 46.dp else 0.dp, end = if (mine) 0.dp else 46.dp).then(
                if (onReply == null) Modifier else Modifier.semantics {
                customActions = listOf(CustomAccessibilityAction(replyLabel) { onReply(); true })
            },
            ),
        ) {
            if (message.replyTo == null) parts.remove(0)
            val quoteShape = MaterialTheme.shapes.medium
            message.replyTo?.let { reply -> ReplyQuote(reply, nameOf, onJumpToQuote, Modifier.part(0, quoteShape)) }
            val body = message.content
            val alone = (body as? MessageContent.Media)?.attachments?.filter { it.standsAlone }.orEmpty()
            alone.forEachIndexed { index, attachment ->
                Box(Modifier.part(2 + index)) {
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
                    uploading = mine && (message.state == DeliveryState.Queued || message.state == DeliveryState.Sending),
                )
                }
                if (index < alone.lastIndex) Spacer(Modifier.height(2.dp))
            }
            val inBubble = (body as? MessageContent.Media)?.attachments?.filterNot { it.standsAlone }.orEmpty()
            val caption = (body as? MessageContent.Media)?.caption?.takeIf(String::isNotBlank)
            if (body !is MessageContent.Media || inBubble.isNotEmpty() || caption != null) {
                if (alone.isNotEmpty()) Spacer(Modifier.height(2.dp))
                val gradient = LocalOutgoingColors.current?.takeIf { mine && !failed && it.size > 1 }
                Surface(
                    color = if (gradient != null) Color.Transparent else container,
                    contentColor = content,
                    shape = shape,
                    modifier = Modifier
                        .widthIn(max = 460.dp)
                        .part(1)
                        .then(if (gradient != null) Modifier.bubbleFill(gradient, shape) else Modifier)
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
                            is MessageContent.Event -> Text(
                                body.text(LocalContext.current, mine, null, null),
                                style = MaterialTheme.typography.bodyMedium,
                            )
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
            val onWallpaper = LocalOnWallpaper.current
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                modifier = Modifier.padding(start = 8.dp, end = 8.dp, top = 3.dp)
                    .then(
                        if (onWallpaper) {
                            Modifier.background(colors.surface.copy(alpha = 0.72f), CircleShape).padding(horizontal = 7.dp, vertical = 1.dp)
                        } else Modifier,
                    ),
            ) {
                val time = timeOfDay(context, message.sentAtMs)
                // Why it failed, as the service or the radio said it, above the retry hint.
                val reason = (message.state as? DeliveryState.Failed)?.reason?.trim().orEmpty()
                Column(horizontalAlignment = Alignment.End) {
                    if (reason.isNotEmpty()) {
                        Text(
                            reason,
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.error,
                            maxLines = 2,
                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                            textAlign = androidx.compose.ui.text.style.TextAlign.End,
                        )
                    }
                    Text(
                        text = if (failed) stringResource(R.string.conversation_state_failed) + " · " + time else time,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (failed) colors.error else colors.onSurfaceVariant,
                    )
                }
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

/**
 * Instagram ends some notices with an in-app action ("Customize chat" after a theme change);
 * Messenfeur leaves it out (the Go library drops it from new notices; this covers stored ones).
 */
private fun withoutInstagramAction(text: String): String =
    InstagramActions.fold(text.trimEnd()) { shown, action -> shown.removeSuffix(action).trimEnd() }

private val InstagramActions = listOf("Customize chat", "Personnaliser la discussion", "Personnaliser le chat")
