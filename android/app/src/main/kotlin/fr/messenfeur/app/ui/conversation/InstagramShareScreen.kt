package fr.messenfeur.app.ui.conversation

import androidx.compose.animation.Crossfade
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.unit.IntRect
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.animateZoomBy
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.gestures.zoomBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Collections
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.OpenInFull
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.ZoomIn
import androidx.compose.material.icons.rounded.ZoomOut
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.rememberSliderState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.material.icons.rounded.Download
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.compose.ContentFrame
import androidx.media3.ui.compose.SURFACE_TYPE_TEXTURE_VIEW
import coil3.compose.AsyncImage
import fr.messenfeur.app.R
import fr.messenfeur.core.Messenfeur
import fr.messenfeur.core.ffi.AttachmentRecord
import fr.messenfeur.core.ffi.InstagramShareKind
import fr.messenfeur.core.ffi.InstagramShareLink
import fr.messenfeur.core.ffi.InstagramSharedMedia
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

private val ViewerBackground = Color(0xFF141419)
private val ViewerPanel = Color(0xFF222229)
private val ViewerLine = Color(0xFF3C3C45)
private val ViewerText = Color(0xFFF8F7FA)
private val ViewerSecondary = Color(0xFFC4C2CE)
private val ViewerAccent = Color(0xFFE3DCFF)
private val ViewerInk = Color(0xFF28213B)
private val StageCorner = 24.dp
private val StageShape = RoundedCornerShape(StageCorner)
private val PanelShape = RoundedCornerShape(22.dp)
private val StageHorizontalPadding = 16.dp
private val StageVerticalPadding = 12.dp
private val StageMaxWidth = 960.dp

