import MessenfeurCore
import SwiftUI

struct ConversationView: View {
    @Environment(AppModel.self) private var model
    let messenfeur: Messenfeur
    let reference: ConversationRef

    @State private var conversation: ConversationSummaryRecord?
    @State private var messages: [MessageRecord] = []
    @State private var draft = ""
    @State private var limit: UInt32 = 60
    @FocusState private var composerFocused: Bool

    private var service: ServiceKind { reference.service ?? .sms }

    var body: some View {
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
                        onRetry: { retry(message) }
                    )
                    .id(message.id)
                }
            }
            .padding(.horizontal, 12)
        }
        .defaultScrollAnchor(.bottom)
        .scrollDismissesKeyboard(.interactively)
        .safeAreaInset(edge: .bottom) { composer }
        .navigationTitle(conversation?.title ?? "")
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItem(placement: .principal) {
                VStack(spacing: 1) {
                    Text(conversation?.title ?? "").font(.headline).lineLimit(1)
                    Label {
                        Text(service.securityLabel)
                    } icon: {
                        Image(systemName: messenfeur.core.capabilities(service: service).endToEndEncrypted ? "lock.fill" : "lock.open.fill")
                    }
                    .font(.caption)
                    .foregroundStyle(.secondary)
                    .labelStyle(.titleAndIcon)
                }
            }
        }
        .toolbar(.hidden, for: .tabBar)
        .task(id: model.revision(of: reference)) { await reload() }
        .task(id: model.inboxRevision) { await reloadConversation() }
    }

    private var chronological: [MessageRecord] { messages.reversed() }

    private var composer: some View {
        HStack(alignment: .bottom, spacing: 8) {
            TextField(text: $draft, axis: .vertical) {
                Text("\(Text(service.name)) message")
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
        Task { _ = try? await coreCall { try core.sendText(reference: reference, text: text) } }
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
                .foregroundStyle(mine && !failed ? Color("OnBubbleMine") : .primary)
                .background(bubbleShape.fill(background))
                .frame(maxWidth: 300, alignment: mine ? .trailing : .leading)
                .contextMenu {
                    if case .text(let text) = message.content {
                        Button("Copy", systemImage: "doc.on.doc") { UIPasteboard.general.string = text }
                    }
                    if failed {
                        Button("Retry", systemImage: "arrow.clockwise", action: onRetry)
                    }
                }
                .onTapGesture { if failed { onRetry() } }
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
            Text(text)
        case .media(let attachments, let caption):
            VStack(alignment: .leading, spacing: 6) {
                ForEach(Array(attachments.enumerated()), id: \.offset) { _, attachment in
                    Label(attachment.fileName ?? attachment.kind.label, systemImage: attachment.kind.systemImage)
                }
                if let caption, !caption.isEmpty { Text(caption) }
            }
        case .ephemeral(let video):
            VStack(alignment: .leading, spacing: 4) {
                Label(video ? ContentKind.ephemeralVideo.label : ContentKind.ephemeralPhoto.label, systemImage: "timer")
                Text("Open it in Instagram, which tells the sender it was seen.").font(.footnote)
            }
        case .unsupported(let description):
            Text(description.isEmpty ? String(localized: "Messenfeur cannot show this message yet") : description).italic()
        }
    }

    private var background: Color {
        if failed { return Color.red.opacity(0.18) }
        return mine ? Color("BubbleMine") : Color(.secondarySystemBackground)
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
