# Security

Please report vulnerabilities privately, through GitHub's
[security advisories](https://github.com/jean-voila/Messenfeur/security/advisories/new), not in
public issues. Describe the problem, the affected version or commit, and how to reproduce it.
Do not include real account data, tokens or message contents.

Messenfeur keeps messages, keys and sessions in an encrypted database on the device, its key
sealed by the Android Keystore or kept in the iOS Keychain. Issues in Signal's protocol
libraries belong to [libsignal](https://github.com/signalapp/libsignal),
[libsignal-service-rs](https://github.com/whisperfish/libsignal-service-rs) and
[presage](https://github.com/whisperfish/presage); issues in the Instagram library to
[mautrix-meta](https://github.com/mautrix/meta).
