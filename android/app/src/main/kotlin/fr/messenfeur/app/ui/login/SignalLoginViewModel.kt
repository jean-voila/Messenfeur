package fr.messenfeur.app.ui.login

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import fr.messenfeur.core.Messenfeur
import fr.messenfeur.core.ffi.AccountRecord
import fr.messenfeur.core.ffi.CoreException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Where the Signal sign-in stands. */
sealed interface SignalStep {
    /** Link to an existing account, or register a number. */
    data object Choose : SignalStep

    /** Waiting for Signal to hand out the link address. */
    data object Preparing : SignalStep

    /**
     * The address to scan, or to open in Signal on this phone; waiting for the confirmation.
     * [renewed] when it replaces a code that expired unscanned (a shared copy no longer works).
     */
    data class Scan(val url: String, val renewed: Boolean = false) : SignalStep

    data object Phone : SignalStep

    /** Signal asks for its captcha before it sends a code. */
    data class Captcha(val phoneNumber: String, val voice: Boolean) : SignalStep

    data class Code(val phoneNumber: String) : SignalStep
}

data class SignalLoginState(
    val step: SignalStep = SignalStep.Choose,
    val busy: Boolean = false,
    val error: String? = null,
    val account: AccountRecord? = null,
)

/**
 * Links Messenfeur as a new device of a Signal account (as Signal Desktop and Molly do), or
 * registers a phone number with Messenfeur as its primary device. Signal's own checks
 * (captcha, verification code, registration lock) are shown as they are.
 */
class SignalLoginViewModel(
    private val messenfeur: Messenfeur,
    private val deviceName: String,
    private val messages: LoginMessages,
) : ViewModel() {

    private val mutableState = MutableStateFlow(SignalLoginState())
    val state: StateFlow<SignalLoginState> = mutableState.asStateFlow()
    private var linking: Job? = null

    fun link() {
        linking?.cancel()
        mutableState.update { it.copy(step = SignalStep.Preparing, busy = true, error = null) }
        linking = viewModelScope.launch {
            // Signal closes an unscanned link after a while; a new code then replaces it, as in
            // Signal Desktop.
            repeat(MAX_CODES) { attempt ->
                try {
                    val url = messenfeur.signalLinkBegin(deviceName)
                    mutableState.update { it.copy(step = SignalStep.Scan(url, renewed = attempt > 0), busy = false) }
                    val account = messenfeur.signalLinkFinish()
                    mutableState.update { it.copy(account = account) }
                    return@launch
                } catch (error: CoreException) {
                    val expired = error is CoreException.Login && error.detail == LINK_EXPIRED
                    if (!expired || attempt == MAX_CODES - 1) {
                        val message = if (expired) messages.linkExpired else describe(error)
                        mutableState.update { it.copy(step = SignalStep.Choose, busy = false, error = message) }
                        return@launch
                    }
                    Log.i("Messenfeur", "Signal link code expired unscanned; showing a new one")
                }
            }
        }
    }

    fun register() {
        cancelLink()
        mutableState.update { it.copy(step = SignalStep.Phone, error = null) }
    }

    fun requestCode(phoneNumber: String, voice: Boolean, captcha: String? = null) {
        val number = phoneNumber.filter { it.isDigit() || it == '+' }
        if (number.length < 6) return
        mutableState.update { it.copy(busy = true, error = null) }
        viewModelScope.launch {
            try {
                messenfeur.signalRegister(number, captcha, voice)
                mutableState.update { it.copy(step = SignalStep.Code(number), busy = false) }
            } catch (error: CoreException.Login) {
                if (error.detail == "captcha" && captcha == null) {
                    mutableState.update { it.copy(step = SignalStep.Captcha(number, voice), busy = false) }
                } else {
                    mutableState.update { it.copy(step = SignalStep.Phone, busy = false, error = describe(error)) }
                }
            } catch (error: CoreException) {
                mutableState.update { it.copy(step = SignalStep.Phone, busy = false, error = describe(error)) }
            }
        }
    }

    /** The token from Signal's captcha page (`signalcaptcha://…`). */
    fun captchaSolved(token: String) {
        val step = state.value.step as? SignalStep.Captcha ?: return
        requestCode(step.phoneNumber, step.voice, token)
    }

    fun confirm(code: String) {
        val digits = code.filter(Char::isDigit)
        if (digits.length < 6) return
        mutableState.update { it.copy(busy = true, error = null) }
        viewModelScope.launch {
            try {
                val account = messenfeur.signalConfirm(digits)
                mutableState.update { it.copy(busy = false, account = account) }
            } catch (error: CoreException) {
                mutableState.update { it.copy(busy = false, error = describe(error)) }
            }
        }
    }

    fun back(): Boolean {
        val step = state.value.step
        if (step == SignalStep.Choose) return false
        cancelLink()
        mutableState.update { SignalLoginState() }
        return true
    }

    private fun cancelLink() {
        linking?.cancel()
        linking = null
        viewModelScope.launch { runCatching { messenfeur.signalLinkCancel() } }
    }

    fun cancel() = cancelLink()

    private companion object {
        /** The core's detail for a link code that expired unscanned. */
        const val LINK_EXPIRED = "link_expired"

        /** Codes shown in a row before giving up (Signal keeps each one for minutes). */
        const val MAX_CODES = 10
    }

    private fun describe(error: CoreException): String = when (error) {
        is CoreException.Login -> error.detail
        is CoreException.Network -> messages.network + "\n" + error.detail
        is CoreException.Service -> messages.service + "\n" + error.detail
        else -> error.message ?: error.toString()
    }
}
