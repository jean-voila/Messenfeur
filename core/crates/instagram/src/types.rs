//! The JSON shapes exchanged with the Go library (`core/instagram-go/normalize.go`).

use serde::{Deserialize, Serialize};
use std::collections::HashMap;

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct LoginStep {
    /// `user_input`, `display_and_wait`, or another type the app cannot show.
    #[serde(rename = "type")]
    pub kind: String,
    pub id: String,
    #[serde(default)]
    pub instructions: String,
    #[serde(default)]
    pub fields: Vec<LoginField>,
    #[serde(default)]
    pub display: Option<LoginDisplay>,
    #[serde(default)]
    pub can_cancel: bool,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct LoginField {
    pub id: String,
    /// `username`, `password`, `2fa_code`, `email`, `phone_number`, `select`…
    #[serde(rename = "type")]
    pub kind: String,
    #[serde(default)]
    pub name: String,
    #[serde(default)]
    pub description: String,
    #[serde(default)]
    pub default_value: String,
    #[serde(default)]
    pub autofill_domain: String,
    #[serde(default)]
    pub options: Vec<LoginOption>,
    #[serde(default)]
    pub optional: bool,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct LoginOption {
    pub value: String,
    pub label: String,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct LoginDisplay {
    #[serde(rename = "type")]
    pub kind: String,
    #[serde(default)]
    pub data: String,
    #[serde(default)]
    pub image_url: String,
}

/// What `login.submit` returns.
#[derive(Debug, Clone, Deserialize)]
pub struct LoginProgress {
    #[serde(default)]
    pub step: Option<LoginStep>,
    #[serde(default)]
    pub complete: Option<AccountInfo>,
}

#[derive(Debug, Clone, PartialEq, Eq, Deserialize)]
pub struct AccountInfo {
    pub fbid: String,
    #[serde(default)]
    pub username: String,
    #[serde(default)]
    pub name: String,
}

#[derive(Debug, Clone, Deserialize)]
pub struct Thread {
    pub id: String,
    #[serde(default)]
    pub title: String,
    #[serde(default)]
    pub is_group: bool,
    #[serde(default, deserialize_with = "null_as_default")]
    pub participants: Vec<Participant>,
    #[serde(default)]
    pub last_activity_ms: i64,
    #[serde(default)]
    pub unread_count: u32,
    #[serde(default)]
    pub muted: bool,
    #[serde(default)]
    pub pinned: bool,
    #[serde(default)]
    pub folder: String,
    #[serde(default)]
    pub request: bool,
    #[serde(default, deserialize_with = "null_as_default")]
    pub messages: Vec<Message>,
    #[serde(default, deserialize_with = "null_as_default")]
    pub read_watermarks: HashMap<String, i64>,
}

#[derive(Debug, Clone, Deserialize)]
pub struct Participant {
    pub id: String,
    #[serde(default)]
    pub igid: String,
    #[serde(default)]
    pub username: String,
    #[serde(default)]
    pub name: String,
    #[serde(default)]
    pub avatar: String,
}

#[derive(Debug, Clone, Deserialize)]
pub struct Message {
    pub id: String,
    #[serde(default)]
    pub otid: String,
    pub sender: String,
    #[serde(default)]
    pub from_me: bool,
    pub timestamp_ms: i64,
    #[serde(default)]
    pub kind: String,
    #[serde(default)]
    pub text: String,
    #[serde(default, deserialize_with = "null_as_default")]
    pub attachments: Vec<Attachment>,
    #[serde(default)]
    pub reply_to: String,
    #[serde(default, deserialize_with = "null_as_default")]
    pub reactions: Vec<Reaction>,
    #[serde(default)]
    pub edited: bool,
    #[serde(default)]
    pub description: String,
    /// Ephemeral media: `once`, `replay` or `keep`.
    #[serde(default)]
    pub view_mode: String,
}

#[derive(Debug, Clone, Deserialize)]
pub struct Attachment {
    pub kind: String,
    #[serde(default)]
    pub url: String,
    #[serde(default)]
    pub preview_url: String,
    #[serde(default)]
    pub mime_type: String,
    #[serde(default)]
    pub width: u32,
    #[serde(default)]
    pub height: u32,
    #[serde(default)]
    pub duration_ms: u64,
    #[serde(default)]
    pub title: String,
    #[serde(default)]
    pub target_url: String,
}

#[derive(Debug, Clone, Deserialize)]
pub struct Reaction {
    pub sender: String,
    pub emoji: String,
}

/// Go writes an empty list or map as `null`; read it as empty.
fn null_as_default<'de, D, T>(deserializer: D) -> Result<T, D::Error>
where
    D: serde::Deserializer<'de>,
    T: Default + Deserialize<'de>,
{
    Ok(Option::<T>::deserialize(deserializer)?.unwrap_or_default())
}

/// Events the Go client publishes.
#[derive(Debug, Clone, Deserialize)]
#[serde(tag = "type", rename_all = "snake_case")]
pub enum Event {
    /// The session changed (sequence number, tokens): store it.
    Session { session: serde_json::Value },
    Threads { threads: Vec<Thread> },
    Messages {
        thread: String,
        messages: Vec<Message>,
        #[serde(default)]
        unread: bool,
    },
    MessageEdited { thread: String, message_id: String, text: String },
    MessageDeleted { thread: String, message_id: String },
    Reaction { thread: String, message_id: String, sender: String, emoji: String },
    ThreadRead { thread: String, timestamp_ms: i64 },
    ReadReceipt { thread: String, participant: String, timestamp_ms: i64 },
    ThreadMuted { thread: String, muted: bool },
    ThreadPinned { thread: String, pinned: bool },
    ThreadRenamed { thread: String, title: String },
    ThreadDeleted { thread: String },
    /// The theme everyone in the thread sees; empty for the default.
    ThreadTheme {
        thread: String,
        #[serde(default)]
        theme: String,
    },
    /// Someone started or stopped typing in a thread.
    Typing {
        thread: String,
        sender: String,
        #[serde(default)]
        active: bool,
    },
    Connection {
        state: String,
        #[serde(default)]
        message: String,
    },
    AuthError { error: serde_json::Value },
    Resnapshot,
    #[serde(other)]
    Unknown,
}

/// What `send_text` returns.
#[derive(Debug, Clone, Deserialize)]
pub struct Sent {
    pub message_id: String,
    pub timestamp_ms: i64,
}

/// What `messages.before` returns.
#[derive(Debug, Clone, Deserialize)]
pub struct MessagePage {
    #[serde(default, deserialize_with = "null_as_default")]
    pub messages: Vec<Message>,
    #[serde(default)]
    pub has_more: bool,
}

/// An Instagram account found by search.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct Person {
    pub fbid: String,
    pub igid: String,
    #[serde(default)]
    pub username: String,
    #[serde(default)]
    pub name: String,
    #[serde(default)]
    pub avatar: String,
    #[serde(default)]
    pub verified: bool,
}

/// What `thread.with` and `send_to_user` return.
#[derive(Debug, Clone, Deserialize)]
pub struct ThreadLookup {
    #[serde(default)]
    pub thread: String,
    #[serde(default)]
    pub message_id: String,
    #[serde(default)]
    pub timestamp_ms: i64,
}

/// What `stickers.tray` returns.
#[derive(Debug, Clone, Deserialize)]
pub struct StickerTray {
    #[serde(default, deserialize_with = "null_as_default")]
    pub packs: Vec<StickerPack>,
}

#[derive(Debug, Clone, PartialEq, Eq, Deserialize)]
pub struct StickerPack {
    pub id: String,
    #[serde(default)]
    pub title: String,
    #[serde(default)]
    pub icon: String,
    #[serde(default, deserialize_with = "null_as_default")]
    pub stickers: Vec<Sticker>,
}

#[derive(Debug, Clone, PartialEq, Eq, Deserialize)]
pub struct Sticker {
    pub id: String,
    #[serde(default)]
    pub alt_text: String,
    pub url: String,
    #[serde(default)]
    pub width: u32,
    #[serde(default)]
    pub height: u32,
}
