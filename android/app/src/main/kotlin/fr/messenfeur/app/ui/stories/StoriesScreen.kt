package fr.messenfeur.app.ui.stories

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.AddPhotoAlternate
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.TextFields
import androidx.compose.material.icons.rounded.WebStories
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import fr.messenfeur.app.MessenfeurApp
import fr.messenfeur.app.R
import fr.messenfeur.app.ui.common.EmptyState
import fr.messenfeur.app.ui.common.ScreenHeader
import fr.messenfeur.app.ui.common.groupedItemShape
import fr.messenfeur.app.ui.common.timeOfDay
import fr.messenfeur.app.ui.conversation.OutgoingMediaReader
import fr.messenfeur.core.ffi.AccountStatus
import fr.messenfeur.core.ffi.ConversationRef
import fr.messenfeur.core.ffi.InboxFilterRecord
import fr.messenfeur.core.ffi.OutgoingStoryRecord
import fr.messenfeur.core.ffi.ServiceKind
import fr.messenfeur.core.ffi.StoryContentRecord
import fr.messenfeur.core.ffi.StoryRecord
import fr.messenfeur.designsystem.ConversationAvatar
import fr.messenfeur.designsystem.ServiceStyle
import kotlinx.coroutines.launch

/** Everyone who shared stories, the account first; unseen ones carry a ring. */
private data class StoryAuthor(
    val key: String,
    val name: String,
    val avatar: String?,
    val mine: Boolean,
    val stories: List<StoryRecord>,
) {
    val unseen: Boolean get() = !mine && stories.any { !it.viewed }
}

