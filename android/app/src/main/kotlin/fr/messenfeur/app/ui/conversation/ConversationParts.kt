package fr.messenfeur.app.ui.conversation

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Reply
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.PhotoCamera
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import fr.messenfeur.app.R
import fr.messenfeur.app.ui.common.previewLine
import fr.messenfeur.core.ffi.MessageContent
import fr.messenfeur.core.ffi.MessageRecord
import fr.messenfeur.core.ffi.ReactionRecord
import fr.messenfeur.core.ffi.ReplyRecord
import fr.messenfeur.designsystem.BubbleTextStyle
import kotlinx.coroutines.delay

/** The reactions Instagram offers first, in its order. */
internal val QuickReactions = listOf("❤️", "😂", "😮", "😢", "😡", "👍")

/** What the composer is doing besides typing. */
internal sealed interface ComposerMode {
    data object Typing : ComposerMode
    data class Replying(val to: MessageRecord, val name: String) : ComposerMode
    data object Editing : ComposerMode
}

/**
 * The message field, with what the service allows around it: a photo or video, a voice
 * message when the field is empty, and the answered or edited message above it.
 */
@Composable
internal fun ComposerBar(
    text: String,
    onTextChange: (String) -> Unit,
    hint: String,
    mode: ComposerMode,
    onCancelMode: () -> Unit,
    canAttach: Boolean,
    canRecord: Boolean,
    recording: Boolean,
    recordingElapsedMs: () -> Long,
    onCamera: () -> Unit,
    onGallery: () -> Unit,
    onRecord: () -> Unit,
    onDiscardRecording: () -> Unit,
    onSendRecording: () -> Unit,
    onSend: () -> Unit,
) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().imePadding()) {
            when (mode) {
                is ComposerMode.Replying -> ModeBanner(
                    icon = { Icon(Icons.AutoMirrored.Rounded.Reply, contentDescription = null, modifier = Modifier.size(18.dp)) },
                    title = stringResource(R.string.conversation_replying_to, mode.name),
                    detail = mode.to.content.let { previewLine(LocalContext.current, it.kindOf(), it.textOf()) },
                    cancel = stringResource(R.string.conversation_reply_cancel),
                    onCancel = onCancelMode,
                )
                ComposerMode.Editing -> ModeBanner(
                    icon = { Icon(Icons.Rounded.Edit, contentDescription = null, modifier = Modifier.size(18.dp)) },
                    title = stringResource(R.string.conversation_editing),
                    detail = null,
                    cancel = stringResource(R.string.conversation_edit_cancel),
                    onCancel = onCancelMode,
                )
                ComposerMode.Typing -> Unit
            }
            Row(verticalAlignment = Alignment.Bottom, modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp)) {
                if (recording) {
                    RecordingBar(recordingElapsedMs, onDiscardRecording, onSendRecording)
                    return@Row
                }
                val media = canAttach && mode !is ComposerMode.Editing
                // As in Instagram: the camera opens the field, the other tools close it.
                Surface(
                    shape = RoundedCornerShape(28.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHighest,
                    modifier = Modifier.weight(1f).heightIn(min = 52.dp),
                ) {
                    Row(verticalAlignment = Alignment.Bottom, modifier = Modifier.padding(4.dp)) {
                        if (media) {
                            FilledIconButton(
                                onClick = onCamera,
                                colors = IconButtonDefaults.filledIconButtonColors(
                                    containerColor = MaterialTheme.colorScheme.primary,
                                    contentColor = MaterialTheme.colorScheme.onPrimary,
                                ),
                                modifier = Modifier.size(44.dp),
                            ) {
                                Icon(Icons.Rounded.PhotoCamera, contentDescription = stringResource(R.string.conversation_camera))
                            }
                        }
                        Box(Modifier.weight(1f).padding(start = if (media) 10.dp else 16.dp, end = 8.dp, top = 11.dp, bottom = 11.dp)) {
                            if (text.isEmpty()) Text(hint, style = BubbleTextStyle, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            BasicTextField(
                                value = text,
                                onValueChange = onTextChange,
                                textStyle = BubbleTextStyle.copy(color = MaterialTheme.colorScheme.onSurface),
                                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                                maxLines = 6,
                                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                                modifier = Modifier.fillMaxWidth().semantics { contentDescription = hint },
                            )
                        }
                        if (text.isBlank()) {
                            if (canRecord && mode !is ComposerMode.Editing) {
                                IconButton(onClick = onRecord, modifier = Modifier.size(44.dp)) {
                                    Icon(Icons.Rounded.Mic, contentDescription = stringResource(R.string.conversation_record))
                                }
                            }
                            if (media) {
                                IconButton(onClick = onGallery, modifier = Modifier.size(44.dp)) {
                                    Icon(Icons.Rounded.Image, contentDescription = stringResource(R.string.conversation_gallery))
                                }
                            }
                        }
                    }
                }
                AnimatedVisibility(visible = text.isNotBlank(), enter = scaleIn() + fadeIn(), exit = scaleOut() + fadeOut()) {
                    FilledIconButton(onClick = onSend, modifier = Modifier.padding(start = 8.dp).size(52.dp)) {
                        Icon(Icons.AutoMirrored.Rounded.Send, contentDescription = stringResource(R.string.conversation_send))
                    }
                }
            }
        }
    }
}

