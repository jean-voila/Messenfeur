import MessenfeurCore
import SwiftUI

struct ConversationView: View {
    @Environment(AppModel.self) private var model
    @Environment(\.dismiss) private var dismiss
    let messenfeur: Messenfeur
    let reference: ConversationRef

    @State private var conversation: ConversationSummaryRecord?
    @State private var messages: [MessageRecord] = []
    @State private var draft = ""
    @State private var attachments: [OutgoingMedia] = []
    @State private var sending = false
    @State private var composerError = false
    @State private var showingDetails = false
    @State private var showingPoll = false
    @State private var conversationActionFailed = false
    @State private var share: PresentedInstagramShare?
    @State private var unsendMessageId: String?
    @State private var confirmUnsend = false
    @State private var messageActionFailed = false
    @State private var limit: UInt32 = 60
    @State private var appearance: ConversationAppearanceRecord?
    @State private var sentTyping = false
    @State private var replyingTo: MessageRecord?
    @Environment(\.colorScheme) private var scheme
    @FocusState private var composerFocused: Bool

    private var look: LookRecord? { appearance?.look(for: scheme) }

    private var service: ServiceKind { reference.service ?? .sms }

    var body: some View {
        GeometryReader { screen in
            messageList
                .environment(\.gradientSpan, screen.frame(in: .global))
                .environment(\.bubbleColors, look?.bubbles)
        }
        .background {
            if let wallpaper = look?.wallpaper {
                WallpaperView(wallpaper: wallpaper, core: messenfeur.core, dim: appearance?.dim ?? false)
                    .ignoresSafeArea()
            }
        }
        .toolbarBackground(look?.wallpaper == nil ? .automatic : .hidden, for: .navigationBar)
        .tint(look?.bubbles?.accent.color)
        .task(id: model.appearanceRevision) { await reloadAppearance() }
        .task {
            let core = messenfeur.core
            let reference = reference
            _ = try? await coreCall { try core.refreshSharedTheme(reference: reference) }
        }
    }

    private var messageList: some View {
        ScrollView {
            LazyVStack(spacing: 0) {
                ForEach(Array(chronological.enumerated()), id: \.element.id) { index, message in
                    messageRow(message, at: index)
                }
            }
            .padding(.horizontal, 12)
        }
        .defaultScrollAnchor(.bottom)
        .scrollDismissesKeyboard(.interactively)
        .safeAreaInset(edge: .bottom) { composer }
        .navigationTitle(conversation?.shownTitle ?? "")
        .navigationBarTitleDisplayMode(.inline)
        .toolbar { conversationToolbar }
        .toolbar(.hidden, for: .tabBar)
        .task(id: model.revision(of: reference)) { await reload() }
        .task(id: model.inboxRevision) { await reloadConversation() }
        .task(id: draft) {
            guard messenfeur.core.capabilities(service: service).typingIndicators else { return }
            let core = messenfeur.core
            let reference = reference
            if draft.isEmpty {
                stopTyping()
            } else {
                if !sentTyping {
                    sentTyping = true
                    _ = try? await coreCall { try core.setTyping(reference: reference, typing: true) }
                }
                do { try await Task.sleep(for: .seconds(4)) } catch { return }
                stopTyping()
            }
        }
        .onDisappear(perform: stopTyping)
        .fullScreenCover(item: $share) { share in
            InstagramShareView(core: messenfeur.core, accountId: reference.accountId, link: share.link)
        }
        .sheet(isPresented: $showingDetails) {
            if let conversation { ConversationPeopleView(conversation: conversation) }
        }
        .sheet(isPresented: $showingPoll) {
            ConversationPollView(core: messenfeur.core, reference: reference)
        }
        .alert("Couldn’t update the conversation", isPresented: $conversationActionFailed) {
            Button("OK", role: .cancel) {}
        }
        .alert("Couldn’t prepare or send the message", isPresented: $composerError) {
            Button("OK", role: .cancel) {}
        }
        .alert("Unsend this message?", isPresented: $confirmUnsend, presenting: unsendMessageId) { id in
            Button("Unsend", role: .destructive) { removeMessage(id, forEveryone: true) }
            Button("Cancel", role: .cancel) {}
        } message: { _ in
            Text("It will be removed for everyone in the conversation.")
        }
        .alert("The message could not be deleted.", isPresented: $messageActionFailed) {
            Button("OK", role: .cancel) {}
        }
    }