private const val STORY_MS = 5_000

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StoriesScreen(app: MessenfeurApp, onBack: () -> Unit, onOpenConversation: (ConversationRef) -> Unit) {
    val messenfeur = app.messenfeur
    val stories by messenfeur.stories.collectAsStateWithLifecycle(initialValue = null)
    val conversations by remember { messenfeur.inbox(InboxFilterRecord.Service(ServiceKind.SIGNAL), null) }
        .collectAsStateWithLifecycle(initialValue = emptyList())
    val accounts by messenfeur.accounts.collectAsStateWithLifecycle(initialValue = emptyList())
    val account = accounts.firstOrNull { it.service == ServiceKind.SIGNAL && it.status is AccountStatus.Active }
    val myName = stringResource(R.string.stories_mine)
    val people = remember(conversations) {
        conversations.flatMap { it.participants }.associate { it.remoteId to ((it.displayName ?: it.handle ?: it.remoteId) to it.avatarUrl) }
    }
    val groups = remember(conversations) { conversations.associate { it.reference.remoteId to it.title } }
    val authors = remember(stories, people, myName) {
        stories.orEmpty()
            .groupBy { it.authorRemoteId ?: "" }
            .map { (author, list) ->
                val (name, avatar) = if (author.isEmpty()) myName to null else people[author] ?: (author to null)
                StoryAuthor(author, name, avatar, author.isEmpty(), list.sortedBy { it.sentAtMs })
            }
            .sortedWith(compareByDescending<StoryAuthor> { it.mine }.thenByDescending { it.unseen }.thenByDescending { it.stories.last().sentAtMs })
    }
    var watching by remember { mutableStateOf<Int?>(null) }
    var composing by remember { mutableStateOf(false) }

    Scaffold(topBar = { ScreenHeader(stringResource(R.string.stories_title), onBack) }) { padding ->
        LazyColumn(
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            modifier = Modifier.fillMaxSize().padding(padding),
        ) {
            if (account != null) {
                item(key = "add") {
                    Surface(
                        onClick = { composing = true },
                        color = MaterialTheme.colorScheme.secondaryContainer,
                        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                        shape = MaterialTheme.shapes.large,
                        modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(16.dp)) {
                            Icon(Icons.Rounded.AddPhotoAlternate, null)
                            Column(Modifier.padding(start = 14.dp)) {
                                Text(stringResource(R.string.stories_add), style = MaterialTheme.typography.titleMedium)
                                Text(stringResource(R.string.stories_audience), style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
            }
            if (stories != null && authors.isEmpty()) {
                item(key = "empty") { EmptyState(Icons.Rounded.WebStories, stringResource(R.string.stories_empty)) }
            }
            itemsIndexed(authors, key = { _, author -> author.key }) { index, author ->
                val latest = author.stories.last()
                val context = LocalContext.current
                val group = latest.group?.let { groups[it.remoteId] }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .animateItem()
                        .fillMaxWidth()
                        .padding(bottom = 2.dp)
                        .clip(groupedItemShape(index == 0, index == authors.lastIndex))
                        .background(MaterialTheme.colorScheme.surfaceContainerLow)
                        .clickable { watching = index }
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                ) {
                    Box(
                        Modifier
                            .border(
                                BorderStroke(2.5.dp, if (author.unseen) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant),
                                CircleShape,
                            )
                            .padding(4.dp),
                    ) {
                        ConversationAvatar(author.name, ServiceStyle.Signal, isGroup = false, imageUrl = author.avatar, size = 44.dp)
                    }
                    Column(Modifier.weight(1f).padding(start = 14.dp)) {
                        Text(author.name, style = MaterialTheme.typography.titleMedium)
                        Text(
                            listOfNotNull(group?.let { stringResource(R.string.stories_in_group, it) }, timeOfDay(context, latest.sentAtMs)).joinToString(" · "),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (author.unseen) {
                        Text(stringResource(R.string.stories_unseen), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                    }
                }
            }
        }
    }

    watching?.let { start ->
        StoryViewer(
            app = app,
            authors = authors,
            startAuthor = start,
            onClose = { watching = null },
            onReplied = onOpenConversation,
        )
    }
    if (composing && account != null) {
        StoryComposer(app, account.id, onDone = { composing = false })
    }
}

/**
 * Stories one after the other, a person's then the next person's. A tap on the right half goes
 * forward, on the left half back; holding pauses; a downward swipe closes.
 */
@Composable
private fun StoryViewer(
    app: MessenfeurApp,
    authors: List<StoryAuthor>,
    startAuthor: Int,
    onClose: () -> Unit,
    onReplied: (ConversationRef) -> Unit,
) {
    var authorIndex by remember { mutableIntStateOf(startAuthor) }
    // Each person's stories open at the first one not seen yet.
    var storyIndex by remember {
        mutableIntStateOf(authors.getOrNull(startAuthor)?.stories?.indexOfFirst { !it.viewed }?.takeIf { it >= 0 } ?: 0)
    }
    var paused by remember { mutableStateOf(false) }
    var replying by remember { mutableStateOf(false) }
    val progress = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val resources = androidx.compose.ui.platform.LocalResources.current
    val dragOffset = remember { Animatable(0f) }

    val author = authors.getOrNull(authorIndex)
    val story = author?.stories?.getOrNull(storyIndex)
    fun next() {
        val current = authors.getOrNull(authorIndex) ?: return onClose()
        if (storyIndex < current.stories.lastIndex) storyIndex++
        else if (authorIndex < authors.lastIndex) {
            authorIndex++
            storyIndex = authors[authorIndex].stories.indexOfFirst { !it.viewed }.takeIf { it >= 0 } ?: 0
        } else onClose()
    }
    fun previous() {
        if (storyIndex > 0) storyIndex--
        else if (authorIndex > 0) {
            authorIndex--
            storyIndex = authors[authorIndex].stories.lastIndex
        }
    }
    LaunchedEffect(story?.remoteId) {
        val current = story ?: return@LaunchedEffect onClose()
        if (!current.viewed && current.authorRemoteId != null) {
            runCatching { app.messenfeur.markStoryViewed(current.accountId, current.remoteId) }
        }
        progress.snapTo(0f)
    }
    LaunchedEffect(story?.remoteId, paused || replying) {
        if (story == null || paused || replying) return@LaunchedEffect
        val remaining = ((1f - progress.value) * STORY_MS).toInt()
        progress.animateTo(1f, tween(remaining, easing = LinearEasing))
        next()
    }
    BackHandler(enabled = replying) { replying = false }

    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Box(
            Modifier
                .fillMaxSize()
                .background(Color.Black)
                .graphicsLayer {
                    translationY = dragOffset.value
                    val scale = 1f - (dragOffset.value / size.height).coerceIn(0f, 0.3f)
                    scaleX = scale
                    scaleY = scale
                }
                .pointerInput(Unit) {
                    detectVerticalDragGestures(
                        onDragEnd = {
                            scope.launch {
                                if (dragOffset.value > size.height / 5f) onClose() else dragOffset.animateTo(0f)
                            }
                        },
                        onDragCancel = { scope.launch { dragOffset.animateTo(0f) } },
                        onVerticalDrag = { change, amount ->
                            change.consume()
                            scope.launch { dragOffset.snapTo((dragOffset.value + amount).coerceAtLeast(0f)) }
                        },
                    )
                }
                .pointerInput(authorIndex, storyIndex) {
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        paused = true
                        val start = System.currentTimeMillis()
                        val up = waitForUpOrCancellation()
                        paused = false
                        if (up != null && System.currentTimeMillis() - start < 250) {
                            if (down.position.x > size.width / 2f) next() else previous()
                        }
                    }
                },
        ) {
            AnimatedContent(
                targetState = story,
                transitionSpec = {
                    (slideInHorizontally { it / 3 } + fadeIn()) togetherWith (slideOutHorizontally { -it / 3 } + fadeOut())
                },
                contentKey = { it?.remoteId },
                label = "Story",
                modifier = Modifier.fillMaxSize(),
            ) { shown ->
                if (shown != null) StoryContent(shown)
            }
            Column(Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 10.dp, vertical = 8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.fillMaxWidth()) {
                    author?.stories?.forEachIndexed { index, _ ->
                        val filled = when {
                            index < storyIndex -> 1f
                            index == storyIndex -> progress.value
                            else -> 0f
                        }
                        Box(Modifier.weight(1f).height(3.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.35f))) {
                            Box(Modifier.fillMaxWidth(filled).height(3.dp).background(Color.White))
                        }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 10.dp)) {
                    if (author != null) ConversationAvatar(author.name, null, isGroup = false, imageUrl = author.avatar, size = 36.dp)
                    Column(Modifier.weight(1f).padding(start = 10.dp)) {
                        Text(author?.name.orEmpty(), style = MaterialTheme.typography.titleSmall, color = Color.White)
                        story?.let { Text(timeOfDay(context, it.sentAtMs), style = MaterialTheme.typography.labelSmall, color = Color.White.copy(alpha = 0.8f)) }
                    }
                    IconButton(onClick = onClose) { Icon(Icons.Rounded.Close, stringResource(R.string.stories_close), tint = Color.White) }
                }
            }
            if (story != null && author?.mine == false) {
                StoryReplyBar(
                    name = author.name,
                    allowed = story.allowsReplies,
                    onFocus = { replying = it },
                    onSend = { text ->
                        scope.launch {
                            runCatching { app.messenfeur.replyToStory(story.accountId, story.remoteId, text) }
                                .onSuccess { reference ->
                                    Toast.makeText(context, resources.getString(R.string.stories_replied), Toast.LENGTH_SHORT).show()
                                    replying = false
                                    onClose()
                                    onReplied(reference)
                                }
                                .onFailure { Toast.makeText(context, resources.getString(R.string.conversation_action_failed, it.message ?: ""), Toast.LENGTH_LONG).show() }
                        }
                    },
                    modifier = Modifier.align(Alignment.BottomCenter),
                )
            }
        }
    }
}

@Composable
private fun StoryContent(story: StoryRecord) {
    when (val content = story.content) {
        is StoryContentRecord.Media -> AsyncImage(
            model = content.attachment.localUri ?: content.attachment.remoteRef,
            contentDescription = null,
            contentScale = ContentScale.Fit,
            modifier = Modifier.fillMaxSize(),
        )
        is StoryContentRecord.Text -> {
            val colors = content.background.map { Color(it.toInt()) }.ifEmpty { listOf(Color(0xFF3A3F8F)) }
            val background = if (colors.size > 1) {
                // 0 degrees runs from bottom to top, 90 from left to right.
                when ((content.angle % 360u) / 45u) {
                    0u, 7u -> Brush.verticalGradient(colors.reversed())
                    1u, 2u -> Brush.horizontalGradient(colors)
                    3u, 4u -> Brush.verticalGradient(colors)
                    else -> Brush.horizontalGradient(colors.reversed())
                }
            } else Brush.linearGradient(listOf(colors[0], colors[0]))
            Box(Modifier.fillMaxSize().background(background).padding(32.dp), contentAlignment = Alignment.Center) {
                Text(
                    content.text,
                    color = content.foreground?.let { Color(it.toInt()) } ?: Color.White,
                    textAlign = TextAlign.Center,
                    fontSize = if (content.text.length < 60) 34.sp else 24.sp,
                    lineHeight = if (content.text.length < 60) 40.sp else 30.sp,
                    fontWeight = if (content.style == "bold") FontWeight.Bold else FontWeight.Medium,
                    fontFamily = when (content.style) {
                        "serif" -> FontFamily.Serif
                        "script" -> FontFamily.Cursive
                        "condensed" -> FontFamily.SansSerif
                        else -> MaterialTheme.typography.headlineMedium.fontFamily
                    },
                )
            }
        }
    }
}

@Composable
private fun StoryReplyBar(name: String, allowed: Boolean, onFocus: (Boolean) -> Unit, onSend: (String) -> Unit, modifier: Modifier) {
    var text by remember { mutableStateOf("") }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier.fillMaxWidth().navigationBarsPadding().imePadding().padding(12.dp),
    ) {
        if (!allowed) {
            Text(stringResource(R.string.stories_no_replies), color = Color.White.copy(alpha = 0.8f), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(8.dp))
            return@Row
        }
        OutlinedTextField(
            value = text,
            onValueChange = { text = it; onFocus(it.isNotEmpty()) },
            placeholder = { Text(stringResource(R.string.stories_reply_hint, name), color = Color.White.copy(alpha = 0.7f)) },
            shape = CircleShape,
            colors = OutlinedTextFieldDefaults.colors(
                focusedTextColor = Color.White,
                unfocusedTextColor = Color.White,
                focusedBorderColor = Color.White,
                unfocusedBorderColor = Color.White.copy(alpha = 0.5f),
                cursorColor = Color.White,
            ),
            modifier = Modifier.weight(1f),
        )
        FilledIconButton(
            onClick = { onSend(text.trim()); text = "" },
            enabled = text.isNotBlank(),
            modifier = Modifier.padding(start = 8.dp).size(48.dp),
            colors = IconButtonDefaults.filledIconButtonColors(containerColor = Color.White, contentColor = Color.Black),
        ) {
            Icon(Icons.AutoMirrored.Rounded.Send, stringResource(R.string.conversation_send))
        }
    }
}

/** Backgrounds for text stories, 0xAARRGGBB. */
private val StoryColors = listOf(0xFF3A3F8F, 0xFF0B6E4F, 0xFF8F2D56, 0xFFB5651D, 0xFF1F1F24, 0xFF2D6CDF, 0xFF6B4BA1, 0xFFC0392B)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun StoryComposer(app: MessenfeurApp, accountId: String, onDone: () -> Unit) {
    val context = LocalContext.current
    val resources = androidx.compose.ui.platform.LocalResources.current
    val scope = rememberCoroutineScope()
    var text by remember { mutableStateOf("") }
    var color by remember { mutableStateOf(StoryColors.first()) }
    var posting by remember { mutableStateOf(false) }
    fun post(story: OutgoingStoryRecord) {
        posting = true
        scope.launch {
            runCatching { app.messenfeur.postStory(accountId, story) }
                .onSuccess { Toast.makeText(context, resources.getString(R.string.stories_posted), Toast.LENGTH_SHORT).show(); onDone() }
                .onFailure { Toast.makeText(context, resources.getString(R.string.conversation_action_failed, it.message ?: ""), Toast.LENGTH_LONG).show() }
            posting = false
        }
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) scope.launch {
            runCatching { OutgoingMediaReader.read(context, uri) }.onSuccess { media ->
                post(OutgoingStoryRecord.Media(media.mimeType, media.data, media.width, media.height))
            }
        }
    }
    ModalBottomSheet(onDismissRequest = onDone) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp).navigationBarsPadding().imePadding(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.stories_add), style = MaterialTheme.typography.headlineSmall)
            Box(
                Modifier.fillMaxWidth().height(220.dp).clip(RoundedCornerShape(24.dp)).background(Color(color)),
                contentAlignment = Alignment.Center,
            ) {
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it.take(700) },
                    placeholder = { Text(stringResource(R.string.stories_text_hint), color = Color.White.copy(alpha = 0.7f)) },
                    textStyle = MaterialTheme.typography.headlineSmall.copy(color = Color.White, textAlign = TextAlign.Center),
                    colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = Color.Transparent, unfocusedBorderColor = Color.Transparent, cursorColor = Color.White),
                    modifier = Modifier.fillMaxWidth().padding(12.dp),
                )
            }
            LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                items(StoryColors) { swatch ->
                    Box(
                        Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(Color(swatch))
                            .border(BorderStroke(3.dp, if (swatch == color) MaterialTheme.colorScheme.primary else Color.Transparent), CircleShape)
                            .clickable { color = swatch },
                    )
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth().padding(bottom = 16.dp)) {
                TextButton(
                    onClick = { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                    enabled = !posting,
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(Icons.Rounded.AddPhotoAlternate, null)
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.stories_add_photo))
                }
                Button(
                    onClick = { post(OutgoingStoryRecord.Text(text.trim(), color.toUInt(), 0xFFFFFFFFu)) },
                    enabled = text.isNotBlank() && !posting,
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(Icons.Rounded.TextFields, null)
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(if (posting) R.string.stories_posting else R.string.stories_post))
                }
            }
        }
    }
}
