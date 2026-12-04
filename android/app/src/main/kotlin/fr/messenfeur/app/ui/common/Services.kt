package fr.messenfeur.app.ui.common

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.StickyNote2
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import fr.messenfeur.app.R
import fr.messenfeur.core.ffi.ContentKind
import fr.messenfeur.core.ffi.ConversationKind
import fr.messenfeur.core.ffi.ConversationSummaryRecord
import fr.messenfeur.core.ffi.ConversationRef
import fr.messenfeur.core.ffi.MessageContent
import fr.messenfeur.core.ffi.ParticipantRecord
import fr.messenfeur.core.ffi.ServiceKind
import fr.messenfeur.designsystem.ServiceStyle

val ServiceKind.style: ServiceStyle
    get() = when (this) {
        ServiceKind.INSTAGRAM -> ServiceStyle.Instagram
        ServiceKind.MESSENGER -> ServiceStyle.Messenger
        ServiceKind.SIGNAL -> ServiceStyle.Signal
        ServiceKind.TELEGRAM -> ServiceStyle.Telegram
        ServiceKind.WHATS_APP -> ServiceStyle.WhatsApp
        ServiceKind.SMS -> ServiceStyle.Sms
    }

@get:StringRes
val ServiceKind.labelRes: Int
    get() = when (this) {
        ServiceKind.INSTAGRAM -> R.string.service_instagram
        ServiceKind.MESSENGER -> R.string.service_messenger
        ServiceKind.SIGNAL -> R.string.service_signal
        ServiceKind.TELEGRAM -> R.string.service_telegram
        ServiceKind.WHATS_APP -> R.string.service_whatsapp
        ServiceKind.SMS -> R.string.service_sms
    }

/** The service, read from the account id (`service:id`). */
val ConversationRef.service: ServiceKind?
    get() = when (accountId.substringBefore(':')) {
        "instagram" -> ServiceKind.INSTAGRAM
        "messenger" -> ServiceKind.MESSENGER
        "signal" -> ServiceKind.SIGNAL
        "telegram" -> ServiceKind.TELEGRAM
        "whatsapp" -> ServiceKind.WHATS_APP
        "sms" -> ServiceKind.SMS
        else -> null
    }

fun ParticipantRecord.label(): String = displayName ?: handle ?: remoteId

/** The other person's picture in a direct conversation. Groups and Note to Self draw their own mark. */
val ConversationSummaryRecord.avatarUrl: String?
    get() = if (kind == ConversationKind.DIRECT && !noteToSelf) participants.singleOrNull()?.photoUrl else null

/** The person's profile picture, else the photo of the phone's contact with their number. */
val ParticipantRecord.photoUrl: String?
    get() = avatarUrl ?: fr.messenfeur.app.media.ContactPhotos.reference(handle ?: remoteId)

@get:StringRes
val ContentKind.labelRes: Int
    get() = when (this) {
        ContentKind.TEXT, ContentKind.NOTICE, ContentKind.OTHER -> R.string.content_other
        ContentKind.PHOTO -> R.string.content_photo
        ContentKind.VIDEO -> R.string.content_video
        ContentKind.VOICE -> R.string.content_voice
        ContentKind.AUDIO -> R.string.content_audio
        ContentKind.GIF -> R.string.content_gif
        ContentKind.STICKER -> R.string.content_sticker
        ContentKind.LINK -> R.string.content_link
        ContentKind.FILE -> R.string.content_file
        ContentKind.EPHEMERAL_PHOTO -> R.string.content_ephemeral_photo
        ContentKind.EPHEMERAL_VIDEO -> R.string.content_ephemeral_video
        ContentKind.POLL -> R.string.content_poll
        ContentKind.CALL -> R.string.content_call
        ContentKind.PAYMENT -> R.string.content_payment
        ContentKind.EVENT -> R.string.event_other_short
    }

/** One line for lists and notifications: the text when there is some, else what the message is. */
fun previewLine(context: Context, kind: ContentKind?, text: String?): String =
    text?.takeIf(String::isNotBlank) ?: kind?.let { context.getString(it.labelRes) }.orEmpty()

fun MessageContent.previewText(context: Context): String = when (this) {
    is MessageContent.Text -> text
    is MessageContent.Media -> previewLine(context, attachments.firstOrNull()?.kind ?: ContentKind.FILE, caption)
    is MessageContent.Ephemeral -> context.getString(if (video) R.string.content_ephemeral_video else R.string.content_ephemeral_photo)
    is MessageContent.Notice -> text
    is MessageContent.Unsupported -> previewLine(context, ContentKind.OTHER, description)
    is MessageContent.Poll -> context.getString(R.string.content_poll) + " · " + question
    is MessageContent.Call -> context.getString(if (video) R.string.call_video else R.string.call_voice)
    is MessageContent.Payment -> previewLine(context, ContentKind.PAYMENT, note)
    is MessageContent.Event -> eventText(context, kind, actor, false, people, value, null)
}

/** Services whose messages the core sends itself, with replies, reactions and media. */
val ServiceKind.sendsThroughCore: Boolean
    get() = this != ServiceKind.SMS

/** The conversation's name as shown: the account's conversation with itself is Note to Self. */
/** Signal's Note to Self shows a note instead of the account's photo or initials. */
val ConversationSummaryRecord.avatarIcon: ImageVector?
    get() = if (noteToSelf) Icons.Rounded.StickyNote2 else null

val ConversationSummaryRecord.shownTitle: String
    @Composable @ReadOnlyComposable get() = if (noteToSelf) stringResource(R.string.conversation_note_to_self) else title