    @ToolbarContentBuilder private var conversationToolbar: some ToolbarContent {
        ToolbarItem(placement: .principal) {
            if let conversation { contactButton(conversation) }
        }
        ToolbarItemGroup(placement: .topBarTrailing) {
            NavigationLink {
                AppearanceView(messenfeur: messenfeur, reference: reference)
            } label: {
                Image(systemName: "paintpalette")
            }
            .accessibilityLabel(Text("Appearance"))
            if let conversation, !conversation.request { conversationMenu(conversation) }
        }
    }

    private func contactButton(_ conversation: ConversationSummaryRecord) -> some View {
        let title = conversation.shownTitle
        let isTyping = model.typing[reference]?.isEmpty == false
        return Button {
            showingDetails = true
        } label: {
            HStack(spacing: 7) {
                ConversationAvatar(name: title, service: nil, isGroup: conversation.kind == .group, size: 25)
                Text(title).font(.subheadline.weight(.semibold)).lineLimit(1).foregroundStyle(.primary)
                if isTyping { Image(systemName: "ellipsis.bubble").font(.caption).accessibilityLabel(Text("Typing…")) }
            }
            .padding(.leading, 7)
            .padding(.trailing, 13)
            .frame(minHeight: 40)
            .contentShape(Capsule())
        }
        .buttonStyle(.plain)
        .glassEffect(.regular.interactive(), in: .capsule)
        .accessibilityLabel(Text(title))
        .accessibilityIdentifier("conversation-contact")
    }

    private func conversationMenu(_ conversation: ConversationSummaryRecord) -> some View {
        Menu {
            Button(conversation.pinned ? "Unpin" : "Pin", systemImage: conversation.pinned ? "pin.slash" : "pin") {
                updateConversation(conversation, pin: true)
            }
            Button(conversation.muted ? "Unmute" : "Mute", systemImage: conversation.muted ? "bell" : "bell.slash") {
                updateConversation(conversation, pin: false)
            }
            if service == .signal && conversation.kind == .group {
                Button("New poll", systemImage: "chart.bar.xaxis") { showingPoll = true }
            }
        } label: { Image(systemName: "ellipsis") }
        .accessibilityLabel(Text("Conversation actions"))
    }

    private var chronological: [MessageRecord] { messages.reversed() }

    @ViewBuilder private func messageRow(_ message: MessageRecord, at index: Int) -> some View {
        let previous = index > 0 ? chronological[index - 1] : nil
        let next = index + 1 < chronological.count ? chronological[index + 1] : nil
        let day = Timestamps.day(message.sentAtMs)
        let startsDay = previous.map { Timestamps.day($0.sentAtMs) != day } ?? true
        if startsDay {
            Text(Timestamps.dayLabel(day))
                .font(.footnote.weight(.medium))
                .foregroundStyle(.secondary)
                .padding(.vertical, 12)
        }
        let capabilities = messenfeur.core.capabilities(service: service)
        let backedByService = message.remoteId != nil
        let onReply: (() -> Void)? = backedByService && capabilities.replies ? { beginReply(to: message) } : nil
        let onReact: ((String?) -> Void)? = backedByService && capabilities.reactions ? { react(to: message.id, emoji: $0) } : nil
        let onOpenShare: ((InstagramShareLink) -> Void)? = service == .instagram ? { share = PresentedInstagramShare(link: $0) } : nil
        let onUnsend: (() -> Void)? = backedByService && capabilities.unsend && message.senderRemoteId == nil ? { confirmRemoval(message.id) } : nil
        MessageBubble(
            message: message,
            senderName: senderName(message, previous: previous, startsDay: startsDay),
            joinedAbove: !startsDay && previous.map { sameRun($0, message) } == true,
            joinedBelow: next.map { sameRun(message, $0) && Timestamps.day($0.sentAtMs) == day } == true,
            showState: message.senderRemoteId == nil && (next == nil || isFailed(message)),
            onRetry: { retry(message) }, onReply: onReply, onReact: onReact, onOpenShare: onOpenShare,
            onDelete: { removeMessage(message.id, forEveryone: false) }, onUnsend: onUnsend
        )
        .id(message.id)
    }

    private func beginReply(to message: MessageRecord) {
        replyingTo = message
        composerFocused = true
    }

    private func stopTyping() {
        guard sentTyping else { return }
        sentTyping = false
        let core = messenfeur.core
        let reference = reference
        Task { _ = try? await coreCall { try core.setTyping(reference: reference, typing: false) } }
    }

