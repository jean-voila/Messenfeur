package fr.messenfeur.app.ui.inbox

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Archive
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.MarkEmailUnread
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.NotificationsOff
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Badge
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import fr.messenfeur.app.MessenfeurApp
import fr.messenfeur.app.R
import fr.messenfeur.app.ui.common.previewLine
import fr.messenfeur.app.ui.common.avatarUrl
import fr.messenfeur.app.ui.common.labelRes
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
import fr.messenfeur.designsystem.ServiceStyle

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun InboxScreen(
    app: MessenfeurApp,
    onOpen: (ConversationRef) -> Unit,
    onNewConversation: () -> Unit,
    onSettings: () -> Unit,
    onInstagramLogin: () -> Unit,
    onRequests: () -> Unit,
) {
    val viewModel = viewModel { InboxViewModel(app.messenfeur) }
    val state by viewModel.state.collectAsStateWithLifecycle()
    val listState = rememberLazyListState()
    val expandedFab by remember { derivedStateOf { listState.firstVisibleItemIndex == 0 } }
    var actionsFor by remember { mutableStateOf<ConversationSummaryRecord?>(null) }
    val roleRequest = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { app.sms.start() }
    // Notifications are only worth asking for once a service can deliver messages.
    val notificationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    val context = LocalContext.current
    val hasAccount = state.accounts.any { it.status is AccountStatus.Active }
    LaunchedEffect(hasAccount) {
        if (hasAccount && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    Scaffold(
        topBar = {
            Column(Modifier.statusBarsPadding()) {
                SearchField(
                    query = state.query,
                    onQueryChange = viewModel::setQuery,
                    onSettings = onSettings,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                )
                AnimatedVisibility(visible = state.services.size > 1) {
                    ServiceFilters(state.services, state.filter, viewModel::setFilter)
                }
            }
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = onNewConversation,
                expanded = expandedFab,
                icon = { Icon(Icons.Rounded.Edit, contentDescription = null) },
                text = { Text(stringResource(R.string.inbox_new)) },
            )
        },
    ) { padding ->
        when {
            state.loading -> Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) { LoadingIndicator() }
            state.conversations.isEmpty() && state.query.isNotBlank() -> EmptyMessage(
                title = stringResource(R.string.inbox_no_results, state.query),
                modifier = Modifier.padding(padding),
            )
            state.conversations.isEmpty() -> SetupPanel(
                smsAvailable = app.sms.defaultAppRequest() != null,
                isDefaultSms = app.sms.isDefaultSmsApp,
                onMakeDefault = { app.sms.defaultAppRequest()?.let(roleRequest::launch) },
                onInstagram = onInstagramLogin,
                modifier = Modifier.padding(padding),
            )
            else -> LazyColumn(
                state = listState,
                contentPadding = PaddingValues(top = padding.calculateTopPadding(), bottom = padding.calculateBottomPadding() + 88.dp),
                modifier = Modifier.fillMaxSize(),
            ) {
                if (!app.sms.isDefaultSmsApp && app.sms.defaultAppRequest() != null && state.accounts.any { it.service == ServiceKind.SMS }) {
                    item(key = "sms-banner") {
                        SmsBanner(onMakeDefault = { app.sms.defaultAppRequest()?.let(roleRequest::launch) })
                    }
                }
                if (state.requests > 0 && state.query.isBlank()) {
                    item(key = "requests") {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth().clickable(onClick = onRequests).padding(horizontal = 24.dp, vertical = 14.dp),
                        ) {
                            Icon(Icons.Rounded.MarkEmailUnread, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                            Text(
                                stringResource(R.string.requests_title),
                                style = MaterialTheme.typography.titleMedium,
                                modifier = Modifier.weight(1f).padding(start = 20.dp),
                            )
                            Badge(containerColor = MaterialTheme.colorScheme.primary, contentColor = MaterialTheme.colorScheme.onPrimary) {
                                Text(state.requests.toString())
                            }
                        }
                    }
                }
                items(state.conversations, key = { "${it.reference.accountId}/${it.reference.remoteId}" }) { conversation ->
                    ConversationRow(
                        conversation = conversation,
                        showService = state.services.size > 1 || conversation.service != ServiceKind.SMS,
                        onClick = { onOpen(conversation.reference) },
                        onLongClick = { actionsFor = conversation },
                        modifier = Modifier.animateItem(),
                    )
                }
            }
        }
    }

    actionsFor?.let { conversation ->
        ModalBottomSheet(onDismissRequest = { actionsFor = null }) {
            Text(
                conversation.title,
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
            )
            SheetAction(
                Icons.Rounded.PushPin,
                stringResource(if (conversation.pinned) R.string.conversation_unpin else R.string.conversation_pin),
            ) { viewModel.togglePinned(conversation); actionsFor = null }
            SheetAction(
                Icons.Rounded.NotificationsOff,
                stringResource(if (conversation.muted) R.string.conversation_unmute else R.string.conversation_mute),
            ) { viewModel.toggleMuted(conversation); actionsFor = null }
            SheetAction(
                Icons.Rounded.Archive,
                stringResource(if (conversation.archived) R.string.conversation_unarchive else R.string.conversation_archive),
            ) { viewModel.toggleArchived(conversation); actionsFor = null }
            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun SearchField(query: String, onQueryChange: (String) -> Unit, onSettings: () -> Unit, modifier: Modifier = Modifier) {
    Surface(shape = CircleShape, color = MaterialTheme.colorScheme.surfaceContainerHigh, modifier = modifier.fillMaxWidth().height(56.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 20.dp, end = 4.dp)) {
            Icon(Icons.Rounded.Search, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Box(Modifier.weight(1f).padding(horizontal = 16.dp)) {
                if (query.isEmpty()) {
                    Text(stringResource(R.string.inbox_search), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyLarge)
                }
                val description = stringResource(R.string.inbox_search)
                BasicTextField(
                    value = query,
                    onValueChange = onQueryChange,
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    modifier = Modifier.fillMaxWidth().semantics { contentDescription = description },
                )
            }
            if (query.isNotEmpty()) {
                IconButton(onClick = { onQueryChange("") }) {
                    Icon(Icons.Rounded.Close, contentDescription = stringResource(R.string.inbox_clear_search))
                }
            }
            IconButton(onClick = onSettings) {
                Icon(Icons.Rounded.Settings, contentDescription = stringResource(R.string.inbox_settings))
            }
        }
    }
}

@Composable
private fun ServiceFilters(services: List<ServiceKind>, selected: ServiceKind?, onSelect: (ServiceKind?) -> Unit) {
    LazyRow(
        contentPadding = PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.padding(bottom = 4.dp),
    ) {
        item {
            FilterChip(selected = selected == null, onClick = { onSelect(null) }, label = { Text(stringResource(R.string.inbox_filter_all)) })
        }
        items(services) { service ->
            FilterChip(
                selected = selected == service,
                onClick = { onSelect(if (selected == service) null else service) },
                label = { Text(stringResource(service.labelRes)) },
                leadingIcon = { ServiceBadge(service.style, size = FilterChipDefaults.IconSize) },
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ConversationRow(
    conversation: ConversationSummaryRecord,
    showService: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val unread = conversation.unreadCount > 0u
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .fillMaxWidth()
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
    ) {
        ConversationAvatar(
            name = conversation.title,
            service = if (showService) conversation.service.style else null,
            isGroup = conversation.kind == ConversationKind.GROUP,
            imageUrl = conversation.avatarUrl,
        )
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    conversation.title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = if (unread) FontWeight.Bold else FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (conversation.pinned) StatusIcon(Icons.Rounded.PushPin, stringResource(R.string.inbox_pinned))
                if (conversation.muted) StatusIcon(Icons.Rounded.NotificationsOff, stringResource(R.string.inbox_muted))
                Spacer(Modifier.weight(0.0001f))
                Text(
                    shortTimestamp(context, conversation.lastActivityMs),
                    style = MaterialTheme.typography.labelMedium,
                    color = if (unread) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 8.dp),
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                val failed = conversation.lastMessageState is DeliveryState.Failed
                if (failed) {
                    Icon(Icons.Rounded.ErrorOutline, contentDescription = stringResource(R.string.inbox_failed), tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(16.dp).padding(end = 2.dp))
                }
                val preview = previewLine(context, conversation.lastMessageKind, conversation.lastMessagePreview)
                Text(
                    if (conversation.lastMessageFromMe && preview.isNotEmpty()) stringResource(R.string.inbox_you, preview) else preview,
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (unread) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                    fontWeight = if (unread) FontWeight.SemiBold else FontWeight.Normal,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (unread) {
                    val description = pluralStringResource(R.plurals.inbox_unread, conversation.unreadCount.toInt(), conversation.unreadCount.toInt())
                    Badge(
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.padding(start = 8.dp).semantics { contentDescription = description },
                    ) { Text(conversation.unreadCount.toString()) }
                }
            }
        }
    }
}

@Composable
private fun StatusIcon(icon: ImageVector, description: String) {
    Icon(icon, contentDescription = description, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 4.dp).size(16.dp))
}

@Composable
private fun SheetAction(icon: ImageVector, label: String, onClick: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().combinedClickable(onClick = onClick).padding(horizontal = 24.dp, vertical = 16.dp),
    ) {
        Icon(icon, contentDescription = null)
        Spacer(Modifier.width(20.dp))
        Text(label, style = MaterialTheme.typography.bodyLarge)
    }
}

@Composable
private fun SmsBanner(onMakeDefault: () -> Unit) {
    Surface(
        color = MaterialTheme.colorScheme.secondaryContainer,
        shape = MaterialTheme.shapes.extraLarge,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 20.dp, end = 8.dp, top = 8.dp, bottom = 8.dp)) {
            Text(stringResource(R.string.settings_sms_not_default), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            TextButton(onClick = onMakeDefault) { Text(stringResource(R.string.setup_sms_action)) }
        }
    }
}

@Composable
private fun EmptyMessage(title: String, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
        Text(title, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
