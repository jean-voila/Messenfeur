# Vendored crates

These crates are copied into the repository because Messenfeur needs changes that are not
upstream yet. Each keeps its license. Changes are listed here; anything else is as upstream.

| Crate | Upstream | Revision | Changes |
| --- | --- | --- | --- |
| `presage` | [whisperfish/presage](https://github.com/whisperfish/presage) | `529da9b18d96e3b7880bf66db45fa460d546dde3` | See "presage" below. |
| `presage-store-sqlite` | same repository | same revision | None. |
| `libsqlite3-sys` | [whisperfish/rusqlite](https://github.com/whisperfish/rusqlite), branch `sqlcipher-custom-crypto` | `2a42b3354c9194700d08aa070f70a131a470e7dc` | The custom crypto provider's callbacks return `*const c_char` instead of `*const i8`, so it builds where C's `char` is unsigned (Android on arm64). |
| `sqlcipher-crypto-provider` | same repository | same revision | None. |

SQLCipher uses the pure Rust crypto provider rather than OpenSSL: libsignal-net, needed for
Signal's phone number discovery (CDSI), links BoringSSL, whose symbols would clash with a
vendored OpenSSL. The database format does not change; databases written with the OpenSSL build
open as before.

## presage

Messenfeur's additions are marked with `// Messenfeur:` comments:

- group management through the groups server (create, title, description, avatar, members,
  roles, invitations, leave, disappearing-message timer);
- access to the account's identity keys and to a contact's, for calls;
- the transfer archive a primary device uploads when it links a new device with its message
  history;
- a group message announcing a change keeps that change and its revision
  (`send_message_to_group`).
