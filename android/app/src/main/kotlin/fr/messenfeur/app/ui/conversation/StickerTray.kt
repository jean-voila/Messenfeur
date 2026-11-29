package fr.messenfeur.app.ui.conversation

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BrokenImage
import androidx.compose.material.icons.rounded.EmojiEmotions
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import fr.messenfeur.app.R
import fr.messenfeur.core.ffi.StickerPackRecord
import fr.messenfeur.core.ffi.StickerRecord
import kotlinx.coroutines.launch

/**
 * Instagram's sticker tray: one tab per pack, a grid of its stickers, and a tap sends one.
 * [packs] is `null` while the tray loads.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun StickerTray(
    packs: List<StickerPackRecord>?,
    failed: Boolean,
    onRetry: () -> Unit,
    onSend: (StickerRecord) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = false)
    val scope = rememberCoroutineScope()
    var selected by rememberSaveable { mutableIntStateOf(0) }
    val appear = MaterialTheme.motionScheme.defaultEffectsSpec<Float>()
    val swap = MaterialTheme.motionScheme.fastEffectsSpec<Float>()
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheet) {
        Column(Modifier.fillMaxWidth().height(460.dp).navigationBarsPadding()) {
            Text(
                stringResource(R.string.conversation_stickers),
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.padding(start = 24.dp, end = 24.dp, bottom = 8.dp),
            )
            val state = when {
                packs != null -> packs
                failed -> TrayFailed
                else -> TrayLoading
            }
            AnimatedContent(
                targetState = state,
                transitionSpec = { fadeIn(appear) togetherWith fadeOut() },
                contentKey = { it::class },
                label = "Sticker tray",
                modifier = Modifier.fillMaxSize(),
            ) { current ->
                when (current) {
                    TrayLoading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { LoadingIndicator() }
                    TrayFailed -> Column(
                        Modifier.fillMaxSize(),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(stringResource(R.string.conversation_stickers_failed), style = MaterialTheme.typography.bodyMedium)
                        TextButton(onClick = onRetry) { Text(stringResource(R.string.conversation_retry)) }
                    }
                    is List<*> -> {
                        @Suppress("UNCHECKED_CAST")
                        val loaded = current as List<StickerPackRecord>
                        if (loaded.isEmpty()) {
                            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                Text(stringResource(R.string.conversation_stickers_empty), style = MaterialTheme.typography.bodyMedium)
                            }
                        } else {
                            val index = selected.coerceIn(loaded.indices)
                            Column(Modifier.fillMaxSize()) {
                                PackTabs(loaded, index) { selected = it }
                                AnimatedContent(
                                    targetState = index,
                                    transitionSpec = {
                                        (fadeIn(swap) + scaleIn(initialScale = 0.96f)) togetherWith fadeOut(swap)
                                    },
                                    label = "Sticker pack",
                                ) { page ->
                                    LazyVerticalGrid(
                                        columns = GridCells.Adaptive(84.dp),
                                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        verticalArrangement = Arrangement.spacedBy(6.dp),
                                        modifier = Modifier.fillMaxSize(),
                                    ) {
                                        items(loaded[page].stickers, key = { it.id }) { sticker ->
                                            StickerCell(sticker) {
                                                onSend(sticker)
                                                scope.launch { sheet.hide() }.invokeOnCompletion { if (!sheet.isVisible) onDismiss() }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                    else -> Unit
                }
            }
        }
    }
}

private object TrayLoading
private object TrayFailed

@Composable
private fun PackTabs(packs: List<StickerPackRecord>, selected: Int, onSelect: (Int) -> Unit) {
    LazyRow(
        contentPadding = PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp),
    ) {
        itemsIndexed(packs, key = { _, pack -> pack.id }) { index, pack ->
            val active = index == selected
            val emphasis by animateFloatAsState(if (active) 1f else 0f, MaterialTheme.motionScheme.fastEffectsSpec(), label = "Pack tab")
            val colors = MaterialTheme.colorScheme
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .background(colors.secondaryContainer.copy(alpha = emphasis))
                    .semantics {
                        contentDescription = pack.title
                        this.selected = active
                    }
                    .clickable(role = Role.Tab) { onSelect(index) },
            ) {
                val icon = pack.iconUrl ?: pack.stickers.firstOrNull()?.url
                if (icon != null) {
                    AsyncImage(
                        model = icon,
                        contentDescription = null,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.size(30.dp).graphicsLayer { alpha = 0.6f + 0.4f * emphasis },
                    )
                } else {
                    Icon(Icons.Rounded.EmojiEmotions, contentDescription = null)
                }
            }
        }
    }
}

@Composable
private fun StickerCell(sticker: StickerRecord, onClick: () -> Unit) {
    val description = sticker.description.ifBlank { stringResource(R.string.content_sticker) }
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .aspectRatio(1f)
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClickLabel = stringResource(R.string.conversation_send), role = Role.Button, onClick = onClick)
            .padding(6.dp),
    ) {
        AsyncImage(
            model = sticker.url,
            contentDescription = description,
            error = rememberVectorPainter(Icons.Rounded.BrokenImage),
            contentScale = ContentScale.Fit,
            modifier = Modifier.fillMaxSize(),
        )
    }
}
