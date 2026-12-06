import MessenfeurCore
import SwiftUI

struct NewConversationView: View {
    let core: MessenfeurCore
    let accounts: [AccountRecord]
    let onOpen: (ConversationRef) -> Void
    @Environment(\.dismiss) private var dismiss
    @State private var selectedID = ""
    @State private var query = ""
    @State private var contacts: [ContactRecord] = []
    @State private var firstRecipient: ContactRecord?
    @State private var firstMessage = ""
    @State private var loading = false
    @State private var opening = false
    @State private var failed = false

    private var account: AccountRecord? { accounts.first { $0.id == selectedID } }
    private var search: Search { Search(accountID: selectedID, term: query.trimmingCharacters(in: .whitespacesAndNewlines)) }

    var body: some View {
        NavigationStack {
            List {
                if accounts.count > 1 {
                    Picker("Account", selection: $selectedID) {
                        ForEach(accounts, id: \.id) { account in
                            Label { Text(account.service.name) } icon: { account.service.glyph }.tag(account.id)
                        }
                    }
                }
                if loading { ProgressView() }
                ForEach(contacts, id: \.id) { person in
                    Button { open(person) } label: {
                        HStack(spacing: 12) {
                            ConversationAvatar(name: person.name, service: nil, isGroup: false, size: 36)
                            VStack(alignment: .leading) {
                                Text(person.name.isEmpty ? person.username : person.name)
                                if !person.name.isEmpty, !person.username.isEmpty {
                                    Text(person.username).font(.subheadline).foregroundStyle(.secondary)
                                }
                            }
                        }
                    }
                }
            }
            .disabled(opening)
            .navigationTitle("New message")
            .navigationBarTitleDisplayMode(.inline)
            .searchable(text: $query, prompt: Text("Search contacts"))
            .toolbar { ToolbarItem(placement: .cancellationAction) { Button("Cancel") { dismiss() } } }
            .onAppear { if selectedID.isEmpty { selectedID = accounts.first?.id ?? "" } }
            .task(id: search) { await findContacts() }
            .alert("Couldn’t open the conversation", isPresented: $failed) { Button("OK", role: .cancel) {} }
            .sheet(isPresented: Binding(get: { firstRecipient != nil }, set: { if !$0 { firstRecipient = nil } })) {
                NavigationStack {
                    Form { TextField("Message", text: $firstMessage, axis: .vertical) }
                        .navigationTitle(firstRecipient?.name ?? "")
                        .navigationBarTitleDisplayMode(.inline)
                        .toolbar {
                            ToolbarItem(placement: .cancellationAction) { Button("Cancel") { firstRecipient = nil } }
                            ToolbarItem(placement: .confirmationAction) {
                                Button("Send", action: startConversation)
                                    .disabled(opening || firstMessage.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
                            }
                        }
                }
            }
        }
    }

    private func findContacts() async {
        guard let account else { return }
        let term = search.term
        if term.isEmpty, account.service == .instagram || account.service == .messenger { contacts = []; return }
        loading = true
        defer { if !Task.isCancelled { loading = false } }
        do {
            try await Task.sleep(for: .milliseconds(350))
            let matches: [ContactRecord] = try await coreCall {
                switch account.service {
                case .instagram, .messenger: return try core.instagramSearch(accountId: account.id, query: term)
                case .signal:
                    let saved = try core.signalContacts(accountId: account.id)
                    guard !term.isEmpty else { return saved }
                    let local = saved.filter { $0.name.localizedCaseInsensitiveContains(term) || $0.username.localizedCaseInsensitiveContains(term) }
                    return local.isEmpty ? try core.signalFind(accountId: account.id, query: term).map { [$0] } ?? [] : local
                case .telegram: return try core.telegramSearch(accountId: account.id, query: term)
                case .whatsApp: return try core.whatsappSearch(accountId: account.id, query: term)
                case .sms: return []
                }
            }
            if !Task.isCancelled { contacts = matches }
        } catch { if !Task.isCancelled { contacts = [] } }
    }

    private func open(_ person: ContactRecord) {
        guard let account else { return }
        opening = true
        Task {
            defer { opening = false }
            do {
                let thread: ConversationRef? = try await coreCall {
                    switch account.service {
                    case .instagram, .messenger: try core.instagramConversationWith(accountId: account.id, contact: person)
                    case .signal: try core.signalConversationWith(accountId: account.id, contact: person)
                    case .telegram: try core.telegramConversationWith(accountId: account.id, contact: person)
                    case .whatsApp: try core.whatsappConversationWith(accountId: account.id, contact: person)
                    case .sms: nil
                    }
                }
                if let thread { onOpen(thread); dismiss() }
                else { firstMessage = ""; firstRecipient = person }
            } catch { failed = true }
        }
    }

    private func startConversation() {
        guard let account, let firstRecipient else { return }
        let message = firstMessage.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !message.isEmpty else { return }
        opening = true
        Task {
            defer { opening = false }
            do {
                let thread = try await coreCall {
                    try core.instagramStartConversation(accountId: account.id, contact: firstRecipient, text: message)
                }
                self.firstRecipient = nil
                onOpen(thread)
                dismiss()
            } catch { self.firstRecipient = nil; failed = true }
        }
    }

    private struct Search: Equatable {
        let accountID: String
        let term: String
    }
}
