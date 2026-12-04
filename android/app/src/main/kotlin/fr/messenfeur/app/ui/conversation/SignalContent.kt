package fr.messenfeur.app.ui.conversation

import fr.messenfeur.app.ui.common.ConfirmButton
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.CallMade
import androidx.compose.material.icons.automirrored.rounded.CallMissed
import androidx.compose.material.icons.automirrored.rounded.CallReceived
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Call
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Payments
import androidx.compose.material.icons.rounded.Poll
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import fr.messenfeur.app.R
import fr.messenfeur.core.ffi.CallOutcomeRecord
import fr.messenfeur.core.ffi.MessageContent
import fr.messenfeur.core.ffi.PaymentKindRecord

/**
 * A poll: its question, its options with how many chose each, and the account's choice. Each
 * option is one rounded row that fills with its share of the votes. Until the poll ends a tap
 * votes (or takes the vote back); its author may end it.
 */
@Composable
internal fun PollBubble(poll: MessageContent.Poll, mine: Boolean, onVote: (List<Int>) -> Unit, onEnd: () -> Unit) {
    val total = poll.options.sumOf { it.voters.size }
    val chosen = poll.options.mapIndexedNotNull { index, option -> index.takeIf { option.voters.contains(null) } }
    val accent = LocalContentColor.current
    val secondary = accent.copy(alpha = 0.72f)
    var confirmEnd by remember { mutableStateOf(false) }
    Column(
        Modifier.widthIn(min = 240.dp, max = 300.dp).animateContentSize(),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.Poll, null, tint = secondary, modifier = Modifier.size(14.dp))
            Spacer(Modifier.width(6.dp))
            Text(
                stringResource(
                    when {
                        poll.ended -> R.string.poll_final
                        poll.multiple -> R.string.poll_choose_several
                        else -> R.string.poll_choose_one
                    },
                ),
                style = MaterialTheme.typography.labelMedium,
                color = secondary,
            )
        }
        Text(
            poll.question,
            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
            modifier = Modifier.padding(bottom = 4.dp),
        )
        poll.options.forEachIndexed { index, option ->
            val count = option.voters.size
            val fraction by animateFloatAsState(
                if (total == 0) 0f else count.toFloat() / total,
                MaterialTheme.motionScheme.defaultSpatialSpec(),
                label = "Poll option",
            )
            val selected = index in chosen
            val votes = pluralStringResource(R.plurals.poll_votes, count, count)
            val description = if (selected) stringResource(R.string.poll_voted_option, option.text, votes)
                else stringResource(R.string.poll_option_votes, option.text, votes)
            Box(
                Modifier
                    .fillMaxWidth()
                    .clip(PollOptionShape)
                    .background(accent.copy(alpha = 0.07f))
                    .selectable(
                        selected = selected,
                        enabled = !poll.ended,
                        role = if (poll.multiple) Role.Checkbox else Role.RadioButton,
                        onClick = {
                            val next = when {
                                poll.multiple && selected -> chosen - index
                                poll.multiple -> chosen + index
                                selected -> emptyList()
                                else -> listOf(index)
                            }
                            onVote(next)
                        },
                    )
                    .semantics { contentDescription = description },
            ) {
                // The option's share of the votes, behind its row.
                Box(Modifier.matchParentSize()) {
                    Box(
                        Modifier
                            .fillMaxHeight()
                            .fillMaxWidth(fraction)
                            .background(accent.copy(alpha = if (selected) 0.24f else 0.12f)),
                    )
                }
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 44.dp).padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    PollMark(selected = selected, multiple = poll.multiple, ended = poll.ended, accent = accent)
                    Spacer(Modifier.width(10.dp))
                    Text(
                        option.text,
                        style = androidx.compose.ui.text.TextStyle.Default.merge(fr.messenfeur.designsystem.BubbleTextStyle)
                            .copy(fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal),
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        "$count",
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                        color = if (selected) accent else secondary,
                    )
                }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.heightIn(min = 32.dp)) {
            Text(
                pluralStringResource(R.plurals.poll_votes, total, total),
                style = MaterialTheme.typography.labelMedium,
                color = secondary,
                modifier = Modifier.weight(1f),
            )
            if (mine && !poll.ended) {
                TextButton(onClick = { confirmEnd = true }) { Text(stringResource(R.string.poll_end)) }
            }
        }
    }
    if (confirmEnd) {
        AlertDialog(
            onDismissRequest = { confirmEnd = false },
            text = { Text(stringResource(R.string.poll_end_confirm)) },
            confirmButton = { ConfirmButton(destructive = false, onClick = { confirmEnd = false; onEnd() }) { Text(stringResource(R.string.poll_end)) } },
            dismissButton = { TextButton(onClick = { confirmEnd = false }) { Text(stringResource(android.R.string.cancel)) } },
        )
    }
}

private val PollOptionShape = RoundedCornerShape(14.dp)

/** The option's mark: a circle for one answer, a rounded square for several; checked when chosen. */
@Composable
private fun PollMark(selected: Boolean, multiple: Boolean, ended: Boolean, accent: Color) {
    val shape = if (multiple) RoundedCornerShape(6.dp) else CircleShape
    val modifier = Modifier.size(20.dp).clip(shape)
    when {
        selected -> Box(modifier.background(accent), contentAlignment = Alignment.Center) {
            Icon(
                Icons.Rounded.Check,
                null,
                tint = if (accent.luminance() > 0.5f) Color(0xFF15161B) else Color.White,
                modifier = Modifier.size(14.dp),
            )
        }
        ended -> Spacer(Modifier.size(20.dp))
        else -> Box(modifier.border(2.dp, accent.copy(alpha = 0.55f), shape))
    }
}

