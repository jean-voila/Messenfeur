package fr.messenfeur.app.ui.login

import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Bitmap
import android.os.Build
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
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
import androidx.compose.material3.Switch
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import fr.messenfeur.app.MessenfeurApp
import fr.messenfeur.app.R
import fr.messenfeur.app.ui.common.ScreenHeader
import fr.messenfeur.designsystem.ServiceBadge
import fr.messenfeur.designsystem.ServiceStyle

/** Signal's captcha page; it ends on a `signalcaptcha://` address holding the token. */
private const val CAPTCHA_URL = "https://signalcaptchas.org/registration/generate.html"

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun SignalLoginScreen(app: MessenfeurApp, onDone: () -> Unit) {
    val messages = LoginMessages(
        stringResource(R.string.signal_error_network),
        stringResource(R.string.signal_error_service),
        stringResource(R.string.signal_error_link_expired),
    )
    val deviceName = stringResource(R.string.signal_device_name, Build.MODEL)
    val viewModel = viewModel { SignalLoginViewModel(app.messenfeur, deviceName, messages) }
    val state by viewModel.state.collectAsStateWithLifecycle()

    LaunchedEffect(state.account) { if (state.account != null) onDone() }
    // While the code waits to be scanned, Messenfeur must keep running in the background.
    val waiting = state.step == SignalStep.Preparing || state.step is SignalStep.Scan
    DisposableEffect(waiting) {
        app.signalLinking.value = waiting
        onDispose { app.signalLinking.value = false }
    }
    val leave = {
        viewModel.cancel()
        onDone()
    }
    BackHandler { if (!viewModel.back()) leave() }

    Scaffold(topBar = { ScreenHeader(stringResource(R.string.login_signal_title), leave) }) { padding ->
        val captcha = state.step as? SignalStep.Captcha
        if (captcha != null) {
            CaptchaPage(Modifier.fillMaxSize().padding(padding), onToken = viewModel::captchaSolved)
            return@Scaffold
        }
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
                transitionSpec = { (fadeIn() + scaleIn(initialScale = 0.96f)) togetherWith fadeOut() },
                contentKey = { it::class },
                label = "signal step",
            ) { step ->
                when (step) {
                    SignalStep.Choose -> ChooseMethod(onLink = viewModel::link, onRegister = viewModel::register)
                    SignalStep.Preparing -> StepCard {
                        LoadingIndicator(Modifier.align(Alignment.CenterHorizontally).padding(24.dp))
                    }
                    is SignalStep.Scan -> ScanStep(step.url, step.renewed)
                    SignalStep.Phone -> PhoneStep(state.busy, viewModel::requestCode)
                    is SignalStep.Code -> CodeStep(step.phoneNumber, state.busy, viewModel::confirm)
                    is SignalStep.Captcha -> Unit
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
                stringResource(R.string.signal_privacy),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
internal fun StepCard(content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainerLow, shape = MaterialTheme.shapes.extraLarge, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp), content = content)
    }
}

