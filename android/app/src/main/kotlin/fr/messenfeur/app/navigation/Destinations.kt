package fr.messenfeur.app.navigation

import androidx.navigation3.runtime.NavKey
import fr.messenfeur.core.ffi.ConversationRef
import kotlinx.serialization.Serializable

@Serializable
data object Inbox : NavKey

@Serializable
data object Archive : NavKey

@Serializable
data class Conversation(val accountId: String, val remoteId: String, val draft: String? = null) : NavKey {
    val reference: ConversationRef get() = ConversationRef(accountId, remoteId)
}

@Serializable
data object NewConversation : NavKey

@Serializable
data object Settings : NavKey

fun ConversationRef.destination(draft: String? = null) = Conversation(accountId, remoteId, draft)

@Serializable
data object InstagramLogin : NavKey

@Serializable
data object MessengerLogin : NavKey

@Serializable
data object SignalLogin : NavKey

@Serializable
data object TelegramLogin : NavKey

@Serializable
data object WhatsAppLogin : NavKey

@Serializable
data object MessageRequests : NavKey

@Serializable
data class ConversationDetails(val accountId: String, val remoteId: String) : NavKey {
    val reference: ConversationRef get() = ConversationRef(accountId, remoteId)
}

@Serializable
data class InstagramShare(val accountId: String, val url: String) : NavKey

@Serializable
data class ConversationAppearance(val accountId: String, val remoteId: String) : NavKey {
    val reference: ConversationRef get() = ConversationRef(accountId, remoteId)
}

@Serializable
data object Spaces : NavKey