/** A call in the transcript; a tap calls back. */
@Composable
internal fun CallBubble(call: MessageContent.Call, mine: Boolean, onCallBack: (() -> Unit)?) {
    val title = when {
        call.outcome == CallOutcomeRecord.DECLINED -> stringResource(R.string.call_declined)
        call.outcome == CallOutcomeRecord.MISSED && !mine -> stringResource(if (call.video) R.string.call_missed_video else R.string.call_missed_voice)
        mine -> stringResource(if (call.video) R.string.call_outgoing_video else R.string.call_outgoing_voice)
        else -> stringResource(if (call.video) R.string.call_incoming_video else R.string.call_incoming_voice)
    }
    val icon = when {
        call.outcome != CallOutcomeRecord.ANSWERED && !mine -> Icons.AutoMirrored.Rounded.CallMissed
        mine -> Icons.AutoMirrored.Rounded.CallMade
        else -> Icons.AutoMirrored.Rounded.CallReceived
    }
    val missed = call.outcome != CallOutcomeRecord.ANSWERED && !mine
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.widthIn(min = 200.dp)) {
        Surface(shape = CircleShape, color = if (missed) MaterialTheme.colorScheme.errorContainer else LocalContentColor.current.copy(alpha = 0.14f)) {
            Icon(
                icon,
                null,
                tint = if (missed) MaterialTheme.colorScheme.onErrorContainer else LocalContentColor.current,
                modifier = Modifier.padding(8.dp).size(20.dp),
            )
        }
        Column(Modifier.padding(start = 10.dp).weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            if (mine && call.outcome == CallOutcomeRecord.MISSED) {
                Text(stringResource(R.string.call_not_answered), style = MaterialTheme.typography.bodySmall)
            }
        }
        if (onCallBack != null) {
            fr.messenfeur.app.ui.common.CircleIconButton(onClick = onCallBack) {
                Icon(if (call.video) Icons.Rounded.Videocam else Icons.Rounded.Call, stringResource(R.string.call_back))
            }
        }
    }
}

/** A payment: who paid and the note. The amount is only readable by a wallet. */
@Composable
internal fun PaymentBubble(payment: MessageContent.Payment, mine: Boolean) {
    Row(verticalAlignment = Alignment.Top, modifier = Modifier.widthIn(min = 200.dp, max = 290.dp)) {
        Icon(Icons.Rounded.Payments, null, modifier = Modifier.padding(top = 2.dp).size(22.dp))
        Column(Modifier.padding(start = 10.dp)) {
            when (payment.kind) {
                PaymentKindRecord.PAYMENT -> {
                    Text(
                        stringResource(if (mine) R.string.payment_sent_title else R.string.payment_title),
                        style = MaterialTheme.typography.titleSmall,
                    )
                    payment.note?.let { Text(it, style = fr.messenfeur.designsystem.BubbleTextStyle, modifier = Modifier.padding(top = 2.dp)) }
                    Text(stringResource(R.string.payment_amount_hidden), style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 4.dp))
                }
                PaymentKindRecord.ACTIVATION_REQUEST -> Text(
                    stringResource(if (mine) R.string.payment_activation_request_mine else R.string.payment_activation_request),
                    style = MaterialTheme.typography.titleSmall,
                )
                PaymentKindRecord.ACTIVATED -> Text(stringResource(R.string.payment_activated), style = MaterialTheme.typography.titleSmall)
            }
        }
    }
}

/** Writes a poll: a question, two to ten options, and whether several answers are allowed. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PollComposerSheet(onDismiss: () -> Unit, onSend: (String, List<String>, Boolean) -> Unit) {
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var question by remember { mutableStateOf("") }
    val options = remember { mutableStateListOf("", "") }
    var multiple by remember { mutableStateOf(false) }
    val ready = question.isNotBlank() && options.count(String::isNotBlank) >= 2
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = state) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp)
                .navigationBarsPadding()
                .imePadding(),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(stringResource(R.string.poll_new_title), style = MaterialTheme.typography.headlineSmall)
            OutlinedTextField(
                value = question,
                onValueChange = { question = it.take(200) },
                label = { Text(stringResource(R.string.poll_question)) },
                modifier = Modifier.fillMaxWidth(),
            )
            options.forEachIndexed { index, option ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = option,
                        onValueChange = { options[index] = it.take(100) },
                        label = { Text(stringResource(R.string.poll_option, index + 1)) },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    AnimatedVisibility(options.size > 2, enter = fadeIn(), exit = fadeOut()) {
                        IconButton(onClick = { options.removeAt(index) }) {
                            Icon(Icons.Rounded.Close, stringResource(R.string.poll_remove_option, index + 1))
                        }
                    }
                }
            }
            AnimatedVisibility(options.size < 10, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
                TextButton(onClick = { options.add("") }) {
                    Icon(Icons.Rounded.Add, null)
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.poll_add_option))
                }
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { multiple = !multiple }.padding(vertical = 6.dp),
            ) {
                Text(stringResource(R.string.poll_allow_multiple), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                Switch(checked = multiple, onCheckedChange = { multiple = it })
            }
            Button(
                onClick = { onSend(question.trim(), options.map(String::trim).filter(String::isNotEmpty), multiple) },
                enabled = ready,
                modifier = Modifier.fillMaxWidth().padding(bottom = 16.dp),
            ) {
                Text(stringResource(R.string.poll_send))
            }
        }
    }
}
