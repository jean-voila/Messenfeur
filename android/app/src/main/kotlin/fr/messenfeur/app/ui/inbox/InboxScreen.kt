package fr.messenfeur.app.ui.inbox

import androidx.compose.ui.graphics.luminance
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.AssistChip
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Inbox
import androidx.compose.material.icons.rounded.Workspaces
import androidx.compose.material.icons.rounded.Notifications
import fr.messenfeur.app.ui.common.label
import fr.messenfeur.app.ui.common.avatarIcon
import fr.messenfeur.app.ui.common.shownTitle
import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.material.icons.rounded.MarkEmailRead
import fr.messenfeur.app.ui.conversation.MessageActionsOverlay
import fr.messenfeur.app.ui.conversation.MessageAction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Forum
import androidx.compose.material.icons.rounded.MarkEmailUnread
import androidx.compose.material.icons.rounded.NotificationsOff
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Badge
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.material.icons.rounded.Archive
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Unarchive
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.ListItem
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import fr.messenfeur.app.BuildConfig
import fr.messenfeur.app.MessenfeurApp
import fr.messenfeur.app.R
import fr.messenfeur.app.ui.common.EmptyState
import fr.messenfeur.app.ui.common.ScreenHeader
import fr.messenfeur.app.ui.common.SectionLabel
import fr.messenfeur.app.ui.common.TonalSearchField
import fr.messenfeur.app.ui.common.avatarUrl
import fr.messenfeur.app.ui.common.groupedItemShape
import fr.messenfeur.app.ui.common.labelRes
import fr.messenfeur.app.ui.common.previewLine
import fr.messenfeur.core.ffi.ContentKind
import fr.messenfeur.app.ui.common.eventPreview
import fr.messenfeur.app.ui.common.shortTimestamp
import fr.messenfeur.app.ui.common.style
import fr.messenfeur.core.ffi.AccountStatus
import fr.messenfeur.core.ffi.ConversationKind
import fr.messenfeur.core.ffi.ConversationRef
import fr.messenfeur.core.ffi.ConversationSummaryRecord
import fr.messenfeur.core.ffi.DeliveryState
import fr.messenfeur.core.ffi.ServiceKind
import fr.messenfeur.designsystem.ConversationAvatar
import fr.messenfeur.designsystem.ServiceBadge
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun InboxScreen(
    app: MessenfeurApp,
    onOpen: (ConversationRef) -> Unit,
    onNewConversation: (() -> Unit)? = null,
    onSettings: (() -> Unit)? = null,
    onInstagramLogin: (() -> Unit)? = null,
    onSignalLogin: () -> Unit = {},
    onRequests: (() -> Unit)? = null,
    onArchive: (() -> Unit)? = null,
    onBack: (() -> Unit)? = null,
    onSpaces: () -> Unit = {},
    archived: Boolean = false,
) {
    val viewModel = viewModel { InboxViewModel(app.messenfeur, archived, app.preferences) }
    var creatingSpace by remember { mutableStateOf(false) }
    var movingToSpace by remember { mutableStateOf<ConversationSummaryRecord?>(null) }
    val state by viewModel.state.collectAsStateWithLifecycle()
    val listState = rememberLazyListState()
    val loadingMore by viewModel.loadingMore.collectAsStateWithLifecycle()
    // The end of the list asks the services for the next page, and nothing else does.
    LaunchedEffect(listState, state.query, state.loading) {
        if (state.loading || state.query.isNotBlank()) return@LaunchedEffect
        snapshotFlow {
            val layout = listState.layoutInfo
            val last = layout.visibleItemsInfo.lastOrNull()?.index ?: -1
            (layout.totalItemsCount > 0 && last >= layout.totalItemsCount - 3) to layout.totalItemsCount
        }.distinctUntilChanged().collect { (atEnd, _) -> if (atEnd) viewModel.loadMore() }
    }
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    var actionsFor by remember { mutableStateOf<Pair<ConversationRef, androidx.compose.ui.geometry.Rect>?>(null) }
    var actionsVisible by remember { mutableStateOf(false) }
    // The long press itself vibrates (combinedClickable): no second vibration here.
    val showActions: (ConversationRef, androidx.compose.ui.geometry.Rect) -> Unit = { reference, bounds ->
        actionsFor = reference to bounds
        actionsVisible = true
    }
    val snackbar = remember { SnackbarHostState() }
    val resources = LocalResources.current
    val context = LocalContext.current
    val roleRequest = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { app.sms.start() }
    val notificationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    val hasAccount = state.accounts.any { it.status is AccountStatus.Active }
    LaunchedEffect(hasAccount) {
        if (!BuildConfig.DEMO && !archived && hasAccount && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }
    LaunchedEffect(viewModel, snackbar) {
        viewModel.failures.collect {
            snackbar.showSnackbar(resources.getString(R.string.inbox_action_failed))
        }
    }
    val (pinned, recent) = remember(state.conversations) { state.conversations.partition { it.pinned } }

    Scaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            Column(Modifier.background(MaterialTheme.colorScheme.surface)) {
                ScreenHeader(
                    title = stringResource(if (archived) R.string.inbox_archive else R.string.inbox_title),
                    onBack = onBack,
                    scrollBehavior = scrollBehavior,
                    actions = {
                        if (onArchive != null) {
                            fr.messenfeur.app.ui.common.CircleIconButton(onClick = onArchive, modifier = Modifier.padding(end = 4.dp)) {
                                Icon(Icons.Rounded.Archive, stringResource(R.string.inbox_archive))
                            }
                        }
                        if (onRequests != null && (state.services.contains(ServiceKind.INSTAGRAM) || state.requests > 0)) {
                            InvitationsButton(state.requests, onRequests)
                        }
                        if (onSettings != null) {
                            fr.messenfeur.app.ui.common.CircleIconButton(onClick = onSettings, modifier = Modifier.padding(end = 8.dp)) {
                                Icon(Icons.Rounded.Settings, stringResource(R.string.inbox_settings))
                            }
                        }
                    },
                )
                TonalSearchField(
                    query = state.query,
                    onQueryChange = viewModel::setQuery,
                    label = stringResource(R.string.inbox_search),
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                )
                if (!archived && (state.spaces.isNotEmpty() || state.services.size <= 1)) {
                    SpacesBar(
                        spaces = state.spaces,
                        selected = state.space,
                        onSelect = viewModel::setSpace,
                        onManage = onSpaces,
                        onNew = { creatingSpace = true },
                    )
                }
                if (state.services.size > 1) {
                    ServiceFilters(
                        state.services,
                        state.filter,
                        viewModel::setFilter,
                        onNewSpace = if (!archived && state.spaces.isEmpty()) ({ creatingSpace = true }) else null,
                    )
                }
            }
        },
        floatingActionButton = {
            if (onNewConversation != null) {
                // A light container with a dark pencil in the dark theme, as the send button.
                val dark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
                FloatingActionButton(
                    onClick = onNewConversation,
                    containerColor = if (dark) MaterialTheme.colorScheme.primaryFixedDim else MaterialTheme.colorScheme.primary,
                    contentColor = if (dark) MaterialTheme.colorScheme.onPrimaryFixed else MaterialTheme.colorScheme.onPrimary,
                ) { Icon(Icons.Rounded.Edit, stringResource(R.string.inbox_new)) }
            }
        },
    ) { padding ->
        if (state.loading) {
            Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) { LoadingIndicator() }
        } else {
            LazyColumn(
                state = listState,
                contentPadding = PaddingValues(top = 8.dp, bottom = if (archived) 16.dp else 80.dp, start = 16.dp, end = 16.dp),
                modifier = Modifier.fillMaxSize().padding(padding),
            ) {
                if (!archived && state.query.isBlank()) {
                    item(key = "history-banner") {
                        val history by app.signalHistory.collectAsStateWithLifecycle()
                        androidx.compose.animation.AnimatedVisibility(history != null) {
                            history?.let { HistoryBanner(it, onDismiss = { app.signalHistory.value = null }) }
                        }
                    }
                    item(key = "sms-banner") {
                        val dismissed by app.preferences.smsBannerDismissed.collectAsStateWithLifecycle()
                        val shown = !BuildConfig.DEMO && !dismissed && !app.sms.isDefaultSmsApp &&
                            app.sms.defaultAppRequest() != null && state.accounts.any { it.service == ServiceKind.SMS }
                        val motion = MaterialTheme.motionScheme
                        AnimatedVisibility(
                            visible = shown,
                            enter = fadeIn(motion.defaultEffectsSpec()) + expandVertically(motion.defaultSpatialSpec()),
                            exit = fadeOut(motion.fastEffectsSpec()) + shrinkVertically(motion.defaultSpatialSpec()),
                        ) {
                            SmsBanner(
                                onMakeDefault = { app.sms.defaultAppRequest()?.let(roleRequest::launch) },
                                onDismiss = app.preferences::dismissSmsBanner,
                            )
                        }
                    }
                }
                if (state.conversations.isEmpty()) {
                    item(key = "empty") {
                        when {
                            state.query.isNotBlank() -> EmptyState(Icons.Rounded.Search, stringResource(R.string.inbox_no_results, state.query))
                            archived -> EmptyState(Icons.Rounded.Archive, stringResource(R.string.inbox_archive_empty))
                            state.space != null -> EmptyState(Icons.Rounded.Workspaces, stringResource(R.string.spaces_inbox_empty))
                            onInstagramLogin != null && state.accounts.isEmpty() -> SetupPanel(
                                smsAvailable = app.sms.defaultAppRequest() != null,
                                isDefaultSms = app.sms.isDefaultSmsApp,
                                onMakeDefault = { app.sms.defaultAppRequest()?.let(roleRequest::launch) },
                                onInstagram = onInstagramLogin,
                                onSignal = onSignalLogin,
                            )
                            else -> EmptyState(Icons.Rounded.Forum, stringResource(R.string.inbox_empty_title))
                        }
                    }
                }
                if (pinned.isNotEmpty()) {
                    item(key = "pinned-label") { SectionLabel(stringResource(R.string.inbox_pinned)) }
                }
                conversationGroup(pinned, onOpen, showActions, actionsFor?.first)
                if (pinned.isNotEmpty() && recent.isNotEmpty()) {
                    item(key = "recent-label") { SectionLabel(stringResource(R.string.inbox_recent)) }
                }
                conversationGroup(recent, onOpen, showActions, actionsFor?.first)
                item(key = "loading-more") {
                    AnimatedVisibility(
                        visible = loadingMore,
                        enter = fadeIn() + expandVertically(),
                        exit = fadeOut() + shrinkVertically(),
                    ) {
                        Box(Modifier.fillMaxWidth().padding(vertical = 12.dp), contentAlignment = Alignment.Center) {
                            LoadingIndicator(Modifier.size(36.dp))
                        }
                    }
                }
            }
        }
    }

    // The pressed conversation lifts above a scrim, with its actions next to it, as a
    // message does with its reactions.
    val selected = actionsFor
    val selectedConversation = selected?.let { (reference, _) -> state.conversations.firstOrNull { it.reference == reference } }
    if (selected != null && selectedConversation != null) {
        val close = { actionsVisible = false }
        val actions = buildList {
            if (selectedConversation.unreadCount > 0u) {
                add(MessageAction(Icons.Rounded.MarkEmailRead, stringResource(R.string.inbox_mark_read)) {
                    viewModel.markRead(selectedConversation)
                    close()
                })
            }
            add(MessageAction(Icons.Rounded.PushPin, stringResource(if (selectedConversation.pinned) R.string.conversation_unpin else R.string.conversation_pin)) {
                viewModel.togglePinned(selectedConversation)
                close()
            })
            add(MessageAction(
                if (selectedConversation.muted) Icons.Rounded.Notifications else Icons.Rounded.NotificationsOff,
                stringResource(if (selectedConversation.muted) R.string.conversation_unmute else R.string.conversation_mute),
            ) {
                viewModel.toggleMuted(selectedConversation)
                close()
            })
            add(MessageAction(Icons.Rounded.Workspaces, stringResource(R.string.spaces_move)) {
                movingToSpace = selectedConversation
                close()
            })
            add(MessageAction(
                if (archived) Icons.Rounded.Unarchive else Icons.Rounded.Archive,
                stringResource(if (archived) R.string.conversation_unarchive else R.string.conversation_archive),
            ) {
                viewModel.setArchived(selectedConversation, !archived)
                close()
            })
        }
        MessageActionsOverlay(
            anchor = selected.second,
            alignEnd = false,
            currentReaction = null,
            onReact = null,
            actions = actions,
            visible = actionsVisible,
            onDismiss = close,
            onDismissed = { actionsFor = null },
            lifted = {
                ConversationRow(conversation = selectedConversation, shape = MaterialTheme.shapes.large, onClick = close)
            },
            liftedCorner = 24.dp,
            menuWidth = 240.dp,
        )
    }
    movingToSpace?.let { conversation ->
        fr.messenfeur.app.ui.spaces.MoveToSpaceSheet(app, conversation.reference, conversation.spaceId, onDismiss = { movingToSpace = null })
    }
    if (creatingSpace) {
        fr.messenfeur.app.ui.spaces.SpaceEditorSheet(app, null, onDismiss = { creatingSpace = false }, onSaved = { viewModel.setSpace(it.id) })
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun SpacesBar(
    spaces: List<fr.messenfeur.core.ffi.SpaceRecord>,
    selected: String?,
    onSelect: (String?) -> Unit,
    onManage: () -> Unit,
    onNew: () -> Unit,
) {
    LazyRow(
        contentPadding = PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        items(spaces, key = { it.id }) { space ->
            val tint = androidx.compose.ui.graphics.Color(space.color.toInt())
            val unread = if (space.unread > 0u) pluralStringResource(R.plurals.spaces_unread, space.unread.toInt(), space.unread.toInt()) else null
            FilterChip(
                selected = selected == space.id,
                onClick = { onSelect(space.id.takeUnless { it == selected }) },
                label = {
                    Text(space.name)
                    if (unread != null) {
                        Box(Modifier.padding(start = 6.dp).size(7.dp).background(tint, CircleShape).semantics { contentDescription = unread })
                    }
                },
                leadingIcon = { fr.messenfeur.app.ui.spaces.SpaceSymbol(space.symbol, space.color, size = 22.dp, filled = selected == space.id) },
                colors = FilterChipDefaults.filterChipColors(selectedContainerColor = tint.copy(alpha = 0.26f)),
                shape = CircleShape,
                modifier = Modifier.animateItem(),
            )
        }
        item(key = "manage") {
            if (spaces.isEmpty()) {
                AssistChip(
                    onClick = onNew,
                    label = { Text(stringResource(R.string.spaces_new)) },
                    leadingIcon = { Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(AssistChipDefaults.IconSize)) },
                    shape = CircleShape,
                )
            } else {
                fr.messenfeur.app.ui.common.CircleIconButton(onClick = onManage) {
                    Icon(Icons.Rounded.Tune, stringResource(R.string.spaces_title))
                }
            }
        }
    }
}

