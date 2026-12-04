package fr.messenfeur.app.ui.spaces

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.Flight
import androidx.compose.material.icons.rounded.Forum
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Inbox
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.School
import androidx.compose.material.icons.rounded.SportsEsports
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.Work
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import fr.messenfeur.app.MessenfeurApp
import fr.messenfeur.app.R
import fr.messenfeur.core.ffi.ConversationRef
import fr.messenfeur.core.ffi.SpaceRecord
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** Colors offered for spaces, ARGB. */
internal val SpaceColors: List<UInt> = listOf(
    0xFF2F80EDu, 0xFF10A090u, 0xFF2C9154u, 0xFFA3DA1Fu, 0xFFF2B01Eu,
    0xFFE85C24u, 0xFFDF4F88u, 0xFF7A69EEu, 0xFF8E8E9Au, 0xFFB82318u,
)

/** Icons offered for spaces, by the name stored after `icon:`. */
internal val SpaceIcons: List<Pair<String, ImageVector>> = listOf(
    "work" to Icons.Rounded.Work,
    "home" to Icons.Rounded.Home,
    "family" to Icons.Rounded.Groups,
    "school" to Icons.Rounded.School,
    "favorite" to Icons.Rounded.Favorite,
    "games" to Icons.Rounded.SportsEsports,
    "travel" to Icons.Rounded.Flight,
    "music" to Icons.Rounded.MusicNote,
    "star" to Icons.Rounded.Star,
    "chat" to Icons.Rounded.Forum,
)

internal val SpaceEmoji = listOf("💼", "🏠", "👨‍👩‍👧", "❤️", "🎓", "🎮", "⚽", "✈️", "🎵", "🛒", "🍽️", "🌿")

internal fun UInt.spaceColor() = Color(toInt())

/** The symbol of a space in a tinted circle: its emoji or its icon. */
@Composable
internal fun SpaceSymbol(symbol: String, color: UInt, size: Dp = 28.dp, filled: Boolean = false) {
    val tint = color.spaceColor()
    val container = if (filled) tint else tint.copy(alpha = 0.22f)
    val content = if (filled) (if (tint.luminance() > 0.45f) Color(0xFF111114) else Color.White) else tint
    Box(Modifier.size(size).background(container, CircleShape), contentAlignment = Alignment.Center) {
        val icon = SpaceIcons.firstOrNull { "icon:${it.first}" == symbol }?.second
        if (icon != null) {
            Icon(icon, contentDescription = null, tint = content, modifier = Modifier.size(size * 0.58f))
        } else {
            Text(symbol, fontSize = (size.value * 0.5f).sp)
        }
    }
}

