import Foundation
import MessenfeurCore
import Observation

/// Holds the core for the whole app and turns its change notifications into revisions the
/// views observe to reload.
@MainActor
@Observable
final class AppModel {
    enum State {
        case ready(Messenfeur)
        /// The Keychain key cannot open the database any more.
        case unreadable
    }

    private(set) var state: State
    /// Bumped when the inbox or accounts change.
    private(set) var inboxRevision = 0
    /// Bumped when a conversation's look or the theme catalog changes.
    private(set) var appearanceRevision = 0
    /// Bumped per conversation when its messages change.
    private(set) var conversationRevisions: [ConversationRef: Int] = [:]
    private(set) var typing: [ConversationRef: Set<String>] = [:]

    private var listener: Task<Void, Never>?

    init() {
        state = Self.openCore()
        listen()
        connectAccounts()
    }

    var messenfeur: Messenfeur? {
        if case .ready(let messenfeur) = state { messenfeur } else { nil }
    }

    func revision(of reference: ConversationRef) -> Int {
        conversationRevisions[reference, default: 0]
    }

    func resetLocalData() {
        listener?.cancel()
        try? Messenfeur.resetLocalData()
        state = Self.openCore()
        typing.removeAll()
        inboxRevision += 1
        listen()
    }

    private func connectAccounts() {
        guard let core = messenfeur?.core else { return }
        Task.detached {
            if let url = Bundle.main.url(forResource: "TelegramConfig", withExtension: "plist"),
               let bytes = try? Data(contentsOf: url),
               let config = try? PropertyListDecoder().decode(TelegramConfig.self, from: bytes) {
                core.telegramConfigure(apiId: config.apiId, apiHash: config.apiHash)
                _ = try? core.connectTelegram()
            }
            _ = try? core.connectSignal()
            _ = try? core.connectInstagram()
            _ = try? core.connectWhatsapp()
            await self.telegramConfigured(core: core)
        }
    }

    private func telegramConfigured(core: MessenfeurCore) {
        if messenfeur?.core === core { inboxRevision += 1 }
    }

    private struct TelegramConfig: Decodable {
        let apiId: Int32
        let apiHash: String
    }

    private static func openCore() -> State {
        do {
            return .ready(try Messenfeur.open())
        } catch {
            return .unreadable
        }
    }

    private func listen() {
        guard let messenfeur else { return }
        listener = Task { [weak self] in
            for await change in messenfeur.changes {
                guard let self else { return }
                switch change {
                case .accounts, .inbox, .spaces:
                    self.inboxRevision += 1
                case .appearance:
                    self.appearanceRevision += 1
                case .conversation(let reference):
                    self.conversationRevisions[reference, default: 0] += 1
                case .incoming:
                    // Local notifications on iOS come with background refresh, not yet built.
                    break
                case .typing(let reference, let participant, let active):
                    if active { self.typing[reference, default: []].insert(participant) }
                    else { self.typing[reference]?.remove(participant) }
                    if self.typing[reference]?.isEmpty == true { self.typing.removeValue(forKey: reference) }
                case .call, .history:
                    // Calls and the Signal history transfer are on Android for now.
                    break
                }
            }
        }
    }
}

/// Runs a blocking core call away from the main actor.
func coreCall<T: Sendable>(_ work: @escaping @Sendable () throws -> T) async throws -> T {
    try await Task.detached(priority: .userInitiated, operation: work).value
}