internal val InstagramShareKind.labelRes: Int
    get() = when (this) {
        InstagramShareKind.POST -> R.string.instagram_share_post
        InstagramShareKind.REEL -> R.string.instagram_share_reel
        InstagramShareKind.SHARED -> R.string.instagram_share_generic
    }

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun InstagramShareCard(
    link: InstagramShareLink,
    attachment: AttachmentRecord?,
    onOpen: () -> Unit,
    onLongClick: () -> Unit,
) {
    val label = stringResource(link.kind.labelRes)
    val icon = link.kind.icon
    val shape = MaterialTheme.shapes.medium
    Column(
        modifier = Modifier
            .widthIn(max = 240.dp)
            .clip(shape)
            .combinedClickable(
                role = Role.Button,
                onClick = onOpen,
                onLongClick = onLongClick,
                onLongClickLabel = stringResource(R.string.conversation_message_actions),
            ),
    ) {
        attachment?.previewRef?.let { preview ->
            // A preview that cannot load leaves the card to its label; a slow one shows progress.
            var state by remember(preview) { mutableStateOf<Boolean?>(null) }
            var slow by remember(preview) { mutableStateOf(false) }
            LaunchedEffect(preview) {
                kotlinx.coroutines.delay(450)
                slow = true
            }
            if (state != false) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier.fillMaxWidth().aspectRatio(if (link.kind == InstagramShareKind.POST) 1.33f else 1f)
                        .clip(shape).background(MaterialTheme.colorScheme.surfaceContainerHigh),
                ) {
                    AsyncImage(
                        model = preview,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        onSuccess = { state = true },
                        onError = { state = false },
                        modifier = Modifier.fillMaxSize(),
                    )
                    if (state == null && slow) LoadingIndicator(Modifier.size(40.dp))
                }
            }
        }
        Row(
            modifier = Modifier.padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(22.dp))
            Column {
                Text(label, style = MaterialTheme.typography.labelLarge)
                attachment?.fileName?.takeIf(String::isNotBlank)?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

private val InstagramShareKind.icon
    get() = when (this) {
        InstagramShareKind.POST -> Icons.Rounded.Collections
        InstagramShareKind.REEL -> Icons.Rounded.PlayArrow
        InstagramShareKind.SHARED -> Icons.Rounded.Link
    }

private val InstagramShareKind.placeholderAspect: Float
    get() = if (this == InstagramShareKind.REEL) 9f / 16f else 1f

private sealed interface ShareState {
    data object Loading : ShareState
    data object Unavailable : ShareState
    data object Failed : ShareState
    data class Ready(val media: InstagramSharedMedia) : ShareState
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun InstagramShareScreen(
    messenfeur: Messenfeur,
    accountId: String,
    link: InstagramShareLink,
    onClose: () -> Unit,
) {
    var attempt by remember(link) { mutableIntStateOf(0) }
    var state by remember(link) { mutableStateOf<ShareState>(ShareState.Loading) }
    LaunchedEffect(accountId, link, attempt) {
        state = ShareState.Loading
        state = try {
            val media = messenfeur.loadInstagramShare(accountId, link.url)
            if (media == null || media.items.isEmpty()) ShareState.Unavailable else ShareState.Ready(media)
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            ShareState.Failed
        }
    }
    Surface(color = ViewerBackground, contentColor = ViewerText, modifier = Modifier.fillMaxSize()) {
        Crossfade(
            targetState = state,
            modifier = Modifier.fillMaxSize(),
            animationSpec = MaterialTheme.motionScheme.fastEffectsSpec(),
            label = "Shared media",
        ) { current ->
            if (current is ShareState.Ready) {
                SharedMediaPages(current.media, onClose) { attempt++ }
            } else {
                Column(Modifier.fillMaxSize().safeDrawingPadding().padding(top = 6.dp, bottom = 12.dp)) {
                    ViewerHeader(link.kind, "", onClose)
                    FittedStage(link.kind.placeholderAspect, Modifier.weight(1f)) {
                        when (current) {
                            ShareState.Loading -> CircularProgressIndicator(color = ViewerAccent, modifier = Modifier.size(28.dp))
                            ShareState.Unavailable -> ShareLoadError(R.string.instagram_share_unavailable) { attempt++ }
                            ShareState.Failed -> ShareLoadError(R.string.conversation_media_failed) { attempt++ }
                            is ShareState.Ready -> Unit
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ViewerHeader(
    kind: InstagramShareKind,
    author: String,
    onClose: () -> Unit,
    position: String? = null,
    onSave: (() -> Unit)? = null,
    saving: Boolean = false,
) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        ViewerButton(Icons.Rounded.Close, R.string.conversation_media_close, onClose)
        Column(Modifier.weight(1f)) {
            val kindLabel = stringResource(kind.labelRes)
            if (author.isNotBlank()) {
                Text("@$author", style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(kind.icon, contentDescription = null, tint = ViewerSecondary, modifier = Modifier.size(14.dp))
                Text(kindLabel, style = MaterialTheme.typography.labelMedium, color = ViewerSecondary)
            }
        }
        if (position != null) {
            Surface(color = ViewerPanel, contentColor = ViewerSecondary, shape = CircleShape) {
                Text(position, style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp))
            }
        }
        if (onSave != null) {
            if (saving) {
                Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = ViewerAccent, strokeWidth = 2.dp, modifier = Modifier.size(22.dp))
                }
            } else {
                ViewerButton(Icons.Rounded.Download, R.string.conversation_save, onSave)
            }
        }
    }
}

@Composable
private fun ViewerButton(
    icon: ImageVector,
    label: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    emphasized: Boolean = false,
) {
    FilledIconButton(
        onClick = onClick,
        modifier = modifier.size(44.dp),
        colors = IconButtonDefaults.filledIconButtonColors(
            containerColor = if (emphasized) ViewerAccent else ViewerPanel,
            contentColor = if (emphasized) ViewerInk else ViewerText,
        ),
    ) {
        Icon(icon, contentDescription = stringResource(label), modifier = Modifier.size(21.dp))
    }
}

@Composable
private fun ShareLoadError(message: Int, onRetry: () -> Unit) {
    Column(
        Modifier.widthIn(max = 300.dp).padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(stringResource(message), style = MaterialTheme.typography.bodyMedium, color = ViewerSecondary, textAlign = TextAlign.Center)
        TextButton(onClick = onRetry) { Text(stringResource(R.string.conversation_retry), color = ViewerAccent) }
    }
}

/** Where the media sits on screen when it is not zoomed, measured by [SharedMediaPages]. */
@Stable
private class StageFrame {
    var bounds by mutableStateOf(IntRect.Zero)
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun SharedMediaPages(media: InstagramSharedMedia, onClose: () -> Unit, onRetry: () -> Unit) {
    val pager = rememberPagerState(initialPage = media.initialIndex.toInt().coerceIn(media.items.indices)) { media.items.size }
    val active = media.items[pager.settledPage]
    var captionOpen by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val photoAspects = remember(media) { mutableStateMapOf<String, Float>() }
    // Only the settled page owns a player. Images on either side can still follow the swipe.
    val playback = if (active.video) {
        key(pager.settledPage) { rememberSharePlayback(active.url, media.kind == InstagramShareKind.REEL) }
    } else {
        null
    }
    val fallback = media.kind.placeholderAspect
    val aspect by animateFloatAsState(
        targetValue = playback?.aspect ?: photoAspects[active.url] ?: fallback,
        animationSpec = MaterialTheme.motionScheme.fastSpatialSpec(),
        label = "Viewer frame",
    )
    // A zoomed page takes the whole screen: the header and controls step aside, and the pages
    // stop swiping so a pan moves the picture.
    var zoomed by remember { mutableStateOf(false) }
    val chrome by animateFloatAsState(
        targetValue = if (zoomed) 0f else 1f,
        animationSpec = MaterialTheme.motionScheme.fastEffectsSpec(),
        label = "Viewer controls",
    )
    val frame = remember { StageFrame() }
    val insets = WindowInsets.safeDrawing
    Layout(
        contents = listOf(
            {
                HorizontalPager(state = pager, userScrollEnabled = !zoomed, modifier = Modifier.fillMaxSize()) { page ->
                    val item = media.items[page]
                    val video = playback?.takeIf { page == pager.settledPage && item.video }
                    val onZoomed = { enlarged: Boolean -> if (page == pager.settledPage) zoomed = enlarged }
                    // The zoomable stages place themselves in the frame and read gestures on the
                    // whole page; only the fixed panels are placed here.
                    Box(Modifier.fillMaxSize()) {
                        when {
                            video?.failed == true -> FittedStage(fallback, Modifier.placedIn(frame)) { ShareLoadError(R.string.conversation_media_failed, onRetry) }
                            video != null -> ShareVideoStage(video, fallback, frame, onZoomed)
                            item.video -> FittedStage(fallback, Modifier.placedIn(frame)) { CircularProgressIndicator(color = ViewerAccent, modifier = Modifier.size(28.dp)) }
                            else -> SharePhotoStage(item.url, photoAspects[item.url] ?: fallback, stringResource(media.kind.labelRes), frame, onZoomed, onRetry) {
                                photoAspects[item.url] = it
                            }
                        }
                    }
                }
            },
            {
                Box(Modifier.graphicsLayer { alpha = chrome }) {
                    ViewerHeader(
                        media.kind, media.author, onClose,
                        position = if (media.items.size > 1) stringResource(R.string.instagram_share_position, pager.currentPage + 1, media.items.size) else null,
                        onSave = {
                            if (!saving) {
                                saving = true
                                scope.launch {
                                    val item = media.items[pager.settledPage]
                                    saveAttachments(context, listOf(item.asAttachment()))
                                    saving = false
                                }
                            }
                        },
                        saving = saving,
                    )
                }
            },
            {
                if (playback?.failed == false || media.caption.isNotBlank()) {
                    Box(Modifier.graphicsLayer { alpha = chrome }) {
                        ViewerDock(playback?.takeUnless { it.failed }, media.caption, onCaption = { captionOpen = true })
                    }
                }
            },
        ),
        modifier = Modifier.fillMaxSize(),
    ) { (pages, header, dock), constraints ->
        val width = constraints.maxWidth
        val height = constraints.maxHeight
        val left = insets.getLeft(this, layoutDirection)
        val right = insets.getRight(this, layoutDirection)
        val top = insets.getTop(this) + 6.dp.roundToPx()
        val bottom = insets.getBottom(this) + 12.dp.roundToPx()
        val inner = (width - left - right).coerceAtLeast(0)
        val headerItem = header.single().measure(Constraints(maxWidth = inner))
        val areaTop = top + headerItem.height
        val available = (height - bottom - areaTop).coerceAtLeast(0)
        val controls = dock.singleOrNull()?.measure(Constraints(maxWidth = inner, maxHeight = available / 2))
        val controlsHeight = controls?.height ?: 0
        // Keeps the controls next to the media, including when a wide video needs less height.
        val usableWidth = (inner - 2 * StageHorizontalPadding.roundToPx()).coerceIn(0, StageMaxWidth.roundToPx())
        val idealHeight = (usableWidth / aspect.coerceIn(0.15f, 7f)).roundToInt() + 2 * StageVerticalPadding.roundToPx()
        val mediaHeight = minOf(available - controlsHeight, idealHeight).coerceAtLeast(0)
        val mediaTop = areaTop + (available - mediaHeight - controlsHeight) / 2
        val bounds = IntRect(left, mediaTop, left + inner, mediaTop + mediaHeight)
        if (frame.bounds != bounds) frame.bounds = bounds
        val pagesItem = pages.single().measure(Constraints.fixed(width, height))
        layout(width, height) {
            pagesItem.place(0, 0)
            headerItem.place(left, top)
            controls?.place(left + (inner - controls.width) / 2, mediaTop + mediaHeight)
        }
    }
    if (captionOpen) {
        CaptionSheet(media.author, media.caption) { captionOpen = false }
    }
}

/** The shared photo or video as an attachment, to save it. */
private fun fr.messenfeur.core.ffi.InstagramSharedMediaItem.asAttachment() = AttachmentRecord(
    kind = if (video) fr.messenfeur.core.ffi.ContentKind.VIDEO else fr.messenfeur.core.ffi.ContentKind.PHOTO,
    mimeType = "",
    fileName = null,
    sizeBytes = null,
    width = null,
    height = null,
    durationMs = null,
    localUri = null,
    remoteRef = url,
    previewRef = null,
    waveform = null,
)

/** Places the content in the media's resting place inside a full-screen page. */
private fun Modifier.placedIn(frame: StageFrame) = layout { measurable, constraints ->
    val bounds = frame.bounds
    val content = measurable.measure(Constraints.fixed(bounds.width.coerceAtLeast(0), bounds.height.coerceAtLeast(0)))
    layout(constraints.maxWidth, constraints.maxHeight) { content.place(bounds.left, bounds.top) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CaptionSheet(author: String, caption: String, onClose: () -> Unit) {
    val state = rememberModalBottomSheetState()
    val scope = rememberCoroutineScope()
    ModalBottomSheet(
        onDismissRequest = onClose,
        sheetState = state,
        containerColor = ViewerPanel,
        contentColor = ViewerText,
    ) {
        Column(
            Modifier.fillMaxWidth().heightIn(max = 560.dp).navigationBarsPadding()
                .padding(start = 24.dp, end = 24.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(R.string.instagram_share_caption),
                    style = MaterialTheme.typography.headlineSmall,
                    modifier = Modifier.weight(1f),
                )
                ViewerButton(Icons.Rounded.Close, R.string.conversation_media_close, onClick = {
                    scope.launch {
                        state.hide()
                        if (!state.isVisible) onClose()
                    }
                })
            }
            if (author.isNotBlank()) {
                Text("@$author", style = MaterialTheme.typography.labelLarge, color = ViewerAccent)
            }
            Column(Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                SelectionContainer {
                    Text(caption, style = MaterialTheme.typography.bodyLarge, color = ViewerText)
                }
            }
        }
    }
}

@Composable
private fun ViewerDock(playback: SharePlayback?, caption: String, onCaption: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.Center) {
        Surface(
            modifier = Modifier.widthIn(max = 560.dp).fillMaxWidth(),
            color = ViewerPanel,
            contentColor = ViewerText,
            shape = PanelShape,
            border = BorderStroke(1.dp, ViewerLine),
        ) {
            Column {
                if (playback != null) PlaybackControls(playback)
                if (caption.isNotBlank()) {
                    if (playback != null) HorizontalDivider(color = ViewerLine, modifier = Modifier.padding(horizontal = 14.dp))
                    Surface(onClick = onCaption, color = Color.Transparent, contentColor = ViewerText) {
                        Row(
                            Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, top = 11.dp, bottom = 12.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Text(stringResource(R.string.instagram_share_caption), style = MaterialTheme.typography.labelMedium, color = ViewerAccent)
                                Text(caption, style = MaterialTheme.typography.bodyMedium, color = ViewerSecondary, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            }
                            Icon(
                                Icons.Rounded.OpenInFull,
                                contentDescription = stringResource(R.string.instagram_share_expand_caption),
                                tint = ViewerAccent,
                                modifier = Modifier.size(17.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

/** The media's panel, as large as the aspect allows inside the space it is given. */
@Composable
private fun FittedStage(
    aspect: Float,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    BoxWithConstraints(
        modifier.fillMaxSize().padding(horizontal = StageHorizontalPadding, vertical = StageVerticalPadding),
        contentAlignment = Alignment.Center,
    ) {
        val ratio = aspect.coerceIn(0.15f, 7f)
        val stageWidth = minOf(maxWidth, maxHeight * ratio, StageMaxWidth)
        Box(
            Modifier.size(stageWidth, stageWidth / ratio).clip(StageShape).background(ViewerPanel).border(1.dp, ViewerLine, StageShape),
            contentAlignment = Alignment.Center,
        ) { content() }
    }
}

private const val MaxZoom = 5f

/**
 * A photo or video that pinches, pans and double-taps to zoom. It starts in its panel and grows
 * past it, up to the whole screen: the gestures are read on the whole page, and the picture is
 * only kept within the screen, not within its panel.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ZoomableStage(
    aspect: Float,
    enabled: Boolean,
    frame: StageFrame,
    onZoomed: (Boolean) -> Unit,
    content: @Composable () -> Unit,
) {
    var zoom by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    // The panel's bounds and the page's, in window coordinates, from the last layout.
    var stageInWindow by remember { mutableStateOf(Rect.Zero) }
    var pageInWindow by remember { mutableStateOf(Rect.Zero) }
    val stage by remember { derivedStateOf { stageInWindow.translate(-pageInWindow.topLeft) } }
    val page by remember { derivedStateOf { pageInWindow.size } }
    val scope = rememberCoroutineScope()
    val motion = MaterialTheme.motionScheme.defaultSpatialSpec<Float>()
    val enlarged by remember { derivedStateOf { zoom > 1.01f } }
    val currentOnZoomed by rememberUpdatedState(onZoomed)
    LaunchedEffect(enlarged) { currentOnZoomed(enlarged) }
    DisposableEffect(Unit) { onDispose { currentOnZoomed(false) } }

    fun clamp(candidate: Offset, scale: Float): Offset {
        if (scale <= 1f || stage.isEmpty) return Offset.Zero
        fun axis(value: Float, center: Float, extent: Float, viewport: Float): Float {
            val half = extent * scale / 2f
            val low = minOf(half - center, viewport - center - half)
            val high = maxOf(half - center, viewport - center - half)
            return value.coerceIn(low, high)
        }
        return Offset(
            axis(candidate.x, stage.center.x, stage.width, page.width),
            axis(candidate.y, stage.center.y, stage.height, page.height),
        )
    }
    val gestures = rememberTransformableState { centroid, factor, pan, _ ->
        val next = (zoom * factor).coerceIn(1f, MaxZoom)
        // The centroid is in page coordinates; the picture scales around the panel's centre.
        val focal = if (centroid.isSpecified && !stage.isEmpty) centroid - stage.center else Offset.Zero
        offset = clamp((offset - focal) * (next / zoom) + focal + pan, next)
        zoom = next
    }
    val toggle = rememberUpdatedState<(Offset) -> Unit> { focal ->
        scope.launch {
            // Double tap: back to the panel, or large enough to cover the screen.
            val cover = if (stage.isEmpty) 2.5f else maxOf(page.width / stage.width, page.height / stage.height)
            val target = if (zoom > 1.01f) 1f else cover.coerceIn(2f, MaxZoom)
            gestures.animateZoomBy(target / zoom, motion, focal)
            // A spring can reach the zoom limit before it settles. Finish at the requested scale.
            gestures.zoomBy(target / zoom, focal)
            if (target == 1f) offset = Offset.Zero
        }
    }
    Box(
        Modifier
            .fillMaxSize()
            .onPlaced { pageInWindow = it.boundsInRoot() }
            .transformable(gestures, canPan = { zoom > 1.01f }, enabled = enabled)
            .pointerInput(enabled) {
                if (enabled) detectTapGestures(onDoubleTap = { toggle.value(it) })
            },
    ) {
        Box(Modifier.fillMaxSize().placedIn(frame)) {
            BoxWithConstraints(
                Modifier.fillMaxSize().padding(horizontal = StageHorizontalPadding, vertical = StageVerticalPadding),
                contentAlignment = Alignment.Center,
            ) {
                val ratio = aspect.coerceIn(0.15f, 7f)
                val stageWidth = minOf(maxWidth, maxHeight * ratio, StageMaxWidth)
                Box(
                    Modifier
                        .size(stageWidth, stageWidth / ratio)
                        .onPlaced { stageInWindow = it.findRootCoordinates().localBoundingBoxOf(it, clipBounds = false) }
                        .graphicsLayer {
                            scaleX = zoom
                            scaleY = zoom
                            val bounded = clamp(offset, zoom)
                            translationX = bounded.x
                            translationY = bounded.y
                            // Corners stay the panel's size on screen, whatever the zoom.
                            shape = RoundedCornerShape(StageCorner / zoom)
                            clip = true
                        }
                        .background(ViewerPanel)
                        .then(if (enlarged) Modifier else Modifier.border(1.dp, ViewerLine, StageShape)),
                    contentAlignment = Alignment.Center,
                ) { content() }
                if (enabled) {
                    ViewerButton(
                        if (enlarged) Icons.Rounded.ZoomOut else Icons.Rounded.ZoomIn,
                        if (enlarged) R.string.instagram_share_reset_zoom else R.string.instagram_share_zoom,
                        onClick = { toggle.value(if (stage.isEmpty) Offset(page.width / 2, page.height / 2) else stage.center) },
                        modifier = Modifier.align(Alignment.BottomEnd).padding(8.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun SharePhotoStage(
    url: String,
    aspect: Float,
    label: String,
    frame: StageFrame,
    onZoomed: (Boolean) -> Unit,
    onRetry: () -> Unit,
    onAspectResolved: (Float) -> Unit,
) {
    var ready by remember(url) { mutableStateOf(false) }
    var failed by remember(url) { mutableStateOf(false) }
    if (failed) {
        FittedStage(aspect, Modifier.placedIn(frame)) { ShareLoadError(R.string.conversation_media_failed, onRetry) }
        return
    }
    ZoomableStage(aspect, enabled = ready, frame = frame, onZoomed = onZoomed) {
        if (!ready) CircularProgressIndicator(color = ViewerAccent, modifier = Modifier.size(28.dp))
        AsyncImage(
            model = url,
            contentDescription = label,
            contentScale = ContentScale.Fit,
            modifier = Modifier.fillMaxSize(),
            onSuccess = {
                val image = it.result.image
                if (image.width > 0 && image.height > 0) onAspectResolved(image.width.toFloat() / image.height)
                ready = true
            },
            onError = { failed = true },
        )
    }
}

@androidx.annotation.OptIn(UnstableApi::class)
@Composable
private fun ShareVideoStage(playback: SharePlayback, fallback: Float, frame: StageFrame, onZoomed: (Boolean) -> Unit) {
    ZoomableStage(playback.aspect ?: fallback, enabled = playback.aspect != null, frame = frame, onZoomed = onZoomed) {
        ContentFrame(
            player = playback.player,
            modifier = Modifier.fillMaxSize(),
            surfaceType = SURFACE_TYPE_TEXTURE_VIEW,
            contentScale = ContentScale.Fit,
            shutter = { CircularProgressIndicator(color = ViewerAccent, modifier = Modifier.size(28.dp)) },
        )
    }
}

private class SharePlayback(val player: ExoPlayer) {
    var playing by mutableStateOf(false)
    var failed by mutableStateOf(false)
    var position by mutableLongStateOf(0L)
    var duration by mutableLongStateOf(0L)
    var aspect by mutableStateOf<Float?>(null)

    fun toggle() {
        when {
            player.playbackState == Player.STATE_ENDED -> {
                player.seekTo(0)
                player.play()
            }
            player.playWhenReady -> player.pause()
            else -> player.play()
        }
    }
}

@Composable
private fun rememberSharePlayback(url: String, loop: Boolean): SharePlayback {
    val context = LocalContext.current
    val playback = remember(url, loop) { SharePlayback(ExoPlayer.Builder(context).build()) }
    val player = playback.player
    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) { playback.playing = isPlaying }
            override fun onPlayerError(error: PlaybackException) { playback.failed = true }
            override fun onVideoSizeChanged(videoSize: VideoSize) {
                if (videoSize.width > 0 && videoSize.height > 0) {
                    playback.aspect = videoSize.width * videoSize.pixelWidthHeightRatio / videoSize.height
                }
            }
        }
        player.addListener(listener)
        player.setMediaItem(MediaItem.fromUri(url))
        player.repeatMode = if (loop) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
        player.prepare()
        player.play()
        onDispose { player.release() }
    }
    LifecycleResumeEffect(player) {
        onPauseOrDispose { player.pause() }
    }
    LaunchedEffect(player) {
        while (true) {
            playback.duration = player.duration.coerceAtLeast(0)
            playback.position = player.currentPosition
            delay(150)
        }
    }
    return playback
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PlaybackControls(playback: SharePlayback) {
    var scrub by remember(playback) { mutableFloatStateOf(-1f) }
    val position = if (scrub >= 0f) (scrub * playback.duration).toLong() else playback.position
    val slider = rememberSliderState()
    val fraction = if (playback.duration > 0) (position.toFloat() / playback.duration).coerceIn(0f, 1f) else 0f
    SideEffect { slider.value = fraction }
    val progressLabel = stringResource(R.string.instagram_share_progress)
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        ViewerButton(
            if (playback.playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
            if (playback.playing) R.string.conversation_pause else R.string.conversation_play,
            playback::toggle,
            emphasized = true,
        )
        Slider(
            state = slider,
            onValueChange = { scrub = it },
            onValueChangeFinished = {
                if (scrub >= 0f) {
                    playback.position = (scrub * playback.duration).toLong()
                    playback.player.seekTo(playback.position)
                    scrub = -1f
                }
            },
            enabled = playback.duration > 0,
            colors = SliderDefaults.colors(thumbColor = ViewerAccent, activeTrackColor = ViewerAccent, inactiveTrackColor = ViewerLine),
            modifier = Modifier.weight(1f).semantics { contentDescription = progressLabel },
        )
        Text(
            formatDuration(position) + " / " + formatDuration(playback.duration),
            color = ViewerSecondary,
            style = MaterialTheme.typography.labelSmall.merge(TextStyle(fontFeatureSettings = "tnum")),
        )
    }
}
