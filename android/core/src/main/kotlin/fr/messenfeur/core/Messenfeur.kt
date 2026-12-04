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
import fr.messenfeur.core.ffi.TelegramLoginStep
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
import kotlinx.coroutines.launch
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

    fun inbox(filter: InboxFilterRecord, query: String?, archived: Boolean = false, space: String? = null): Flow<List<ConversationSummaryRecord>> =
        refreshedOn({ it is CoreChange.Inbox || it is CoreChange.Accounts }) { core.spaceInbox(filter, query, archived, space) }

    // Spaces

    /** Spaces in the person's order, with their unread conversations. */
    val spaces: Flow<List<fr.messenfeur.core.ffi.SpaceRecord>>
        get() = refreshedOn({ it is CoreChange.Spaces || it is CoreChange.Inbox }) { core.spaces() }

    suspend fun saveSpace(id: String?, name: String, symbol: String, color: UInt): fr.messenfeur.core.ffi.SpaceRecord =
        io { core.saveSpace(id, name, symbol, color) }

    suspend fun deleteSpace(id: String) = io { core.deleteSpace(id) }

    suspend fun orderSpaces(ids: List<String>) = io { core.orderSpaces(ids) }

    suspend fun setConversationSpace(reference: ConversationRef, space: String?) = io { core.setConversationSpace(reference, space) }

    // Appearance

    /** Themes, palettes and wallpapers to choose from. */
    val appearanceCatalog: Flow<fr.messenfeur.core.ffi.AppearanceCatalogRecord>
        get() = refreshedOn({ it is CoreChange.Appearance }) { core.appearanceCatalog() }

    fun appearance(reference: ConversationRef): Flow<fr.messenfeur.core.ffi.ConversationAppearanceRecord> =
        refreshedOn({ it is CoreChange.Appearance && it.reference == reference }) { core.conversationAppearance(reference) }

    suspend fun setAppearance(reference: ConversationRef, theme: String?, palette: String?, wallpaper: String?) =
        io { core.setConversationAppearance(reference, theme, palette, wallpaper) }

    /** Loads Instagram's themes again when they are old; true when they changed. */
    suspend fun refreshInstagramThemes(force: Boolean = false): Boolean = io {
        core.refreshInstagramThemes(force).also { changed -> if (changed) changeFlow.tryEmit(CoreChange.Appearance(ConversationRef("", ""))) }
    }

    suspend fun setSharedTheme(reference: ConversationRef, theme: String) = io { core.setSharedTheme(reference, theme) }

    suspend fun setWallpaperDim(reference: ConversationRef, dim: Boolean) = io { core.setWallpaperDim(reference, dim) }

    suspend fun refreshSharedTheme(reference: ConversationRef) = io { core.refreshSharedTheme(reference) }

    suspend fun addWallpaperPhoto(data: ByteArray, mimeType: String): String = io { core.addWallpaperPhoto(data, mimeType) }

    suspend fun keepWallpaperImage(id: String, data: ByteArray, mimeType: String) = io { core.keepWallpaperImage(id, data, mimeType) }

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

    /** Blocks the sender of a Signal message request and deletes it. */
    suspend fun blockRequest(reference: ConversationRef) = io { core.blockRequest(reference) }

    // Signal: polls, people, groups and calls.

    suspend fun sendPoll(reference: ConversationRef, question: String, options: List<String>, multiple: Boolean): MessageRecord =
        io { core.sendPoll(reference, question, options, multiple) }

    suspend fun votePoll(messageId: String, options: List<Int>) = io { core.votePoll(messageId, options.map(Int::toUInt)) }

    suspend fun endPoll(messageId: String) = io { core.endPoll(messageId) }

    /** Someone on Signal, by phone number (international format) or username. */
    suspend fun signalFind(accountId: String, query: String): ContactRecord? = io { core.signalFind(accountId, query) }

    suspend fun signalCreateGroup(accountId: String, title: String, people: List<ContactRecord>, avatar: ByteArray?): ConversationRef =
        io { core.signalCreateGroup(accountId, title, people, avatar) }

    suspend fun signalGroup(reference: ConversationRef): fr.messenfeur.core.ffi.GroupDetailsRecord = io { core.signalGroup(reference) }

    suspend fun signalEditGroup(reference: ConversationRef, change: fr.messenfeur.core.ffi.GroupChangeRecord) =
        io { core.signalEditGroup(reference, change) }

    suspend fun signalCallSend(accountId: String, peer: String, device: UInt?, callId: ULong, kind: fr.messenfeur.core.ffi.CallSignalKind) =
        io { core.signalCallSend(accountId, peer, device, callId, kind) }

    suspend fun signalCallIdentities(accountId: String, peer: String): fr.messenfeur.core.ffi.CallIdentitiesRecord =
        io { core.signalCallIdentities(accountId, peer) }

    suspend fun signalCallRelays(accountId: String): List<fr.messenfeur.core.ffi.TurnRelayRecord> = io { core.signalCallRelays(accountId) }

    suspend fun signalRecordCall(accountId: String, peer: String, callId: ULong, video: Boolean, incoming: Boolean, answered: Boolean, declined: Boolean, atMs: Long) =
        io { core.signalRecordCall(accountId, peer, callId, video, incoming, answered, declined, atMs) }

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
    /** Stickers to send in this conversation (Instagram, Telegram, WhatsApp's recent ones). */
    suspend fun stickerTray(reference: ConversationRef): List<StickerPackRecord> = io { core.stickerTray(reference) }

    suspend fun sendSticker(reference: ConversationRef, sticker: StickerRecord, replyTo: String? = null): MessageRecord =
        io { core.sendSticker(reference, sticker, replyTo) }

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

    /** Advances the Messenger sign-in with the fields of the current step. */
    suspend fun messengerLogin(input: Map<String, String>): LoginProgressRecord = io { core.messengerLogin(input) }

    suspend fun cancelMessengerLogin() = io { core.messengerLoginCancel() }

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

    // Signal

    /**
     * Starts linking Messenfeur as a new device of a Signal account. Returns the
     * `sgnl://linkdevice` address to show as a QR code or open in Signal on this phone.
     */
    suspend fun signalLinkBegin(deviceName: String): String = io { core.signalLinkBegin(deviceName) }

    /** Waits until the link is confirmed in Signal (up to 15 minutes). */
    suspend fun signalLinkFinish(): AccountRecord = io { core.signalLinkFinish() }

    suspend fun signalLinkCancel() = io { core.signalLinkCancel() }

    /** Asks Signal for a code to register this number with Messenfeur as its primary device. */
    suspend fun signalRegister(phoneNumber: String, captcha: String?, voice: Boolean) =
        io { core.signalRegister(phoneNumber, captcha, voice) }

    suspend fun signalConfirm(code: String): AccountRecord = io { core.signalConfirm(code) }

    /** Opens the stored Signal accounts; messages then arrive through [changes]. */
    suspend fun connectSignal() = io { core.connectSignal() }

    suspend fun signalContacts(accountId: String): List<ContactRecord> = io { core.signalContacts(accountId) }

    suspend fun signalConversationWith(accountId: String, contact: ContactRecord): ConversationRef =
        io { core.signalConversationWith(accountId, contact) }

    // Telegram

    /** Gives the app's Telegram API credentials; Telegram stays unavailable without them. */
    fun telegramConfigure(apiId: Int, apiHash: String) = core.telegramConfigure(apiId, apiHash)

    /** Whether this build can use Telegram (TDLib shipped, API credentials set). */
    val telegramAvailable: Boolean get() = core.telegramAvailable()

    suspend fun telegramLoginBegin(): TelegramLoginStep = io { core.telegramLoginBegin() }

    suspend fun telegramLoginPhone(phoneNumber: String): TelegramLoginStep = io { core.telegramLoginPhone(phoneNumber) }

    suspend fun telegramLoginCode(code: String): TelegramLoginStep = io { core.telegramLoginCode(code) }

    suspend fun telegramLoginPassword(password: String): TelegramLoginStep = io { core.telegramLoginPassword(password) }

    suspend fun telegramLoginResend(): TelegramLoginStep = io { core.telegramLoginResend() }

    suspend fun telegramLoginCancel() = io { core.telegramLoginCancel() }

    /** Opens the stored Telegram accounts; TDLib keeps them in sync. */
    suspend fun connectTelegram() = io { core.connectTelegram() }

    suspend fun telegramSearch(accountId: String, query: String): List<ContactRecord> = io { core.telegramSearch(accountId, query) }

    suspend fun telegramConversationWith(accountId: String, contact: ContactRecord): ConversationRef =
        io { core.telegramConversationWith(accountId, contact) }

    suspend fun telegramCreateGroup(accountId: String, title: String, people: List<ContactRecord>): ConversationRef =
        io { core.telegramCreateGroup(accountId, title, people) }

    // WhatsApp

    /** Starts linking as a device: a QR code, or with [phoneNumber] a code to type on the phone. */
    suspend fun whatsappLinkBegin(phoneNumber: String?): fr.messenfeur.core.ffi.WhatsAppLinkStep = io { core.whatsappLinkBegin(phoneNumber) }

    /** The next linking step: a new QR code, the linked account, or a failure (waits up to 30 s). */
    suspend fun whatsappLinkWait(): fr.messenfeur.core.ffi.WhatsAppLinkStep = io { core.whatsappLinkWait() }

    suspend fun whatsappLinkCancel() = io { core.whatsappLinkCancel() }

    /** Connects the linked WhatsApp accounts in the background. */
    suspend fun connectWhatsApp() = io { core.connectWhatsapp() }

    suspend fun whatsappSearch(accountId: String, query: String): List<ContactRecord> = io { core.whatsappSearch(accountId, query) }

    suspend fun whatsappConversationWith(accountId: String, contact: ContactRecord): ConversationRef =
        io { core.whatsappConversationWith(accountId, contact) }

    suspend fun whatsappCreateGroup(accountId: String, title: String, people: List<ContactRecord>): ConversationRef =
        io { core.whatsappCreateGroup(accountId, title, people) }

    // Groups, on every service that has them

    suspend fun groupDetails(reference: ConversationRef): fr.messenfeur.core.ffi.GroupDetailsRecord = io { core.groupDetails(reference) }

    suspend fun editGroup(reference: ConversationRef, change: fr.messenfeur.core.ffi.GroupChangeRecord) = io { core.editGroup(reference, change) }

    /** The bytes of an encrypted attachment or picture, in memory only. Blocks on the network. */
    fun loadMediaBlocking(reference: String): ByteArray = core.loadMedia(reference)

    /** Records the levels measured for the voice message at [position] of a message. */
    suspend fun setWaveform(messageId: String, position: Int, levels: ByteArray) =
        io { core.setWaveform(messageId, position.toUInt(), levels) }

    suspend fun setTyping(reference: ConversationRef, typing: Boolean) = io { core.setTyping(reference, typing) }

    /** Seconds after which new messages disappear, 0 when they stay. */
    fun disappearingTimer(reference: ConversationRef): Flow<UInt> =
        refreshedOn({ it is CoreChange.Conversation && it.reference == reference }) { core.disappearingTimer(reference) }

    suspend fun setDisappearingTimer(reference: ConversationRef, seconds: UInt) = io { core.setDisappearingTimer(reference, seconds) }

    /** Who is typing in this conversation, by participant id. */
    fun typing(reference: ConversationRef): Flow<Set<String>> = kotlinx.coroutines.flow.channelFlow {
        val active = mutableMapOf<String, kotlinx.coroutines.Job>()
        send(emptySet())
        changes.collect { change ->
            if (change is CoreChange.Typing && change.reference == reference) {
                active.remove(change.participant)?.cancel()
                if (change.active) {
                    // Signal repeats "typing" every few seconds; it stops on its own after 15.
                    active[change.participant] = launch {
                        kotlinx.coroutines.delay(15_000)
                        active.remove(change.participant)
                        send(active.keys.toSet())
                    }
                }
                send(active.keys.toSet())
            }
            if (change is CoreChange.Incoming && change.reference == reference) {
                active.values.forEach { it.cancel() }
                active.clear()
                send(emptySet())
            }
        }
    }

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
            // Messenfeur's database and the Signal stores next to it (messenfeur-signal-*.db).
            context.noBackupFilesDir.listFiles { file -> file.name.startsWith("messenfeur") }?.forEach(File::delete)
        }
    }
}

/** The database key can no longer be decrypted (Keystore reset, restored data). */
class DatabaseUnreadableException(cause: Throwable) : Exception("The database key cannot be decrypted", cause)
