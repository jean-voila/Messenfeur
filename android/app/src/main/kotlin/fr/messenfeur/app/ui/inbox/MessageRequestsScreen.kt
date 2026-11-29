package fr.messenfeur.app.ui.inbox

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.MarkEmailUnread
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import fr.messenfeur.app.MessenfeurApp
import fr.messenfeur.app.R
import fr.messenfeur.app.ui.common.EmptyState
import fr.messenfeur.app.ui.common.ScreenHeader
import fr.messenfeur.app.ui.common.groupedItemShape
import fr.messenfeur.core.ffi.ConversationRef

/** Opening a request leaves it unread on the service until it is accepted. */
@Composable
fun MessageRequestsScreen(app: MessenfeurApp, onBack: () -> Unit, onOpen: (ConversationRef) -> Unit) {
    val requests by app.messenfeur.messageRequests.collectAsStateWithLifecycle(initialValue = null)
    // Requests are fetched when the person opens them, not on every connection.
    LaunchedEffect(Unit) { runCatching { app.messenfeur.loadMessageRequests() } }
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    Scaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = { ScreenHeader(stringResource(R.string.requests_title), onBack, scrollBehavior) },
    ) { padding ->
        LazyColumn(
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            modifier = Modifier.fillMaxSize().padding(padding),
        ) {
            val conversations = requests ?: return@LazyColumn
            if (conversations.isEmpty()) {
                item { EmptyState(Icons.Rounded.MarkEmailUnread, stringResource(R.string.requests_empty)) }
            } else {
                item {
                    Text(
                        stringResource(R.string.requests_explanation),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 8.dp, end = 8.dp, top = 4.dp, bottom = 18.dp),
                    )
                }
                itemsIndexed(conversations, key = { _, it -> "${it.reference.accountId}/${it.reference.remoteId}" }) { index, conversation ->
                    ConversationRow(
                        conversation = conversation,
                        shape = groupedItemShape(index == 0, index == conversations.lastIndex),
                        onClick = { onOpen(conversation.reference) },
                        modifier = Modifier.animateItem().padding(bottom = 2.dp),
                    )
                }
            }
        }
    }
}
