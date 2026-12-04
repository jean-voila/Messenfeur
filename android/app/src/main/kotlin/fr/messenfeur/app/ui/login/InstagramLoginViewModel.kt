package fr.messenfeur.app.ui.login

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import fr.messenfeur.core.Messenfeur
import fr.messenfeur.core.ffi.AccountRecord
import fr.messenfeur.core.ffi.CoreException
import fr.messenfeur.core.ffi.LoginProgressRecord
import fr.messenfeur.core.ffi.LoginStepRecord
import fr.messenfeur.core.ffi.ServiceKind
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class LoginUiState(
    val step: LoginStepRecord? = null,
    val values: Map<String, String> = emptyMap(),
    val busy: Boolean = true,
    val error: String? = null,
    val account: AccountRecord? = null,
    /** Id of the service's first step, where the credentials go. */
    val firstStep: String? = null,
)

/**
 * Drives a service sign-in step by step. Each step comes from the service (through the
 * core): fields to fill, or something to wait for, such as an approval on another device.
 */
/** Texts the view model needs, resolved by the screen in the interface language. */
/** Error texts of a sign-in screen; [linkExpired] is Signal's, when no code was scanned in time. */
data class LoginMessages(val network: String, val service: String, val linkExpired: String = service)

/** Sign-in to one of Meta's services, [ServiceKind.INSTAGRAM] or [ServiceKind.MESSENGER]: both return their own screens as steps. */
class InstagramLoginViewModel(
    private val messenfeur: Messenfeur,
    private val messages: LoginMessages,
    private val service: ServiceKind = ServiceKind.INSTAGRAM,
) : ViewModel() {

    private val mutableState = MutableStateFlow(LoginUiState())
    val state: StateFlow<LoginUiState> = mutableState.asStateFlow()
    private var waiting: Job? = null
    private var lastUsername: String? = null
    /** The first step, where the credentials go. */
    private var firstStep: String? = null

    private suspend fun login(input: Map<String, String>): LoginProgressRecord =
        if (service == ServiceKind.MESSENGER) messenfeur.messengerLogin(input) else messenfeur.instagramLogin(input)

    init {
        advance(emptyMap())
    }

    fun setValue(field: String, value: String) {
        mutableState.update { it.copy(values = it.values + (field to value), error = null) }
    }

    fun submit() {
        val current = state.value
        val step = current.step ?: return
        val input = step.fields.associate { field -> field.id to (current.values[field.id] ?: field.defaultValue).trim().let { if (field.kind == "password") current.values[field.id].orEmpty() else it } }
        advance(input)
    }

    /** Chooses an option of a selection field and continues at once. */
    fun choose(field: String, value: String) {
        setValue(field, value)
        advance(mapOf(field to value))
    }

    private fun advance(input: Map<String, String>) {
        waiting?.cancel()
        mutableState.update { it.copy(busy = true, error = null) }
        viewModelScope.launch {
            try {
                when (val progress = login(input)) {
                    is LoginProgressRecord.Step -> show(progress.step)
                    is LoginProgressRecord.Complete -> mutableState.update { it.copy(busy = false, account = progress.account) }
                }
            } catch (error: CoreException) {
                val message = describe(error)
                if (state.value.step?.id != firstStep) {
                    // The service ended the sign-in: start over from the credentials, keeping
                    // the username.
                    restart(message)
                } else {
                    mutableState.update { it.copy(busy = false, error = message) }
                }
            }
        }
    }

    private fun restart(message: String) {
        val username = state.value.values["username"] ?: lastUsername
        viewModelScope.launch {
            val progress = runCatching { login(emptyMap()) }.getOrNull()
            val step = (progress as? LoginProgressRecord.Step)?.step
            mutableState.update {
                LoginUiState(step = step, values = mapOf("username" to username.orEmpty()), busy = false, error = message, firstStep = firstStep)
            }
        }
    }

    private fun show(step: LoginStepRecord) {
        state.value.values["username"]?.let { lastUsername = it }
        if (firstStep == null) firstStep = step.id
        // A new step starts with its own values; a password is never kept across steps.
        mutableState.update { LoginUiState(step = step, values = step.fields.associate { it.id to it.defaultValue }, busy = false, firstStep = firstStep) }
        if (step.kind == "display_and_wait") {
            // Instagram waits for an approval elsewhere: keep asking until the step changes.
            // The call returns once the service moved on (approved, refused or expired).
            waiting = viewModelScope.launch {
                delay(WAIT_INTERVAL_MS)
                advance(emptyMap())
            }
        }
    }

    private fun describe(error: CoreException): String = when (error) {
        is CoreException.Login -> error.detail
        is CoreException.Network -> messages.network + "\n" + error.detail
        is CoreException.Service -> messages.service + "\n" + error.detail
        else -> error.message ?: error.toString()
    }

    fun cancel() {
        waiting?.cancel()
        viewModelScope.launch {
            runCatching { if (service == ServiceKind.MESSENGER) messenfeur.cancelMessengerLogin() else messenfeur.cancelInstagramLogin() }
        }
    }

    private companion object {
        const val WAIT_INTERVAL_MS = 500L
    }
}
