import Foundation
import Security

/// The 256-bit key of the local database, kept in the Keychain.
///
/// It is random, created once, readable after the first unlock following a restart (so the
/// app can work in the background), and never leaves this device: it is excluded from
/// iCloud Keychain and from backups restored to another phone.
public enum DatabaseKey {
    private static let service = "fr.messenfeur.database-key"
    private static let account = "default"

    public enum Failure: Error {
        case keychain(OSStatus)
        case random(OSStatus)
    }

    public static func load() throws -> Data {
        var query = baseQuery
        query[kSecReturnData as String] = true
        query[kSecMatchLimit as String] = kSecMatchLimitOne
        var result: CFTypeRef?
        let status = SecItemCopyMatching(query as CFDictionary, &result)
        if status == errSecSuccess, let data = result as? Data, data.count == 32 {
            return data
        }
        guard status == errSecItemNotFound else { throw Failure.keychain(status) }

        var key = Data(count: 32)
        let random = key.withUnsafeMutableBytes { SecRandomCopyBytes(kSecRandomDefault, 32, $0.baseAddress!) }
        guard random == errSecSuccess else { throw Failure.random(random) }
        var item = baseQuery
        item[kSecValueData as String] = key
        item[kSecAttrAccessible as String] = kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly
        let added = SecItemAdd(item as CFDictionary, nil)
        guard added == errSecSuccess else { throw Failure.keychain(added) }
        return key
    }

    /// Forgets the key. The database becomes unreadable and must be deleted with it.
    public static func destroy() {
        SecItemDelete(baseQuery as CFDictionary)
    }

    private static var baseQuery: [String: Any] {
        [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccount as String: account,
            kSecAttrSynchronizable as String: false,
            kSecUseDataProtectionKeychain as String: true,
        ]
    }
}