    private var composer: some View {
        VStack(spacing: 6) {
            if conversation?.request == true {
                HStack {
                    Button("Decline", role: .destructive) { handleRequest(accept: false) }
                        .buttonStyle(.glass)
                    Button("Accept") { handleRequest(accept: true) }
                        .buttonStyle(.glassProminent)
                }
                .padding(.bottom, 8)
            } else {
                writingComposer
            }
        }
    }

    private var writingComposer: some View {
        VStack(spacing: 6) {
            if let message = replyingTo {
                HStack {
                    VStack(alignment: .leading, spacing: 2) {
                        Text("Reply").font(.caption.bold())
                        if case .text(let text) = message.content { Text(text).font(.subheadline).lineLimit(1) }
                    }
                    Spacer()
                    Button("Cancel", systemImage: "xmark") { replyingTo = nil }
                        .labelStyle(.iconOnly)
                        .frame(width: 44, height: 44)
                }
                .padding(.leading, 14)
                .background(Color(uiColor: .secondarySystemBackground), in: .rect(cornerRadius: 16))
                .padding(.horizontal, 12)
            }
            ConversationComposer(
                text: $draft, attachments: $attachments, focused: $composerFocused,
                core: messenfeur.core, reference: reference, service: service,
                sending: sending, onSend: send, onError: { composerError = true }
            )
        }
    }

    private func handleRequest(accept: Bool) {
        let core = messenfeur.core
        let reference = reference
        Task {
            do {
                try await coreCall {
                    if accept { try core.acceptRequest(reference: reference) }
                    else { try core.declineRequest(reference: reference) }
                }
                if !accept { dismiss() }
            } catch { conversationActionFailed = true }
        }
    }

    private func updateConversation(_ current: ConversationSummaryRecord, pin: Bool) {
        let core = messenfeur.core
        let reference = reference
        Task {
            do {
                try await coreCall {
                    if pin {
                        try core.setConversationFlags(reference: reference, pinned: !current.pinned, muted: current.muted, archived: current.archived)
                    } else {
                        try core.setMuted(reference: reference, muted: !current.muted)
                    }
                }
            } catch {
                conversationActionFailed = true
            }
        }
    }

    private func sameRun(_ first: MessageRecord, _ second: MessageRecord) -> Bool {
        first.senderRemoteId == second.senderRemoteId && second.sentAtMs - first.sentAtMs < 3 * 60 * 1000
    }

    private func isFailed(_ message: MessageRecord) -> Bool {
        if case .failed = message.state { true } else { false }
    }

    private func senderName(_ message: MessageRecord, previous: MessageRecord?, startsDay: Bool) -> String? {
        guard conversation?.kind == .group, let sender = message.senderRemoteId else { return nil }
        if let previous, !startsDay, sameRun(previous, message) { return nil }
        return conversation?.participants.first { $0.remoteId == sender }?.label ?? sender
    }

    private func reloadAppearance() async {
        let core = messenfeur.core
        let reference = reference
        appearance = try? await coreCall { try core.conversationAppearance(reference: reference) }
    }

    private func reload() async {
        let core = messenfeur.core
        let reference = reference
        let limit = limit
        if let page = try? await coreCall({ try core.messages(reference: reference, before: nil, limit: limit) }) {
            messages = page
        }
        if conversation == nil { await reloadConversation() }
    }

    private func reloadConversation() async {
        let core = messenfeur.core
        let reference = reference
        conversation = try? await coreCall { try core.conversation(reference: reference) }
        if (conversation?.unreadCount ?? 0) > 0 {
            _ = try? await coreCall { try core.markRead(reference: reference) }
        }
    }

    private func send() {
        let text = draft.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !sending, !text.isEmpty || !attachments.isEmpty else { return }
        sending = true
        let core = messenfeur.core
        let reference = reference
        let reply = replyingTo?.id
        Task {
            defer { sending = false }
            do {
                while let media = attachments.first {
                    _ = try await coreCall { try core.sendMedia(reference: reference, media: media, replyTo: reply) }
                    attachments.removeFirst()
                }
                if !text.isEmpty {
                    _ = try await coreCall { try core.sendText(reference: reference, text: text, replyTo: reply) }
                    draft = ""
                }
                replyingTo = nil
            } catch {
                composerError = true
            }
        }
    }

    private func react(to id: String, emoji: String?) {
        let core = messenfeur.core
        Task {
            do { try await coreCall { try core.react(messageId: id, emoji: emoji) } }
            catch { conversationActionFailed = true }
        }
    }

