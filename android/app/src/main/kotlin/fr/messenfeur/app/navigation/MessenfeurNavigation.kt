package fr.messenfeur.app.navigation

import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.fadeOut
import androidx.compose.animation.core.tween
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.viewmodel.navigation3.rememberViewModelStoreNavEntryDecorator
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.ui.NavDisplay
import fr.messenfeur.app.MessenfeurApp
import fr.messenfeur.app.ui.conversation.ConversationScreen
import fr.messenfeur.app.ui.conversation.InstagramShareScreen
import fr.messenfeur.core.ffi.instagramShareLink
import fr.messenfeur.app.ui.compose.NewConversationScreen
import fr.messenfeur.app.ui.appearance.AppearanceScreen
import fr.messenfeur.app.ui.spaces.SpacesScreen
import fr.messenfeur.app.ui.details.ConversationDetailsScreen
import fr.messenfeur.app.ui.inbox.InboxScreen
import fr.messenfeur.app.ui.inbox.MessageRequestsScreen
import fr.messenfeur.app.ui.login.InstagramLoginScreen
import fr.messenfeur.app.ui.login.MessengerLoginScreen
import fr.messenfeur.app.ui.login.SignalLoginScreen
import fr.messenfeur.app.ui.login.TelegramLoginScreen
import fr.messenfeur.app.ui.login.WhatsAppLoginScreen
import fr.messenfeur.app.ui.settings.SettingsScreen
import kotlinx.coroutines.flow.Flow

