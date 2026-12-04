package fr.messenfeur.app.ui.conversation

import android.os.Build
import android.window.BackEvent
import android.window.OnBackAnimationCallback
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import androidx.annotation.RequiresApi
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalView
import kotlinx.coroutines.launch
import android.animation.ValueAnimator
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.rememberTransition
import androidx.compose.animation.core.animateFloat
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.addOutline
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.PopupProperties
import fr.messenfeur.app.R
import kotlinx.coroutines.CancellationException

internal data class MessageAction(val icon: ImageVector, val label: String, val destructive: Boolean = false, val onClick: () -> Unit)

/** A visible part of a pressed message (quote, media, bubble): where it is and its shape. */
internal data class LitPart(val bounds: Rect, val shape: androidx.compose.ui.graphics.Shape)

/** The overlay and the selected bubble share the same root coordinates. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun MessageActionsOverlay(
    anchor: Rect,
    alignEnd: Boolean,
    currentReaction: String?,
    onReact: ((String) -> Unit)?,
    actions: List<MessageAction>,
    visible: Boolean,
    onDismiss: () -> Unit,
    onDismissed: () -> Unit,
    /** A copy of the pressed item, drawn lifted above the scrim (the inbox's conversations). */
    lifted: (@Composable () -> Unit)? = null,
    liftedCorner: androidx.compose.ui.unit.Dp = 19.dp,
    menuWidth: androidx.compose.ui.unit.Dp = 252.dp,
    /** The pressed item's visible parts, lit through the scrim; the whole anchor when empty. */
    parts: List<LitPart> = emptyList(),
) {
    val motion = MaterialTheme.motionScheme
    val visibility = remember { MutableTransitionState(false) }.apply { targetState = visible }
    val transition = rememberTransition(visibility, label = "Message actions")
    val opacity by transition.animateFloat(transitionSpec = { motion.fastEffectsSpec() }, label = "Opacity") {
        if (it) 1f else 0f
    }
    val position by transition.animateFloat(transitionSpec = { motion.defaultSpatialSpec() }, label = "Position") {
        if (it) 1f else 0f
    }
    val back = remember { Animatable(0f) }
    LaunchedEffect(visible, transition.currentState, transition.isRunning) {
        if (!visible && !transition.currentState && !transition.isRunning) onDismissed()
    }
    val scrim = MaterialTheme.colorScheme.scrim.copy(alpha = 0.48f)
    val insets = WindowInsets.safeDrawing
    val density = LocalDensity.current
    val layoutDirection = LocalLayoutDirection.current
    val margin = with(density) { 10.dp.roundToPx() }
    val top = insets.getTop(density) + margin
    val bottomInset = insets.getBottom(density) + margin
    val left = insets.getLeft(density, layoutDirection) + margin
    val rightInset = insets.getRight(density, layoutDirection) + margin
    val gap = with(density) { 6.dp.roundToPx() }
    val heading = stringResource(R.string.conversation_message_actions)
    val gestureMotion = ValueAnimator.areAnimatorsEnabled()
    PredictiveBackHandler { events ->
        if (visible) {
            try {
                events.collect { if (gestureMotion) back.snapTo(it.progress) }
                onDismiss()
            } catch (_: CancellationException) {
                back.animateTo(0f, motion.fastSpatialSpec())
            }
        } else {
            events.collect {}
        }
    }
    Box(Modifier.fillMaxSize().semantics { paneTitle = heading }) {
        Canvas(
            Modifier.fillMaxSize().graphicsLayer { alpha = (opacity * (1f - back.value)).coerceIn(0f, 1f) }
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClickLabel = stringResource(R.string.conversation_cancel),
                    onClick = onDismiss,
                ),
        ) {
            val hole = Path()
            // A lifted copy stands on the scrim by itself: the item under it is hidden, not lit.
            if (lifted != null) {
                // No hole.
            } else if (parts.isEmpty()) {
                hole.addRoundRect(RoundRect(anchor.inflate(3.dp.toPx()), CornerRadius((liftedCorner + 3.dp).toPx())))
            } else {
                // Each part with its own shape, exactly: nothing around the message is lit.
                for (part in parts) {
                    val outline = part.shape.createOutline(part.bounds.size, layoutDirection, this)
                    hole.addPath(Path().apply { addOutline(outline) }, part.bounds.topLeft)
                }
            }
            val all = Path().apply { addRect(Rect(0f, 0f, size.width, size.height)) }
            drawPath(Path.combine(PathOperation.Difference, all, hole), scrim)
        }
        Layout(
            content = {
                Box(Modifier.graphicsLayer {
                    val progress = position * (1f - back.value)
                    scaleX = 0.81f + 0.19f * progress
                    scaleY = scaleX
                    translationY = 16.dp.toPx() * (1f - progress)
                    transformOrigin = TransformOrigin(0.5f, 1f)
                    alpha = (opacity * (1f - back.value)).coerceIn(0f, 1f)
                }) {
                    if (onReact != null) ReactionBar(currentReaction) { if (visible) onReact(it) }
                }
                Box(Modifier.graphicsLayer {
                    val progress = position * (1f - back.value)
                    scaleX = 0.89f + 0.11f * progress
                    scaleY = scaleX
                    translationY = -12.dp.toPx() * (1f - progress)
                    transformOrigin = TransformOrigin(if (alignEnd) 0.85f else 0.15f, 0f)
                    alpha = (opacity * (1f - back.value)).coerceIn(0f, 1f)
                }) { ActionMenu(actions, visible, menuWidth) }
                if (lifted != null) {
                    Box(Modifier.graphicsLayer {
                        val progress = position * (1f - back.value)
                        scaleX = 1f + 0.025f * progress
                        scaleY = scaleX
                        shadowElevation = 10.dp.toPx() * progress
                        shape = androidx.compose.foundation.shape.RoundedCornerShape(liftedCorner)
                        clip = true
                    }) { lifted() }
                }
            },
            modifier = Modifier.fillMaxSize(),
        ) { measurables, constraints ->
            val bottom = (constraints.maxHeight - bottomInset).coerceAtLeast(top)
            val right = (constraints.maxWidth - rightInset).coerceAtLeast(left)
            val loose = constraints.copy(minWidth = 0, minHeight = 0, maxWidth = right - left, maxHeight = bottom - top)
            val bar = measurables[0].measure(loose)
            val spacing = if (bar.height > 0) gap else 0
            val menu = measurables[1].measure(loose.copy(maxHeight = (loose.maxHeight - bar.height - spacing).coerceAtLeast(0)))
            val anchorTop = anchor.top.toInt()
            val anchorBottom = anchor.bottom.toInt()
            val reactionAbove = anchorTop - gap - bar.height
            val menuBelow = anchorBottom + gap
            val menuAbove = anchorTop - gap - menu.height
            val pairHeight = bar.height + spacing + menu.height
            val (barY, menuY) = when {
                menuBelow + menu.height <= bottom && reactionAbove >= top -> reactionAbove to menuBelow
                menuAbove - spacing - bar.height >= top -> (menuAbove - spacing - bar.height) to menuAbove
                menuBelow + pairHeight <= bottom -> menuBelow to (menuBelow + bar.height + spacing)
                else -> {
                    val pairTop = (anchorTop - pairHeight / 2).coerceIn(top, (bottom - pairHeight).coerceAtLeast(top))
                    pairTop to (pairTop + bar.height + spacing)
                }
            }
            val copy = measurables.getOrNull(2)?.measure(
                androidx.compose.ui.unit.Constraints.fixed(anchor.width.toInt().coerceAtLeast(0), anchor.height.toInt().coerceAtLeast(0)),
            )
            layout(constraints.maxWidth, constraints.maxHeight) {
                copy?.place(anchor.left.toInt(), anchor.top.toInt())
                fun x(width: Int): Int {
                    val alignRight = alignEnd == (layoutDirection == LayoutDirection.Ltr)
                    val wanted = if (alignRight) anchor.right.toInt() - width else anchor.left.toInt()
                    return wanted.coerceIn(left, (right - width).coerceAtLeast(left))
                }
                bar.place(x(bar.width), barY)
                menu.place(x(menu.width), menuY)
            }
        }
    }
}