@Composable
private fun InvitationsButton(requests: Int, onClick: () -> Unit) {
    // The same circle as the other header actions, with its badge over the corner.
    Box(Modifier.padding(end = 4.dp), contentAlignment = Alignment.Center) {
        fr.messenfeur.app.ui.common.CircleIconButton(onClick = onClick) {
            Icon(Icons.Rounded.MarkEmailUnread, stringResource(R.string.requests_title))
        }
        AnimatedVisibility(
            visible = requests > 0,
            enter = scaleIn(initialScale = 0.68f) + fadeIn(),
            exit = scaleOut(targetScale = 0.68f) + fadeOut(),
            modifier = Modifier.align(Alignment.TopEnd),
        ) {
            val count = pluralStringResource(R.plurals.requests_count, requests, requests)
            Badge(
                containerColor = MaterialTheme.colorScheme.error,
                contentColor = MaterialTheme.colorScheme.onError,
                modifier = Modifier.clearAndSetSemantics { contentDescription = count },
            ) {
                AnimatedContent(targetState = requests, label = "Invitation count") { value ->
                    Text(if (value > 99) "99+" else value.toString())
                }
            }
        }
    }
}

@Composable
private fun ServiceFilters(services: List<ServiceKind>, selected: ServiceKind?, onSelect: (ServiceKind?) -> Unit, onNewSpace: (() -> Unit)? = null) {
    LazyRow(
        contentPadding = PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item {
            FilterChip(
                selected = selected == null,
                onClick = { onSelect(null) },
                label = { Text(stringResource(R.string.inbox_filter_all)) },
                shape = CircleShape,
            )
        }
        items(services, key = { it.name }) { service ->
            FilterChip(
                selected = selected == service,
                onClick = { onSelect(service.takeUnless { it == selected }) },
                label = { Text(stringResource(service.labelRes)) },
                leadingIcon = { ServiceBadge(service.style, size = FilterChipDefaults.IconSize) },
                shape = CircleShape,
            )
        }
        if (onNewSpace != null) {
            item(key = "new-space") {
                AssistChip(
                    onClick = onNewSpace,
                    label = { Text(stringResource(R.string.spaces_new)) },
                    leadingIcon = { Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(AssistChipDefaults.IconSize)) },
                    shape = CircleShape,
                )
            }
        }
    }
}

