package fr.messenfeur.app.ui.conversation

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.expandVertically
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Reply
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.EmojiEmotions
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.PhotoCamera
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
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
import fr.messenfeur.core.ffi.OutgoingMedia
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
 * The message field, with what the service allows around it: the camera, the gallery and
 * stickers inside the field while it is empty, a voice message or the send button after it,
 * and the answered or edited message above it. It floats on the conversation's own surface.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun ComposerBar(
    draft: TextFieldState,
    focusRequest: Int,
    onFocusHandled: () -> Unit,
    hint: String,
    mode: ComposerMode,
    onCancelMode: () -> Unit,
    canAttach: Boolean,
    canRecord: Boolean,
    recordingMode: VoiceRecording?,
    recordingLevel: Float,
    voicePreview: OutgoingMedia?,
    recordingElapsedMs: () -> Long,
    /** Takes a photo with the camera and sends it. */
    onCamera: () -> Unit,
    onGallery: () -> Unit,
    /** Opens the sticker tray; `null` where the service has none. */
    onStickers: (() -> Unit)?,
    onStartRecording: () -> Boolean,
    onLockRecording: () -> Unit,
    onStopRecording: () -> Unit,
    onDiscardRecording: () -> Unit,
    onVoicePlaybackError: () -> Unit,
    onSendRecording: () -> Unit,
    onSend: () -> Unit,
) {
    val recording = recordingMode != null
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(focusRequest, recording) {
        if (focusRequest != 0 && !recording) {
            focus.requestFocus()
            keyboard?.show()
            onFocusHandled()
        }
    }
    val colors = MaterialTheme.colorScheme
    val motion = MaterialTheme.motionScheme
    Column(
        Modifier
            .fillMaxWidth()
            .background(colors.surface)
            .navigationBarsPadding()
            .imePadding()
            .padding(start = 10.dp, end = 10.dp, top = 4.dp, bottom = 10.dp),
    ) {
        AnimatedContent(
            targetState = mode,
            contentKey = { it::class },
            transitionSpec = {
                (fadeIn(motion.defaultEffectsSpec()) + expandVertically(motion.defaultSpatialSpec(), expandFrom = Alignment.Bottom)) togetherWith
                    (fadeOut(motion.fastEffectsSpec()) + shrinkVertically(motion.defaultSpatialSpec(), shrinkTowards = Alignment.Bottom)) using
                    SizeTransform(clip = false)
            },
            label = "Composer mode",
        ) { shown ->
            when (shown) {
                is ComposerMode.Replying -> ModeBanner(
                    icon = { Icon(Icons.AutoMirrored.Rounded.Reply, contentDescription = null, modifier = Modifier.size(18.dp)) },
                    title = stringResource(R.string.conversation_replying_to, shown.name),
                    detail = shown.to.content.let { previewLine(LocalContext.current, it.kindOf(), it.textOf()) },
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
                ComposerMode.Typing -> Box(Modifier.fillMaxWidth())
            }
        }
        AnimatedContent(
            targetState = voicePreview,
            transitionSpec = {
                (fadeIn(motion.defaultEffectsSpec()) + scaleIn(motion.defaultSpatialSpec(), initialScale = 0.92f)) togetherWith
                    (fadeOut(motion.fastEffectsSpec()) + scaleOut(motion.fastSpatialSpec(), targetScale = 0.92f))
            },
            label = "Voice draft",
        ) { preview ->
            if (preview != null) {
                VoicePreviewBar(preview, onDiscardRecording, onSendRecording, onVoicePlaybackError)
            } else Row(
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                val media = canAttach && mode !is ComposerMode.Editing
                val voice = canRecord && mode !is ComposerMode.Editing && (draft.text.isBlank() || recording)
                if (media) {
                    FilledTonalIconButton(
                        onClick = { keyboard?.hide(); onCamera() },
                        enabled = !recording,
                        shapes = IconButtonDefaults.shapes(),
                        colors = IconButtonDefaults.filledTonalIconButtonColors(
                            containerColor = colors.surfaceContainerHigh,
                            contentColor = colors.onSurface,
                        ),
                        modifier = Modifier.size(44.dp),
                    ) {
                        Icon(Icons.Rounded.PhotoCamera, stringResource(R.string.conversation_camera))
                    }
                }
                Surface(
                    shape = RoundedCornerShape(22.dp),
                    color = colors.surfaceContainerHigh,
                    modifier = Modifier.weight(1f).heightIn(min = 44.dp),
                ) {
                    AnimatedContent(
                        targetState = recordingMode,
                        transitionSpec = {
                            (fadeIn(motion.defaultEffectsSpec()) + slideInVertically(motion.defaultSpatialSpec()) { it / 2 }) togetherWith
                                (fadeOut(motion.fastEffectsSpec()) + slideOutVertically(motion.fastSpatialSpec()) { -it / 2 })
                        },
                        label = "Voice recording",
                    ) { activeMode ->
                        if (activeMode != null) {
                            RecordingHint(activeMode, recordingElapsedMs, recordingLevel, onDiscardRecording)
                        } else Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                Modifier.weight(1f).padding(start = 16.dp, end = 8.dp, top = 10.dp, bottom = 10.dp),
                                contentAlignment = Alignment.CenterStart,
                            ) {
                                if (draft.text.isEmpty()) {
                                    Text(hint, style = BubbleTextStyle, color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                BasicTextField(
                                    state = draft,
                                    textStyle = BubbleTextStyle.copy(color = colors.onSurface),
                                    cursorBrush = SolidColor(colors.primary),
                                    lineLimits = TextFieldLineLimits.MultiLine(maxHeightInLines = 6),
                                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                                    modifier = Modifier.fillMaxWidth().focusRequester(focus).semantics { contentDescription = hint },
                                )
                            }
                            // Inside the field while it is empty; they make room for the text as it grows.
                            AnimatedVisibility(
                                visible = draft.text.isBlank() && mode !is ComposerMode.Editing && (media || onStickers != null),
                                enter = fadeIn(motion.defaultEffectsSpec()) + expandHorizontally(motion.defaultSpatialSpec(), expandFrom = Alignment.Start) +
                                    scaleIn(motion.defaultSpatialSpec(), initialScale = 0.6f),
                                exit = fadeOut(motion.fastEffectsSpec()) + shrinkHorizontally(motion.fastSpatialSpec(), shrinkTowards = Alignment.Start) +
                                    scaleOut(motion.fastSpatialSpec(), targetScale = 0.6f),
                            ) {
                                Row(Modifier.padding(end = 2.dp)) {
                                    if (onStickers != null) {
                                        IconButton(onClick = { keyboard?.hide(); onStickers() }, shapes = IconButtonDefaults.shapes(), modifier = Modifier.size(40.dp)) {
                                            Icon(Icons.Rounded.EmojiEmotions, stringResource(R.string.conversation_stickers), tint = colors.onSurfaceVariant)
                                        }
                                    }
                                    if (media) {
                                        IconButton(onClick = { keyboard?.hide(); onGallery() }, shapes = IconButtonDefaults.shapes(), modifier = Modifier.size(40.dp)) {
                                            Icon(Icons.Rounded.Image, stringResource(R.string.conversation_gallery), tint = colors.onSurfaceVariant)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                AnimatedContent(
                    targetState = voice,
                    transitionSpec = {
                        (fadeIn(motion.fastEffectsSpec()) + scaleIn(motion.fastSpatialSpec(), initialScale = 0.5f)) togetherWith
                            (fadeOut(motion.fastEffectsSpec()) + scaleOut(motion.fastSpatialSpec(), targetScale = 0.5f)) using
                            SizeTransform(clip = false)
                    },
                    label = "Send or record",
                ) { showVoice ->
                    if (showVoice) {
                        VoiceHoldButton(
                            mode = recordingMode,
                            level = recordingLevel,
                            onStart = { keyboard?.hide(); onStartRecording() },
                            onLock = onLockRecording,
                            onStop = onStopRecording,
                            onCancel = onDiscardRecording,
                        )
                    } else {
                        FilledIconButton(
                            onClick = onSend,
                            enabled = draft.text.isNotBlank(),
                            shapes = IconButtonDefaults.shapes(),
                            colors = IconButtonDefaults.filledIconButtonColors(
                                containerColor = sendContainerColor(),
                                contentColor = sendContentColor(),
                            ),
                            modifier = Modifier.size(44.dp),
                        ) {
                            val editing = mode is ComposerMode.Editing
                            Icon(
                                if (editing) Icons.Rounded.Check else Icons.AutoMirrored.Rounded.Send,
                                stringResource(if (editing) R.string.conversation_save else R.string.conversation_send),
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ModeBanner(icon: @Composable () -> Unit, title: String, detail: String?, cancel: String, onCancel: () -> Unit) {
    Surface(
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        shape = RoundedCornerShape(22.dp),
        modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(start = 14.dp, end = 4.dp)) {
            icon()
            Column(Modifier.weight(1f).padding(start = 12.dp, top = 8.dp, bottom = 8.dp)) {
                Text(title, style = MaterialTheme.typography.labelLarge)
                if (!detail.isNullOrBlank()) {
                    Text(detail, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            IconButton(onClick = onCancel, shapes = IconButtonDefaults.shapes()) { Icon(Icons.Rounded.Close, contentDescription = cancel) }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun RecordingHint(mode: VoiceRecording, elapsedMs: () -> Long, level: Float, onDiscard: () -> Unit) {
    var shown by remember { mutableLongStateOf(elapsedMs()) }
    LaunchedEffect(Unit) {
        while (true) {
            shown = elapsedMs()
            delay(200)
        }
    }
    val colors = MaterialTheme.colorScheme
    val amplitude by animateFloatAsState(level, MaterialTheme.motionScheme.fastSpatialSpec(), label = "Voice level")
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().heightIn(min = 44.dp).padding(start = 16.dp)) {
        Box(
            Modifier.size(10.dp).graphicsLayer {
                scaleX = 0.72f + amplitude * 0.6f
                scaleY = scaleX
            }.background(colors.error, CircleShape),
        )
        Text(formatDuration(shown), style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(start = 5.dp))
        Text(
            stringResource(if (mode == VoiceRecording.Locked) R.string.conversation_recording_locked else R.string.conversation_slide_cancel),
            style = MaterialTheme.typography.labelMedium,
            color = colors.onSurfaceVariant,
            modifier = Modifier.weight(1f).padding(start = 6.dp),
        )
        IconButton(onClick = onDiscard) {
            Icon(Icons.Rounded.Close, stringResource(R.string.conversation_recording_cancel))
        }
    }
}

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
internal fun RequestBar(name: String, onAccept: () -> Unit, onDelete: () -> Unit, onBlock: (() -> Unit)? = null) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 24.dp, vertical = 16.dp)) {
            Text(stringResource(R.string.conversation_request_title, name), style = MaterialTheme.typography.titleMedium)
            Text(
                stringResource(if (onBlock != null) R.string.conversation_request_signal_body else R.string.conversation_request_body),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp, bottom = 12.dp),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
                if (onBlock != null) {
                    androidx.compose.material3.OutlinedButton(onClick = onBlock, modifier = Modifier.weight(1f)) {
                        Text(stringResource(R.string.conversation_request_block))
                    }
                }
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

/** The answered message, with a link to the original when it is in the transcript. */
@Composable
internal fun ReplyQuote(reply: ReplyRecord, senderName: (String?) -> String, onJump: (() -> Unit)?) {
    val text = when {
        reply.found -> previewLine(LocalContext.current, reply.kind, reply.preview)
        else -> stringResource(R.string.conversation_reply_missing)
    }
    val shape = MaterialTheme.shapes.medium
    val colors = MaterialTheme.colorScheme
    val label = stringResource(R.string.conversation_jump_to_quote)
    Surface(
        modifier = Modifier.widthIn(max = 260.dp).padding(bottom = 3.dp).clip(shape)
            .then(if (onJump == null) Modifier else Modifier.clickable(onClickLabel = label, onClick = onJump)),
        shape = shape,
        color = androidx.compose.ui.graphics.Color.Transparent,
        contentColor = colors.onSurfaceVariant,
        border = androidx.compose.foundation.BorderStroke(1.dp, colors.outline.copy(alpha = 0.42f)),
    ) {
        Column(Modifier.padding(horizontal = 11.dp, vertical = 7.dp)) {
            if (reply.found) {
                Text(senderName(reply.senderRemoteId), style = MaterialTheme.typography.labelMedium)
            }
            Text(text, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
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

internal fun MessageContent.kindOf() = when (this) {
    is MessageContent.Poll -> fr.messenfeur.core.ffi.ContentKind.POLL
    is MessageContent.Call -> fr.messenfeur.core.ffi.ContentKind.CALL
    is MessageContent.Payment -> fr.messenfeur.core.ffi.ContentKind.PAYMENT
    is MessageContent.Text -> fr.messenfeur.core.ffi.ContentKind.TEXT
    is MessageContent.Media -> attachments.firstOrNull()?.kind ?: fr.messenfeur.core.ffi.ContentKind.FILE
    is MessageContent.Ephemeral -> if (video) fr.messenfeur.core.ffi.ContentKind.EPHEMERAL_VIDEO else fr.messenfeur.core.ffi.ContentKind.EPHEMERAL_PHOTO
    is MessageContent.Unsupported -> fr.messenfeur.core.ffi.ContentKind.OTHER
    is MessageContent.Notice -> fr.messenfeur.core.ffi.ContentKind.TEXT
}

internal fun MessageContent.textOf(): String? = when (this) {
    is MessageContent.Poll -> question
    is MessageContent.Call -> null
    is MessageContent.Payment -> note
    is MessageContent.Text -> text
    is MessageContent.Media -> caption
    is MessageContent.Unsupported -> description
    is MessageContent.Ephemeral -> null
    is MessageContent.Notice -> text
}

/** The send and record buttons: a light periwinkle on dark surfaces, the brand blue on light ones. */
@Composable
internal fun sendContainerColor(): androidx.compose.ui.graphics.Color {
    val colors = MaterialTheme.colorScheme
    return if (colors.surface.luminance() < 0.5f) colors.primaryFixedDim else colors.primary
}

@Composable
internal fun sendContentColor(): androidx.compose.ui.graphics.Color {
    val colors = MaterialTheme.colorScheme
    return if (colors.surface.luminance() < 0.5f) colors.onPrimaryFixed else colors.onPrimary
}
