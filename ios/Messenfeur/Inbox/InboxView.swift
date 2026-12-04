import MessenfeurCore
import SwiftUI

/// The unified inbox. In the search tab it shows the conversations matching `query`.
struct InboxView: View {
    @Environment(AppModel.self) private var model
    let messenfeur: Messenfeur
    let query: String
    var isSearch = false

    @State private var conversations: [ConversationSummaryRecord] = []
    @State private var services: [ServiceKind] = []
    @State private var filter: ServiceKind?
    @State private var spaces: [SpaceRecord] = []
    @AppStorage("inboxSpace") private var space = ""
    @State private var managingSpaces = false
    @State private var creatingSpaceFor: SheetConversation?
    @State private var loaded = false

    var body: some View {
        content
            .navigationTitle(isSearch ? "Search" : "Chats")
            .navigationDestination(for: ConversationRef.self) { reference in
                ConversationView(messenfeur: messenfeur, reference: reference)
            }
            .toolbar {
                if !isSearch && services.count > 1 {
                    ToolbarItem(placement: .topBarLeading) { filterMenu }
                }
                if !isSearch {
                    ToolbarItem(placement: .topBarTrailing) { spacesMenu }
                }
            }
            .sheet(isPresented: $managingSpaces) { SpacesView(messenfeur: messenfeur) }
            .sheet(item: $creatingSpaceFor) { target in
                SpaceEditor(messenfeur: messenfeur, space: nil) { saved in move(target.reference, to: saved.id) }
            }
            .task(id: ReloadKey(revision: model.inboxRevision, query: query, filter: filter, space: space)) { await reload() }
    }

    @ViewBuilder
    private var content: some View {
        if isSearch {
            list
        } else {
            NavigationStack { list }
        }
    }

    @ViewBuilder
    private var list: some View {
        if loaded && conversations.isEmpty {
            if query.isEmpty {
                ContentUnavailableView {
                    Label("No conversations yet", systemImage: "bubble.left.and.bubble.right")
                } description: {
                    Text("Signal and Instagram are coming next. SMS stays with Messages on iPhone.")
                }
            } else {
                ContentUnavailableView.search(text: query)
            }
        } else {
            List(conversations, id: \.reference) { conversation in
                NavigationLink(value: conversation.reference) {
                    ConversationRow(conversation: conversation, showService: services.count > 1 || conversation.service != .sms)
                }
                .contextMenu {
                    Menu("Move to a space", systemImage: "square.stack.3d.up") {
                        Picker("Space", selection: Binding(
                            get: { conversation.spaceId ?? "" },
                            set: { move(conversation.reference, to: $0.isEmpty ? nil : $0) }
                        )) {
                            Text("No space").tag("")
                            ForEach(spaces, id: \.id) { space in Text(space.name).tag(space.id) }
                        }
                        Button("New space", systemImage: "plus") { creatingSpaceFor = SheetConversation(reference: conversation.reference) }
                    }
                }
                .swipeActions(edge: .leading) {
                    Button {
                        Task { await setFlags(conversation, pinned: !conversation.pinned) }
                    } label: {
                        Label(conversation.pinned ? "Unpin" : "Pin", systemImage: conversation.pinned ? "pin.slash.fill" : "pin.fill")
                    }
                    .tint(Color("Nuit"))
                }
                .swipeActions(edge: .trailing) {
                    Button {
                        Task { await setFlags(conversation, archived: !conversation.archived) }
                    } label: {
                        Label("Archive", systemImage: "archivebox.fill")
                    }
                    Button {
                        Task { await setFlags(conversation, muted: !conversation.muted) }
                    } label: {
                        Label(conversation.muted ? "Unmute" : "Mute", systemImage: conversation.muted ? "bell.fill" : "bell.slash.fill")
                    }
                    .tint(.indigo)
                }
            }
            .listStyle(.plain)
        }
    }

    private var filterMenu: some View {
        Menu {
            Picker("Show", selection: $filter) {
                Text("All").tag(ServiceKind?.none)
                ForEach(services, id: \.self) { service in
                    Text(service.name).tag(ServiceKind?.some(service))
                }
            }
        } label: {
            Image(systemName: filter == nil ? "line.3.horizontal.decrease" : "line.3.horizontal.decrease.circle.fill")
        }
        .accessibilityLabel(Text("Filter"))
    }

    /// Picks the space the inbox shows; spaces are managed from here too.
    private var spacesMenu: some View {
        Menu {
            Picker("Space", selection: $space) {
                Label("All", systemImage: "tray").tag("")
                ForEach(spaces, id: \.id) { space in
                    Text(space.name).tag(space.id)
                }
            }
            Divider()
            Button("Spaces", systemImage: "slider.horizontal.3") { managingSpaces = true }
        } label: {
            if let current = spaces.first(where: { $0.id == space }) {
                SpaceSymbol(symbol: current.symbol, color: current.color, size: 26, filled: true)
            } else {
                Image(systemName: "square.stack.3d.up")
            }
        }
        .accessibilityLabel(Text("Spaces"))
    }