/** Creates a space, or edits [space]. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun SpaceEditorSheet(
    app: MessenfeurApp,
    space: SpaceRecord?,
    onDismiss: () -> Unit,
    onSaved: (SpaceRecord) -> Unit = {},
    onDelete: (() -> Unit)? = null,
) {
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    var name by rememberSaveable { mutableStateOf(space?.name.orEmpty()) }
    var symbol by rememberSaveable { mutableStateOf(space?.symbol ?: SpaceEmoji.first()) }
    var color by rememberSaveable { androidx.compose.runtime.mutableLongStateOf((space?.color ?: SpaceColors.first()).toLong()) }
    var failed by remember { mutableStateOf(false) }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = state) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 20.dp).padding(bottom = 16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                SpaceSymbol(symbol, color.toUInt(), size = 44.dp, filled = true)
                Spacer(Modifier.width(14.dp))
                Text(
                    stringResource(if (space == null) R.string.spaces_new else R.string.spaces_edit),
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.semantics { heading() },
                )
            }
            OutlinedTextField(
                value = name,
                onValueChange = { name = it.take(32); failed = false },
                label = { Text(stringResource(R.string.spaces_name)) },
                singleLine = true,
                isError = failed,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                modifier = Modifier.fillMaxWidth().padding(top = 16.dp),
            )
            Text(stringResource(R.string.spaces_symbol), style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 18.dp, bottom = 8.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                SpaceEmoji.forEach { emoji ->
                    SymbolChoice(selected = symbol == emoji, label = emoji, onClick = { symbol = emoji }) { Text(emoji, fontSize = 20.sp) }
                }
                SpaceIcons.forEach { (key, icon) ->
                    SymbolChoice(selected = symbol == "icon:$key", label = key, onClick = { symbol = "icon:$key" }) {
                        Icon(icon, contentDescription = null, modifier = Modifier.size(22.dp))
                    }
                }
            }
            OutlinedTextField(
                value = symbol.takeUnless { it.startsWith("icon:") || it in SpaceEmoji }.orEmpty(),
                onValueChange = { typed -> firstGrapheme(typed)?.let { symbol = it } },
                label = { Text(stringResource(R.string.spaces_other_emoji)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
            )
            Text(stringResource(R.string.spaces_color), style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 18.dp, bottom = 8.dp))
            LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(vertical = 4.dp)) {
                items(SpaceColors) { swatch ->
                    val selected = swatch.toLong() == color
                    val animatedRing by animateDpAsState(if (selected) 3.dp else 0.dp, MaterialTheme.motionScheme.fastEffectsSpec(), label = "Color")
                    val ring = animatedRing.coerceAtLeast(0.dp)
                    Box(
                        Modifier.size(40.dp)
                            .border(ring, MaterialTheme.colorScheme.onSurface, CircleShape)
                            .padding(if (selected) 5.dp else 0.dp)
                            .clip(CircleShape)
                            .background(swatch.spaceColor())
                            .selectable(selected = selected, role = Role.RadioButton) { color = swatch.toLong() },
                        contentAlignment = Alignment.Center,
                    ) {
                        if (selected) Icon(Icons.Rounded.Check, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
                    }
                }
            }
            Row(Modifier.fillMaxWidth().padding(top = 20.dp), verticalAlignment = Alignment.CenterVertically) {
                if (onDelete != null) {
                    TextButton(onClick = onDelete) { Text(stringResource(R.string.spaces_delete), color = MaterialTheme.colorScheme.error) }
                }
                Spacer(Modifier.weight(1f))
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.conversation_cancel)) }
                Button(
                    onClick = {
                        if (name.isBlank()) {
                            failed = true
                            return@Button
                        }
                        scope.launch {
                            try {
                                val saved = app.messenfeur.saveSpace(space?.id, name, symbol, color.toUInt())
                                onSaved(saved)
                                state.hide()
                                onDismiss()
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (_: Exception) {
                                failed = true
                            }
                        }
                    },
                    modifier = Modifier.padding(start = 8.dp),
                ) { Text(stringResource(R.string.spaces_save)) }
            }
        }
    }
}

@Composable
private fun SymbolChoice(selected: Boolean, label: String, onClick: () -> Unit, content: @Composable () -> Unit) {
    val container by animateColorAsState(
        if (selected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
        label = "Symbol",
    )
    Surface(
        shape = RoundedCornerShape(if (selected) 14.dp else 22.dp),
        color = container,
        modifier = Modifier.size(44.dp).semantics { contentDescription = label }.selectable(selected, role = Role.RadioButton, onClick = onClick),
    ) {
        Box(contentAlignment = Alignment.Center) { content() }
    }
}

/** The first character as a person sees it (an emoji with its modifiers), if any. */
private fun firstGrapheme(text: String): String? {
    if (text.isBlank()) return null
    val iterator = java.text.BreakIterator.getCharacterInstance()
    iterator.setText(text)
    val end = iterator.next()
    return if (end == java.text.BreakIterator.DONE) text else text.substring(0, end)
}

/** Moves a conversation into one of the spaces, or out of its space. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MoveToSpaceSheet(app: MessenfeurApp, reference: ConversationRef, current: String?, onDismiss: () -> Unit) {
    val spaces by app.messenfeur.spaces.collectAsStateWithLifecycle(initialValue = emptyList())
    val scope = rememberCoroutineScope()
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var creating by remember { mutableStateOf(false) }
    fun move(space: String?) {
        scope.launch {
            try {
                app.messenfeur.setConversationSpace(reference, space)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
            }
            state.hide()
            onDismiss()
        }
    }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = state) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(bottom = 12.dp)) {
            Text(
                stringResource(R.string.spaces_move),
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp).semantics { heading() },
            )
            SpaceRow(stringResource(R.string.spaces_none), selected = current == null, onClick = { move(null) }) {
                Box(Modifier.size(32.dp).background(MaterialTheme.colorScheme.surfaceContainerHigh, CircleShape), contentAlignment = Alignment.Center) {
                    Icon(Icons.Rounded.Inbox, contentDescription = null, modifier = Modifier.size(18.dp))
                }
            }
            spaces.forEach { space ->
                SpaceRow(space.name, selected = current == space.id, onClick = { move(space.id) }) { SpaceSymbol(space.symbol, space.color, size = 32.dp) }
            }
            SpaceRow(stringResource(R.string.spaces_new), selected = false, onClick = { creating = true }) {
                Box(Modifier.size(32.dp).background(MaterialTheme.colorScheme.primaryContainer, CircleShape), contentAlignment = Alignment.Center) {
                    Icon(Icons.Rounded.Add, contentDescription = null, tint = MaterialTheme.colorScheme.onPrimaryContainer, modifier = Modifier.size(18.dp))
                }
            }
        }
    }
    if (creating) {
        SpaceEditorSheet(app, null, onDismiss = { creating = false }, onSaved = { saved -> move(saved.id) })
    }
}

@Composable
private fun SpaceRow(label: String, selected: Boolean, onClick: () -> Unit, symbol: @Composable () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth()
            .heightIn(min = 56.dp)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 24.dp),
    ) {
        symbol()
        Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f).padding(start = 16.dp))
        if (selected) Icon(Icons.Rounded.Check, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
    }
}