@Composable
private fun ReactionBar(current: String?, onReact: (String) -> Unit) {
    Surface(shape = CircleShape, color = MaterialTheme.colorScheme.surfaceContainerHigh, shadowElevation = 8.dp) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            modifier = Modifier.widthIn(max = 340.dp).fillMaxWidth().padding(horizontal = 6.dp, vertical = 4.dp),
        ) {
            QuickReactions.forEach { emoji ->
                val label = stringResource(R.string.conversation_react, emoji)
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp).clip(CircleShape)
                        .background(if (emoji == current) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent)
                        .clickable(onClickLabel = label, role = Role.Button) { onReact(emoji) },
                ) {
                    Text(
                        emoji,
                        style = MaterialTheme.typography.headlineSmall,
                        modifier = Modifier.clearAndSetSemantics { contentDescription = label },
                    )
                }
            }
        }
    }
}

@Composable
private fun ActionMenu(actions: List<MessageAction>, visible: Boolean, width: androidx.compose.ui.unit.Dp = 252.dp) {
    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shadowElevation = 8.dp,
    ) {
        Column(Modifier.widthIn(max = width).fillMaxWidth().verticalScroll(rememberScrollState()).padding(vertical = 6.dp)) {
            actions.forEach { action -> ContextActionRow(action) { if (visible) action.onClick() } }
        }
    }
}