@Composable
private fun ChooseMethod(onLink: () -> Unit, onRegister: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        StepCard {
            ServiceBadge(ServiceStyle.Signal, size = 44.dp)
            Text(stringResource(R.string.signal_link_title), style = MaterialTheme.typography.titleLarge)
            Text(stringResource(R.string.signal_link_body), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Button(onClick = onLink, modifier = Modifier.fillMaxWidth().height(56.dp)) { Text(stringResource(R.string.signal_link_action)) }
        }
        StepCard {
            Text(stringResource(R.string.signal_register_title), style = MaterialTheme.typography.titleLarge)
            Text(stringResource(R.string.signal_register_body), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            FilledTonalButton(onClick = onRegister, modifier = Modifier.fillMaxWidth().height(56.dp)) { Text(stringResource(R.string.signal_register_action)) }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ScanStep(url: String, renewed: Boolean) {
    val context = LocalContext.current
    val code = remember(url) { qrCode(url, 720) }
    StepCard {
        Text(stringResource(R.string.signal_link_scan), style = MaterialTheme.typography.bodyLarge)
        // A new code replaces an expired one with a crossfade.
        androidx.compose.animation.Crossfade(targetState = code, animationSpec = MaterialTheme.motionScheme.defaultEffectsSpec(), label = "link code") { shown ->
            Image(
                bitmap = shown.asImageBitmap(),
                contentDescription = stringResource(R.string.signal_link_qr_description),
                filterQuality = FilterQuality.None,
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(1f)
                    .background(Color.White, MaterialTheme.shapes.large)
                    .padding(16.dp),
            )
        }
        androidx.compose.animation.AnimatedVisibility(visible = renewed) {
            Text(
                stringResource(R.string.signal_link_renewed),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.primary,
            )
        }
        Text(stringResource(R.string.signal_link_same_phone), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        FilledTonalButton(
            onClick = { shareCode(context, code) },
            modifier = Modifier.fillMaxWidth().height(56.dp),
        ) {
            Icon(Icons.Rounded.Share, contentDescription = null)
            Text(stringResource(R.string.signal_link_share), modifier = Modifier.padding(start = 8.dp))
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            LoadingIndicator(Modifier.size(48.dp))
            Text(stringResource(R.string.signal_link_waiting), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(start = 16.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun PhoneStep(busy: Boolean, onSubmit: (String, Boolean) -> Unit) {
    var number by rememberSaveable { mutableStateOf("+") }
    var voice by rememberSaveable { mutableStateOf(false) }
    StepCard {
        Text(stringResource(R.string.signal_register_warning), style = MaterialTheme.typography.bodyMedium)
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
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.signal_voice_call), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
            Switch(checked = voice, onCheckedChange = { voice = it }, enabled = !busy)
        }
        Button(onClick = { onSubmit(number, voice) }, enabled = !busy, modifier = Modifier.fillMaxWidth().height(56.dp)) {
            if (busy) ContainedLoadingIndicator(Modifier.size(28.dp)) else Text(stringResource(R.string.signal_send_code))
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun CodeStep(phoneNumber: String, busy: Boolean, onSubmit: (String) -> Unit) {
    var code by rememberSaveable { mutableStateOf("") }
    StepCard {
        Text(stringResource(R.string.signal_code_sent, phoneNumber), style = MaterialTheme.typography.bodyLarge)
        OutlinedTextField(
            value = code,
            onValueChange = { code = it },
            label = { Text(stringResource(R.string.signal_code_label)) },
            singleLine = true,
            enabled = !busy,
            shape = MaterialTheme.shapes.large,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
            modifier = Modifier.fillMaxWidth().semantics { contentType = ContentType.SmsOtpCode },
        )
        Button(onClick = { onSubmit(code) }, enabled = !busy, modifier = Modifier.fillMaxWidth().height(56.dp)) {
            if (busy) ContainedLoadingIndicator(Modifier.size(28.dp)) else Text(stringResource(R.string.signal_confirm))
        }
    }
}

/** Signal's own captcha page, solved by the person. Only its token is kept. */
@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun CaptchaPage(modifier: Modifier, onToken: (String) -> Unit) {
    Column(modifier) {
        Text(
            stringResource(R.string.signal_captcha_title),
            style = MaterialTheme.typography.bodyLarge,
            modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
        )
        AndroidView(
            factory = { context ->
                WebView(context).apply {
                    settings.javaScriptEnabled = true
                    webViewClient = object : WebViewClient() {
                        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                            val url = request.url.toString()
                            if (url.startsWith("signalcaptcha://")) {
                                onToken(url)
                                return true
                            }
                            return false
                        }
                    }
                    loadUrl(CAPTCHA_URL)
                }
            },
            onRelease = { it.destroy() },
            modifier = Modifier.fillMaxSize(),
        )
    }
}

/**
 * Shares the code as a picture, to show it on another screen when Signal is on this phone.
 * It only holds a one-time public key: nothing secret.
 */
internal fun shareCode(context: android.content.Context, code: Bitmap, name: String = "signal-link.png") {
    val folder = java.io.File(context.cacheDir, "shared").apply { mkdirs() }
    val file = java.io.File(folder, name)
    file.outputStream().use { code.compress(Bitmap.CompressFormat.PNG, 100, it) }
    val uri = androidx.core.content.FileProvider.getUriForFile(context, context.packageName + ".files", file)
    val send = Intent(Intent.ACTION_SEND).setType("image/png").putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    context.startActivity(Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}

/** A black-on-white QR code with a quiet zone, `size` pixels wide. */
internal fun qrCode(text: String, size: Int): Bitmap {
    val hints = mapOf(EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M, EncodeHintType.MARGIN to 1)
    val matrix = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, size, size, hints)
    val pixels = IntArray(matrix.width * matrix.height) { index ->
        if (matrix.get(index % matrix.width, index / matrix.width)) android.graphics.Color.BLACK else android.graphics.Color.WHITE
    }
    return Bitmap.createBitmap(pixels, matrix.width, matrix.height, Bitmap.Config.ARGB_8888)
}