    private func confirmRemoval(_ id: String) {
        unsendMessageId = id
        confirmUnsend = true
    }

    private func removeMessage(_ id: String, forEveryone: Bool) {
        let core = messenfeur.core
        Task {
            do {
                try await coreCall {
                    if forEveryone { try core.unsend(messageId: id) }
                    else { try core.deleteLocalMessage(messageId: id) }
                }
            } catch {
                messageActionFailed = true
            }
        }
    }

    private func retry(_ message: MessageRecord) {
        let core = messenfeur.core
        let id = message.id
        Task { _ = try? await coreCall { try core.retry(messageId: id) } }
    }
}

private struct MessageBubble: View {
    let message: MessageRecord
    let senderName: String?
    let joinedAbove: Bool
    let joinedBelow: Bool
    let showState: Bool
    let onRetry: () -> Void
    let onReply: (() -> Void)?
    let onReact: ((String?) -> Void)?
    let onOpenShare: ((InstagramShareLink) -> Void)?
    let onDelete: () -> Void
    let onUnsend: (() -> Void)?

    @Environment(\.bubbleColors) private var bubbles

    private var mine: Bool { message.senderRemoteId == nil }
    private var failed: Bool { if case .failed = message.state { true } else { false } }

    var body: some View {
        VStack(alignment: mine ? .trailing : .leading, spacing: 3) {
            if let senderName {
                Text(senderName).font(.caption.weight(.medium)).foregroundStyle(.secondary).padding(.leading, 12)
            }
            bodyContent
                .font(.body)
                .padding(.horizontal, 14)
                .padding(.vertical, 9)
                .foregroundStyle(textColor)
                .background {
                    if mine && !failed, let bubbles {
                        BubbleFill(colors: bubbles.outgoing.map(\.color), shape: bubbleShape)
                    } else {
                        bubbleShape.fill(background)
                    }
                }
                .frame(maxWidth: 300, alignment: mine ? .trailing : .leading)
                .contextMenu {
                    if let onReply { Button("Reply", systemImage: "arrowshape.turn.up.left", action: onReply) }
                    if let onReact {
                        Menu("React", systemImage: "face.smiling") {
                            ForEach(["❤️", "👍", "😂", "😮", "😢", "🙏"], id: \.self) { emoji in
                                Button(emoji) { onReact(emoji) }
                            }
                            Button("Remove reaction") { onReact(nil) }
                        }
                    }
                    if case .text(let text) = message.content {
                        Button("Copy", systemImage: "doc.on.doc") { UIPasteboard.general.string = text }
                    }
                    if failed {
                        Button("Retry", systemImage: "arrow.clockwise", action: onRetry)
                    }
                    if let onUnsend {
                        Button("Unsend", systemImage: "arrow.uturn.backward", role: .destructive, action: onUnsend)
                    }
                    if case .notice = message.content {
                        EmptyView()
                    } else {
                        Button("Delete from this device", systemImage: "trash", role: .destructive, action: onDelete)
                    }
                }
                .gesture(TapGesture().onEnded { onRetry() }, including: failed ? .all : .subviews)
            if !message.reactions.isEmpty {
                Text(message.reactions.map(\.emoji).joined(separator: " "))
                    .font(.caption)
                    .padding(.horizontal, 8)
                    .padding(.vertical, 4)
                    .background(Color(uiColor: .secondarySystemBackground), in: .capsule)
            }
            if showState {
                Text("\(stateLabel) · \(Timestamps.time(message.sentAtMs))")
                    .font(.caption2)
                    .foregroundStyle(failed ? .red : .secondary)
                    .padding(.horizontal, 8)
            }
        }
        .frame(maxWidth: .infinity, alignment: mine ? .trailing : .leading)
        .padding(.top, joinedAbove ? 2 : 8)
    }

