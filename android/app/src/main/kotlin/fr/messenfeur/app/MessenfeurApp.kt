package fr.messenfeur.app

import android.app.Application
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.gif.AnimatedImageDecoder
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MediaSource
import fr.messenfeur.app.connection.ConnectionService
import fr.messenfeur.app.demo.DemoContent
import fr.messenfeur.app.media.CoreMediaDataSource
import fr.messenfeur.app.media.CoreMediaFetcher
import fr.messenfeur.app.notifications.MessageNotifications
import fr.messenfeur.core.DatabaseUnreadableException
import fr.messenfeur.core.Messenfeur
import fr.messenfeur.core.ffi.ConversationRef
import fr.messenfeur.core.ffi.CoreChange
import fr.messenfeur.core.ffi.ServiceKind
import fr.messenfeur.sms.SmsHost
import fr.messenfeur.sms.SmsService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/** Process-wide objects. The core opens lazily: SMS broadcasts can start the process too. */
class MessenfeurApp : Application(), SmsHost, SingletonImageLoader.Factory {

    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    lateinit var preferences: AppPreferences
        private set

    lateinit var notifications: MessageNotifications
        private set

    sealed interface CoreState {
        data class Ready(val messenfeur: Messenfeur, val sms: SmsService) : CoreState
        /** The database key cannot be decrypted; the person must reset local data. */
        data object Unreadable : CoreState
    }

    private val coreState = MutableStateFlow<CoreState?>(null)
    val state: StateFlow<CoreState?> = coreState.asStateFlow()

    /** Where the transfer of a newly linked Signal device's message history stands. */
    val signalHistory = MutableStateFlow<fr.messenfeur.core.ffi.HistoryStateRecord?>(null)

    /**
     * A Signal link is waiting for the phone. The person leaves Messenfeur to scan the code, and
     * Android freezes a cached app within seconds, which drops the link's connection: the
     * connection service keeps the process running meanwhile.
     */
    val signalLinking = MutableStateFlow(false)

    /** The conversation on screen, whose new messages need no notification. */
    @Volatile
    var visibleConversation: ConversationRef? = null

    /**
     * Pictures in conversations are message contents: they stay in memory and are never
     * written to an unencrypted disk cache.
     */
    override fun newImageLoader(context: PlatformContext): ImageLoader =
        ImageLoader.Builder(context)
            .components {
                add(CoreMediaFetcher.Factory { readyMessenfeur() })
                add(fr.messenfeur.app.media.ContactPhotoFetcher.Factory(this@MessenfeurApp))
                add(fr.messenfeur.app.media.VideoFrameFetcher.Factory(this@MessenfeurApp) { readyMessenfeur() })
                add(OkHttpNetworkFetcherFactory())
                add(AnimatedImageDecoder.Factory())
            }
            .diskCache(null)
            .build()

    override fun onCreate() {
        super.onCreate()
        // Debug builds show presage's and libsignal-service's own logs (identifiers and errors).
        if (BuildConfig.DEBUG) fr.messenfeur.core.ffi.enableLibraryLog()
        preferences = AppPreferences(this)
        fr.messenfeur.app.media.OpenedFiles.clean(this)
        notifications = MessageNotifications(this)
        openCore()
    }

    private fun openCore() {
        coreState.value = try {
            val messenfeur = Messenfeur.open(this)
            val sms = SmsService(this, messenfeur, scope)
            if (BuildConfig.DEMO) {
                // Fictional conversations only: no service, no SMS provider, no notifications.
                scope.launch { DemoContent.seed(this@MessenfeurApp, messenfeur) }
                CoreState.Ready(messenfeur, sms)
            } else {
                watchIncoming(messenfeur)
                scope.launch { runCatching { messenfeur.connectInstagram() } }
                scope.launch { runCatching { messenfeur.connectSignal() } }
                messenfeur.telegramConfigure(BuildConfig.TELEGRAM_API_ID, BuildConfig.TELEGRAM_API_HASH)
                scope.launch { runCatching { messenfeur.connectTelegram() } }
                scope.launch { runCatching { messenfeur.connectWhatsApp() } }
                CoreState.Ready(messenfeur, sms).also { sms.start() }
            }
        } catch (_: DatabaseUnreadableException) {
            CoreState.Unreadable
        }
    }

    /** Deletes the database and its key, then opens a fresh one. */
    fun resetLocalData() {
        coreState.value = null
        Messenfeur.resetLocalData(this)
        openCore()
    }

    private val ready: CoreState.Ready
        get() = coreState.value as? CoreState.Ready ?: error("The local database is not open")

    override val messenfeur: Messenfeur get() = ready.messenfeur
    override val sms: SmsService get() = ready.sms

    fun readyMessenfeur(): Messenfeur? = (coreState.value as? CoreState.Ready)?.messenfeur

    /** Media sources for players: encrypted service media come from the core, in memory. */
    @OptIn(UnstableApi::class)
    fun mediaSourceFactory(): MediaSource.Factory =
        DefaultMediaSourceFactory(CoreMediaDataSource.Factory(this) { readyMessenfeur() })

    /** Notifies new messages of services whose transport lives in the core. */
    private fun watchIncoming(messenfeur: Messenfeur) {
        scope.launch {
            // The connection service runs while an account needs a permanent connection, and
            // while a Signal link waits for the phone.
            combine(messenfeur.accounts, signalLinking) { accounts, linking ->
                linking || accounts.any { it.service == ServiceKind.INSTAGRAM || it.service == ServiceKind.MESSENGER || it.service == ServiceKind.SIGNAL || it.service == ServiceKind.TELEGRAM || it.service == ServiceKind.WHATS_APP }
            }
                .distinctUntilChanged()
                .collect { needed -> ConnectionService.update(this@MessenfeurApp, needed) }
        }
        scope.launch {
            messenfeur.changes.collect { change ->
                if (change is CoreChange.Incoming && change.reference.accountId != sms.accountId) {
                    onIncomingMessage(change.reference)
                }
                if (change is CoreChange.History) {
                    // Imported batches add up to the count shown.
                    val previous = signalHistory.value
                    signalHistory.value = when (val next = change.state) {
                        is fr.messenfeur.core.ffi.HistoryStateRecord.Importing ->
                            fr.messenfeur.core.ffi.HistoryStateRecord.Importing(
                                ((previous as? fr.messenfeur.core.ffi.HistoryStateRecord.Importing)?.messages ?: 0u) + next.messages,
                            )
                        else -> next
                    }
                }
                if (change is CoreChange.Call) {
                    fr.messenfeur.app.calls.SignalCalls.get(this@MessenfeurApp).onSignal(change.signal)
                }
            }
        }
    }

    override fun onIncomingMessage(reference: ConversationRef) {
        if (reference == visibleConversation) return
        scope.launch { notifications.show(messenfeur, reference) }
    }
}
