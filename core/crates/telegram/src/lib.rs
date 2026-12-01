//! Telegram for Messenfeur, through TDLib.
//!
//! TDLib is Telegram's own cross-platform client library: it implements MTProto, keeps its
//! encrypted database of chats and messages, and reports every change as an update. The apps
//! ship it as a shared library (`libtdjson`), which this crate loads at run time and drives
//! through its JSON interface (`td_json_client.h`), as TDLib's documentation recommends for
//! languages without official bindings. Without the library, Telegram is simply unavailable.
//!
//! [`TelegramClient`] is one TDLib instance, one account. [`mapping`] turns TDLib's objects
//! into Messenfeur's model; it is pure and tested offline.

mod client;
pub mod mapping;
mod tdjson;

pub use client::{AuthState, Event, Parameters, TelegramClient, TelegramError, Updates, take_updates, text_content};
pub use tdjson::available;

/// Prefix of the references to Telegram files (photos, voice, avatars) the apps load through
/// the core: `telegram-file:<account local id>:<file id>`.
pub const FILE_PREFIX: &str = "telegram-file:";

pub fn file_reference(account_local: &str, file_id: i64) -> String {
    format!("{FILE_PREFIX}{account_local}:{file_id}")
}

/// The account and file of a `telegram-file:` reference.
pub fn parse_file_reference(reference: &str) -> Option<(&str, i64)> {
    let rest = reference.strip_prefix(FILE_PREFIX)?;
    let (account, file) = rest.rsplit_once(':')?;
    Some((account, file.parse().ok()?))
}

/// Telegram names a message by its chat and its id in that chat (supergroups number their
/// messages apart): Messenfeur stores the pair as the remote id, `chat:message`.
pub fn message_remote_id(chat_id: i64, message_id: i64) -> String {
    format!("{chat_id}:{message_id}")
}

pub fn parse_message_remote_id(remote_id: &str) -> Option<(i64, i64)> {
    let (chat, message) = remote_id.split_once(':')?;
    Some((chat.parse().ok()?, message.parse().ok()?))
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn references_round_trip() {
        let file = file_reference("777", 42);
        assert_eq!(file, "telegram-file:777:42");
        assert_eq!(parse_file_reference(&file), Some(("777", 42)));
        assert_eq!(parse_file_reference("signal-avatar:1"), None);
        let message = message_remote_id(-1001234, 5);
        assert_eq!(parse_message_remote_id(&message), Some((-1001234, 5)));
        assert_eq!(parse_message_remote_id("nope"), None);
    }
}
