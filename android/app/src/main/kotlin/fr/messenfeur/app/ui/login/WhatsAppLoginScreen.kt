package fr.messenfeur.app.ui.login

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.Crossfade
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.Button
import androidx.compose.material3.ContainedLoadingIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import fr.messenfeur.app.MessenfeurApp
import fr.messenfeur.app.R
import fr.messenfeur.app.ui.common.ScreenHeader
import fr.messenfeur.core.Messenfeur
import fr.messenfeur.core.ffi.AccountRecord
import fr.messenfeur.core.ffi.CoreException
import fr.messenfeur.core.ffi.WhatsAppLinkStep
import fr.messenfeur.designsystem.ServiceBadge
import fr.messenfeur.designsystem.ServiceStyle
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Where linking WhatsApp stands. */
sealed interface WhatsAppStep {
    data object Choose : WhatsAppStep
    data object Preparing : WhatsAppStep
    data class Scan(val code: String) : WhatsAppStep
    data object Phone : WhatsAppStep
    data class Code(val code: String) : WhatsAppStep
}

data class WhatsAppLoginState(
    val step: WhatsAppStep = WhatsAppStep.Choose,
    val busy: Boolean = false,
    val error: String? = null,
    val account: AccountRecord? = null,
)

/**
 * Links Messenfeur as a device of a WhatsApp account, as WhatsApp Web does: by scanning a
 * QR code with WhatsApp on the phone, or by typing there a code tied to the phone number.
 */
class WhatsAppLoginViewModel(private val messenfeur: Messenfeur, private val messages: LoginMessages) : ViewModel() {
    private val mutableState = MutableStateFlow(WhatsAppLoginState())
    val state: StateFlow<WhatsAppLoginState> = mutableState.asStateFlow()
    private var linking: Job? = null

    fun scan() = start(null)

    fun phone() {
        mutableState.update { it.copy(step = WhatsAppStep.Phone, error = null) }
    }

    fun requestCode(number: String) {
        val digits = number.filter(Char::isDigit)
        if (digits.length < 7) return
        start("+$digits")
    }

    private fun start(phone: String?) {
        linking?.cancel()
        mutableState.update { it.copy(step = if (phone == null) WhatsAppStep.Preparing else it.step, busy = true, error = null) }
        linking = viewModelScope.launch {
            try {
                var step = messenfeur.whatsappLinkBegin(phone)
                // QR codes change about every 20 seconds until one is scanned.
                while (true) {
                    when (val current = step) {
                        is WhatsAppLinkStep.Qr -> mutableState.update { it.copy(step = WhatsAppStep.Scan(current.code), busy = false) }
                        is WhatsAppLinkStep.PairingCode -> mutableState.update { it.copy(step = WhatsAppStep.Code(current.code), busy = false) }
                        is WhatsAppLinkStep.Linked -> {
                            mutableState.update { it.copy(account = current.account, busy = false) }
                            return@launch
                        }
                        is WhatsAppLinkStep.Failed -> {
                            // WhatsApp ends an unused code or QR code after about two minutes.
                            val reason = if (current.detail == "timeout") messages.linkExpired else current.detail.ifBlank { messages.service }
                            mutableState.update { it.copy(step = WhatsAppStep.Choose, busy = false, error = reason) }
                            return@launch
                        }
                    }
                    step = messenfeur.whatsappLinkWait()
                }
            } catch (error: CoreException) {
                val message = when (error) {
                    is CoreException.Network -> messages.network + "\n" + error.detail
                    is CoreException.InvalidArgument -> error.detail
                    else -> messages.service + "\n" + (error.message ?: "")
                }
                mutableState.update { it.copy(step = if (phone != null) WhatsAppStep.Phone else WhatsAppStep.Choose, busy = false, error = message) }
            }
        }
    }

    fun back(): Boolean {
        if (state.value.step == WhatsAppStep.Choose) return false
        cancel()
        mutableState.update { WhatsAppLoginState() }
        return true
    }

