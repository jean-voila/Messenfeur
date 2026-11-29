package fr.messenfeur.core

import android.content.Context
import fr.messenfeur.core.ffi.AccountRecord
import fr.messenfeur.core.ffi.AccountStatus
import fr.messenfeur.core.ffi.AttachmentRecord
import fr.messenfeur.core.ffi.StickerPackRecord
import fr.messenfeur.core.ffi.StickerRecord
import fr.messenfeur.core.ffi.ContactRecord
import fr.messenfeur.core.ffi.ConversationRef
import fr.messenfeur.core.ffi.ConversationSummaryRecord
import fr.messenfeur.core.ffi.CoreChange
import fr.messenfeur.core.ffi.CoreObserver
import fr.messenfeur.core.ffi.InboxFilterRecord
import fr.messenfeur.core.ffi.LoginProgressRecord
import fr.messenfeur.core.ffi.MessageRecord
import fr.messenfeur.core.ffi.OutgoingMedia
import fr.messenfeur.core.ffi.MessenfeurCore
import fr.messenfeur.core.ffi.OutgoingResult
import fr.messenfeur.core.ffi.PlatformConversation
import fr.messenfeur.core.ffi.PlatformMessage
import fr.messenfeur.core.ffi.PlatformTransport
import fr.messenfeur.core.ffi.ServiceCapabilities
import fr.messenfeur.core.ffi.ServiceKind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.withContext
import java.io.File

/**
 * The app's single access point to the Rust core. Every call runs off the main thread;
 * reads are exposed as flows that refresh when the core reports a change.
 */
class Messenfeur private constructor(private val core: MessenfeurCore) {

    private val changeFlow = MutableSharedFlow<CoreChange>(
        extraBufferCapacity = 64,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )

    /** Every change the core reports, from any thread. */
    val changes: SharedFlow<CoreChange> = changeFlow.asSharedFlow()

    init {
        core.addObserver(object : CoreObserver {
            override fun onChange(change: CoreChange) {
                changeFlow.tryEmit(change)
            }
        })
    }

    fun inbox(filter: InboxFilterRecord, query: String?, archived: Boolean = false): Flow<List<ConversationSummaryRecord>> =
        refreshedOn({ it is CoreChange.Inbox || it is CoreChange.Accounts }) { core.inbox(filter, query, archived) }

    /** Message requests of every account, newest first. */
    val messageRequests: Flow<List<ConversationSummaryRecord>>
        get() = refreshedOn({ it is CoreChange.Inbox || it is CoreChange.Accounts }) { core.messageRequests() }

    suspend fun acceptRequest(reference: ConversationRef) = io { core.acceptRequest(reference) }

    /** Photos, videos and GIFs of a conversation, or its shared posts and links. */
    fun sharedContent(reference: ConversationRef, links: Boolean): Flow<List<MessageRecord>> =
        refreshedOn({ it is CoreChange.Conversation && it.reference == reference }) { core.sharedContent(reference, links) }

    suspend fun loadInstagramShare(accountId: String, url: String) = io { core.loadInstagramShare(accountId, url) }

    suspend fun setMuted(reference: ConversationRef, muted: Boolean) = io { core.setMuted(reference, muted) }

    suspend fun leaveGroup(reference: ConversationRef) = io { core.leaveGroup(reference) }

    suspend fun addToGroup(reference: ConversationRef, contacts: List<ContactRecord>) = io { core.addToGroup(reference, contacts) }

    suspend fun removeFromGroup(reference: ConversationRef, participant: String) = io { core.removeFromGroup(reference, participant) }

    suspend fun setBlocked(accountId: String, participant: String, blocked: Boolean) = io { core.setBlocked(accountId, participant, blocked) }

    suspend fun declineRequest(reference: ConversationRef) = io { core.declineRequest(reference) }

    fun conversation(reference: ConversationRef): Flow<ConversationSummaryRecord?> =
        refreshedOn({ it is CoreChange.Inbox }) { core.conversation(reference) }

    /** The latest [limit] messages, newest first. */
    fun messages(reference: ConversationRef, limit: UInt): Flow<List<MessageRecord>> =
        refreshedOn({ it is CoreChange.Conversation && it.reference == reference }) { core.messages(reference, null, limit) }

    val accounts: Flow<List<AccountRecord>>
        get() = refreshedOn({ it is CoreChange.Accounts }) { core.accounts() }

    fun capabilities(service: ServiceKind): ServiceCapabilities = core.capabilities(service)

    suspend fun sendText(reference: ConversationRef, text: String, replyTo: String? = null): MessageRecord =
        io { core.sendText(reference, text, replyTo) }

    suspend fun sendMedia(reference: ConversationRef, media: OutgoingMedia, replyTo: String? = null): MessageRecord =
        io { core.sendMedia(reference, media, replyTo) }

    /** Loads the next page of older conversations; returns whether more remain. */
    suspend fun loadMoreConversations(): Boolean = io { core.loadMoreConversations() }

    /** Loads the first page of message requests from the services. */
    suspend fun loadMessageRequests() = io { core.loadMessageRequests() }

    /** The sticker packs the Instagram account can send. */
    suspend fun instagramStickerTray(accountId: String): List<StickerPackRecord> = io { core.instagramStickerTray(accountId) }

    suspend fun sendInstagramSticker(reference: ConversationRef, sticker: StickerRecord, replyTo: String? = null): MessageRecord =
        io { core.sendInstagramSticker(reference, sticker, replyTo) }

    /** Counts one opening of an ephemeral photo or video and returns it, or `null` if it is gone. */
    suspend fun openEphemeral(messageId: String): AttachmentRecord? = io { core.openEphemeral(messageId) }