@Composable
private fun ModeBanner(icon: @Composable () -> Unit, title: String, detail: String?, cancel: String, onCancel: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 8.dp)) {
        icon()
        Column(Modifier.weight(1f).padding(start = 12.dp)) {
            Text(title, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
            if (!detail.isNullOrBlank()) {
                Text(detail, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        IconButton(onClick = onCancel) { Icon(Icons.Rounded.Close, contentDescription = cancel) }
    }
}

@Composable
private fun androidx.compose.foundation.layout.RowScope.RecordingBar(elapsedMs: () -> Long, onDiscard: () -> Unit, onSend: () -> Unit) {
    var shown by remember { mutableLongStateOf(0L) }
    LaunchedEffect(Unit) {
        while (true) {
            shown = elapsedMs()
            delay(200)
        }
    }
    IconButton(onClick = onDiscard, modifier = Modifier.size(52.dp)) {
        Icon(Icons.Rounded.Delete, contentDescription = stringResource(R.string.conversation_recording_cancel), tint = MaterialTheme.colorScheme.error)
    }
    Surface(
        shape = RoundedCornerShape(28.dp),
        color = MaterialTheme.colorScheme.errorContainer,
        contentColor = MaterialTheme.colorScheme.onErrorContainer,
        modifier = Modifier.weight(1f).heightIn(min = 52.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 20.dp, vertical = 15.dp)) {
            Box(Modifier.size(10.dp).background(MaterialTheme.colorScheme.error, CircleShape))
            Text(
                stringResource(R.string.conversation_recording, formatDuration(shown)),
                style = BubbleTextStyle,
                modifier = Modifier.padding(start = 12.dp),
            )
        }
    }
    FilledIconButton(onClick = onSend, modifier = Modifier.padding(start = 8.dp).size(52.dp)) {
        Icon(Icons.AutoMirrored.Rounded.Send, contentDescription = stringResource(R.string.conversation_recording_send))
    }
}

/** Something that happened in the conversation, centred and without a bubble. */
@Composable
internal fun NoticeRow(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 10.dp),
    )
}

/** In place of the composer while the conversation is a message request. */
@Composable
internal fun RequestBar(name: String, onAccept: () -> Unit, onDelete: () -> Unit) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 24.dp, vertical = 16.dp)) {
            Text(stringResource(R.string.conversation_request_title, name), style = MaterialTheme.typography.titleMedium)
            Text(
                stringResource(R.string.conversation_request_body),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp, bottom = 12.dp),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
                androidx.compose.material3.OutlinedButton(onClick = onDelete, modifier = Modifier.weight(1f)) {
                    Text(stringResource(R.string.conversation_request_delete))
                }
                androidx.compose.material3.Button(onClick = onAccept, modifier = Modifier.weight(1f)) {
                    Text(stringResource(R.string.conversation_request_accept))
                }
            }
        }
    }
}

