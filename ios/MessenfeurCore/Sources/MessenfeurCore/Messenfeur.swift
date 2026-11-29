import Foundation

/// The app's access point to the Rust core. Calls block briefly on SQLite: run them off the
/// main actor. Changes are delivered as an async stream.
public final class Messenfeur: Sendable {
    public let core: MessenfeurCore
    public let changes: AsyncStream<CoreChange>
    private let observer: ChangeObserver

    private init(core: MessenfeurCore) {
        self.core = core
        let (stream, continuation) = AsyncStream<CoreChange>.makeStream(bufferingPolicy: .bufferingNewest(64))
        self.changes = stream
        self.observer = ChangeObserver(continuation: continuation)
        core.addObserver(observer: observer)
    }

    /// Opens the encrypted database in the app's Application Support directory.
    public static func open() throws -> Messenfeur {
        let directory = try databaseDirectory()
        var key = try DatabaseKey.load()
        defer { key.resetBytes(in: 0..<key.count) }
        let path = directory.appendingPathComponent(databaseName).path
        // The services localize what they write (sign-in steps, summaries) for this locale.
        let current = Locale.current
        let locale = [current.language.languageCode?.identifier, current.region?.identifier]
            .compactMap { $0 }
            .joined(separator: "_")
        return Messenfeur(core: try MessenfeurCore.open(databasePath: path, databaseKey: key, locale: locale))
    }

    /// Deletes the database and its key. Messages kept by the services stay there.
    public static func resetLocalData() throws {
        DatabaseKey.destroy()
        let directory = try databaseDirectory()
        let files = try FileManager.default.contentsOfDirectory(at: directory, includingPropertiesForKeys: nil)
        for file in files where file.lastPathComponent.hasPrefix(databaseName) {
            try FileManager.default.removeItem(at: file)
        }
    }

    private static let databaseName = "messenfeur.db"

    private static func databaseDirectory() throws -> URL {
        var directory = try FileManager.default.url(for: .applicationSupportDirectory, in: .userDomainMask, appropriateFor: nil, create: true)
            .appendingPathComponent("Messenfeur", isDirectory: true)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true, attributes: [
            .protectionKey: FileProtectionType.completeUntilFirstUserAuthentication,
        ])
        var values = URLResourceValues()
        values.isExcludedFromBackup = true
        try directory.setResourceValues(values)
        return directory
    }
}

private final class ChangeObserver: CoreObserver, @unchecked Sendable {
    let continuation: AsyncStream<CoreChange>.Continuation

    init(continuation: AsyncStream<CoreChange>.Continuation) {
        self.continuation = continuation
    }

    func onChange(change: CoreChange) {
        continuation.yield(change)
    }
}

extension CoreChange: @unchecked Sendable {}
extension ServiceKind: @unchecked Sendable {}
extension DeliveryState: @unchecked Sendable {}
extension MessageContent: @unchecked Sendable {}
extension InboxFilterRecord: @unchecked Sendable {}
extension ConversationKind: @unchecked Sendable {}
extension AccountStatus: @unchecked Sendable {}
