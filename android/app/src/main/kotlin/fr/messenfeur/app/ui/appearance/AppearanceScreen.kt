package fr.messenfeur.app.ui.appearance

import fr.messenfeur.app.ui.common.ConfirmButton
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AddPhotoAlternate
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import fr.messenfeur.app.MessenfeurApp
import fr.messenfeur.app.R
import fr.messenfeur.app.ui.common.BackButton
import fr.messenfeur.core.ffi.AccountStatus
import fr.messenfeur.core.ffi.AppearanceCatalogRecord
import fr.messenfeur.core.ffi.ConversationAppearanceRecord
import fr.messenfeur.core.ffi.ConversationRef
import fr.messenfeur.core.ffi.LookRecord
import fr.messenfeur.core.ffi.ServiceKind
import fr.messenfeur.core.ffi.ThemeRecord
import fr.messenfeur.core.ffi.WallpaperOptionRecord
import fr.messenfeur.core.ffi.WallpaperRecord
import fr.messenfeur.designsystem.BubbleTextStyle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * How a conversation looks. Instagram conversations have a rail of shared themes, which the
 * other people see too; every other choice stays on this device.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun AppearanceScreen(app: MessenfeurApp, reference: ConversationRef, onBack: () -> Unit) {
    val messenfeur = app.messenfeur
    val catalog by messenfeur.appearanceCatalog.collectAsStateWithLifecycle(initialValue = null)
    val appearance by messenfeur.appearance(reference).collectAsStateWithLifecycle(initialValue = null)
    val accounts by messenfeur.accounts.collectAsStateWithLifecycle(initialValue = emptyList())
    val hasInstagram = accounts.any { it.service == ServiceKind.INSTAGRAM && it.status is AccountStatus.Active }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val resources = LocalResources.current
    val snackbar = remember { SnackbarHostState() }
    var loadingInstagram by remember { mutableStateOf(false) }
    var sharing by remember { mutableStateOf<ThemeRecord?>(null) }
    var sharingNow by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(hasInstagram) {
        if (!hasInstagram) return@LaunchedEffect
        loadingInstagram = true
        try {
            messenfeur.refreshInstagramThemes()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
        } finally {
            loadingInstagram = false
        }
    }

    fun choose(theme: String?, palette: String?, wallpaper: String?) {
        scope.launch {
            try {
                messenfeur.setAppearance(reference, theme, palette, wallpaper)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                snackbar.showSnackbar(resources.getString(R.string.appearance_failed))
            }
        }
    }

    // A picked photo waits here while it is framed.
    var framing by remember { mutableStateOf<android.graphics.Bitmap?>(null) }
    val photoPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            try {
                framing = withContext(Dispatchers.IO) { wallpaperPicture(context, uri) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                snackbar.showSnackbar(resources.getString(R.string.appearance_failed))
            }
        }
    }
    framing?.let { picture ->
        WallpaperCropper(
            picture = picture,
            onCancel = { framing = null },
            onDone = { crop ->
                framing = null
                val current = appearance
                scope.launch {
                    try {
                        val bytes = withContext(Dispatchers.Default) { croppedWallpaper(picture, crop) }
                        val id = messenfeur.addWallpaperPhoto(bytes, "image/jpeg")
                        if (current != null) messenfeur.setAppearance(reference, current.theme, current.palette, id)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        snackbar.showSnackbar(resources.getString(R.string.appearance_failed))
                    }
                }
            },
        )
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                navigationIcon = { BackButton(onBack) },
                title = { Text(stringResource(R.string.appearance_title), modifier = Modifier.semantics { heading() }) },
                actions = {
                    val current = appearance
                    AnimatedVisibility(
                        visible = current != null && (current.theme != null || current.palette != null || current.wallpaper != null),
                        enter = fadeIn(MaterialTheme.motionScheme.fastEffectsSpec()),
                        exit = fadeOut(MaterialTheme.motionScheme.fastEffectsSpec()),
                    ) {
                        TextButton(onClick = { choose(null, null, null) }, modifier = Modifier.padding(end = 8.dp)) {
                            Text(stringResource(R.string.appearance_reset))
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface),
            )
        },
    ) { padding ->
        val current = appearance
        val choices = catalog
        if (current == null || choices == null) {
            Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) { LoadingIndicator() }
            return@Scaffold
        }
        Column(Modifier.fillMaxSize().padding(padding)) {
            LookPreview(current.current(), app, current.dim, Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
            // One look at a time: the shared theme is the selected one only while nothing on this
            // device replaces it, and "None" only when there is no theme at all.
            val local = current.theme != null || current.palette != null || current.wallpaper != null
            val sharedSelected = current.sharedTheme.takeIf { current.theme == null }
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
                if (current.canShare && (choices.instagram.isNotEmpty() || loadingInstagram)) {
                    GroupHeader(stringResource(R.string.appearance_shared), Icons.Rounded.Sync, stringResource(R.string.appearance_shared_detail))
                    val instagramDefault = choices.instagramDefault
                    ThemeRail(
                        themes = choices.instagram,
                        loading = loadingInstagram && choices.instagram.isEmpty(),
                        selected = sharedSelected,
                        busy = sharingNow,
                        onSelect = { theme ->
                            // Choosing the shared theme again drops this device's own choices.
                            if (theme.id != current.sharedTheme) sharing = theme else if (local) choose(null, null, null)
                        },
                        leading = if (instagramDefault == null) null else ({
                            ChoiceCard(
                                label = stringResource(R.string.appearance_instagram_default),
                                selected = current.sharedTheme == null && current.theme == null,
                                busy = sharingNow == instagramDefault,
                                onClick = {
                                    if (current.sharedTheme != null) {
                                        sharing = ThemeRecord(instagramDefault, "", null, fr.messenfeur.core.ffi.ThemeOrigin.INSTAGRAM, LookRecord(null, null), LookRecord(null, null), null)
                                    }
                                },
                            ) { InstagramDefaultTile() }
                        }),
                    )
                }
                GroupHeader(stringResource(R.string.appearance_local), null, null)
                if (choices.instagram.isNotEmpty() || (hasInstagram && loadingInstagram)) {
                    RailLabel(stringResource(R.string.appearance_instagram_themes))
                    ThemeRail(
                        themes = choices.instagram,
                        loading = loadingInstagram && choices.instagram.isEmpty(),
                        selected = current.theme,
                        onSelect = { theme -> choose(theme.id.takeIf { it != current.theme }, null, null) },
                    )
                }
                RailLabel(stringResource(R.string.appearance_themes))
                ThemeRail(
                    themes = choices.themes,
                    selected = current.theme,
                    leading = {
                        ChoiceCard(
                            label = stringResource(R.string.appearance_none),
                            selected = current.theme == NoTheme || (current.theme == null && current.sharedTheme == null),
                            // Over a shared theme, "None" hides it on this device.
                            onClick = { choose(if (current.sharedTheme != null) NoTheme else null, current.palette, current.wallpaper) },
                        ) { PlainTile(Icons.Rounded.Block) }
                    },
                    onSelect = { theme -> choose(theme.id, null, null) },
                )
                RailLabel(stringResource(R.string.appearance_bubbles))
                PaletteRail(choices, current) { palette -> choose(current.theme, palette, current.wallpaper) }
                RailLabel(stringResource(R.string.appearance_wallpaper))
                WallpaperRail(
                    catalog = choices,
                    appearance = current,
                    onSelect = { wallpaper -> choose(current.theme, current.palette, wallpaper) },
                    onPhoto = { photoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                )
                val dimLabel = stringResource(R.string.appearance_dim)
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                        .padding(top = 12.dp)
                        .toggleable(value = current.dim, role = Role.Switch) { dim ->
                            scope.launch { runCatching { messenfeur.setWallpaperDim(reference, dim) } }
                        }
                        .padding(horizontal = 20.dp, vertical = 8.dp),
                ) {
                    Text(dimLabel, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                    androidx.compose.material3.Switch(checked = current.dim, onCheckedChange = null)
                }
            }
        }
    }

    sharing?.let { theme ->
        AlertDialog(
            onDismissRequest = { sharing = null },
            title = { Text(stringResource(R.string.appearance_share_title)) },
            text = { Text(stringResource(R.string.appearance_shared_detail)) },
            confirmButton = {
                ConfirmButton(destructive = false, onClick = {
                    sharing = null
                    sharingNow = theme.id
                    scope.launch {
                        try {
                            messenfeur.setSharedTheme(reference, theme.id)
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            snackbar.showSnackbar(resources.getString(R.string.appearance_failed))
                        } finally {
                            sharingNow = null
                        }
                    }
                }) { Text(stringResource(R.string.appearance_share_confirm)) }
            },
            dismissButton = { TextButton(onClick = { sharing = null }) { Text(stringResource(R.string.conversation_cancel)) } },
        )
    }
}

