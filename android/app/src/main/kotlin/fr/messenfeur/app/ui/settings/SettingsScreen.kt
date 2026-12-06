package fr.messenfeur.app.ui.settings

import androidx.compose.ui.unit.sp
import fr.messenfeur.app.ui.common.ConfirmButton
import android.content.Intent
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.IntSize
import fr.messenfeur.designsystem.BubbleTextStyle
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.rememberSliderState
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import fr.messenfeur.designsystem.TypefaceChoice
import fr.messenfeur.designsystem.messenfeurTypography
import kotlin.math.roundToInt
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.DeleteForever
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.LocalCafe
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import fr.messenfeur.app.BuildConfig
import fr.messenfeur.app.MessenfeurApp
import fr.messenfeur.app.R
import fr.messenfeur.app.ui.common.ScreenHeader
import fr.messenfeur.app.ui.common.SectionLabel
import fr.messenfeur.core.ffi.AccountRecord
import fr.messenfeur.core.ffi.AccountStatus
import fr.messenfeur.core.ffi.ServiceKind
import fr.messenfeur.designsystem.ColorSource
import fr.messenfeur.designsystem.ServiceBadge
import fr.messenfeur.designsystem.ServiceStyle
import androidx.compose.material.icons.rounded.BrightnessAuto
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Wallpaper
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.ToggleButtonDefaults
import androidx.compose.material3.Switch
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.semantics.role
import androidx.compose.ui.text.style.TextOverflow
import fr.messenfeur.designsystem.ThemeMode
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun SettingsScreen(
    app: MessenfeurApp,
    onBack: () -> Unit,
    onInstagramLogin: () -> Unit,
    onMessengerLogin: () -> Unit,
    onSignalLogin: () -> Unit,
    onTelegramLogin: () -> Unit,
    onWhatsAppLogin: () -> Unit,
) {
    val context = LocalContext.current
    val colorSource by app.preferences.colorSource.collectAsStateWithLifecycle()
    var confirmReset by remember { mutableStateOf(false) }
    val accounts by app.messenfeur.accounts.collectAsStateWithLifecycle(initialValue = emptyList())
    val instagram = accounts.firstOrNull { it.service == ServiceKind.INSTAGRAM }
    val messenger = accounts.firstOrNull { it.service == ServiceKind.MESSENGER }
    val signal = accounts.firstOrNull { it.service == ServiceKind.SIGNAL }
    val telegram = accounts.firstOrNull { it.service == ServiceKind.TELEGRAM }
    val whatsapp = accounts.firstOrNull { it.service == ServiceKind.WHATS_APP }
    var confirmSignOut by remember { mutableStateOf<AccountRecord?>(null) }
    val scope = rememberCoroutineScope()
    var refresh by remember { mutableIntStateOf(0) }
    val roleRequest = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        app.sms.start()
        refresh++
    }
    val batteryRequest = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { refresh++ }
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()

    Scaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = { ScreenHeader(stringResource(R.string.settings_title), onBack, scrollBehavior) },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
            SectionLabel(stringResource(R.string.settings_accounts))
            Group {
                val isDefault = remember(refresh) { app.sms.isDefaultSmsApp }
                AccountRow(
                    service = ServiceStyle.Instagram,
                    name = instagram?.handle ?: stringResource(R.string.service_instagram),
                    status = when (instagram?.status) {
                        null -> stringResource(R.string.settings_not_signed_in)
                        is AccountStatus.Active -> instagram.displayName
                        else -> stringResource(R.string.settings_needs_attention)
                    },
                    action = if (instagram == null || instagram.status !is AccountStatus.Active) onInstagramLogin else ({ confirmSignOut = instagram }),
                    actionLabel = stringResource(if (instagram == null || instagram.status !is AccountStatus.Active) R.string.settings_sign_in else R.string.settings_sign_out),
                )
                HorizontalDivider(Modifier.padding(horizontal = 16.dp))
                AccountRow(
                    service = ServiceStyle.Sms,
                    name = stringResource(R.string.service_sms),
                    status = stringResource(if (isDefault) R.string.settings_sms_default else R.string.settings_sms_not_default),
                    action = if (!isDefault) app.sms.defaultAppRequest()?.let { intent -> { roleRequest.launch(intent) } } else null,
                    actionLabel = stringResource(R.string.setup_sms_action),
                    done = isDefault,
                )
                HorizontalDivider(Modifier.padding(horizontal = 16.dp))
                AccountRow(
                    service = ServiceStyle.Signal,
                    name = signal?.handle ?: stringResource(R.string.service_signal),
                    status = when (signal?.status) {
                        null -> stringResource(R.string.settings_not_signed_in)
                        is AccountStatus.Active -> signal.displayName
                        else -> stringResource(R.string.settings_needs_attention)
                    },
                    action = if (signal == null || signal.status !is AccountStatus.Active) onSignalLogin else ({ confirmSignOut = signal }),
                    actionLabel = stringResource(if (signal == null || signal.status !is AccountStatus.Active) R.string.signal_link_action else R.string.settings_sign_out),
                )
                HorizontalDivider(Modifier.padding(horizontal = 16.dp))
                AccountRow(
                    service = ServiceStyle.Messenger,
                    name = stringResource(R.string.service_messenger),
                    status = when (messenger?.status) {
                        null -> stringResource(R.string.settings_not_signed_in)
                        is AccountStatus.Active -> messenger.displayName
                        else -> stringResource(R.string.settings_needs_attention)
                    },
                    action = if (messenger == null || messenger.status !is AccountStatus.Active) onMessengerLogin else ({ confirmSignOut = messenger }),
                    actionLabel = stringResource(if (messenger == null || messenger.status !is AccountStatus.Active) R.string.settings_sign_in else R.string.settings_sign_out),
                )
                if (telegram != null || app.messenfeur.telegramAvailable) {
                    HorizontalDivider(Modifier.padding(horizontal = 16.dp))
                    AccountRow(
                        service = ServiceStyle.Telegram,
                        name = telegram?.handle ?: stringResource(R.string.service_telegram),
                        status = when (telegram?.status) {
                            null -> stringResource(R.string.settings_not_signed_in)
                            is AccountStatus.Active -> telegram.displayName
                            else -> stringResource(R.string.settings_needs_attention)
                        },
                        action = if (telegram == null || telegram.status !is AccountStatus.Active) onTelegramLogin else ({ confirmSignOut = telegram }),
                        actionLabel = stringResource(if (telegram == null || telegram.status !is AccountStatus.Active) R.string.settings_sign_in else R.string.settings_sign_out),
                    )
                }
                HorizontalDivider(Modifier.padding(horizontal = 16.dp))
                AccountRow(
                    service = ServiceStyle.WhatsApp,
                    name = whatsapp?.handle ?: stringResource(R.string.service_whatsapp),
                    status = when (whatsapp?.status) {
                        null -> stringResource(R.string.settings_not_signed_in)
                        is AccountStatus.Active -> whatsapp.displayName
                        else -> stringResource(R.string.settings_needs_attention)
                    },
                    action = if (whatsapp == null || whatsapp.status !is AccountStatus.Active) onWhatsAppLogin else ({ confirmSignOut = whatsapp }),
                    actionLabel = stringResource(if (whatsapp == null || whatsapp.status !is AccountStatus.Active) R.string.whatsapp_link_action else R.string.settings_sign_out),
                )
            }

            if (instagram != null || messenger != null || signal != null || telegram != null || whatsapp != null) {
                val power = context.getSystemService(PowerManager::class.java)
                val exempt = remember(refresh) { power.isIgnoringBatteryOptimizations(context.packageName) }
                SectionLabel(stringResource(R.string.settings_background))
                Group {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(20.dp)) {
                        Text(stringResource(R.string.settings_background_body), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
                        if (exempt) {
                            Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(start = 12.dp))
                        } else {
                            TextButton(onClick = {
                                batteryRequest.launch(
                                    Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, "package:${context.packageName}".toUri()),
                                )
                            }) { Text(stringResource(R.string.settings_background_allow)) }
                        }
                    }
                }
            }

            SectionLabel(stringResource(R.string.settings_appearance))
            Group { AppearanceSettings(app, colorSource) }

            SectionLabel(stringResource(R.string.settings_typography))
            Group { TypographySettings(app) }

            SectionLabel(stringResource(R.string.settings_privacy))
            Group {
                InfoRow(Icons.Rounded.Shield, stringResource(R.string.settings_encrypted_storage))
                ClickRow(Icons.Rounded.DeleteForever, stringResource(R.string.settings_reset), stringResource(R.string.settings_reset_body)) { confirmReset = true }
            }

            SectionLabel(stringResource(R.string.settings_support))
            Group {
                ClickRow(Icons.Rounded.Star, stringResource(R.string.settings_star), stringResource(R.string.settings_star_body)) {
                    context.startActivity(Intent(Intent.ACTION_VIEW, SOURCE_URL.toUri()))
                }
                ClickRow(Icons.Rounded.LocalCafe, stringResource(R.string.settings_coffee), COFFEE_URL.removePrefix("https://")) {
                    context.startActivity(Intent(Intent.ACTION_VIEW, COFFEE_URL.toUri()))
                }
            }

            SectionLabel(stringResource(R.string.settings_about))
            Group {
                InfoRow(null, stringResource(R.string.settings_version, BuildConfig.VERSION_NAME) + "\n" + stringResource(R.string.settings_license))
                if (fr.messenfeur.app.update.Updater.enabled) UpdateRow()
                ClickRow(Icons.Rounded.Code, stringResource(R.string.settings_source), SOURCE_URL) {
                    context.startActivity(Intent(Intent.ACTION_VIEW, SOURCE_URL.toUri()))
                }
            }
            Spacer(Modifier.height(32.dp))
        }
    }

    confirmSignOut?.let { account ->
        AlertDialog(
            onDismissRequest = { confirmSignOut = null },
            title = { Text(stringResource(R.string.settings_sign_out_title, account.handle ?: account.displayName)) },
            text = { Text(stringResource(R.string.settings_sign_out_body)) },
            confirmButton = {
                ConfirmButton(destructive = true, onClick = {
                    confirmSignOut = null
                    scope.launch { runCatching { app.messenfeur.signOut(account.id) } }
                }) { Text(stringResource(R.string.settings_sign_out)) }
            },
            dismissButton = { TextButton(onClick = { confirmSignOut = null }) { Text(stringResource(R.string.settings_cancel)) } },
        )
    }

    if (confirmReset) {
        AlertDialog(
            onDismissRequest = { confirmReset = false },
            icon = { Icon(Icons.Rounded.DeleteForever, contentDescription = null) },
            title = { Text(stringResource(R.string.settings_reset)) },
            text = { Text(stringResource(R.string.settings_reset_body)) },
            confirmButton = {
                ConfirmButton(destructive = true, onClick = { confirmReset = false; app.resetLocalData() }) { Text(stringResource(R.string.settings_reset_confirm)) }
            },
            dismissButton = { TextButton(onClick = { confirmReset = false }) { Text(stringResource(R.string.settings_cancel)) } },
        )
    }
}

