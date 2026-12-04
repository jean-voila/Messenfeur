package fr.messenfeur.app.ui.login

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.ContainedLoadingIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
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
import fr.messenfeur.app.ui.common.labelRes
import fr.messenfeur.app.ui.common.style
import fr.messenfeur.core.ffi.LoginFieldRecord
import fr.messenfeur.core.ffi.LoginStepRecord
import fr.messenfeur.core.ffi.ServiceKind
import fr.messenfeur.designsystem.ServiceBadge

/**
 * Instagram sign-in, the way Instagram's Android app does it. Each screen is a step the
 * service returns, drawn with native fields so password managers can fill them. The
 * password is encrypted for Instagram and never stored.
 */
@Composable
fun InstagramLoginScreen(app: MessenfeurApp, onDone: () -> Unit) = MetaLoginScreen(app, ServiceKind.INSTAGRAM, onDone)

/** Messenger sign-in, the way Messenger's Android app does it, with a Facebook account. */
@Composable
fun MessengerLoginScreen(app: MessenfeurApp, onDone: () -> Unit) = MetaLoginScreen(app, ServiceKind.MESSENGER, onDone)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun MetaLoginScreen(app: MessenfeurApp, service: ServiceKind, onDone: () -> Unit) {
    val messenger = service == ServiceKind.MESSENGER
    val messages = LoginMessages(
        stringResource(if (messenger) R.string.login_error_network_messenger else R.string.login_error_network),
        stringResource(if (messenger) R.string.login_error_service_messenger else R.string.login_error_service),
    )
    val viewModel = viewModel(key = service.name) { InstagramLoginViewModel(app.messenfeur, messages, service) }
    val state by viewModel.state.collectAsStateWithLifecycle()

    LaunchedEffect(state.account) { if (state.account != null) onDone() }
    val leave = {
        viewModel.cancel()
        onDone()
    }
    BackHandler(onBack = leave)

    Scaffold(
        topBar = { ScreenHeader(stringResource(service.labelRes), leave) },
    ) { padding ->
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
                LoadingIndicator(Modifier.align(Alignment.CenterHorizontally).padding(32.dp))
            } else {
                AnimatedContent(targetState = step, label = "login step") { current ->
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        shape = MaterialTheme.shapes.extraLarge,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                            ServiceBadge(service.style, size = 44.dp)
                            StepContent(
                                step = current,
                                credentials = stringResource(if (messenger) R.string.login_messenger_credentials else R.string.login_instagram_credentials),
                                first = current.id == state.firstStep,
                                values = state.values,
                                busy = state.busy,
                                onValue = viewModel::setValue,
                                onChoose = viewModel::choose,
                                onSubmit = viewModel::submit,
                            )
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
            Text(
                stringResource(if (messenger) R.string.login_messenger_privacy else R.string.login_instagram_privacy),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun StepContent(
    step: LoginStepRecord,
    credentials: String,
    first: Boolean,
    values: Map<String, String>,
    busy: Boolean,
    onValue: (String, String) -> Unit,
    onChoose: (String, String) -> Unit,
    onSubmit: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        val instructions = step.instructions.ifBlank {
            if (first) credentials else ""
        }
        if (instructions.isNotBlank()) Text(instructions, style = MaterialTheme.typography.bodyLarge)
        when (step.kind) {
            "user_input" -> {
                val inputs = step.fields.filter { it.kind != "select" }
                step.fields.filter { it.kind == "select" }.forEach { field ->
                    SelectField(field, values[field.id], enabled = !busy) { value -> onChoose(field.id, value) }
                }
                inputs.forEachIndexed { index, field ->
                    InputField(
                        field = field,
                        value = values[field.id].orEmpty(),
                        last = index == inputs.lastIndex,
                        enabled = !busy,
                        onValue = { onValue(field.id, it) },
                        onDone = onSubmit,
                    )
                }
                if (inputs.isNotEmpty()) {
                    Button(onClick = onSubmit, enabled = !busy, modifier = Modifier.fillMaxWidth().height(56.dp)) {
                        if (busy) ContainedLoadingIndicator(Modifier.size(28.dp)) else Text(stringResource(R.string.login_continue))
                    }
                }
            }
            "display_and_wait" -> {
                step.displayData?.takeIf { step.displayKind == "code" || step.displayKind == "emoji" }?.let { code ->
                    Text(code, style = MaterialTheme.typography.displayMedium, modifier = Modifier.align(Alignment.CenterHorizontally))
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    LoadingIndicator(Modifier.size(48.dp))
                    Text(stringResource(R.string.login_waiting), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(start = 16.dp))
                }
            }
            else -> Text(stringResource(R.string.login_unsupported_step), style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
private fun InputField(
    field: LoginFieldRecord,
    value: String,
    last: Boolean,
    enabled: Boolean,
    onValue: (String) -> Unit,
    onDone: () -> Unit,
) {
    val password = field.kind == "password"
    var visible by rememberSaveable { mutableStateOf(false) }
    val (keyboard, contentType) = when (field.kind) {
        "password" -> KeyboardType.Password to ContentType.Password
        "email" -> KeyboardType.Email to ContentType.EmailAddress
        "phone_number" -> KeyboardType.Phone to ContentType.PhoneNumber
        "2fa_code", "captcha_code", "token" -> KeyboardType.Number to ContentType.SmsOtpCode
        else -> KeyboardType.Email to ContentType.Username
    }
    val label = when (field.id) {
        "username" -> stringResource(R.string.login_field_username)
        "password" -> stringResource(R.string.login_field_password)
        else -> field.name.ifBlank { field.id }
    }
    OutlinedTextField(
        value = value,
        onValueChange = onValue,
        label = { Text(label) },
        supportingText = field.description.takeIf(String::isNotBlank)?.let { { Text(it) } },
        singleLine = true,
        enabled = enabled,
        shape = MaterialTheme.shapes.large,
        visualTransformation = if (password && !visible) PasswordVisualTransformation() else VisualTransformation.None,
        trailingIcon = if (password) {
            {
                IconButton(onClick = { visible = !visible }) {
                    Icon(
                        if (visible) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                        contentDescription = stringResource(if (visible) R.string.login_hide_password else R.string.login_show_password),
                    )
                }
            }
        } else null,
        keyboardOptions = KeyboardOptions(keyboardType = keyboard, imeAction = if (last) ImeAction.Done else ImeAction.Next, autoCorrectEnabled = false),
        keyboardActions = KeyboardActions(onDone = { onDone() }),
        modifier = Modifier.fillMaxWidth().semantics { this.contentType = contentType },
    )
}

@Composable
private fun SelectField(field: LoginFieldRecord, selected: String?, enabled: Boolean, onChoose: (String) -> Unit) {
    Column {
        if (field.name.isNotBlank()) Text(field.name, style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(8.dp))
        field.options.forEach { option ->
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .selectable(selected = selected == option.value, enabled = enabled, onClick = { onChoose(option.value) })
                    .padding(vertical = 8.dp),
            ) {
                RadioButton(selected = selected == option.value, onClick = null, enabled = enabled)
                Text(option.label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(start = 12.dp))
            }
        }
    }
}