/** The theme that shows nothing, even over a shared theme. */
private const val NoTheme = "messenfeur:none"

/** A conversation in miniature, with the chosen look. */
@Composable
private fun LookPreview(look: LookRecord, app: MessenfeurApp, dim: Boolean, modifier: Modifier = Modifier) {
    val frame = rememberGradientFrame()
    val shape = RoundedCornerShape(28.dp)
    MaterialTheme(colorScheme = MaterialTheme.colorScheme.withBubbles(look.bubbles)) {
        Box(modifier.fillMaxWidth().height(230.dp).clip(shape).gradientFrame(frame)) {
            if (look.wallpaper == null) {
                Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceContainerLow))
            } else {
                ChatWallpaper(look.wallpaper, app.messenfeur, Modifier.fillMaxSize(), dim = dim)
            }
            androidx.compose.runtime.CompositionLocalProvider(LocalGradientFrame provides frame) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(6.dp, Alignment.Bottom),
                    modifier = Modifier.fillMaxSize().padding(16.dp),
                ) {
                    PreviewBubble(stringResource(R.string.appearance_preview_1), mine = false, look)
                    PreviewBubble(stringResource(R.string.appearance_preview_2), mine = true, look)
                    PreviewBubble(stringResource(R.string.appearance_preview_3), mine = true, look)
                    PreviewBubble(stringResource(R.string.appearance_preview_4), mine = false, look)
                }
            }
        }
    }
}

