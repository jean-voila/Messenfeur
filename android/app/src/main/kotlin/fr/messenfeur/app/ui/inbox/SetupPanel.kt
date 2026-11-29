package fr.messenfeur.app.ui.inbox

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import fr.messenfeur.designsystem.ServiceBadge
import fr.messenfeur.designsystem.ServiceStyle

/** What the inbox shows before any conversation exists: how to connect a service. */
@Composable
fun SetupPanel(smsAvailable: Boolean, isDefaultSms: Boolean, onMakeDefault: () -> Unit, onInstagram: () -> Unit, modifier: Modifier = Modifier) {
    Column(
        verticalArrangement = Arrangement.Center,
        modifier = modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
    ) {
        Text(stringResource(R.string.inbox_empty_title), style = MaterialTheme.typography.headlineMedium)
        Spacer(Modifier.height(8.dp))
        Text(stringResource(R.string.inbox_empty_body), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(24.dp))
        if (smsAvailable && !isDefaultSms) {
            Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh, shape = MaterialTheme.shapes.extraLarge, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(24.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        ServiceBadge(ServiceStyle.Sms, size = 32.dp)
                        Text(stringResource(R.string.setup_sms_title), style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(start = 16.dp))
                    }
                    Spacer(Modifier.height(12.dp))
                    Text(stringResource(R.string.setup_sms_body), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(20.dp))
                    Button(onClick = onMakeDefault) { Text(stringResource(R.string.setup_sms_action)) }
                }
            }
            Spacer(Modifier.height(16.dp))
        }
        Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh, shape = MaterialTheme.shapes.extraLarge, modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(24.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    ServiceBadge(ServiceStyle.Instagram, size = 32.dp)
                    Text(stringResource(R.string.setup_instagram_title), style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(start = 16.dp))
                }
                Spacer(Modifier.height(12.dp))
                Text(stringResource(R.string.setup_instagram_body), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(20.dp))
                Button(onClick = onInstagram) { Text(stringResource(R.string.settings_sign_in)) }
            }
        }
        Spacer(Modifier.height(16.dp))
        Text(stringResource(R.string.setup_coming_soon), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