/** Theme, palette and profile pictures, with Material 3 Expressive connected buttons. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun AppearanceSettings(app: MessenfeurApp, colorSource: ColorSource) {
    val themeMode by app.preferences.themeMode.collectAsStateWithLifecycle()
    val profilePhotos by app.preferences.profilePhotos.collectAsStateWithLifecycle()
    Column(Modifier.padding(horizontal = 20.dp, vertical = 16.dp)) {
        Text(stringResource(R.string.settings_theme), style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(12.dp))
        val modes = listOf(
            Triple(ThemeMode.System, R.string.settings_theme_system, Icons.Rounded.BrightnessAuto),
            Triple(ThemeMode.Light, R.string.settings_theme_light, Icons.Rounded.LightMode),
            Triple(ThemeMode.Dark, R.string.settings_theme_dark, Icons.Rounded.DarkMode),
        )
        ConnectedChoices(modes.map { (mode, label, icon) -> Choice(stringResource(label), icon, themeMode == mode) { app.preferences.setThemeMode(mode) } })

        Spacer(Modifier.height(20.dp))
        Text(stringResource(R.string.settings_colors), style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(12.dp))
        val sources = buildList {
            add(Triple(ColorSource.Brand, R.string.settings_colors_brand, Icons.Rounded.Palette))
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) add(Triple(ColorSource.Wallpaper, R.string.settings_colors_wallpaper, Icons.Rounded.Wallpaper))
        }
        ConnectedChoices(sources.map { (source, label, icon) -> Choice(stringResource(label), icon, colorSource == source) { app.preferences.setColorSource(source) } })
    }
    HorizontalDivider(Modifier.padding(horizontal = 16.dp))
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth()
            .toggleable(value = profilePhotos, role = Role.Switch, onValueChange = app.preferences::setProfilePhotos)
            .padding(horizontal = 20.dp, vertical = 14.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(stringResource(R.string.settings_profile_photos), style = MaterialTheme.typography.titleMedium)
            Text(
                stringResource(R.string.settings_profile_photos_body),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(checked = profilePhotos, onCheckedChange = null, modifier = Modifier.padding(start = 12.dp))
    }
}

private data class Choice(val label: String, val icon: ImageVector, val selected: Boolean, val onSelect: () -> Unit)

/** One choice among a few, as a connected button group: the selected one fills and rounds. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ConnectedChoices(choices: List<Choice>) {
    Row(
        Modifier.fillMaxWidth().selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween),
    ) {
        choices.forEachIndexed { index, choice ->
            ToggleButton(
                checked = choice.selected,
                onCheckedChange = { if (!choice.selected) choice.onSelect() },
                shapes = when (index) {
                    0 -> ButtonGroupDefaults.connectedLeadingButtonShapes()
                    choices.lastIndex -> ButtonGroupDefaults.connectedTrailingButtonShapes()
                    else -> ButtonGroupDefaults.connectedMiddleButtonShapes()
                },
                modifier = Modifier.weight(1f).heightIn(min = 48.dp).semantics { role = Role.RadioButton },
            ) {
                Icon(choice.icon, contentDescription = null, modifier = Modifier.size(ToggleButtonDefaults.IconSize))
                Spacer(Modifier.size(ToggleButtonDefaults.IconSpacing))
                // Shrinks rather than cuts the label when the typeface runs wide.
                androidx.compose.foundation.text.BasicText(
                    choice.label,
                    maxLines = 1,
                    style = MaterialTheme.typography.labelLarge.copy(color = androidx.compose.material3.LocalContentColor.current),
                    autoSize = androidx.compose.foundation.text.TextAutoSize.StepBased(minFontSize = 10.sp, maxFontSize = MaterialTheme.typography.labelLarge.fontSize),
                )
            }
        }
    }
}

@Composable
private fun TypographySettings(app: MessenfeurApp) {
    val typeface by app.preferences.typeface.collectAsStateWithLifecycle()
    val weight by app.preferences.fontWeight.collectAsStateWithLifecycle()
    Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
        BubblePreview()
        HorizontalDivider(Modifier.padding(top = 4.dp, bottom = 8.dp))
        TypefaceChoice.entries.forEach { choice ->
            val label = stringResource(when (choice) {
                TypefaceChoice.GoogleSansFlex -> R.string.typeface_google
                TypefaceChoice.BricolageGrotesque -> R.string.typeface_bricolage
                TypefaceChoice.Outfit -> R.string.typeface_outfit
                TypefaceChoice.MessenfeurUI -> R.string.typeface_messenfeur_ui
            })
            val sample = remember(choice, weight) { messenfeurTypography(choice, weight).titleMedium }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth().height(48.dp).selectable(
                    selected = typeface == choice,
                    role = Role.RadioButton,
                    onClick = { app.preferences.setTypeface(choice) },
                ),
            ) {
                RadioButton(selected = typeface == choice, onClick = null)
                Text(label, style = sample, modifier = Modifier.padding(start = 12.dp))
            }
        }
        HorizontalDivider(Modifier.padding(vertical = 8.dp))
        val weightLabel = stringResource(R.string.settings_font_weight)
        Text(weightLabel, style = MaterialTheme.typography.titleMedium)
        val slider = rememberSliderState(weight.toFloat(), 3, 300f..700f)
        Slider(
            state = slider,
            onValueChange = {
                slider.value = it
                app.preferences.setFontWeight((it / 100f).roundToInt() * 100)
            },
            modifier = Modifier.semantics { contentDescription = weightLabel },
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(stringResource(R.string.settings_font_light), style = MaterialTheme.typography.labelMedium)
            Text(stringResource(R.string.settings_font_bold), style = MaterialTheme.typography.labelMedium)
        }
    }
}

/**
 * Two message bubbles drawn like the conversation draws them, in the typeface and weight being
 * chosen: the theme follows the preferences, so the sample changes as the choice does.
 */