private fun LazyListScope.conversationGroup(
    conversations: List<ConversationSummaryRecord>,
    onOpen: (ConversationRef) -> Unit,
    onActions: (ConversationRef, androidx.compose.ui.geometry.Rect) -> Unit,
    /** The row lifted above the actions' scrim: its copy is shown there, the row itself is hidden. */
    lifted: ConversationRef?,
) {
    itemsIndexed(conversations, key = { _, it -> "${it.reference.accountId}/${it.reference.remoteId}" }) { index, conversation ->
        var bounds by remember { mutableStateOf(androidx.compose.ui.geometry.Rect.Zero) }
        ConversationRow(
            conversation = conversation,
            shape = groupedItemShape(index == 0, index == conversations.lastIndex),
            onClick = { onOpen(conversation.reference) },
            onLongClick = { onActions(conversation.reference, bounds) },
            modifier = Modifier.animateItem().padding(bottom = 2.dp)
                .onGloballyPositioned { bounds = it.boundsInRoot() }
                .graphicsLayer { alpha = if (conversation.reference == lifted) 0f else 1f },
        )
    }
}

@Composable
internal fun ConversationRow(
    conversation: ConversationSummaryRecord,
    shape: Shape,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val unread = conversation.unreadCount > 0u
    val colors = MaterialTheme.colorScheme
    val container = colors.surfaceContainerLow
    val service = stringResource(conversation.service.labelRes)
    val actionsLabel = stringResource(R.string.inbox_conversation_actions)
    Surface(
        color = container,
        contentColor = colors.onSurface,
        shape = shape,
        modifier = modifier.fillMaxWidth().clip(shape)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick, onLongClickLabel = actionsLabel),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.heightIn(min = 76.dp).padding(horizontal = 14.dp, vertical = 10.dp),
        ) {
            ConversationAvatar(
                name = conversation.title,
                service = conversation.service.style,
                isGroup = conversation.kind == ConversationKind.GROUP,
                imageUrl = conversation.avatarUrl,
                icon = conversation.avatarIcon,
                size = 48.dp,
                badgeOutline = container,
                modifier = Modifier.semantics { contentDescription = service },
            )
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        conversation.shownTitle,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = if (unread) FontWeight.Bold else FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (conversation.pinned) StatusIcon(Icons.Rounded.PushPin, stringResource(R.string.inbox_pinned))
                    if (conversation.muted) StatusIcon(Icons.Rounded.NotificationsOff, stringResource(R.string.inbox_muted))
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (conversation.lastMessageState is DeliveryState.Failed) {
                        Icon(
                            Icons.Rounded.ErrorOutline,
                            stringResource(R.string.inbox_failed),
                            tint = colors.error,
                            modifier = Modifier.padding(end = 4.dp).size(16.dp),
                        )
                    }
                    val event = conversation.lastMessageKind == ContentKind.EVENT
                    val preview = if (event) {
                        val actor = conversation.participants.singleOrNull()?.takeIf { conversation.kind == ConversationKind.DIRECT }?.label()
                        eventPreview(context, conversation.lastMessagePreview.orEmpty(), actor, conversation.lastMessageFromMe, conversation.service)
                    } else {
                        previewLine(context, conversation.lastMessageKind, conversation.lastMessagePreview)
                    }
                    Text(
                        // A notice already says who did what.
                        if (conversation.lastMessageFromMe && preview.isNotEmpty() && !event && conversation.lastMessageKind != ContentKind.NOTICE) {
                            stringResource(R.string.inbox_you, preview)
                        } else preview,
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (unread) colors.onSurface else colors.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Column(
                horizontalAlignment = Alignment.End,
                verticalArrangement = Arrangement.spacedBy(5.dp),
                modifier = Modifier.padding(start = 10.dp),
            ) {
                Text(
                    shortTimestamp(context, conversation.lastActivityMs),
                    style = MaterialTheme.typography.labelMedium,
                    color = if (unread) colors.onSurface else colors.onSurfaceVariant,
                    maxLines = 1,
                )
                if (unread) {
                    val count = conversation.unreadCount.toInt()
                    val description = pluralStringResource(R.plurals.inbox_unread, count, count)
                    Badge(
                        containerColor = colors.primary,
                        contentColor = colors.onPrimary,
                        modifier = Modifier.clearAndSetSemantics { contentDescription = description },
                    ) { Text(count.toString()) }
                }
            }
        }
    }
}

