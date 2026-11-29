package fr.messenfeur.app.navigation

import android.animation.ValueAnimator
import android.os.Build
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import androidx.navigation3.runtime.NavEntryDecorator
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.ui.LocalNavAnimatedContentScope
import androidx.navigationevent.NavigationEvent
import androidx.navigationevent.NavigationEventTransitionState
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner

private val BackGestureEasing = CubicBezierEasing(0.1f, 0.1f, 0f, 1f)

@Composable
internal fun rememberPredictiveBackSurface(): NavEntryDecorator<NavKey> {
    val dispatcher = LocalNavigationEventDispatcherOwner.current?.navigationEventDispatcher
    val gesture = dispatcher?.transitionState?.collectAsState()
    return remember(gesture) {
        NavEntryDecorator { entry ->
            val transition = LocalNavAnimatedContentScope.current.transition
            val progress = (gesture?.value as? NavigationEventTransitionState.InProgress)
                ?.takeIf { it.direction == NavigationEventTransitionState.TRANSITIONING_BACK }
                ?.latestEvent
                ?.takeIf { transition.currentState != transition.targetState && ValueAnimator.areAnimatorsEnabled() }

            val closing = transition.targetState == EnterExitState.PostExit
            var lastClosing by remember { mutableStateOf(false) }
            var lastDirection by remember { mutableStateOf(1f) }
            val direction = if (progress?.swipeEdge == NavigationEvent.EDGE_RIGHT) -1f else 1f
            SideEffect {
                if (progress != null) {
                    lastClosing = closing
                    lastDirection = direction
                }
            }
            val fraction by animateFloatAsState(
                targetValue = progress?.progress?.let(BackGestureEasing::transform) ?: 0f,
                animationSpec = if (progress != null) snap() else tween(165, easing = BackGestureEasing),
                label = "Back gesture surface",
            )
            val isClosing = if (progress == null) lastClosing else closing
            val shift = if (progress == null) lastDirection else direction

            Box(Modifier.fillMaxSize().graphicsLayer {
                val amount = fraction
                renderEffect = if (amount > 0.001f && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    val radius = amount * (if (isClosing) 3.5.dp else 9.dp).toPx()
                    BlurEffect(radius, radius, TileMode.Clamp)
                } else null
                val closingAmount = if (isClosing) amount else 0f
                scaleX = 1f - 0.10f * closingAmount
                scaleY = scaleX
                translationX = shift * closingAmount * (size.width * 0.05f - 8.dp.toPx()).coerceAtLeast(0f)
                clip = closingAmount > 0.001f
                if (clip) shape = RoundedCornerShape(28.dp * closingAmount)
                shadowElevation = 14.dp.toPx() * closingAmount
            }) { entry.Content() }
        }
    }
}