    fun cancel() {
        linking?.cancel()
        linking = null
        viewModelScope.launch { runCatching { messenfeur.whatsappLinkCancel() } }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun WhatsAppLoginScreen(app: MessenfeurApp, onDone: () -> Unit) {
    val messages = LoginMessages(stringResource(R.string.whatsapp_error_network), stringResource(R.string.whatsapp_error_service), stringResource(R.string.whatsapp_error_expired))
    val viewModel = viewModel { WhatsAppLoginViewModel(app.messenfeur, messages) }
    val state by viewModel.state.collectAsStateWithLifecycle()

    LaunchedEffect(state.account) { if (state.account != null) onDone() }
    // While the phone links Messenfeur, the app must keep its connection in the background.
    val waiting = state.step !is WhatsAppStep.Choose && state.step !is WhatsAppStep.Phone || state.busy
    DisposableEffect(waiting) {
        app.signalLinking.value = waiting
        onDispose { app.signalLinking.value = false }
    }
    val leave = {
        viewModel.cancel()
        onDone()
    }
    BackHandler { if (!viewModel.back()) leave() }

    val motion = MaterialTheme.motionScheme
    Scaffold(topBar = { ScreenHeader(stringResource(R.string.whatsapp_title), leave) }) { padding ->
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
            AnimatedContent(
                targetState = state.step,
                transitionSpec = {
                    (fadeIn(motion.defaultEffectsSpec()) + scaleIn(motion.defaultSpatialSpec(), initialScale = 0.96f)) togetherWith
                        fadeOut(motion.fastEffectsSpec())
                },
                contentKey = { it::class },
                label = "whatsapp step",
            ) { step ->
                when (step) {
                    WhatsAppStep.Choose -> ChooseLink(onScan = viewModel::scan, onPhone = viewModel::phone)
                    WhatsAppStep.Preparing -> StepCard { LoadingIndicator(Modifier.align(Alignment.CenterHorizontally).padding(24.dp)) }
                    is WhatsAppStep.Scan -> ScanCode(step.code)
                    WhatsAppStep.Phone -> PhoneNumber(state.busy, viewModel::requestCode)
                    is WhatsAppStep.Code -> PairingCode(step.code)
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
            Text(stringResource(R.string.whatsapp_privacy), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun ChooseLink(onScan: () -> Unit, onPhone: () -> Unit) {
    StepCard {
        ServiceBadge(ServiceStyle.WhatsApp, size = 44.dp)
        Text(stringResource(R.string.whatsapp_link_title), style = MaterialTheme.typography.titleLarge)
        Text(stringResource(R.string.whatsapp_link_body), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Button(onClick = onPhone, modifier = Modifier.fillMaxWidth().height(56.dp)) { Text(stringResource(R.string.whatsapp_link_phone)) }
        FilledTonalButton(onClick = onScan, modifier = Modifier.fillMaxWidth().height(56.dp)) { Text(stringResource(R.string.whatsapp_link_qr)) }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ScanCode(text: String) {
    val context = LocalContext.current
    val code = remember(text) { qrCode(text, 720) }
    StepCard {
        Text(stringResource(R.string.whatsapp_scan), style = MaterialTheme.typography.bodyLarge)
        Crossfade(targetState = code, animationSpec = MaterialTheme.motionScheme.defaultEffectsSpec(), label = "whatsapp code") { shown ->
            Image(
                bitmap = shown.asImageBitmap(),
                contentDescription = stringResource(R.string.whatsapp_qr_description),
                filterQuality = FilterQuality.None,
                modifier = Modifier.fillMaxWidth().aspectRatio(1f).background(Color.White, MaterialTheme.shapes.large).padding(16.dp),
            )
        }
        Text(stringResource(R.string.whatsapp_scan_same_phone), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        FilledTonalButton(onClick = { shareCode(context, code, "whatsapp-link.png") }, modifier = Modifier.fillMaxWidth().height(56.dp)) {
            Icon(Icons.Rounded.Share, contentDescription = null)
            Text(stringResource(R.string.signal_link_share), modifier = Modifier.padding(start = 8.dp))
        }
        Waiting()
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun PhoneNumber(busy: Boolean, onSubmit: (String) -> Unit) {
    var number by rememberSaveable { mutableStateOf("+") }
    StepCard {
        Text(stringResource(R.string.whatsapp_phone_body), style = MaterialTheme.typography.bodyMedium)
        OutlinedTextField(
            value = number,
            onValueChange = { number = it },
            label = { Text(stringResource(R.string.signal_phone_label)) },
            singleLine = true,
            enabled = !busy,
            shape = MaterialTheme.shapes.large,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone, imeAction = ImeAction.Done),
            modifier = Modifier.fillMaxWidth().semantics { contentType = ContentType.PhoneNumber },
        )
        Button(onClick = { onSubmit(number) }, enabled = !busy, modifier = Modifier.fillMaxWidth().height(56.dp)) {
            if (busy) ContainedLoadingIndicator(Modifier.size(28.dp)) else Text(stringResource(R.string.whatsapp_get_code))
        }
    }
}

@Composable
private fun PairingCode(code: String) {
    @Suppress("DEPRECATION")
    val clipboard = LocalClipboardManager.current
    // WhatsApp shows the code as two groups of four ("ABCD-EFGH"); whatsmeow may already
    // include the dash, so it is rebuilt from the letters and digits alone.
    val characters = remember(code) { code.filter { it.isLetterOrDigit() }.uppercase() }
    StepCard {
        Text(stringResource(R.string.whatsapp_code_body), style = MaterialTheme.typography.bodyLarge)
        Surface(color = MaterialTheme.colorScheme.secondaryContainer, shape = MaterialTheme.shapes.extraLarge, modifier = Modifier.fillMaxWidth()) {
            Row(
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 20.dp)
                    .semantics(mergeDescendants = true) { contentDescription = characters.toList().joinToString(" ") },
            ) {
                characters.chunked(4).forEachIndexed { index, group ->
                    if (index > 0) {
                        Text(
                            "-",
                            style = MaterialTheme.typography.headlineLarge,
                            color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.6f),
                            modifier = Modifier.padding(horizontal = 6.dp),
                        )
                    }
                    Text(
                        group,
                        style = MaterialTheme.typography.headlineLarge.copy(fontFamily = FontFamily.Monospace, letterSpacing = 2.sp),
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
        }
        // Copied without the dash: WhatsApp takes the eight characters, and refuses a pasted dash.
        FilledTonalButton(onClick = { clipboard.setText(AnnotatedString(characters)) }, modifier = Modifier.fillMaxWidth().height(56.dp)) {
            Icon(Icons.Rounded.ContentCopy, contentDescription = null)
            Text(stringResource(R.string.whatsapp_copy_code), modifier = Modifier.padding(start = 8.dp))
        }
        Text(stringResource(R.string.whatsapp_code_steps), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Waiting()
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun Waiting() {
    Row(verticalAlignment = Alignment.CenterVertically) {
        LoadingIndicator(Modifier.size(48.dp))
        Text(stringResource(R.string.whatsapp_waiting), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(start = 16.dp))
    }
}