/** The answered message, drawn small above the answer. A tap does nothing yet. */
@Composable
internal fun ReplyQuote(reply: ReplyRecord, senderName: (String?) -> String, mine: Boolean) {
    val context = LocalContext.current
    val text = if (reply.found) previewLine(context, reply.kind, reply.preview) else stringResource(R.string.conversation_reply_missing)
    Column(
        modifier = Modifier
            .widthIn(max = 260.dp)
            .padding(bottom = 2.dp)
            .clip(RoundedCornerShape(16.dp))
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(16.dp))
            .padding(horizontal = 12.dp, vertical = 6.dp),
        horizontalAlignment = if (mine) Alignment.End else Alignment.Start,
    ) {
        if (reply.found) {
            Text(senderName(reply.senderRemoteId), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Text(text, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Reactions under a bubble, one chip per emoji with how many chose it. Tapping toggles yours. */
@Composable
internal fun ReactionChips(reactions: List<ReactionRecord>, onToggle: (String) -> Unit) {
    if (reactions.isEmpty()) return
    val groups = reactions.groupBy { it.emoji }
    val summary = groups.entries.joinToString(", ") { (emoji, list) -> if (list.size > 1) "$emoji ${list.size}" else emoji }
    val description = stringResource(R.string.conversation_reactions, summary)
    Row(
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        modifier = Modifier.offset(y = (-6).dp).padding(horizontal = 8.dp).semantics { contentDescription = description },
    ) {
        groups.forEach { (emoji, list) ->
            val mineToo = list.any { it.senderRemoteId == null }
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = if (mineToo) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
                border = androidx.compose.foundation.BorderStroke(2.dp, MaterialTheme.colorScheme.surface),
                modifier = Modifier.clip(RoundedCornerShape(12.dp)).clickable { onToggle(emoji) },
            ) {
                Text(
                    if (list.size > 1) "$emoji ${list.size}" else emoji,
                    style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                )
            }
        }
    }
}

/** The row of quick reactions at the top of the message sheet. */
@Composable
internal fun QuickReactionRow(current: String?, onPick: (String) -> Unit) {
    Row(horizontalArrangement = Arrangement.SpaceEvenly, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        QuickReactions.forEach { emoji ->
            val label = stringResource(R.string.conversation_react, emoji)
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .background(if (emoji == current) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh)
                    .clickable(onClickLabel = label) { onPick(emoji) }
                    .semantics { contentDescription = label },
            ) {
                Text(emoji, style = MaterialTheme.typography.headlineSmall)
            }
        }
    }
}

internal fun MessageContent.kindOf() = when (this) {
    is MessageContent.Text -> fr.messenfeur.core.ffi.ContentKind.TEXT
    is MessageContent.Media -> attachments.firstOrNull()?.kind ?: fr.messenfeur.core.ffi.ContentKind.FILE
    is MessageContent.Ephemeral -> if (video) fr.messenfeur.core.ffi.ContentKind.EPHEMERAL_VIDEO else fr.messenfeur.core.ffi.ContentKind.EPHEMERAL_PHOTO
    is MessageContent.Unsupported -> fr.messenfeur.core.ffi.ContentKind.OTHER
    is MessageContent.Notice -> fr.messenfeur.core.ffi.ContentKind.TEXT
}

internal fun MessageContent.textOf(): String? = when (this) {
    is MessageContent.Text -> text
    is MessageContent.Media -> caption
    is MessageContent.Unsupported -> description
    is MessageContent.Ephemeral -> null
    is MessageContent.Notice -> text
}
