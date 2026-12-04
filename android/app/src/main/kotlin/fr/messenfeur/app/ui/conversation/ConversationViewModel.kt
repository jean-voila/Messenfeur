package fr.messenfeur.app.ui.conversation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import fr.messenfeur.app.ui.common.service
import fr.messenfeur.core.Messenfeur
import fr.messenfeur.core.ffi.ConversationRef
import fr.messenfeur.core.ffi.ConversationSummaryRecord
import fr.messenfeur.core.ffi.AttachmentRecord
import fr.messenfeur.core.ffi.MessageRecord
import fr.messenfeur.core.ffi.StickerPackRecord
import fr.messenfeur.core.ffi.StickerRecord
import fr.messenfeur.core.ffi.OutgoingMedia
import fr.messenfeur.core.ffi.ServiceCapabilities
import fr.messenfeur.core.ffi.ServiceKind
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class ConversationUiState(
    val conversation: ConversationSummaryRecord? = null,
    /** Newest first. */
    val messages: List<MessageRecord> = emptyList(),
    val loading: Boolean = true,
    val canLoadMore: Boolean = false,
)

@OptIn(ExperimentalCoroutinesApi::class)
class ConversationViewModel(
    private val messenfeur: Messenfeur,
    val reference: ConversationRef,
    private val onRead: (ConversationRef) -> Unit,
    /** Deletes the message from the platform store too (the SMS provider). */
    private val deleteFromPlatform: (MessageRecord) -> Unit = {},
) : ViewModel() {

    val service: ServiceKind = reference.service ?: ServiceKind.SMS
    val capabilities: ServiceCapabilities = messenfeur.capabilities(service)

    private val limit = MutableStateFlow(PAGE)

    val state: StateFlow<ConversationUiState> = combine(
        messenfeur.conversation(reference),
        limit.flatMapLatest { messenfeur.messages(reference, it.toUInt()) },
        limit,
    ) { conversation, messages, limit ->
        ConversationUiState(conversation, messages, loading = false, canLoadMore = messages.size >= limit)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ConversationUiState())

    private val fetching = MutableStateFlow(false)
    private var serviceExhausted = false

    init {
        // Services that keep the history (Instagram, Messenger) give the latest page when the
        // conversation opens; older pages come while scrolling up.
        if (service == ServiceKind.INSTAGRAM || service == ServiceKind.MESSENGER) fetchOlder()
    }

    fun loadMore() {
        if (state.value.canLoadMore) limit.value += PAGE else fetchOlder()
    }

    private fun fetchOlder() {
        if ((service != ServiceKind.INSTAGRAM && service != ServiceKind.MESSENGER) || serviceExhausted || fetching.value) return
        fetching.value = true
        viewModelScope.launch {
            val added = runCatching { messenfeur.loadOlderMessages(reference) }.getOrNull()
            if (added == 0u) serviceExhausted = true
            limit.value = maxOf(limit.value, state.value.messages.size + PAGE)
            fetching.value = false
        }
    }

    /** Who is typing, by participant id. */
    val typing: StateFlow<Set<String>> = messenfeur.typing(reference).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptySet())

    private var typingSentAt = 0L

    /** Tells the other side whether a message is being written, at most every 10 seconds. */
    fun composing(active: Boolean) {
        if (service != ServiceKind.SIGNAL && service != ServiceKind.TELEGRAM) return
        val now = System.currentTimeMillis()
        if (active && now - typingSentAt < 10_000) return
        if (!active && typingSentAt == 0L) return
        typingSentAt = if (active) now else 0L
        viewModelScope.launch { runCatching { messenfeur.setTyping(reference, active) } }
    }

    /** The message the next one answers. */
    val replyingTo = MutableStateFlow<MessageRecord?>(null)

    /** The message whose text the composer is changing. */
    val editing = MutableStateFlow<MessageRecord?>(null)

    private val _failures = MutableSharedFlow<String>(extraBufferCapacity = 4)

    /** What went wrong with an action, for a short message on screen. */
    val failures: SharedFlow<String> = _failures

    fun send(text: String) {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return
        val edited = editing.value
        if (edited != null) {
            editing.value = null
            attempt { messenfeur.editMessage(edited.id, trimmed) }
            return
        }
        val answered = replyingTo.value?.id
        replyingTo.value = null
        typingSentAt = 0L
        viewModelScope.launch { messenfeur.sendText(reference, trimmed, answered) }
    }

    /** Sends the composer's photos and videos, then its text, in that order. */
    fun sendDraft(media: List<OutgoingMedia>, text: String) {
        val trimmed = text.trim()
        var answered = replyingTo.value?.id
        replyingTo.value = null
        typingSentAt = 0L
        attempt {
            for (item in media) {
                messenfeur.sendMedia(reference, item, answered)
                answered = null
            }
            if (trimmed.isNotEmpty()) messenfeur.sendText(reference, trimmed, answered)
        }
    }

    fun sendMedia(media: OutgoingMedia) {
        val answered = replyingTo.value?.id
        replyingTo.value = null
        attempt { messenfeur.sendMedia(reference, media, answered) }
    }

    /** The account's sticker packs, loaded when the tray first opens. */
    val stickerPacks = MutableStateFlow<List<StickerPackRecord>?>(null)
    val stickersFailed = MutableStateFlow(false)

    fun loadStickers() {
        if (stickerPacks.value != null) return
        stickersFailed.value = false
        viewModelScope.launch {
            runCatching { messenfeur.stickerTray(reference) }
                .onSuccess { stickerPacks.value = it }
                .onFailure { stickersFailed.value = true }
        }
    }

    fun sendSticker(sticker: StickerRecord) {
        val answered = replyingTo.value?.id
        replyingTo.value = null
        attempt { messenfeur.sendSticker(reference, sticker, answered) }
    }

    /** Opens an ephemeral photo or video once, handing its media to [onOpened]. */
    fun openEphemeral(message: MessageRecord, onOpened: (AttachmentRecord?) -> Unit) = attempt {
        onOpened(messenfeur.openEphemeral(message.id))
    }

    /** Sets the account's reaction to [emoji], or removes it when it is already that one. */
    fun react(message: MessageRecord, emoji: String) {
        val mine = message.reactions.firstOrNull { it.senderRemoteId == null }?.emoji
        attempt { messenfeur.react(message.id, if (mine == emoji) null else emoji) }
    }

    fun unsend(message: MessageRecord) = attempt { messenfeur.unsend(message.id) }

    fun rename(title: String) = attempt { messenfeur.renameGroup(reference, title) }

    fun acceptRequest() = attempt { messenfeur.acceptRequest(reference) }

    fun blockRequest(onBlocked: () -> Unit) = attempt {
        messenfeur.blockRequest(reference)
        onBlocked()
    }

    fun sendPoll(question: String, options: List<String>, multiple: Boolean) = attempt {
        messenfeur.sendPoll(reference, question, options, multiple)
    }

    fun vote(message: MessageRecord, options: List<Int>) = attempt { messenfeur.votePoll(message.id, options) }

    fun endPoll(message: MessageRecord) = attempt { messenfeur.endPoll(message.id) }

    fun declineRequest(onDeclined: () -> Unit) = attempt {
        messenfeur.declineRequest(reference)
        onDeclined()
    }

    fun fail(reason: String) {
        _failures.tryEmit(reason)
    }

    private fun attempt(action: suspend () -> Unit) {
        viewModelScope.launch {
            runCatching { action() }.onFailure { error -> _failures.tryEmit(error.message ?: error.toString()) }
        }
    }

    fun retry(message: MessageRecord) {
        viewModelScope.launch { runCatching { messenfeur.retry(message.id) } }
    }

    fun deleteLocally(message: MessageRecord) {
        viewModelScope.launch {
            deleteFromPlatform(message)
            messenfeur.deleteLocalMessage(message.id)
        }
    }

    fun togglePin() = attempt {
        val current = messenfeur.conversation(reference).first() ?: return@attempt
        messenfeur.setFlags(reference, !current.pinned, current.muted, current.archived)
    }

    fun toggleMute() = attempt {
        val current = messenfeur.conversation(reference).first() ?: return@attempt
        messenfeur.setMuted(reference, !current.muted)
    }

    fun markRead() {
        viewModelScope.launch {
            messenfeur.markRead(reference)
            onRead(reference)
        }
    }

    private companion object {
        const val PAGE = 60
    }
}