@Composable
internal fun ContextActionsMenu(expanded: Boolean, onDismiss: () -> Unit, actions: List<MessageAction>) {
    val motion = MaterialTheme.motionScheme
    val back = remember { Animatable(0f) }
    val gestureMotion = ValueAnimator.areAnimatorsEnabled()
    LaunchedEffect(expanded) { if (expanded) back.snapTo(0f) }
    val scope = rememberCoroutineScope()
    // The menu lives in its own focused window, so back goes to that window. Compose's popup
    // removed itself as soon as a back gesture started, while the system still sent that
    // gesture's progress to it, and the app crashed ("This input is not added to any
    // dispatcher"). The menu registers its own callback on its window instead: it follows the
    // gesture and closes only once the gesture is committed, as Android's predictive back does.
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismiss,
        properties = PopupProperties(focusable = true, dismissOnBackPress = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU),
        shape = MaterialTheme.shapes.large,
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        shadowElevation = 8.dp,
        modifier = Modifier.widthIn(min = 176.dp, max = 252.dp).graphicsLayer {
            val shrink = back.value
            scaleX = 1f - 0.1f * shrink
            scaleY = 1f - 0.1f * shrink
            alpha = 1f - 0.5f * shrink
            transformOrigin = TransformOrigin(1f, 0f)
        },
    ) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            MenuWindowBack(
                onProgress = { progress -> if (gestureMotion) scope.launch { back.snapTo(progress) } },
                onCancel = { scope.launch { back.animateTo(0f, motion.fastSpatialSpec()) } },
                onBack = onDismiss,
            )
        }
        actions.forEach { action ->
            ContextActionRow(action) {
                onDismiss()
                action.onClick()
            }
        }
    }
}

/** Back for a popup's own window: the gesture's progress, its cancellation, and its commit. */
@RequiresApi(Build.VERSION_CODES.TIRAMISU)
@Composable
private fun MenuWindowBack(onProgress: (Float) -> Unit, onCancel: () -> Unit, onBack: () -> Unit) {
    val view = LocalView.current
    val progress by rememberUpdatedState(onProgress)
    val cancel by rememberUpdatedState(onCancel)
    val back by rememberUpdatedState(onBack)
    DisposableEffect(view) {
        val dispatcher = view.findOnBackInvokedDispatcher()
        val callback: OnBackInvokedCallback = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            object : OnBackAnimationCallback {
                override fun onBackProgressed(event: BackEvent) = progress(event.progress)
                override fun onBackCancelled() = cancel()
                override fun onBackInvoked() = back()
            }
        } else {
            OnBackInvokedCallback { back() }
        }
        dispatcher?.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_OVERLAY, callback)
        onDispose { dispatcher?.unregisterOnBackInvokedCallback(callback) }
    }
}

@Composable
private fun ContextActionRow(action: MessageAction, onClick: () -> Unit = action.onClick) {
    val color = if (action.destructive) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
            .clickable(role = Role.Button, onClick = onClick).padding(horizontal = 14.dp, vertical = 8.dp),
    ) {
        Icon(action.icon, contentDescription = null, tint = color, modifier = Modifier.size(20.dp))
        Text(action.label, style = MaterialTheme.typography.bodyLarge, color = color)
    }
}