@Composable
private fun PreviewBubble(text: String, mine: Boolean, look: LookRecord) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(20.dp)
    val outgoing = look.bubbles?.outgoing?.map { it.color() } ?: listOf(colors.primaryContainer)
    Box(Modifier.fillMaxWidth(), contentAlignment = if (mine) Alignment.CenterEnd else Alignment.CenterStart) {
        Box(
            Modifier.widthIn(max = 260.dp)
                .then(if (mine) Modifier.bubbleFill(outgoing, shape) else Modifier.background(colors.surfaceContainerHighest, shape))
                .padding(horizontal = 14.dp, vertical = 8.dp),
        ) {
            Text(text, style = BubbleTextStyle, color = if (mine) colors.onPrimaryContainer else colors.onSurface)
        }
    }
}

@Composable
private fun GroupHeader(title: String, icon: androidx.compose.ui.graphics.vector.ImageVector?, detail: String?) {
    Column(Modifier.padding(start = 20.dp, end = 20.dp, top = 20.dp, bottom = 2.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (icon != null) {
                Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
            }
            Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
        }
        if (detail != null) {
            Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun RailLabel(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 20.dp, top = 14.dp, bottom = 8.dp).semantics { heading() },
    )
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ThemeRail(
    themes: List<ThemeRecord>,
    selected: String?,
    onSelect: (ThemeRecord) -> Unit,
    loading: Boolean = false,
    busy: String? = null,
    leading: (@Composable () -> Unit)? = null,
) {
    LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        if (leading != null) item(key = "leading") { leading() }
        if (loading) {
            item(key = "loading") {
                Box(Modifier.size(76.dp, 118.dp), contentAlignment = Alignment.Center) { LoadingIndicator(Modifier.size(36.dp)) }
            }
        }
        items(themes, key = { it.id }) { theme ->
            ChoiceCard(
                label = lookName(theme.id)?.takeIf { theme.id.startsWith("messenfeur:") }?.let { stringResource(it) } ?: theme.name,
                selected = theme.id == selected,
                busy = theme.id == busy,
                onClick = { onSelect(theme) },
            ) { LookTile(if (isDarkInterface()) theme.dark else theme.light, theme.icon) }
        }
    }
}

@Composable
private fun PaletteRail(catalog: AppearanceCatalogRecord, appearance: ConversationAppearanceRecord, onSelect: (String?) -> Unit) {
    val dark = isDarkInterface()
    LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        item(key = "theme") {
            Swatch(stringResource(R.string.appearance_from_theme), selected = appearance.palette == null, onClick = { onSelect(null) }, check = false) {
                Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceContainerHigh), contentAlignment = Alignment.Center) {
                    Icon(Icons.Rounded.AutoAwesome, contentDescription = null, modifier = Modifier.size(22.dp))
                }
            }
        }
        items(catalog.palettes, key = { it.id }) { palette ->
            val colors = (if (dark) palette.dark else palette.light).outgoing.map { it.color() }
            Swatch(
                label = lookName(palette.id)?.let { stringResource(it) } ?: palette.name,
                selected = appearance.palette == palette.id,
                onClick = { onSelect(palette.id) },
            ) {
                Box(Modifier.fillMaxSize().background(if (colors.size > 1) Brush.verticalGradient(colors) else Brush.linearGradient(listOf(colors[0], colors[0]))))
            }
        }
    }
}

