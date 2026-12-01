package fr.messenfeur.app.ui.inbox

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import fr.messenfeur.core.Messenfeur
import fr.messenfeur.core.ffi.AccountRecord
import fr.messenfeur.core.ffi.ConversationRef
import fr.messenfeur.core.ffi.ConversationSummaryRecord
import fr.messenfeur.core.ffi.InboxFilterRecord
import fr.messenfeur.core.ffi.ServiceKind
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

data class InboxUiState(
    val loading: Boolean = true,
    val conversations: List<ConversationSummaryRecord> = emptyList(),
    /** Services with an account, in display order. Filters only appear for two or more. */
    val services: List<ServiceKind> = emptyList(),
    val accounts: List<AccountRecord> = emptyList(),
    val filter: ServiceKind? = null,
    val query: String = "",
    val requests: Int = 0,
)

@OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
class InboxViewModel(private val messenfeur: Messenfeur, private val archived: Boolean) : ViewModel() {

    private var moreRemains = true

    /** Older conversations are loading, after the list reached its end. */
    val loadingMore = MutableStateFlow(false)

    /**
     * Loads older conversations from the services, one page at a time, as the official apps
     * do when their list is scrolled to its end. Nothing is fetched otherwise.
     */
    fun loadMore() {
        if (archived || !moreRemains || loadingMore.value) return
        loadingMore.value = true
        viewModelScope.launch {
            try {
                moreRemains = messenfeur.loadMoreConversations()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // Not connected, or the request limit is reached: scrolling again retries.
            } finally {
                loadingMore.value = false
            }
        }
    }


    private val flagUpdates = Mutex()
    private val _failures = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val failures = _failures.asSharedFlow()

    private val filter = MutableStateFlow<ServiceKind?>(null)
    private val query = MutableStateFlow("")

    private val conversations = combine(filter, query.debounce { if (it.isEmpty()) 0 else 150 }) { filter, query -> filter to query }
        .flatMapLatest { (filter, query) ->
            val record = filter?.let { InboxFilterRecord.Service(it) } ?: InboxFilterRecord.All
            messenfeur.inbox(record, query.ifBlank { null }, archived)
        }

    val state: StateFlow<InboxUiState> = combine(
        conversations,
        messenfeur.accounts,
        filter,
        query,
        messenfeur.messageRequests,
    ) { conversations, accounts, filter, query, requests ->
        InboxUiState(
            requests = requests.size,
            loading = false,
            conversations = conversations,
            services = SERVICE_ORDER.filter { service -> accounts.any { it.service == service } },
            accounts = accounts,
            filter = filter,
            query = query,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), InboxUiState())

    fun setFilter(service: ServiceKind?) {
        filter.value = service
    }

    fun setQuery(text: String) {
        query.value = text
    }

    fun togglePinned(conversation: ConversationSummaryRecord) = updateFlags(conversation.reference) {
        it.copy(pinned = !it.pinned)
    }

    fun toggleMuted(conversation: ConversationSummaryRecord) = updateFlags(conversation.reference) {
        it.copy(muted = !it.muted)
    }

    fun setArchived(conversation: ConversationSummaryRecord, archived: Boolean) = updateFlags(conversation.reference) {
        it.copy(archived = archived)
    }

    private fun updateFlags(
        reference: ConversationRef,
        update: (ConversationSummaryRecord) -> ConversationSummaryRecord,
    ) {
        viewModelScope.launch {
            try {
                flagUpdates.withLock {
                    val current = messenfeur.conversation(reference).first() ?: return@withLock
                    val next = update(current)
                    if (next != current) messenfeur.setFlags(reference, next.pinned, next.muted, next.archived)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                _failures.tryEmit(Unit)
            }
        }
    }

    private companion object {
        val SERVICE_ORDER = listOf(ServiceKind.SIGNAL, ServiceKind.TELEGRAM, ServiceKind.INSTAGRAM, ServiceKind.SMS)
    }
}