@Composable
private fun StatusIcon(icon: ImageVector, description: String) {
    Icon(icon, contentDescription = description, modifier = Modifier.padding(start = 4.dp).size(14.dp))
}

/** The message history coming from the phone after linking Signal. */
@Composable
private fun HistoryBanner(state: fr.messenfeur.core.ffi.HistoryStateRecord, onDismiss: () -> Unit) {
    val working = state is fr.messenfeur.core.ffi.HistoryStateRecord.Waiting ||
        state is fr.messenfeur.core.ffi.HistoryStateRecord.Downloading ||
        state is fr.messenfeur.core.ffi.HistoryStateRecord.Importing
    val text = when (state) {
        is fr.messenfeur.core.ffi.HistoryStateRecord.Waiting -> stringResource(R.string.history_waiting)
        is fr.messenfeur.core.ffi.HistoryStateRecord.Downloading -> stringResource(R.string.history_downloading)
        is fr.messenfeur.core.ffi.HistoryStateRecord.Importing ->
            androidx.compose.ui.res.pluralStringResource(R.plurals.history_importing, state.messages.toInt(), state.messages.toInt())
        is fr.messenfeur.core.ffi.HistoryStateRecord.Done ->
            androidx.compose.ui.res.pluralStringResource(R.plurals.history_done, state.messages.toInt(), state.messages.toInt())
        is fr.messenfeur.core.ffi.HistoryStateRecord.Skipped -> stringResource(R.string.history_skipped)
        is fr.messenfeur.core.ffi.HistoryStateRecord.Failed -> stringResource(R.string.history_failed)
    }
    Surface(
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        shape = MaterialTheme.shapes.large,
        modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 16.dp, end = 6.dp, top = 10.dp, bottom = 10.dp)) {
            if (working) {
                androidx.compose.material3.CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                androidx.compose.foundation.layout.Spacer(Modifier.width(12.dp))
            }
            Text(text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            if (!working) {
                fr.messenfeur.app.ui.common.CircleIconButton(onClick = onDismiss) { Icon(Icons.Rounded.Close, stringResource(R.string.conversation_cancel)) }
            }
        }
    }
}

@Composable
private fun SmsBanner(onMakeDefault: () -> Unit, onDismiss: () -> Unit) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainer,
        shape = MaterialTheme.shapes.large,
        modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 16.dp, end = 4.dp, top = 6.dp, bottom = 6.dp)) {
            Text(stringResource(R.string.settings_sms_not_default), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            TextButton(onClick = onMakeDefault) { Text(stringResource(R.string.setup_sms_action)) }
            fr.messenfeur.app.ui.common.CircleIconButton(onClick = onDismiss) {
                Icon(Icons.Rounded.Close, contentDescription = stringResource(R.string.inbox_sms_banner_dismiss))
            }
        }
    }
}