    @ViewBuilder
    private var bodyContent: some View {
        switch message.content {
        case .text(let text):
            sharedText(text)
        case .media(let attachments, let caption):
            VStack(alignment: .leading, spacing: 6) {
                ForEach(Array(attachments.enumerated()), id: \.offset) { _, attachment in
                    if attachment.kind == .link, let onOpenShare, let url = attachment.remoteRef,
                       let link = instagramShareLink(url: url) {
                        shareButton(link, title: attachment.fileName, action: onOpenShare)
                    } else {
                        Label(attachment.fileName ?? attachment.kind.label, systemImage: attachment.kind.systemImage)
                    }
                }
                if let caption, !caption.isEmpty { sharedText(caption, attachedLinks: attachments.compactMap(\.remoteRef)) }
            }
        case .ephemeral(let video, _, _, _, _):
            VStack(alignment: .leading, spacing: 4) {
                Label(video ? ContentKind.ephemeralVideo.label : ContentKind.ephemeralPhoto.label, systemImage: "timer")
                Text("Open it in Instagram, which tells the sender it was seen.").font(.footnote)
            }
        case .notice(let text):
            Text(text).font(.footnote).foregroundStyle(.secondary)
        case .poll(let question, let options, _, let ended):
            VStack(alignment: .leading, spacing: 4) {
                Label(question, systemImage: "chart.bar.xaxis").font(.headline)
                ForEach(Array(options.enumerated()), id: \.offset) { _, option in
                    Text("\(option.text) · \(option.voters.count)")
                }
                if ended { Text("Final results").font(.footnote) }
            }
        case .call(let video, let outcome):
            Label(
                outcome == .answered ? (video ? String(localized: "Video call") : String(localized: "Voice call"))
                    : (video ? String(localized: "Missed video call") : String(localized: "Missed voice call")),
                systemImage: video ? "video" : "phone"
            )
        case .payment(_, let note):
            Label(note ?? String(localized: "Payment"), systemImage: "creditcard")
        case .event(let kind, let actor, let people, let value):
            Text(EventText.describe(kind: kind, actor: actor, mine: message.senderRemoteId == nil, people: people, value: value, service: message.conversation.service))
                .font(.footnote).foregroundStyle(.secondary)
        case .unsupported(let description):
            Text(description.isEmpty ? String(localized: "Messenfeur cannot show this message yet") : description).italic()
        }
    }

    @ViewBuilder
    private func sharedText(_ text: String, attachedLinks: [String] = []) -> some View {
        if let onOpenShare {
            let links = instagramSharesInText(text: text)
            VStack(alignment: .leading, spacing: 6) {
                if links.count != 1 || links.first?.url != text.trimmingCharacters(in: .whitespacesAndNewlines) {
                    Text(text)
                }
                ForEach(Array(links.enumerated()), id: \.offset) { _, link in
                    if !attachedLinks.contains(link.url) {
                        shareButton(link, title: nil, action: onOpenShare)
                    }
                }
            }
        } else {
            Text(text)
        }
    }

    private func shareButton(_ link: InstagramShareLink, title: String?, action: @escaping (InstagramShareLink) -> Void) -> some View {
        Button { action(link) } label: {
            Label {
                VStack(alignment: .leading, spacing: 3) {
                    Text(link.kind.title).font(.subheadline.weight(.semibold))
                    if let title, !title.isEmpty { Text(title).font(.caption).lineLimit(2) }
                }
            } icon: {
                Image(systemName: link.kind.symbol)
            }
            .frame(minHeight: 34)
            .contentShape(.rect)
        }
        .buttonStyle(.plain)
    }

    private var background: Color {
        if failed { return Color.red.opacity(0.18) }
        if let bubbles, !mine { return bubbles.incoming.color }
        return mine ? Color("BubbleMine") : Color(.secondarySystemBackground)
    }

    private var textColor: Color {
        if failed { return .primary }
        if let bubbles { return mine ? bubbles.outgoingText.color : bubbles.incomingText.color }
        return mine ? Color("OnBubbleMine") : .primary
    }

    private var bubbleShape: UnevenRoundedRectangle {
        let large: CGFloat = 20
        let small: CGFloat = 6
        return mine
            ? UnevenRoundedRectangle(topLeadingRadius: large, bottomLeadingRadius: large, bottomTrailingRadius: joinedBelow ? small : large, topTrailingRadius: joinedAbove ? small : large, style: .continuous)
            : UnevenRoundedRectangle(topLeadingRadius: joinedAbove ? small : large, bottomLeadingRadius: joinedBelow ? small : large, bottomTrailingRadius: large, topTrailingRadius: large, style: .continuous)
    }

    private var stateLabel: String {
        switch message.state {
        case .queued: String(localized: "Waiting")
        case .sending: String(localized: "Sending…")
        case .uncertain: String(localized: "Not confirmed yet")
        case .sent: String(localized: "Sent")
        case .delivered, .received: String(localized: "Delivered")
        case .read: String(localized: "Read")
        case .failed: String(localized: "Not sent · Tap to retry")
        }
    }
}
