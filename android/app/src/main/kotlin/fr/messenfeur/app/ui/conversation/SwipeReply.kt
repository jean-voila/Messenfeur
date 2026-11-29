package fr.messenfeur.app.ui.conversation

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Reply
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun SwipeReply(onReply: (() -> Unit)?, content: @Composable () -> Unit) {
    if (onReply == null) {
        content()
        return
    }

    val reply by rememberUpdatedState(onReply)
    val haptics = LocalHapticFeedback.current
    val direction = if (LocalLayoutDirection.current == LayoutDirection.Ltr) 1 else -1
    val threshold = with(LocalDensity.current) { 52.dp.toPx() }
    var distance by remember { mutableFloatStateOf(0f) }
    var dragging by remember { mutableStateOf(false) }
    val settling by animateFloatAsState(
        targetValue = if (dragging) distance else 0f,
        animationSpec = MaterialTheme.motionScheme.fastSpatialSpec(),
        label = "Reply swipe",
    )

    Box(
        Modifier.fillMaxWidth().pointerInput(direction, threshold, haptics) {
            detectHorizontalDragGestures(
                onDragStart = {
                    distance = 0f
                    dragging = true
                },
                onDragEnd = {
                    if (distance >= threshold) {
                        haptics.performHapticFeedback(HapticFeedbackType.Confirm)
                        reply()
                    }
                    dragging = false
                },
                onDragCancel = { dragging = false },
                onHorizontalDrag = { change, delta ->
                    change.consume()
                    distance = (distance + delta * direction).coerceIn(0f, threshold * 1.45f)
                },
            )
        },
    ) {
        if (dragging || settling > 0f) {
            val colors = MaterialTheme.colorScheme
            Surface(
                shape = CircleShape,
                color = if (distance >= threshold && dragging) colors.primary else colors.secondaryContainer,
                contentColor = if (distance >= threshold && dragging) colors.onPrimary else colors.onSecondaryContainer,
                modifier = Modifier.align(Alignment.CenterStart).padding(start = 4.dp).size(38.dp)
                    .graphicsLayer {
                        val progress = ((if (dragging) distance else settling) / threshold).coerceIn(0f, 1f)
                        alpha = progress
                        scaleX = 0.72f + progress * 0.28f
                        scaleY = scaleX
                    },
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(Icons.AutoMirrored.Rounded.Reply, contentDescription = null, modifier = Modifier.size(20.dp))
                }
            }
        }
        Box(Modifier.graphicsLayer { translationX = (if (dragging) distance else settling) * direction }) {
            content()
        }
    }
}
