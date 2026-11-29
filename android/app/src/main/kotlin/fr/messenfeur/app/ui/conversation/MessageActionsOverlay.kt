package fr.messenfeur.app.ui.conversation

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import fr.messenfeur.app.R

/** One entry of the menu shown next to a held message. */
internal data class MessageAction(val icon: ImageVector, val label: String, val destructive: Boolean = false, val onClick: () -> Unit)

/**
 * What a long press on a message shows, as in Instagram: the conversation stays visible
 * under a light scrim, the held message stays bright, quick reactions sit above it and the
 * actions next to it. A tap outside closes it.
 *
 * Draw it over the whole screen, in the same coordinates as [anchor], the message's bounds.
 */
@Composable
internal fun MessageActionsOverlay(
    anchor: Rect,
    alignEnd: Boolean,
    currentReaction: String?,
    onReact: ((String) -> Unit)?,
    actions: List<MessageAction>,
    onDismiss: () -> Unit,
) {
    val appear = remember { Animatable(0f) }
    LaunchedEffect(Unit) { appear.animateTo(1f, spring(dampingRatio = 0.75f, stiffness = 500f)) }
    val scrim = MaterialTheme.colorScheme.scrim.copy(alpha = 0.45f)
    BackHandler(onBack = onDismiss)
    run {
        Box(Modifier.fillMaxSize()) {
            // The scrim leaves a hole where the message is.
            Canvas(
                Modifier
                    .fillMaxSize()
                    .graphicsLayer { alpha = appear.value }
                    .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onDismiss),
            ) {
                val hole = Path().apply {
                    addRoundRect(androidx.compose.ui.geometry.RoundRect(anchor.inflate(4.dp.toPx()), CornerRadius(22.dp.toPx())))
                }
                val all = Path().apply { addRect(Rect(0f, 0f, size.width, size.height)) }
                drawPath(Path.combine(PathOperation.Difference, all, hole), scrim)
            }
            val gap = with(LocalDensity.current) { 8.dp.roundToPx() }
            val margin = with(LocalDensity.current) { 12.dp.roundToPx() }
            Layout(
                content = {
                    if (onReact != null) ReactionBar(currentReaction, onReact) else Box(Modifier)
                    ActionMenu(actions)
                },
                modifier = Modifier.fillMaxSize().graphicsLayer {
                    alpha = appear.value
                    scaleX = 0.9f + 0.1f * appear.value
                    scaleY = 0.9f + 0.1f * appear.value
                },
            ) { measurables, constraints ->
                val loose = constraints.copy(minWidth = 0, minHeight = 0)
                val bar = measurables[0].measure(loose)
                val menu = measurables[1].measure(loose)
                layout(constraints.maxWidth, constraints.maxHeight) {
                    fun x(width: Int): Int {
                        val wanted = if (alignEnd) anchor.right.toInt() - width else anchor.left.toInt()
                        return wanted.coerceIn(margin, (constraints.maxWidth - width - margin).coerceAtLeast(margin))
                    }
                    var menuY = anchor.bottom.toInt() + gap
                    var barY = anchor.top.toInt() - gap - bar.height
                    if (menuY + menu.height > constraints.maxHeight - margin * 4) {
                        // No room below: everything goes above the message.
                        menuY = anchor.top.toInt() - gap - menu.height
                        barY = menuY - gap - bar.height
                    }
                    barY = barY.coerceAtLeast(margin * 4)
                    menuY = menuY.coerceIn(margin * 4, (constraints.maxHeight - menu.height - margin).coerceAtLeast(margin))
                    bar.place(x(bar.width), barY)
                    menu.place(x(menu.width), menuY)
                }
            }
        }
    }
}

@Composable
private fun ReactionBar(current: String?, onReact: (String) -> Unit) {
    Surface(shape = RoundedCornerShape(32.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh, shadowElevation = 6.dp) {
        Row(horizontalArrangement = Arrangement.spacedBy(2.dp), modifier = Modifier.padding(horizontal = 6.dp, vertical = 6.dp)) {
            QuickReactions.forEach { emoji ->
                val label = stringResource(R.string.conversation_react, emoji)
                Box(
                    contentAlignment = androidx.compose.ui.Alignment.Center,
                    modifier = Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .background(if (emoji == current) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent)
                        .clickable(onClickLabel = label) { onReact(emoji) }
                        .semantics { contentDescription = label },
                ) {
                    Text(emoji, style = MaterialTheme.typography.headlineSmall)
                }
            }
        }
    }
}

@Composable
private fun ActionMenu(actions: List<MessageAction>) {
    Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh, shadowElevation = 6.dp) {
        Column(Modifier.width(232.dp).padding(vertical = 6.dp)) {
            actions.forEach { action ->
                val tint = if (action.destructive) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
                Row(
                    verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                    modifier = Modifier.clickable(onClick = action.onClick).padding(horizontal = 18.dp, vertical = 12.dp).fillMaxWidth(),
                ) {
                    Text(action.label, style = MaterialTheme.typography.bodyLarge, color = tint, modifier = Modifier.weight(1f))
                    Icon(action.icon, contentDescription = null, tint = tint, modifier = Modifier.size(20.dp))
                }
            }
        }
    }
}

