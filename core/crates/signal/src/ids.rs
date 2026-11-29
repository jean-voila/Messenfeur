//! How Signal's identifiers are written in Messenfeur's store.
//!
//! - A direct conversation is the other person's ACI (lowercase UUID); notes to self use the
//!   account's own ACI.
//! - A group is `group:` and the hexadecimal group identifier derived from its master key.
//!   The master key itself, which grants access to the group, stays in presage's store.
//! - A message is its author's ACI and its sent timestamp, `aci:timestamp`: Signal refers to
//!   messages that way in quotes, reactions, receipts, edits and deletions.
//! - An attachment is `signal-attachment:` and the base64 of its pointer (CDN location and
//!   key). The bytes are fetched and decrypted on demand, in memory.

use base64::Engine;
use base64::engine::general_purpose::URL_SAFE_NO_PAD;
use presage::libsignal_service::prelude::ProtobufMessage;
use presage::libsignal_service::proto::AttachmentPointer;
use presage::libsignal_service::protocol::ServiceId;
use presage::libsignal_service::zkgroup::groups::{GroupMasterKey, GroupSecretParams};

pub const GROUP_PREFIX: &str = "group:";
pub const ATTACHMENT_PREFIX: &str = "signal-attachment:";
pub const AVATAR_PREFIX: &str = "signal-avatar:";
pub const GROUP_AVATAR_PREFIX: &str = "signal-group-avatar:";

/// A group's public identifier.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
pub struct GroupId(pub [u8; 32]);

impl GroupId {
    pub fn hex(&self) -> String {
        self.0.iter().map(|byte| format!("{byte:02x}")).collect()
    }

    pub fn parse_hex(text: &str) -> Option<GroupId> {
        if text.len() != 64 {
            return None;
        }
        let mut bytes = [0u8; 32];
        for (index, byte) in bytes.iter_mut().enumerate() {
            *byte = u8::from_str_radix(text.get(index * 2..index * 2 + 2)?, 16).ok()?;
        }
        Some(GroupId(bytes))
    }
}

/// The identifier of the group with this master key, if the key is valid.
pub fn group_id_of(master_key: &[u8]) -> Option<GroupId> {
    let bytes: [u8; 32] = master_key.try_into().ok()?;
    let params = GroupSecretParams::derive_from_master_key(GroupMasterKey::new(bytes));
    Some(GroupId(params.get_group_identifier()))
}

/// The conversation remote id: the group's, or the contact's ACI.
pub fn thread_remote_id(group: Option<&GroupId>, contact: &str) -> String {
    match group {
        Some(group) => format!("{GROUP_PREFIX}{}", group.hex()),
        None => contact.to_owned(),
    }
}

/// The group of a conversation remote id, `None` for a direct conversation.
pub fn group_of_remote_id(remote_id: &str) -> Option<GroupId> {
    remote_id.strip_prefix(GROUP_PREFIX).and_then(GroupId::parse_hex)
}

/// The ACI of a service id as a lowercase UUID. Phone number identities (PNI) have none.
pub fn aci_string(id: &ServiceId) -> Option<String> {
    match id {
        ServiceId::Aci(aci) => Some(presage::libsignal_service::prelude::Uuid::from(*aci).to_string()),
        ServiceId::Pni(_) => None,
    }
}

/// A message, by its author and the timestamp it was sent with.
#[derive(Debug, Clone, PartialEq, Eq, Hash)]
pub struct MessageKey {
    pub author: String,
    pub sent_at: u64,
}

impl MessageKey {
    pub fn new(author: String, sent_at: u64) -> MessageKey {
        MessageKey { author, sent_at }
    }

    pub fn remote_id(&self) -> String {
        format!("{}:{}", self.author, self.sent_at)
    }

    pub fn parse(remote_id: &str) -> Option<MessageKey> {
        let (author, sent_at) = remote_id.rsplit_once(':')?;
        Some(MessageKey { author: author.to_owned(), sent_at: sent_at.parse().ok()? })
    }
}

/// The reference the apps keep for an attachment.
pub fn attachment_ref(pointer: &AttachmentPointer) -> String {
    format!("{ATTACHMENT_PREFIX}{}", URL_SAFE_NO_PAD.encode(pointer.encode_to_vec()))
}

/// The attachment pointer of a reference made by [`attachment_ref`].
pub fn pointer_of_ref(reference: &str) -> Option<AttachmentPointer> {
    let encoded = reference.strip_prefix(ATTACHMENT_PREFIX)?;
    let bytes = URL_SAFE_NO_PAD.decode(encoded).ok()?;
    AttachmentPointer::decode(bytes.as_slice()).ok()
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn message_keys_round_trip() {
        let key = MessageKey::new("6f1c1a51-1111-4222-8333-944455556666".into(), 1_764_460_800_123);
        assert_eq!(key.remote_id(), "6f1c1a51-1111-4222-8333-944455556666:1764460800123");
        assert_eq!(MessageKey::parse(&key.remote_id()), Some(key));
        assert_eq!(MessageKey::parse("no-timestamp"), None);
    }

    #[test]
    fn group_ids_are_derived_and_round_trip() {
        let id = group_id_of(&[7u8; 32]).expect("a valid master key");
        assert_eq!(group_id_of(&[7u8; 32]), Some(id), "the derivation is stable");
        assert_ne!(id.0, [7u8; 32], "the identifier is not the key");
        let remote_id = thread_remote_id(Some(&id), "");
        assert_eq!(group_of_remote_id(&remote_id), Some(id));
        assert_eq!(group_of_remote_id("6f1c1a51-1111-4222-8333-944455556666"), None);
        assert_eq!(group_id_of(&[1, 2, 3]), None);
    }

    #[test]
    fn attachment_refs_round_trip() {
        let pointer = AttachmentPointer {
            content_type: Some("image/jpeg".into()),
            key: Some(vec![9; 64]),
            size: Some(1234),
            ..Default::default()
        };
        let reference = attachment_ref(&pointer);
        assert!(reference.starts_with(ATTACHMENT_PREFIX));
        assert_eq!(pointer_of_ref(&reference), Some(pointer));
        assert_eq!(pointer_of_ref("https://example.org/a.jpg"), None);
    }
}
