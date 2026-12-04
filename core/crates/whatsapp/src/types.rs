//! The JSON shapes of `core/instagram-go/whatsapp`.

use serde::{Deserialize, Serialize};

#[derive(Debug, Clone, Default, PartialEq, Eq, Serialize, Deserialize)]
pub struct Person {
    pub id: String,
    #[serde(default)]
    pub name: String,
    #[serde(default)]
    pub handle: String,
    #[serde(default)]
    pub admin: bool,
    #[serde(default)]
    pub owner: bool,
    #[serde(default)]
    pub me: bool,
}

#[derive(Debug, Clone, Default, PartialEq, Eq, Deserialize)]
pub struct Chat {
    pub id: String,
    #[serde(default)]
    pub group: bool,
    #[serde(default)]
    pub title: String,
    #[serde(default)]
    pub description: String,
    #[serde(default)]
    pub participants: Vec<Person>,
    pub unread: Option<u32>,
    pub archived: Option<bool>,
    pub pinned: Option<bool>,
    pub muted: Option<bool>,
    #[serde(rename = "timer_s")]
    pub timer: Option<u32>,
    #[serde(default)]
    pub last_ms: i64,
}

/// What downloading an attachment takes. Secret: it holds the media key.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct MediaRef {
    #[serde(rename = "p")]
    pub direct_path: String,
    #[serde(rename = "k", with = "b64")]
    pub media_key: Vec<u8>,
    #[serde(rename = "e", with = "b64", default)]
    pub enc_sha256: Vec<u8>,
    #[serde(rename = "s", with = "b64", default)]
    pub sha256: Vec<u8>,
    #[serde(rename = "l", default)]
    pub length: u64,
    #[serde(rename = "t")]
    pub kind: String,
}

/// Go's JSON writes bytes in standard base64.
mod b64 {
    use base64::Engine;
    use serde::{Deserialize, Deserializer, Serializer};

    pub fn serialize<S: Serializer>(bytes: &[u8], serializer: S) -> Result<S::Ok, S::Error> {
        serializer.serialize_str(&base64::engine::general_purpose::STANDARD.encode(bytes))
    }

    pub fn deserialize<'de, D: Deserializer<'de>>(deserializer: D) -> Result<Vec<u8>, D::Error> {
        let text = Option::<String>::deserialize(deserializer)?.unwrap_or_default();
        base64::engine::general_purpose::STANDARD.decode(text).map_err(serde::de::Error::custom)
    }
}

mod b64_opt {
    use base64::Engine;
    use serde::{Deserialize, Deserializer};

    pub fn deserialize<'de, D: Deserializer<'de>>(deserializer: D) -> Result<Option<Vec<u8>>, D::Error> {
        match Option::<String>::deserialize(deserializer)? {
            Some(text) if !text.is_empty() => base64::engine::general_purpose::STANDARD.decode(text).map(Some).map_err(serde::de::Error::custom),
            _ => Ok(None),
        }
    }
}

#[derive(Debug, Clone, Default, PartialEq, Eq, Deserialize)]
pub struct Attachment {
    pub kind: String,
    #[serde(default)]
    pub mime: String,
    #[serde(default)]
    pub file_name: String,
    #[serde(default)]
    pub size: u64,
    #[serde(default)]
    pub width: u32,
    #[serde(default)]
    pub height: u32,
    #[serde(default)]
    pub duration_ms: u64,
    pub r#ref: Option<MediaRef>,
    #[serde(default, deserialize_with = "b64_opt::deserialize")]
    pub waveform: Option<Vec<u8>>,
    #[serde(default, deserialize_with = "b64_opt::deserialize")]
    pub thumbnail: Option<Vec<u8>>,
}

#[derive(Debug, Clone, Default, PartialEq, Eq, Deserialize)]
pub struct Event {
    pub kind: String,
    #[serde(default)]
    pub people: Vec<String>,
    #[serde(default)]
    pub value: String,
}

#[derive(Debug, Clone, Default, PartialEq, Eq, Serialize, Deserialize)]
pub struct Poll {
    pub question: String,
    pub options: Vec<String>,
    #[serde(default)]
    pub multiple: bool,
}

#[derive(Debug, Clone, Default, PartialEq, Eq, Deserialize)]
pub struct WaMessage {
    pub id: String,
    pub chat: String,
    #[serde(default)]
    pub sender: String,
    #[serde(default)]
    pub sender_name: String,
    #[serde(default)]
    pub from_me: bool,
    pub timestamp_ms: i64,
    pub kind: String,
    #[serde(default)]
    pub text: String,
    #[serde(default)]
    pub attachments: Vec<Attachment>,
    #[serde(default)]
    pub reply_to: String,
    #[serde(default)]
    pub target: String,
    #[serde(default)]
    pub emoji: String,
    #[serde(default)]
    pub view_once: bool,
    pub poll: Option<Poll>,
    #[serde(default)]
    pub votes: Vec<String>,
    pub event: Option<Event>,
    #[serde(default)]
    pub video: bool,
    #[serde(rename = "timer_s", default)]
    pub timer: u32,
    #[serde(default)]
    pub state: String,
}

#[derive(Debug, Clone, Default, PartialEq, Eq, Deserialize)]
pub struct AccountInfo {
    pub id: String,
    #[serde(default)]
    pub phone: String,
    #[serde(default)]
    pub name: String,
}

#[derive(Debug, Clone, Default, PartialEq, Eq, Deserialize)]
pub struct GroupDetails {
    pub title: String,
    #[serde(default)]
    pub description: String,
    pub people: Vec<Person>,
    #[serde(default)]
    pub own_admin: bool,
    #[serde(default)]
    pub own_owner: bool,
    #[serde(default)]
    pub locked: bool,
    #[serde(default)]
    pub admins_add: bool,
}

#[derive(Debug, Clone, Default, PartialEq, Eq, Deserialize)]
pub struct LinkResult {
    #[serde(default)]
    pub code: String,
}

#[derive(Debug, Clone, Default, PartialEq, Eq, Deserialize)]
pub struct SendResult {
    #[serde(default)]
    pub timestamp_ms: i64,
}

/// Something the Go client tells the core.
#[derive(Debug, Clone, PartialEq, Eq, Deserialize)]
#[serde(tag = "type", rename_all = "snake_case")]
pub enum WaEvent {
    Pair { qr: String },
    Paired { account: AccountInfo },
    PairFailed { message: String },
    State { state: String, #[serde(default)] detail: String },
    Message { message: WaMessage, chat: Chat, #[serde(default)] history: bool },
    History { chat: Chat, #[serde(default)] messages: Vec<WaMessage> },
    Receipt { chat: String, ids: Vec<String>, kind: String, #[serde(default)] from_me: bool, #[serde(default)] timestamp_ms: i64 },
    Typing { chat: String, sender: String, typing: bool },
    Chat { chat: Chat },
    Person { person: Person },
    Flags { chat: String, muted: Option<bool>, pinned: Option<bool>, archived: Option<bool>, read: Option<bool> },
    DeleteChat { chat: String },
    Delete { chat: String, id: String },
    Picture { chat: String, #[serde(default)] removed: bool },
    Identity { chat: String, #[serde(default)] timestamp_ms: i64 },
    #[serde(other)]
    Unknown,
}
