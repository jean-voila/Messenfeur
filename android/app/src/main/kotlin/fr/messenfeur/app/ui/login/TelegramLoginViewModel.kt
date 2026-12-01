package fr.messenfeur.app.ui.login

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import fr.messenfeur.core.Messenfeur
import fr.messenfeur.core.ffi.AccountRecord
import fr.messenfeur.core.ffi.CoreException
import fr.messenfeur.core.ffi.TelegramLoginStep
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class TelegramLoginState(
    val step: TelegramLoginStep? = null,
    val busy: Boolean = true,
    val error: String? = null,
    val account: AccountRecord? = null,
)

/** Telegram's sign-in through TDLib: phone number, code, then the cloud password if set. */
class TelegramLoginViewModel(private val messenfeur: Messenfeur, private val messages: LoginMessages) : ViewModel() {
    private val mutableState = MutableStateFlow(TelegramLoginState())
    val state: StateFlow<TelegramLoginState> = mutableState.asStateFlow()

    init {
        run { messenfeur.telegramLoginBegin() }
    }

    fun phone(number: String) = run { messenfeur.telegramLoginPhone(number) }

    fun code(code: String) = run { messenfeur.telegramLoginCode(code) }

    fun password(password: String) = run { messenfeur.telegramLoginPassword(password) }

    fun resend() = run { messenfeur.telegramLoginResend() }

    fun cancel() {
        if (state.value.account == null) viewModelScope.launch { runCatching { messenfeur.telegramLoginCancel() } }
    }

    private fun run(action: suspend () -> TelegramLoginStep) {
        mutableState.update { it.copy(busy = true, error = null) }
        viewModelScope.launch {
            runCatching { action() }
                .onSuccess { step ->
                    mutableState.update {
                        it.copy(step = step, busy = false, account = (step as? TelegramLoginStep.Done)?.account)
                    }
                }
                .onFailure { failure ->
                    val message = when (failure) {
                        is CoreException.Network -> messages.network
                        is CoreException.Login -> failure.detail
                        else -> failure.message ?: messages.service
                    }
                    mutableState.update { it.copy(busy = false, error = message) }
                }
        }
    }
}