    private func move(_ reference: ConversationRef, to space: String?) {
        let core = messenfeur.core
        Task { _ = try? await coreCall { try core.setConversationSpace(reference: reference, space: space) } }
    }

    private struct ReloadKey: Equatable {
        let revision: Int
        let query: String
        let filter: ServiceKind?
        let space: String
    }

    private func reload() async {
        let filterRecord: InboxFilterRecord = filter.map { .service(service: $0) } ?? .all
        let search = query.trimmingCharacters(in: .whitespaces)
        let core = messenfeur.core
        let loadedSpaces = (try? await coreCall { try core.spaces() }) ?? []
        spaces = loadedSpaces
        let shown: String? = isSearch || !loadedSpaces.contains(where: { $0.id == space }) ? nil : space
        let result = try? await coreCall {
            (try core.spaceInbox(filter: filterRecord, query: search.isEmpty ? nil : search, archived: false, space: shown), try core.accounts())
        }
        if let (inbox, accounts) = result {
            conversations = inbox
            let order: [ServiceKind] = [.instagram, .signal, .sms]
            services = order.filter { service in accounts.contains { $0.service == service } }
        }
        loaded = true
    }

    private func setFlags(_ conversation: ConversationSummaryRecord, pinned: Bool? = nil, muted: Bool? = nil, archived: Bool? = nil) async {
        let core = messenfeur.core
        let reference = conversation.reference
        let next = (pinned ?? conversation.pinned, muted ?? conversation.muted, archived ?? conversation.archived)
        _ = try? await coreCall {
            try core.setConversationFlags(reference: reference, pinned: next.0, muted: next.1, archived: next.2)
        }
    }
}

private struct ConversationRow: View {
    let conversation: ConversationSummaryRecord
    let showService: Bool

    var body: some View {
        let unread = conversation.unreadCount > 0
        HStack(spacing: 14) {
            ConversationAvatar(
                name: conversation.title,
                service: showService ? conversation.service : nil,
                isGroup: conversation.kind == .group,
                symbol: conversation.noteToSelf ? "note.text" : nil
            )
            VStack(alignment: .leading, spacing: 3) {
                HStack(spacing: 4) {
                    Text(conversation.shownTitle)
                        .font(.headline)
                        .fontWeight(unread ? .bold : .semibold)
                        .lineLimit(1)
                    if conversation.pinned { Image(systemName: "pin.fill").font(.caption).foregroundStyle(.secondary) }
                    if conversation.muted { Image(systemName: "bell.slash.fill").font(.caption).foregroundStyle(.secondary) }
                    Spacer(minLength: 8)
                    Text(Timestamps.short(conversation.lastActivityMs))
                        .font(.subheadline)
                        .foregroundStyle(unread ? Color.accentColor : .secondary)
                }
                HStack(alignment: .firstTextBaseline) {
                    if case .failed = conversation.lastMessageState {
                        Image(systemName: "exclamationmark.circle.fill").foregroundStyle(.red).font(.subheadline)
                    }
                    Text(preview)
                        .font(.subheadline)
                        .foregroundStyle(unread ? .primary : .secondary)
                        .lineLimit(2)
                    Spacer(minLength: 8)
                    if unread {
                        Text("\(conversation.unreadCount)")
                            .font(.caption.weight(.bold))
                            .foregroundStyle(Color("OnBubbleMine"))
                            .padding(.horizontal, 7)
                            .padding(.vertical, 2)
                            .background(Capsule().fill(Color("Nuit")))
                            .accessibilityLabel(Text("\(Int(conversation.unreadCount)) unread"))
                    }
                }
            }
        }
        .padding(.vertical, 4)
    }

    private var preview: String {
        let stored = conversation.lastMessagePreview ?? ""
        if conversation.lastMessageKind == .event {
            // The core sends the event's code, then ":" and its value.
            let parts = stored.split(separator: ":", maxSplits: 1).map(String.init)
            let code = parts.first ?? ""
            let kind = EventText.kinds[code] ?? .other
            return EventText.describe(kind: kind, actor: nil, mine: conversation.lastMessageFromMe, people: [], value: parts.count > 1 ? parts[1] : nil, service: conversation.service)
        }
        let text = stored.isEmpty ? (conversation.lastMessageKind?.label ?? "") : stored
        // A notice already says who did what.
        return conversation.lastMessageFromMe && !text.isEmpty && conversation.lastMessageKind != .notice ? String(localized: "You: \(text)") : text
    }
}