@Composable
private fun BubblePreview() {
    val colors = MaterialTheme.colorScheme
    val large = 24.dp
    val tail = 11.dp
    val motion = MaterialTheme.motionScheme.defaultSpatialSpec<IntSize>()
    Column(
        Modifier
            .fillMaxWidth()
            .padding(top = 6.dp, bottom = 10.dp)
            .clip(MaterialTheme.shapes.large)
            .background(colors.surfaceContainerLowest)
            .padding(horizontal = 12.dp, vertical = 14.dp)
            .animateContentSize(motion),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            stringResource(R.string.settings_typography_preview),
            style = MaterialTheme.typography.labelMedium,
            color = colors.onSurfaceVariant,
            modifier = Modifier.padding(start = 4.dp, bottom = 4.dp),
        )
        PreviewBubble(
            text = stringResource(R.string.settings_typography_sample_received),
            mine = false,
            shape = RoundedCornerShape(topStart = large, topEnd = large, bottomEnd = large, bottomStart = tail),
        )
        PreviewBubble(
            text = stringResource(R.string.settings_typography_sample_sent),
            mine = true,
            shape = RoundedCornerShape(topStart = large, topEnd = large, bottomEnd = tail, bottomStart = large),
        )
    }
}

@Composable
private fun PreviewBubble(text: String, mine: Boolean, shape: Shape) {
    val colors = MaterialTheme.colorScheme
    Box(Modifier.fillMaxWidth(), contentAlignment = if (mine) Alignment.CenterEnd else Alignment.CenterStart) {
        Surface(
            color = if (mine) colors.primaryContainer else colors.surfaceContainerHighest,
            contentColor = if (mine) colors.onPrimaryContainer else colors.onSurface,
            shape = shape,
            modifier = Modifier.padding(start = if (mine) 40.dp else 0.dp, end = if (mine) 0.dp else 40.dp),
        ) {
            Text(text, style = BubbleTextStyle, modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp))
        }
    }
}

