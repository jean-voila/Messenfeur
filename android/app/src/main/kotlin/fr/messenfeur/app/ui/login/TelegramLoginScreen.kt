package fr.messenfeur.app.ui.login

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import fr.messenfeur.app.MessenfeurApp
import fr.messenfeur.app.R
import fr.messenfeur.app.ui.common.ScreenHeader
import fr.messenfeur.core.ffi.TelegramLoginStep
import fr.messenfeur.designsystem.ServiceBadge
import fr.messenfeur.designsystem.ServiceStyle

/**
 * Telegram sign-in: the phone number, the code Telegram sends (to its app or by SMS), then the
 * cloud password when the account has one. The password is handed to TDLib and not kept.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun TelegramLoginScreen(app: MessenfeurApp, onDone: () -> Unit) {
    val messages = LoginMessages(stringResource(R.string.login_error_network), stringResource(R.string.login_error_service))
    val viewModel = viewModel { TelegramLoginViewModel(app.messenfeur, messages) }
    val state by viewModel.state.collectAsStateWithLifecycle()
    LaunchedEffect(state.account) { if (state.account != null) onDone() }
    val leave = {
        viewModel.cancel()
        onDone()
    }
    BackHandler(onBack = leave)

    Scaffold(topBar = { ScreenHeader(stringResource(R.string.login_telegram_title), leave) }) { padding ->
        Column(
            verticalArrangement = Arrangement.spacedBy(16.dp),
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .consumeWindowInsets(padding)
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 8.dp),
        ) {
            val step = state.step
            if (step == null) {
                if (state.busy) LoadingIndicator(Modifier.align(Alignment.CenterHorizontally).padding(32.dp))
            } else {
                val motion = MaterialTheme.motionScheme
                AnimatedContent(
                    targetState = step,
                    contentKey = { it::class },
                    transitionSpec = {
                        (fadeIn(motion.defaultEffectsSpec()) + slideInHorizontally(motion.defaultSpatialSpec()) { it / 4 }) togetherWith
                            (fadeOut(motion.fastEffectsSpec()) + slideOutHorizontally(motion.fastSpatialSpec()) { -it / 4 })
                    },
                    label = "Telegram step",
                ) { current ->
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        shape = MaterialTheme.shapes.extraLarge,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                            ServiceBadge(ServiceStyle.Telegram, size = 44.dp)
                            when (current) {
                                TelegramLoginStep.PhoneNumber -> Field(
                                    label = stringResource(R.string.telegram_phone_label),
                                    keyboard = KeyboardType.Phone,
                                    contentType = ContentType.PhoneNumber,
                                    initial = "+",
                                    busy = state.busy,
                                    onSubmit = viewModel::phone,
                                )
                                is TelegramLoginStep.Code -> Field(
                                    label = stringResource(if (current.inApp) R.string.telegram_code_in_app else R.string.telegram_code_sms),
                                    keyboard = KeyboardType.NumberPassword,
                                    contentType = ContentType.SmsOtpCode,
                                    busy = state.busy,
                                    onSubmit = viewModel::code,
                                    extra = {
                                        TextButton(onClick = viewModel::resend, enabled = !state.busy) { Text(stringResource(R.string.telegram_resend)) }
                                    },
                                )
                                is TelegramLoginStep.Password -> Field(
                                    hint = current.hint.takeIf(String::isNotBlank)?.let { stringResource(R.string.telegram_password_hint, it) },
                                    label = stringResource(R.string.telegram_password_label),
                                    keyboard = KeyboardType.Password,
                                    contentType = ContentType.Password,
                                    secret = true,
                                    busy = state.busy,
                                    onSubmit = viewModel::password,
                                )
                                is TelegramLoginStep.Unsupported -> Text(stringResource(R.string.telegram_unsupported), style = MaterialTheme.typography.bodyLarge)
                                is TelegramLoginStep.Done -> LoadingIndicator(Modifier.align(Alignment.CenterHorizontally))
                            }
                        }
                    }
                }
            }
            state.error?.let { error ->
                Surface(color = MaterialTheme.colorScheme.errorContainer, shape = MaterialTheme.shapes.large) {
                    Row(Modifier.padding(16.dp), verticalAlignment = Alignment.Top) {
                        Icon(Icons.Rounded.ErrorOutline, contentDescription = null, tint = MaterialTheme.colorScheme.onErrorContainer)
                        Text(error, color = MaterialTheme.colorScheme.onErrorContainer, modifier = Modifier.padding(start = 12.dp))
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun Field(
    label: String,
    keyboard: KeyboardType,
    contentType: ContentType,
    busy: Boolean,
    onSubmit: (String) -> Unit,
    initial: String = "",
    secret: Boolean = false,
    hint: String? = null,
    extra: @Composable () -> Unit = {},
) {
    // A secret is never saved with the screen's state.
    var value by if (secret) remember { mutableStateOf("") } else rememberSaveable { mutableStateOf(initial) }
    var shown by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    val submit = { if (value.isNotBlank() && !busy) onSubmit(value) }
    OutlinedTextField(
        value = value,
        onValueChange = { value = it },
        label = { Text(label) },
        supportingText = hint?.let { { Text(it) } },
        singleLine = true,
        enabled = !busy,
        visualTransformation = if (secret && !shown) PasswordVisualTransformation() else VisualTransformation.None,
        keyboardOptions = KeyboardOptions(keyboardType = keyboard, imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { submit() }),
        trailingIcon = if (secret) {
            {
                IconButton(onClick = { shown = !shown }) {
                    Icon(
                        if (shown) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                        stringResource(if (shown) R.string.login_hide_password else R.string.login_show_password),
                    )
                }
            }
        } else null,
        modifier = Modifier.fillMaxWidth().focusRequester(focus).semantics { this.contentType = contentType },
    )
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(onClick = submit, enabled = value.isNotBlank() && !busy) {
            if (busy) LoadingIndicator(Modifier.padding(end = 0.dp)) else Text(stringResource(R.string.login_continue))
        }
        extra()
    }
}
