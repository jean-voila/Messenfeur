import MessenfeurCore
import SwiftUI

struct ConversationView: View {
    @Environment(AppModel.self) private var model
    let messenfeur: Messenfeur
    let reference: ConversationRef

    @State private var conversation: ConversationSummaryRecord?
    @State private var messages: [MessageRecord] = []
    @State private var draft = ""
    @State private var share: PresentedInstagramShare?
    @State private var unsendMessageId: String?
    @State private var confirmUnsend = false
    @State private var messageActionFailed = false
    @State private var limit: UInt32 = 60
    @State private var appearance: ConversationAppearanceRecord?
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
        .background { if let wallpaper = look?.wallpaper { WallpaperView(wallpaper: wallpaper, core: messenfeur.core, dim: appearance?.dim ?? false) } }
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
                    let previous = index > 0 ? chronological[index - 1] : nil
                    let next = index + 1 < chronological.count ? chronological[index + 1] : nil
                    let startsDay = previous.map { Timestamps.day($0.sentAtMs) != Timestamps.day(message.sentAtMs) } ?? true
                    if startsDay {
                        Text(Timestamps.dayLabel(Timestamps.day(message.sentAtMs)))
                            .font(.footnote.weight(.medium))
                            .foregroundStyle(.secondary)
                            .padding(.vertical, 12)
                    }
                    MessageBubble(
                        message: message,
                        senderName: senderName(message, previous: previous, startsDay: startsDay),
                        joinedAbove: !startsDay && previous.map { sameRun($0, message) } == true,
                        joinedBelow: next.map { sameRun(message, $0) && Timestamps.day($0.sentAtMs) == Timestamps.day(message.sentAtMs) } == true,
                        showState: message.senderRemoteId == nil && (next == nil || isFailed(message)),
                        onRetry: { retry(message) },
                        onOpenShare: service == .instagram ? { share = PresentedInstagramShare(link: $0) } : nil,
                        onDelete: { removeMessage(message.id, forEveryone: false) },
                        onUnsend: service == .instagram && message.senderRemoteId == nil && message.remoteId != nil
                            ? { confirmRemoval(message.id) } : nil
                    )
                    .id(message.id)
                }
            }
            .padding(.horizontal, 12)
        }
        .defaultScrollAnchor(.bottom)
        .scrollDismissesKeyboard(.interactively)
        .safeAreaInset(edge: .bottom) { composer }
        .navigationTitle(conversation?.shownTitle ?? "")
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItem(placement: .principal) {
                VStack(spacing: 1) {
                    Text(conversation?.shownTitle ?? "").font(.headline).lineLimit(1)
                    Label {
                        Text(service.name)
                    } icon: {
                        Image(systemName: messenfeur.core.capabilities(service: service).endToEndEncrypted ? "lock.fill" : "lock.open.fill")
                    }
                    .font(.caption)
                    .foregroundStyle(.secondary)
                    .labelStyle(.titleAndIcon)
                }
            }
        }
        .toolbar {
            ToolbarItem(placement: .topBarTrailing) {
                NavigationLink {
                    AppearanceView(messenfeur: messenfeur, reference: reference)
                } label: {
                    Image(systemName: "paintpalette")
                }
                .accessibilityLabel(Text("Appearance"))
            }
        }
        .toolbar(.hidden, for: .tabBar)
        .task(id: model.revision(of: reference)) { await reload() }
        .task(id: model.inboxRevision) { await reloadConversation() }
        .fullScreenCover(item: $share) { share in
            InstagramShareView(core: messenfeur.core, accountId: reference.accountId, link: share.link)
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

    private var chronological: [MessageRecord] { messages.reversed() }

    private var composer: some View {
        HStack(alignment: .bottom, spacing: 8) {
            TextField(text: $draft, axis: .vertical) {
                Text("Message")
            }
            .lineLimit(1...6)
            .focused($composerFocused)
            .padding(.horizontal, 16)
            .padding(.vertical, 11)
            .glassEffect(.regular.interactive(), in: .rect(cornerRadius: 22))

            if !draft.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                Button(action: send) {
                    Image(systemName: "arrow.up")
                        .font(.body.weight(.semibold))
                        .frame(width: 30, height: 30)
                }
                .buttonStyle(.glassProminent)
                .buttonBorderShape(.circle)
                .accessibilityLabel(Text("Send"))
                .transition(.scale.combined(with: .opacity))
            }
        }
        .animation(.spring(duration: 0.3), value: draft.isEmpty)
        .padding(.horizontal, 12)
        .padding(.bottom, 8)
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
        guard !text.isEmpty else { return }
        draft = ""
        let core = messenfeur.core
        let reference = reference
        Task { _ = try? await coreCall { try core.sendText(reference: reference, text: text, replyTo: nil) } }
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
