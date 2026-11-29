package fr.messenfeur.app.ui.conversation

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import fr.messenfeur.core.ffi.MessageRecord
import kotlinx.coroutines.launch

internal fun arrivingMessageIds(previous: List<MessageRecord>?, current: List<MessageRecord>): Set<String> {
    // Initial history and backfilled pages should appear in place.
    if (previous == null || current.isEmpty()) return emptySet()
    val previousHead = previous.firstOrNull() ?: return setOf(current.first().id)
    val known = previous.mapTo(mutableSetOf()) { it.id }
    val headIndex = current.indexOfFirst { it.id == previousHead.id }
    val candidates = if (headIndex >= 0) current.take(headIndex)
    else current.takeWhile { it.id !in known && it.sentAtMs >= previousHead.sentAtMs }
    return candidates.filterNot { it.id in known }.mapTo(mutableSetOf()) { it.id }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun MessageEntrance(id: String, arriving: Boolean, outgoing: Boolean, content: @Composable () -> Unit) {
    val initial = remember(id) { if (arriving) 0f else 1f }
    val placement = remember(id) { Animatable(initial) }
    val opacity = remember(id) { Animatable(initial) }
    val motion = MaterialTheme.motionScheme.defaultSpatialSpec<Float>()
    val endDirection = if (LocalLayoutDirection.current == LayoutDirection.Ltr) 1f else -1f
    LaunchedEffect(id) {
        if (initial == 0f) {
            launch { placement.animateTo(1f, motion) }
            opacity.animateTo(1f, tween(170))
        }
    }
    Box(Modifier.graphicsLayer {
        val offset = 1f - placement.value
        val direction = if (outgoing) endDirection else -endDirection
        translationX = direction * (if (outgoing) 28.dp else 18.dp).toPx() * offset
        translationY = (if (outgoing) 36.dp else 12.dp).toPx() * offset
        scaleX = 1f - (if (outgoing) 0.14f else 0.07f) * offset
        scaleY = scaleX
        transformOrigin = TransformOrigin(if (direction > 0) 0.94f else 0.06f, 1f)
        alpha = opacity.value
    }) { content() }
}
