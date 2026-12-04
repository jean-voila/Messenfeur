package fr.messenfeur.app.ui.inbox

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Forum
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import fr.messenfeur.app.R
import fr.messenfeur.app.ui.common.EmptyState
import fr.messenfeur.designsystem.ServiceBadge
import fr.messenfeur.designsystem.ServiceStyle

@Composable
internal fun SetupPanel(smsAvailable: Boolean, isDefaultSms: Boolean, onMakeDefault: () -> Unit, onInstagram: () -> Unit, onSignal: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        EmptyState(
            Icons.Rounded.Forum,
            stringResource(R.string.inbox_empty_title),
            body = stringResource(R.string.inbox_empty_body),
        )
        SetupService(
            service = ServiceStyle.Instagram,
            title = stringResource(R.string.setup_instagram_title),
            description = stringResource(R.string.setup_instagram_body),
            action = stringResource(R.string.settings_sign_in),
            onClick = onInstagram,
        )
        SetupService(
            service = ServiceStyle.Signal,
            title = stringResource(R.string.setup_signal_title),
            description = stringResource(R.string.setup_signal_body),
            action = stringResource(R.string.signal_link_action),
            onClick = onSignal,
        )
        if (smsAvailable && !isDefaultSms) {
            SetupService(
                service = ServiceStyle.Sms,
                title = stringResource(R.string.setup_sms_title),
                description = stringResource(R.string.setup_sms_body),
                action = stringResource(R.string.setup_sms_action),
                onClick = onMakeDefault,
            )
        }
    }
}

@Composable
private fun SetupService(service: ServiceStyle, title: String, description: String, action: String, onClick: () -> Unit) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainerLow, shape = MaterialTheme.shapes.extraLarge, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                ServiceBadge(service, size = 32.dp)
                Text(title, style = MaterialTheme.typography.titleLarge)
            }
            Text(description, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Button(onClick = onClick) { Text(action) }
        }
    }
}
