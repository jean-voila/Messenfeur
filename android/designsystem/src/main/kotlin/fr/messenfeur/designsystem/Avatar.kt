package fr.messenfeur.designsystem

import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Group
import androidx.compose.material.icons.rounded.Sms
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.layout.ContentScale
import androidx.compose.runtime.staticCompositionLocalOf
import coil3.compose.AsyncImage

/** Whether profile pictures are shown; when not, avatars keep their initials. */
val LocalShowProfilePhotos = staticCompositionLocalOf { true }

/** Small round mark naming a service, drawn on avatars and next to conversation titles. */
@Composable
fun ServiceBadge(service: ServiceStyle, modifier: Modifier = Modifier, size: Dp = 18.dp) {
    val colors = LocalServiceColors.current
    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(colors.of(service))
            .clearAndSetSemantics { },
        contentAlignment = Alignment.Center,
    ) {
        val glyphModifier = Modifier.size(size * 0.58f)
        when (val glyph = service.glyph) {
            null -> Icon(Icons.Rounded.Sms, contentDescription = null, tint = colors.onBadge, modifier = glyphModifier)
            // A blue bubble on white; its zigzag is cut out and shows the white below.
            else if service == ServiceStyle.Messenger -> Icon(
                painterResource(glyph),
                contentDescription = null,
                tint = colors.messengerGlyph,
                modifier = Modifier.size(size * 0.74f),
            )
            else -> Icon(painterResource(glyph), contentDescription = null, tint = colors.onBadge, modifier = glyphModifier)
        }
    }
}

/**
 * Profile picture, or initials on a tinted shape while it loads or when there is none. Direct
 * conversations are circles; groups use the Material 3 Expressive cookie shape, so both read
 * differently at a glance. The service badge sits on the lower edge.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun ConversationAvatar(
    name: String,
    service: ServiceStyle?,
    isGroup: Boolean,
    modifier: Modifier = Modifier,
    imageUrl: String? = null,
    size: Dp = 52.dp,
    badgeOutline: Color = MaterialTheme.colorScheme.surface,
    /** Drawn instead of the initials, like the note of Signal's Note to Self. */
    icon: ImageVector? = null,
) {
    val (container, content) = avatarColors(name)
    val shape = if (isGroup) MaterialShapes.Cookie9Sided.toShape() else CircleShape
    Box(modifier = modifier.size(size)) {
        Box(
            modifier = Modifier
                .matchParentSize()
                .clip(shape)
                .background(container),
            contentAlignment = Alignment.Center,
        ) {
            val initials = initialsOf(name)
            if (icon != null) {
                Icon(icon, contentDescription = null, tint = content, modifier = Modifier.size(size * 0.5f))
            } else if (isGroup && initials.isEmpty()) {
                Icon(Icons.Rounded.Group, contentDescription = null, tint = content, modifier = Modifier.size(size * 0.5f))
            } else {
                Text(
                    text = initials,
                    color = content,
                    fontFamily = MaterialTheme.typography.titleMedium.fontFamily,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = (size.value * 0.38f).sp,
                )
            }
            if (imageUrl != null && LocalShowProfilePhotos.current) {
                AsyncImage(
                    model = imageUrl,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.matchParentSize(),
                )
            }
        }
        if (service != null) {
            ServiceBadge(
                service = service,
                size = size * 0.38f,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .offset(x = 2.dp, y = 2.dp)
                    .border(2.dp, badgeOutline, CircleShape),
            )
        }
    }
}

/** Up to two initials, from the first letters of the first two words. */
fun initialsOf(name: String): String {
    val words = name.split(' ', '-', '_').filter { word -> word.firstOrNull()?.isLetter() == true }
    return words.take(2).joinToString("") { it.first().uppercase() }
}

@Composable
private fun avatarColors(name: String): Pair<Color, Color> {
    val scheme = MaterialTheme.colorScheme
    val palette = listOf(
        scheme.primaryContainer to scheme.onPrimaryContainer,
        scheme.secondaryContainer to scheme.onSecondaryContainer,
        // The lime accent is kept for single highlights (design/IDENTITY.md): avatars stay blue.
        scheme.surfaceVariant to scheme.onSurface,
        scheme.surfaceContainerHighest to scheme.onSurfaceVariant,
    )
    return palette[Math.floorMod(name.hashCode(), palette.size)]
}
