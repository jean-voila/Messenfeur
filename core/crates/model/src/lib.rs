//! The conversation model every service maps into.
//!
//! A conversation always belongs to exactly one account, and an account to exactly one
//! service. Nothing in this crate knows how a service transports its data: that is the job of
//! the integrations, which translate their own objects into these types.

mod capabilities;
mod ids;

pub use capabilities::Capabilities;
pub use ids::{AccountId, ConversationKey, MessageId};

/// A messaging service Messenfeur can connect to.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash, PartialOrd, Ord)]
pub enum Service {
    Instagram,
    Signal,
    Sms,
}

impl Service {
    pub const ALL: [Service; 3] = [Service::Instagram, Service::Signal, Service::Sms];

    /// Stable identifier used in storage and account ids. Never shown to the user.
    pub fn code(self) -> &'static str {
        match self {
            Service::Instagram => "instagram",
            Service::Signal => "signal",
            Service::Sms => "sms",
        }
    }

    pub fn from_code(code: &str) -> Option<Service> {
        Service::ALL.into_iter().find(|service| service.code() == code)
    }

    /// What the service lets a client do. The interface only offers these actions.
    pub fn capabilities(self) -> Capabilities {
        Capabilities::of(self)
    }
}

/// Lifecycle of an account inside Messenfeur.
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum AccountState {
    /// The session is valid and the transport may connect.
    Active,
    /// The service needs the person to act (second factor, checkpoint, new PIN, default SMS role).
    NeedsAttention { reason: String },
    /// The session ended. Local history stays readable until the account is removed.
    SignedOut,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Account {
    pub id: AccountId,
    pub service: Service,
    /// Name shown in the interface, such as a profile name or "SIM 1".
    pub display_name: String,
    /// Username, phone number or other handle the service knows the account by.
    pub handle: Option<String>,
    pub state: AccountState,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum ConversationKind {
    Direct,
    Group,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Participant {
    /// Identifier inside the service: user id, ACI, normalized phone number.
    pub remote_id: String,
    pub display_name: Option<String>,
    /// Username or phone number, shown when there is no display name.
    pub handle: Option<String>,
    /// Profile picture, as a service reference (URL) the apps load.
    pub avatar_ref: Option<String>,
}

impl Participant {
    pub fn label(&self) -> &str {
        self.display_name
            .as_deref()
            .or(self.handle.as_deref())
            .unwrap_or(&self.remote_id)
    }
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Conversation {
    pub key: ConversationKey,
    pub kind: ConversationKind,
    /// Title chosen in the service. Direct conversations usually have none.
    pub title: Option<String>,
    /// Other participants. The account itself is not listed.
    pub participants: Vec<Participant>,
    pub last_activity_ms: i64,
    pub unread_count: u32,
    pub muted: bool,
    pub pinned: bool,
    pub archived: bool,
    /// A message request, waiting for the account to accept it.
    pub request: bool,
}

impl Conversation {
    /// Title for lists: the service title, or the participants' names.
    pub fn display_title(&self) -> String {
        if let Some(title) = self.title.as_deref().filter(|title| !title.trim().is_empty()) {
            return title.to_owned();
        }
        let names: Vec<&str> = self.participants.iter().map(Participant::label).collect();
        if names.is_empty() { String::new() } else { names.join(", ") }
    }
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub enum Sender {
    /// The account's own messages, from this device or another one.
    Me,
    /// A participant, by remote id.
    Participant(String),
}

/// What a message or an attachment is, for the apps to name and draw it in their language.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
pub enum ContentKind {
    Text,
    Photo,
    Video,
    /// A voice message recorded in the conversation.
    Voice,
    /// Any other sound file.
    Audio,
    Gif,
    Sticker,
    /// A shared post, profile, reel or web page.
    Link,
    File,
    /// View-once or replayable photo or video.
    EphemeralPhoto,
    EphemeralVideo,
    /// Something the service sent that Messenfeur cannot show yet.
    Other,
}

impl ContentKind {
    pub fn code(self) -> &'static str {
        match self {
            ContentKind::Text => "text",
            ContentKind::Photo => "photo",
            ContentKind::Video => "video",
            ContentKind::Voice => "voice",
            ContentKind::Audio => "audio",
            ContentKind::Gif => "gif",
            ContentKind::Sticker => "sticker",
            ContentKind::Link => "link",
            ContentKind::File => "file",
            ContentKind::EphemeralPhoto => "ephemeral_photo",
            ContentKind::EphemeralVideo => "ephemeral_video",
            ContentKind::Other => "other",
        }
    }

    pub fn from_code(code: &str) -> Option<ContentKind> {
        Some(match code {
            "text" => ContentKind::Text,
            "photo" => ContentKind::Photo,
            "video" => ContentKind::Video,
            "voice" => ContentKind::Voice,
            "audio" => ContentKind::Audio,
            "gif" => ContentKind::Gif,
            "sticker" => ContentKind::Sticker,
            "link" => ContentKind::Link,
            "file" => ContentKind::File,
            "ephemeral_photo" => ContentKind::EphemeralPhoto,
            "ephemeral_video" => ContentKind::EphemeralVideo,
            "other" => ContentKind::Other,
            _ => return None,
        })
    }

    /// The usual kind of a file of this MIME type.
    pub fn for_mime_type(mime_type: &str) -> ContentKind {
        match mime_type.split('/').next().unwrap_or_default() {
            "image" if mime_type == "image/gif" => ContentKind::Gif,
            "image" => ContentKind::Photo,
            "video" => ContentKind::Video,
            "audio" => ContentKind::Audio,
            _ => ContentKind::File,
        }
    }
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Attachment {
    pub kind: ContentKind,
    pub mime_type: String,
    pub file_name: Option<String>,
    pub size_bytes: Option<u64>,
    pub width: Option<u32>,
    pub height: Option<u32>,
    pub duration_ms: Option<u64>,
    /// Content URI or file path once the bytes are on the device.
    pub local_uri: Option<String>,
    /// Opaque service reference used to download the bytes.
    pub remote_ref: Option<String>,
    /// Image standing for the attachment: video thumbnail, link card picture.
    pub preview_ref: Option<String>,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub enum MessageBody {
    Text { text: String },
    Media { attachments: Vec<Attachment>, caption: Option<String> },
    /// A photo or video the sender limited to one or two views. It opens in the service's
    /// own app, which tells the sender it was seen.
    Ephemeral { video: bool },
    /// What happened in the conversation rather than what someone said: a group created, a
    /// call missed. The service words it.
    Notice { text: String },
    /// A service item Messenfeur cannot display yet. The description says what it is, in the
    /// service's words; it may be empty.
    Unsupported { description: String },
}

/// One line for conversation lists and notifications. The apps put the kind into words when
/// there is no text, or next to it.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Preview {
    pub kind: ContentKind,
    pub text: String,
}

impl MessageBody {
    pub fn preview(&self) -> Preview {
        let first_line = |text: &str| text.lines().next().unwrap_or_default().to_owned();
        match self {
            MessageBody::Text { text } => Preview { kind: ContentKind::Text, text: first_line(text) },
            MessageBody::Media { attachments, caption } => Preview {
                kind: attachments.first().map_or(ContentKind::File, |first| first.kind),
                text: caption.as_deref().map(first_line).unwrap_or_default(),
            },
            MessageBody::Ephemeral { video: false } => Preview { kind: ContentKind::EphemeralPhoto, text: String::new() },
            MessageBody::Ephemeral { video: true } => Preview { kind: ContentKind::EphemeralVideo, text: String::new() },
            MessageBody::Notice { text } => Preview { kind: ContentKind::Text, text: first_line(text) },
            MessageBody::Unsupported { description } => Preview { kind: ContentKind::Other, text: first_line(description) },
        }
    }
}

/// Where an outgoing message stands. Incoming messages are always `Received`.
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum MessageState {
    Received,
    /// Stored locally, waiting for the transport.
    Queued,
    /// Handed to the transport, no answer yet.
    Sending,
    /// No answer within the deadline. The service may still have accepted it.
    Uncertain,
    Sent,
    Delivered,
    Read,
    Failed { reason: String },
}

impl MessageState {
    pub fn code(&self) -> &'static str {
        match self {
            MessageState::Received => "received",
            MessageState::Queued => "queued",
            MessageState::Sending => "sending",
            MessageState::Uncertain => "uncertain",
            MessageState::Sent => "sent",
            MessageState::Delivered => "delivered",
            MessageState::Read => "read",
            MessageState::Failed { .. } => "failed",
        }
    }

    /// Rebuilds a state from storage. The failure reason is stored separately.
    pub fn from_code(code: &str, reason: Option<String>) -> Option<MessageState> {
        Some(match code {
            "received" => MessageState::Received,
            "queued" => MessageState::Queued,
            "sending" => MessageState::Sending,
            "uncertain" => MessageState::Uncertain,
            "sent" => MessageState::Sent,
            "delivered" => MessageState::Delivered,
            "read" => MessageState::Read,
            "failed" => MessageState::Failed { reason: reason.unwrap_or_default() },
            _ => return None,
        })
    }

    /// Delivery progress only moves forward: a late "sent" never hides a "read".
    pub fn rank(&self) -> u8 {
        match self {
            MessageState::Received => 0,
            MessageState::Failed { .. } => 1,
            MessageState::Queued => 2,
            MessageState::Sending => 3,
            MessageState::Uncertain => 4,
            MessageState::Sent => 5,
            MessageState::Delivered => 6,
            MessageState::Read => 7,
        }
    }
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Message {
    pub id: MessageId,
    pub conversation: ConversationKey,
    /// Identifier assigned by the service once it knows the message.
    pub remote_id: Option<String>,
    pub sender: Sender,
    pub sent_at_ms: i64,
    pub body: MessageBody,
    pub state: MessageState,
    /// Service id of the message this one answers.
    pub reply_to: Option<String>,
    /// One per person on services that allow a single reaction each.
    pub reactions: Vec<Reaction>,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Reaction {
    pub sender: Sender,
    pub emoji: String,
}

/// Filter applied to the unified inbox.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Default)]
pub enum InboxFilter {
    #[default]
    All,
    Only(Service),
}

impl InboxFilter {
    pub fn accepts(self, service: Service) -> bool {
        match self {
            InboxFilter::All => true,
            InboxFilter::Only(only) => only == service,
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn service_codes_round_trip() {
        for service in Service::ALL {
            assert_eq!(Service::from_code(service.code()), Some(service));
        }
        assert_eq!(Service::from_code("whatsapp"), None);
    }

    #[test]
    fn display_title_prefers_service_title_then_participants() {
        let mut conversation = Conversation {
            key: ConversationKey::new(AccountId::new(Service::Sms, "default"), "12"),
            kind: ConversationKind::Group,
            title: None,
            participants: vec![
                Participant { remote_id: "+33600000001".into(), display_name: Some("Alice".into()), handle: None, avatar_ref: None },
                Participant { remote_id: "+33600000002".into(), display_name: None, handle: Some("+33 6 00 00 00 02".into()), avatar_ref: None },
            ],
            last_activity_ms: 0,
            unread_count: 0,
            muted: false,
            pinned: false,
            archived: false,
            request: false,
        };
        assert_eq!(conversation.display_title(), "Alice, +33 6 00 00 00 02");
        conversation.title = Some("Coloc".into());
        assert_eq!(conversation.display_title(), "Coloc");
        conversation.title = Some("   ".into());
        assert_eq!(conversation.display_title(), "Alice, +33 6 00 00 00 02");
    }

    #[test]
    fn state_codes_round_trip() {
        let states = [
            MessageState::Received,
            MessageState::Queued,
            MessageState::Sending,
            MessageState::Uncertain,
            MessageState::Sent,
            MessageState::Delivered,
            MessageState::Read,
            MessageState::Failed { reason: "No signal".into() },
        ];
        for state in states {
            let reason = match &state {
                MessageState::Failed { reason } => Some(reason.clone()),
                _ => None,
            };
            assert_eq!(MessageState::from_code(state.code(), reason), Some(state));
        }
    }

    #[test]
    fn media_preview_names_the_first_attachment() {
        let photo = Attachment {
            kind: ContentKind::Photo,
            mime_type: "image/jpeg".into(),
            file_name: None,
            size_bytes: None,
            width: None,
            height: None,
            duration_ms: None,
            local_uri: None,
            remote_ref: None,
            preview_ref: None,
        };
        let body = MessageBody::Media { attachments: vec![photo], caption: None };
        assert_eq!(body.preview(), Preview { kind: ContentKind::Photo, text: String::new() });
        let text = MessageBody::Text { text: "First line\nSecond line".into() };
        assert_eq!(text.preview(), Preview { kind: ContentKind::Text, text: "First line".into() });
        assert_eq!(MessageBody::Ephemeral { video: true }.preview().kind, ContentKind::EphemeralVideo);
    }

    #[test]
    fn content_kinds_round_trip() {
        for kind in [
            ContentKind::Text,
            ContentKind::Photo,
            ContentKind::Video,
            ContentKind::Voice,
            ContentKind::Audio,
            ContentKind::Gif,
            ContentKind::Sticker,
            ContentKind::Link,
            ContentKind::File,
            ContentKind::EphemeralPhoto,
            ContentKind::EphemeralVideo,
            ContentKind::Other,
        ] {
            assert_eq!(ContentKind::from_code(kind.code()), Some(kind));
        }
        assert_eq!(ContentKind::for_mime_type("image/gif"), ContentKind::Gif);
        assert_eq!(ContentKind::for_mime_type("audio/mp4"), ContentKind::Audio);
    }
}
