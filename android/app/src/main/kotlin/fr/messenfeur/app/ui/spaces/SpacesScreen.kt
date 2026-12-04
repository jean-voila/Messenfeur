package fr.messenfeur.app.ui.spaces

import androidx.compose.foundation.layout.size
import fr.messenfeur.app.ui.common.ConfirmButton
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Workspaces
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import fr.messenfeur.app.MessenfeurApp
import fr.messenfeur.app.R
import fr.messenfeur.app.ui.common.EmptyState
import fr.messenfeur.app.ui.common.ScreenHeader
import fr.messenfeur.app.ui.common.groupedItemShape
import fr.messenfeur.core.ffi.SpaceRecord
import kotlinx.coroutines.launch

/** The person's spaces: create, edit, order and delete them. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun SpacesScreen(app: MessenfeurApp, onBack: () -> Unit) {
    val spaces by app.messenfeur.spaces.collectAsStateWithLifecycle(initialValue = null)
    val scope = rememberCoroutineScope()
    var editing by remember { mutableStateOf<SpaceRecord?>(null) }
    var creating by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<SpaceRecord?>(null) }
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()

    fun move(list: List<SpaceRecord>, index: Int, by: Int) {
        val target = index + by
        if (target !in list.indices) return
        val ids = list.map { it.id }.toMutableList()
        ids.add(target, ids.removeAt(index))
        scope.launch { runCatching { app.messenfeur.orderSpaces(ids) } }
    }

    Scaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = { ScreenHeader(stringResource(R.string.spaces_title), onBack = onBack, scrollBehavior = scrollBehavior) },
        floatingActionButton = {
            androidx.compose.material3.ExtendedFloatingActionButton(
                onClick = { creating = true },
                icon = { Icon(Icons.Rounded.Add, contentDescription = null) },
                text = { Text(stringResource(R.string.spaces_new), fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold) },
            )
        },
    ) { padding ->
        val list = spaces.orEmpty()
        LazyColumn(
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 96.dp),
            modifier = Modifier.fillMaxSize().padding(padding),
        ) {
            if (spaces != null && list.isEmpty()) {
                item(key = "empty") { EmptyState(Icons.Rounded.Workspaces, stringResource(R.string.spaces_empty)) }
            }
            itemsIndexed(list, key = { _, space -> space.id }) { index, space ->
                Surface(
                    shape = groupedItemShape(index == 0, index == list.lastIndex),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    modifier = Modifier.animateItem().padding(bottom = 2.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 64.dp)
                            .clickable(role = Role.Button, onClickLabel = stringResource(R.string.spaces_edit)) { editing = space }
                            .padding(start = 16.dp, end = 4.dp),
                    ) {
                        SpaceSymbol(space.symbol, space.color, size = 36.dp)
                        androidx.compose.foundation.layout.Column(Modifier.weight(1f).padding(start = 14.dp)) {
                            Text(space.name, style = MaterialTheme.typography.titleMedium)
                            if (space.unread > 0u) {
                                Text(
                                    pluralStringResource(R.plurals.spaces_unread, space.unread.toInt(), space.unread.toInt()),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        fr.messenfeur.app.ui.common.CircleIconButton(onClick = { move(list, index, -1) }, enabled = index > 0) {
                            Icon(Icons.Rounded.KeyboardArrowUp, stringResource(R.string.spaces_move_up))
                        }
                        fr.messenfeur.app.ui.common.CircleIconButton(onClick = { move(list, index, 1) }, enabled = index < list.lastIndex) {
                            Icon(Icons.Rounded.KeyboardArrowDown, stringResource(R.string.spaces_move_down))
                        }
                    }
                }
            }
        }
    }

    if (creating) SpaceEditorSheet(app, null, onDismiss = { creating = false })
    editing?.let { space ->
        SpaceEditorSheet(app, space, onDismiss = { editing = null }, onDelete = { deleting = space; editing = null })
    }
    deleting?.let { space ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text(stringResource(R.string.spaces_delete_title, space.name)) },
            text = { Text(stringResource(R.string.spaces_delete_body)) },
            confirmButton = {
                ConfirmButton(destructive = true, onClick = {
                    deleting = null
                    scope.launch { runCatching { app.messenfeur.deleteSpace(space.id) } }
                }) { Text(stringResource(R.string.spaces_delete)) }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text(stringResource(R.string.conversation_cancel)) } },
        )
    }
}
