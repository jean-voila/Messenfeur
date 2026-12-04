package fr.messenfeur.app.ui.common

import androidx.compose.foundation.layout.RowScope
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable

/**
 * The action that confirms a dialog: a filled button, in the error colors when it destroys
 * something (deleting, leaving, blocking). Cancelling stays a text button beside it.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun ConfirmButton(
    onClick: () -> Unit,
    destructive: Boolean = false,
    enabled: Boolean = true,
    content: @Composable RowScope.() -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Button(
        onClick = onClick,
        enabled = enabled,
        shapes = ButtonDefaults.shapes(),
        colors = if (destructive) {
            ButtonDefaults.buttonColors(containerColor = colors.error, contentColor = colors.onError)
        } else {
            ButtonDefaults.buttonColors()
        },
        content = content,
    )
}