private const val SOURCE_URL = "https://github.com/jean-voila/Messenfeur"
private const val COFFEE_URL = "https://buymeacoffee.com/jean_voila"

/** The update found on GitHub, its download, or a button to look now. */
@Composable
private fun UpdateRow() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val state by fr.messenfeur.app.update.Updater.state.collectAsStateWithLifecycle()
    val (body, action) = when (val current = state) {
        is fr.messenfeur.app.update.Updater.State.Available ->
            stringResource(R.string.update_version, current.release.version) to { fr.messenfeur.app.update.Updater.download(context, current.release) }
        is fr.messenfeur.app.update.Updater.State.Downloading ->
            (current.progress?.let { stringResource(R.string.update_downloading_progress, (it * 100).roundToInt()) } ?: stringResource(R.string.update_downloading)) to null
        is fr.messenfeur.app.update.Updater.State.Installing -> stringResource(R.string.update_installing) to null
        is fr.messenfeur.app.update.Updater.State.Confirm -> stringResource(R.string.update_ready) to null
        fr.messenfeur.app.update.Updater.State.Checking -> stringResource(R.string.update_checking) to null
        fr.messenfeur.app.update.Updater.State.UpToDate -> stringResource(R.string.update_up_to_date) to { scope.launch { fr.messenfeur.app.update.Updater.check(context, manual = true) }; Unit }
        is fr.messenfeur.app.update.Updater.State.Failed -> stringResource(R.string.update_failed) to { scope.launch { fr.messenfeur.app.update.Updater.check(context, manual = true) }; Unit }
        fr.messenfeur.app.update.Updater.State.Idle -> stringResource(R.string.update_check) to { scope.launch { fr.messenfeur.app.update.Updater.check(context, manual = true) }; Unit }
    }
    ClickRow(Icons.Rounded.SystemUpdate, stringResource(R.string.update_channel), body) { action?.invoke() }
}

