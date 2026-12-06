package fr.messenfeur.app

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import fr.messenfeur.app.navigation.MessenfeurNavigation
import fr.messenfeur.app.navigation.destination
import fr.messenfeur.app.ui.DatabaseErrorScreen
import fr.messenfeur.app.update.UpdateDialog
import fr.messenfeur.app.update.Updater
import fr.messenfeur.core.ffi.ConversationRef
import fr.messenfeur.designsystem.MessenfeurTheme
import fr.messenfeur.designsystem.ThemeMode
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    private val app get() = application as MessenfeurApp

    /** Conversations to open, from notifications and sms: links. */
    private val openRequests = MutableSharedFlow<fr.messenfeur.app.navigation.Conversation>(extraBufferCapacity = 4)

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent {
            val colorSource by app.preferences.colorSource.collectAsStateWithLifecycle()
            val typeface by app.preferences.typeface.collectAsStateWithLifecycle()
            val fontWeight by app.preferences.fontWeight.collectAsStateWithLifecycle()
            val themeMode by app.preferences.themeMode.collectAsStateWithLifecycle()
            val profilePhotos by app.preferences.profilePhotos.collectAsStateWithLifecycle()
            val state by app.state.collectAsStateWithLifecycle()
            val dark = when (themeMode) {
                ThemeMode.System -> isSystemInDarkTheme()
                ThemeMode.Light -> false
                ThemeMode.Dark -> true
            }
            // System bar icons follow the app's theme, not Android's, when the two differ.
            DisposableEffect(dark) {
                val transparent = android.graphics.Color.TRANSPARENT
                val style = if (dark) SystemBarStyle.dark(transparent) else SystemBarStyle.light(transparent, transparent)
                enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
                onDispose { }
            }
            MessenfeurTheme(
                darkTheme = dark,
                colorSource = colorSource,
                typeface = typeface,
                fontWeight = fontWeight,
                showProfilePhotos = profilePhotos,
            ) {
                when (val current = state) {
                    is MessenfeurApp.CoreState.Ready -> MessenfeurNavigation(app = app, openRequests = openRequests)
                    MessenfeurApp.CoreState.Unreadable -> DatabaseErrorScreen(onReset = app::resetLocalData)
                    null -> Unit
                }
                UpdateDialog()
            }
        }
        if (savedInstanceState == null) {
            handle(intent)
            Updater.onAppOpened(applicationContext)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    override fun onResume() {
        super.onResume()
        (app.state.value as? MessenfeurApp.CoreState.Ready)?.sms?.start()
        Updater.onForeground(this)
    }

    private fun handle(intent: Intent) {
        val ready = app.state.value as? MessenfeurApp.CoreState.Ready ?: return
        val account = intent.getStringExtra(EXTRA_ACCOUNT)
        val conversation = intent.getStringExtra(EXTRA_CONVERSATION)
        if (account != null && conversation != null) {
            openRequests.tryEmit(ConversationRef(account, conversation).destination())
            return
        }
        val scheme = intent.data?.scheme
        if (intent.action in setOf(Intent.ACTION_SENDTO, Intent.ACTION_SEND, Intent.ACTION_VIEW) && scheme in SMS_SCHEMES) {
            val address = intent.data?.schemeSpecificPart?.substringBefore('?')?.takeIf(String::isNotBlank) ?: return
            val draft = intent.getStringExtra("sms_body") ?: intent.getStringExtra(Intent.EXTRA_TEXT)
            lifecycleScope.launch {
                val reference = ready.sms.conversationFor(address)
                openRequests.tryEmit(reference.destination(draft))
            }
        }
    }

    companion object {
        private const val EXTRA_ACCOUNT = "account"
        private const val EXTRA_CONVERSATION = "conversation"
        private val SMS_SCHEMES = setOf("sms", "smsto", "mms", "mmsto")

        fun conversationIntent(context: Context, reference: ConversationRef): Intent =
            Intent(context, MainActivity::class.java)
                .setAction(Intent.ACTION_VIEW)
                .putExtra(EXTRA_ACCOUNT, reference.accountId)
                .putExtra(EXTRA_CONVERSATION, reference.remoteId)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
    }
}