@Composable
fun MessenfeurNavigation(app: MessenfeurApp, openRequests: Flow<Conversation>) {
    val backStack = rememberNavBackStack(Inbox)
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val forward = if (LocalLayoutDirection.current == LayoutDirection.Ltr) 1 else -1

    LaunchedEffect(openRequests) {
        openRequests.collect { destination ->
            backStack.removeAll { it is Conversation || it is ConversationDetails || it is ConversationAppearance || it is InstagramShare || it is NewConversation }
            backStack.add(destination)
        }
    }

    NavDisplay(
        backStack = backStack,
        onBack = { if (backStack.size > 1) backStack.removeAt(backStack.lastIndex) },
        transitionSpec = {
            slideInHorizontally(tween(305, easing = FastOutSlowInEasing)) { forward * it } togetherWith
                slideOutHorizontally(tween(305, easing = FastOutSlowInEasing)) { -forward * it / 5 }
        },
        popTransitionSpec = { backSlide(forward) },
        predictivePopTransitionSpec = {
            EnterTransition.None togetherWith fadeOut(tween(280, easing = FastOutSlowInEasing))
        },
        entryDecorators = listOf(
            rememberSaveableStateHolderNavEntryDecorator(),
            rememberViewModelStoreNavEntryDecorator(),
            rememberPredictiveBackSurface(),
        ),
        entryProvider = entryProvider {
            entry<Inbox> {
                InboxScreen(
                    app = app,
                    onOpen = { reference -> backStack.add(reference.destination()) },
                    onNewConversation = { backStack.add(NewConversation) },
                    onSettings = { backStack.add(Settings) },
                    onInstagramLogin = { backStack.add(InstagramLogin) },
                    onSignalLogin = { backStack.add(SignalLogin) },
                    onRequests = { backStack.add(MessageRequests) },
                    onArchive = { backStack.add(Archive) },
                    onSpaces = { backStack.add(Spaces) },
                )
            }
            entry<Archive> {
                InboxScreen(
                    app = app,
                    onOpen = { reference -> backStack.add(reference.destination()) },
                    onBack = { backStack.removeAt(backStack.lastIndex) },
                    archived = true,
                )
            }
            entry<MessageRequests> {
                MessageRequestsScreen(
                    app = app,
                    onBack = { backStack.removeAt(backStack.lastIndex) },
                    onOpen = { reference -> backStack.add(reference.destination()) },
                )
            }
            entry<Conversation> { destination ->
                ConversationScreen(
                    app = app,
                    reference = destination.reference,
                    initialDraft = destination.draft,
                    onBack = { backStack.removeAt(backStack.lastIndex) },
                    onDetails = { backStack.add(ConversationDetails(destination.accountId, destination.remoteId)) },
                    onOpenShare = { backStack.add(InstagramShare(destination.accountId, it.url)) },
                    onAppearance = { backStack.add(ConversationAppearance(destination.accountId, destination.remoteId)) },
                    onCall = if (!fr.messenfeur.app.calls.SignalCalling.available) null else { video ->
                        scope.launch {
                            val conversation = app.messenfeur.conversation(destination.reference).first()
                            fr.messenfeur.app.calls.SignalCalling.start(
                                context,
                                destination.accountId,
                                destination.remoteId,
                                video,
                                conversation?.title ?: destination.remoteId,
                                conversation?.participants?.singleOrNull()?.avatarUrl,
                            )
                        }
                    },
                )
            }
            entry<ConversationDetails> { destination ->
                ConversationDetailsScreen(
                    app = app,
                    reference = destination.reference,
                    onBack = { backStack.removeAt(backStack.lastIndex) },
                    onLeft = { backStack.removeAll { it is Conversation || it is ConversationDetails } },
                    onOpenShare = { backStack.add(InstagramShare(destination.accountId, it.url)) },
                    onAppearance = { backStack.add(ConversationAppearance(destination.accountId, destination.remoteId)) },
                )
            }
            entry<ConversationAppearance> { destination ->
                AppearanceScreen(app = app, reference = destination.reference, onBack = { backStack.removeAt(backStack.lastIndex) })
            }
            entry<Spaces> {
                SpacesScreen(app = app, onBack = { backStack.removeAt(backStack.lastIndex) })
            }
            entry<InstagramShare> { destination ->
                val link = remember(destination.url) { instagramShareLink(destination.url) }
                if (link != null) {
                    InstagramShareScreen(app.messenfeur, destination.accountId, link) {
                        backStack.removeAt(backStack.lastIndex)
                    }
                }
            }
            entry<NewConversation> {
                NewConversationScreen(
                    app = app,
                    onBack = { backStack.removeAt(backStack.lastIndex) },
                    onOpen = { reference ->
                        backStack.removeAt(backStack.lastIndex)
                        backStack.add(reference.destination())
                    },
                )
            }
            entry<Settings> {
                SettingsScreen(
                    app = app,
                    onBack = { backStack.removeAt(backStack.lastIndex) },
                    onInstagramLogin = { backStack.add(InstagramLogin) },
                    onMessengerLogin = { backStack.add(MessengerLogin) },
                    onSignalLogin = { backStack.add(SignalLogin) },
                    onTelegramLogin = { backStack.add(TelegramLogin) },
                    onWhatsAppLogin = { backStack.add(WhatsAppLogin) },
                )
            }
            entry<WhatsAppLogin> {
                WhatsAppLoginScreen(app = app, onDone = { backStack.removeAt(backStack.lastIndex) })
            }
            entry<TelegramLogin> {
                TelegramLoginScreen(app = app, onDone = { backStack.removeAt(backStack.lastIndex) })
            }
            entry<SignalLogin> {
                SignalLoginScreen(app = app, onDone = { backStack.removeAt(backStack.lastIndex) })
            }
            entry<InstagramLogin> {
                InstagramLoginScreen(app = app, onDone = { backStack.removeAt(backStack.lastIndex) })
            }
            entry<MessengerLogin> {
                MessengerLoginScreen(app = app, onDone = { backStack.removeAt(backStack.lastIndex) })
            }
        },
    )
}

private fun backSlide(direction: Int) =
    slideInHorizontally(tween(280, easing = FastOutSlowInEasing)) { -direction * it / 5 } togetherWith
        slideOutHorizontally(tween(280, easing = FastOutSlowInEasing)) { direction * it }