@Composable
private fun Group(content: @Composable () -> Unit) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainerLow, shape = MaterialTheme.shapes.large, modifier = Modifier.fillMaxWidth()) {
        Column { content() }
    }
}

@Composable
private fun AccountRow(
    service: ServiceStyle,
    name: String,
    status: String,
    action: (() -> Unit)? = null,
    actionLabel: String? = null,
    done: Boolean = false,
) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 14.dp)) {
        ServiceBadge(service, size = 36.dp)
        Column(Modifier.weight(1f).padding(start = 16.dp)) {
            Text(name, style = MaterialTheme.typography.titleMedium)
            Text(status, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        when {
            action != null && actionLabel != null -> FilledTonalButton(onClick = action) { Text(actionLabel) }
            done -> Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
        }
    }
}

@Composable
private fun InfoRow(icon: ImageVector?, text: String) {
    Row(verticalAlignment = Alignment.Top, modifier = Modifier.fillMaxWidth().padding(20.dp)) {
        if (icon != null) Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(end = 16.dp))
        Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun ClickRow(icon: ImageVector, title: String, body: String, onClick: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).padding(20.dp)) {
        Surface(
            shape = MaterialTheme.shapes.medium,
            color = MaterialTheme.colorScheme.secondaryContainer,
            contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        ) {
            Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) { Icon(icon, contentDescription = null) }
        }
        Column(Modifier.padding(start = 14.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(body, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