@Composable
private fun WallpaperRail(
    catalog: AppearanceCatalogRecord,
    appearance: ConversationAppearanceRecord,
    onSelect: (String?) -> Unit,
    onPhoto: () -> Unit,
) {
    val dark = isDarkInterface()
    val photo = appearance.wallpaper?.takeIf { it.startsWith("photo:") }
    LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        item(key = "theme") {
            ChoiceCard(stringResource(R.string.appearance_from_theme), selected = appearance.wallpaper == null, onClick = { onSelect(null) }) {
                PlainTile(Icons.Rounded.AutoAwesome)
            }
        }
        // "None" first, then the person's own photo, then the app's wallpapers.
        val (plain, pictures) = catalog.wallpapers.partition { (if (dark) it.dark else it.light) == null }
        items(plain, key = { it.id }) { option -> WallpaperChoice(option, appearance, dark, onSelect) }
        item(key = "photo") {
            ChoiceCard(stringResource(R.string.appearance_photo), selected = photo != null, onClick = onPhoto) {
                if (photo != null) {
                    LookTile(LookRecord(null, WallpaperRecord.Picture("wallpaper-image:$photo", 0xFF000000u, null)), null)
                } else {
                    PlainTile(Icons.Rounded.AddPhotoAlternate)
                }
            }
        }
        items(pictures, key = { it.id }) { option -> WallpaperChoice(option, appearance, dark, onSelect) }
    }
}

@Composable
private fun WallpaperChoice(option: WallpaperOptionRecord, appearance: ConversationAppearanceRecord, dark: Boolean, onSelect: (String?) -> Unit) {
    val wallpaper = if (dark) option.dark else option.light
    ChoiceCard(
        label = lookName(option.id)?.let { stringResource(it) } ?: option.name,
        selected = appearance.wallpaper == option.id,
        onClick = { onSelect(option.id) },
    ) {
        if (wallpaper == null) PlainTile(Icons.Rounded.Block) else LookTile(LookRecord(null, wallpaper), null)
    }
}