    /** Sets the account's reaction, or removes it with `null`. */
    suspend fun react(messageId: String, emoji: String?) = io { core.react(messageId, emoji) }

    suspend fun unsend(messageId: String) = io { core.unsend(messageId) }

    suspend fun editMessage(messageId: String, text: String) = io { core.editMessage(messageId, text) }

    suspend fun instagramCreateGroup(accountId: String, contacts: List<ContactRecord>): ConversationRef =
        io { core.instagramCreateGroup(accountId, contacts) }

    suspend fun renameGroup(reference: ConversationRef, title: String) = io { core.renameGroup(reference, title) }

    suspend fun retry(messageId: String) = io { core.retry(messageId) }

    suspend fun markRead(reference: ConversationRef) = io { core.markRead(reference) }

    suspend fun setFlags(reference: ConversationRef, pinned: Boolean, muted: Boolean, archived: Boolean) =
        io { core.setConversationFlags(reference, pinned, muted, archived) }

    suspend fun deleteLocalMessage(messageId: String) = io { core.deleteLocalMessage(messageId) }

    // Instagram

    /** Advances the Instagram sign-in with the fields of the current step. */
    suspend fun instagramLogin(input: Map<String, String>): LoginProgressRecord = io { core.instagramLogin(input) }

    suspend fun cancelInstagramLogin() = io { core.instagramLoginCancel() }

    /** Opens the stored Instagram sessions; messages then arrive through [changes]. */
    suspend fun connectInstagram() = io { core.connectInstagram() }

    /** Signs out of the service and deletes the account's local data. */
    suspend fun signOut(accountId: String) = io { core.signOut(accountId) }

    suspend fun instagramSearch(accountId: String, query: String): List<ContactRecord> = io { core.instagramSearch(accountId, query) }

    /** The existing conversation with [contact], or null if they never wrote to each other. */
    suspend fun instagramConversationWith(accountId: String, contact: ContactRecord): ConversationRef? =
        io { core.instagramConversationWith(accountId, contact) }

    suspend fun instagramStartConversation(accountId: String, contact: ContactRecord, text: String): ConversationRef =
        io { core.instagramStartConversation(accountId, contact, text) }

    /** Reconnects the services' real-time streams now (network back). */
    fun reconnect() = core.reconnect()

    /** Fetches older messages of a conversation from its service. */
    suspend fun loadOlderMessages(reference: ConversationRef): UInt = io { core.loadOlderMessages(reference) }

    // Platform services

    fun registerTransport(service: ServiceKind, transport: PlatformTransport) = core.registerTransport(service, transport)

    suspend fun upsertPlatformAccount(service: ServiceKind, localId: String, displayName: String, handle: String?, status: AccountStatus): AccountRecord =
        io { core.upsertPlatformAccount(service, localId, displayName, handle, status) }

    suspend fun removeAccount(accountId: String) = io { core.removeAccount(accountId) }

    suspend fun importConversations(accountId: String, conversations: List<PlatformConversation>) =
        io { core.importPlatformConversations(accountId, conversations) }

    suspend fun importMessages(reference: ConversationRef, messages: List<PlatformMessage>): UInt =
        io { core.importPlatformMessages(reference, messages) }

    /** Synchronous on purpose: called by transports right after their platform store answers. */
    fun linkOutgoing(messageId: String, remoteId: String) = core.linkOutgoing(messageId, remoteId)

    /** Synchronous on purpose: transports report from broadcast receivers and callbacks. */
    fun reportOutgoing(messageId: String, result: OutgoingResult) = core.reportOutgoing(messageId, result)

    suspend fun resumeOutgoing() = io { core.resumeOutgoing() }

    suspend fun inboxSnapshot(filter: InboxFilterRecord): List<ConversationSummaryRecord> = io { core.inbox(filter, null, false) }

    suspend fun conversationSnapshot(reference: ConversationRef): ConversationSummaryRecord? = io { core.conversation(reference) }

    suspend fun latestMessages(reference: ConversationRef, limit: UInt): List<MessageRecord> = io { core.messages(reference, null, limit) }

    private fun <T> refreshedOn(isRelevant: (CoreChange) -> Boolean, read: () -> T): Flow<T> =
        changes.filter(isRelevant)
            .map { }
            .onStart { emit(Unit) }
            .conflate()
            .map { read() }
            .flowOn(Dispatchers.IO)

    private suspend fun <T> io(block: () -> T): T = withContext(Dispatchers.IO) { block() }

    companion object {
        private const val DATABASE = "messenfeur.db"

        /**
         * Opens the encrypted database. Throws [DatabaseUnreadableException] if the key cannot be
         * decrypted any more, in which case the only way forward is [resetLocalData].
         */
        fun open(context: Context): Messenfeur {
            val key = DatabaseKey.load(context)
            try {
                val path = File(context.noBackupFilesDir, DATABASE).absolutePath
                val locale = context.resources.configuration.locales[0].let { "${it.language}_${it.country}" }
                return Messenfeur(MessenfeurCore.open(path, key, locale))
            } finally {
                key.fill(0)
            }
        }

        /** Deletes the database and its key. Messages kept by the services stay there. */
        fun resetLocalData(context: Context) {
            DatabaseKey.destroy(context)
            context.noBackupFilesDir.listFiles { file -> file.name.startsWith(DATABASE) }?.forEach(File::delete)
        }
    }
}

/** The database key can no longer be decrypted (Keystore reset, restored data). */
class DatabaseUnreadableException(cause: Throwable) : Exception("The database key cannot be decrypted", cause)