/** A selectable card of a rail, its name under it. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ChoiceCard(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    busy: Boolean = false,
    width: Dp = 76.dp,
    content: @Composable () -> Unit,
) {
    val motion = MaterialTheme.motionScheme
    val animatedBorder by animateDpAsState(if (selected) 3.dp else 0.dp, motion.fastEffectsSpec(), label = "Selection")
    val border = animatedBorder.coerceAtLeast(0.dp)
    val scale by animateFloatAsState(if (selected) 1f else 0.95f, motion.fastSpatialSpec(), label = "Selection scale")
    val shape = RoundedCornerShape(20.dp)
    val selectedText = stringResource(R.string.appearance_selected)
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.width(width)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .semantics { if (selected) stateDescription = selectedText },
    ) {
        Box(
            Modifier.size(width, 118.dp).scale(scale)
                .border(border, MaterialTheme.colorScheme.primary, shape)
                .padding(border)
                .clip(RoundedCornerShape(20.dp - border / 2)),
        ) {
            content()
            androidx.compose.animation.AnimatedVisibility(
                visible = selected || busy,
                enter = scaleIn(motion.fastSpatialSpec()) + fadeIn(motion.fastEffectsSpec()),
                exit = scaleOut(motion.fastSpatialSpec()) + fadeOut(motion.fastEffectsSpec()),
                modifier = Modifier.align(Alignment.TopEnd).padding(6.dp),
            ) {
                Surface(shape = CircleShape, color = MaterialTheme.colorScheme.primary, contentColor = MaterialTheme.colorScheme.onPrimary) {
                    if (busy) {
                        LoadingIndicator(Modifier.size(22.dp), color = MaterialTheme.colorScheme.onPrimary)
                    } else {
                        Icon(Icons.Rounded.Check, contentDescription = null, modifier = Modifier.padding(3.dp).size(16.dp))
                    }
                }
            }
        }
        Text(
            label,
            style = MaterialTheme.typography.labelMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 4.dp),
        )
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun Swatch(label: String, selected: Boolean, onClick: () -> Unit, check: Boolean = true, content: @Composable () -> Unit) {
    val motion = MaterialTheme.motionScheme
    val animatedRing by animateDpAsState(if (selected) 3.dp else 0.dp, motion.fastEffectsSpec(), label = "Selection")
    val ring = animatedRing.coerceAtLeast(0.dp)
    val selectedText = stringResource(R.string.appearance_selected)
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.width(64.dp)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .semantics { if (selected) stateDescription = selectedText },
    ) {
        Box(
            Modifier.size(56.dp).border(ring, MaterialTheme.colorScheme.primary, CircleShape).padding(ring + if (selected) 2.dp else 0.dp).clip(CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            content()
            androidx.compose.animation.AnimatedVisibility(selected && check, enter = scaleIn(motion.fastSpatialSpec()), exit = scaleOut(motion.fastSpatialSpec())) {
                Icon(Icons.Rounded.Check, contentDescription = null, tint = Color.White, modifier = Modifier.size(20.dp))
            }
        }
        Text(label, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp))
    }
}

/** A look in miniature: its wallpaper (or the theme's own picture) and two bubbles. */
@Composable
private fun LookTile(look: LookRecord, icon: String?) {
    val colors = MaterialTheme.colorScheme.withBubbles(look.bubbles)
    Box(Modifier.fillMaxSize()) {
        when (val wallpaper = look.wallpaper) {
            null -> Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceContainerHigh))
            is WallpaperRecord.Color -> Box(Modifier.fillMaxSize().background(wallpaper.color.color()))
            is WallpaperRecord.Gradient -> Box(Modifier.fillMaxSize().background(Brush.verticalGradient(wallpaper.colors.map { it.color() })))
            is WallpaperRecord.Picture -> {
                Box(Modifier.fillMaxSize().background(wallpaper.color.color()))
                AsyncImage(
                    model = icon ?: pictureData(wallpaper.reference),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
        if (look.wallpaper == null && icon != null) {
            AsyncImage(model = icon, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        }
        if (look.bubbles != null) {
            val outgoing = look.bubbles!!.outgoing.map { it.color() }
            Column(
                verticalArrangement = Arrangement.spacedBy(5.dp, Alignment.Bottom),
                modifier = Modifier.fillMaxSize().padding(8.dp),
            ) {
                Box(Modifier.size(34.dp, 12.dp).background(colors.surfaceContainerHighest, CircleShape))
                Box(Modifier.align(Alignment.End).size(42.dp, 12.dp).background(Brush.verticalGradient(if (outgoing.size > 1) outgoing else outgoing + outgoing), CircleShape))
            }
        }
    }
}

/** Instagram's own look: its purple-to-blue bubbles on the plain background. */
@Composable
private fun InstagramDefaultTile() {
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceContainerHigh)) {
        Column(verticalArrangement = Arrangement.spacedBy(5.dp, Alignment.Bottom), modifier = Modifier.fillMaxSize().padding(8.dp)) {
            Box(Modifier.size(34.dp, 12.dp).background(MaterialTheme.colorScheme.surfaceContainerHighest, CircleShape))
            Box(
                Modifier.align(Alignment.End).size(42.dp, 12.dp)
                    .background(Brush.verticalGradient(listOf(Color(0xFFA033FF), Color(0xFF5865F2))), CircleShape),
            )
        }
    }
}

@Composable
private fun PlainTile(icon: androidx.compose.ui.graphics.vector.ImageVector) {
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceContainerHigh), contentAlignment = Alignment.Center) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

