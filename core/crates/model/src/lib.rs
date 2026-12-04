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
    Messenger,
    Signal,
    Telegram,
    WhatsApp,
    Sms,
}

impl Service {
    pub const ALL: [Service; 6] =
        [Service::Instagram, Service::Messenger, Service::Signal, Service::Telegram, Service::WhatsApp, Service::Sms];

    /// Stable identifier used in storage and account ids. Never shown to the user.
    pub fn code(self) -> &'static str {
        match self {
            Service::Instagram => "instagram",
            Service::Messenger => "messenger",
            Service::Signal => "signal",
            Service::Telegram => "telegram",
            Service::WhatsApp => "whatsapp",
            Service::Sms => "sms",
        }
    }

    pub fn from_code(code: &str) -> Option<Service> {
        Service::ALL.into_iter().find(|service| service.code() == code)
    }

    /// Meta's services, which share one client: Instagram and Messenger.
    pub fn is_meta(self) -> bool {
        matches!(self, Service::Instagram | Service::Messenger)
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

    /// The account's conversation with itself: Signal's Note to Self, Telegram's Saved
    /// Messages (a private chat's id is its user's id), WhatsApp's chat with oneself.
    pub fn is_note_to_self(&self) -> bool {
        matches!(self.key.account.service(), Service::Signal | Service::Telegram | Service::WhatsApp)
            && self.kind == ConversationKind::Direct
            && self.key.remote_id == self.key.account.local()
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
    /// A question with options people vote for.
    Poll,
    /// A voice or video call, answered or not.
    Call,
    /// A payment, or a request to turn payments on.
    Payment,
    /// Something that happened in the conversation (see [`EventKind`]). In previews, the text
    /// is the event's code, then `:` and its value when it has one.
    Event,
    /// A line from the service about the conversation, in its own words.
    Notice,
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
            ContentKind::Poll => "poll",
            ContentKind::Call => "call",
            ContentKind::Payment => "payment",
            ContentKind::Event => "event",
            ContentKind::Notice => "notice",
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
            "notice" => ContentKind::Notice,
            "poll" => ContentKind::Poll,
            "call" => ContentKind::Call,
            "payment" => ContentKind::Payment,
            "event" => ContentKind::Event,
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
    /// A photo or video the sender limited to one or two views, or kept in the chat. `media`
    /// is there while the service still lets this account open it; `views` counts the times
    /// it was opened on this device.
    Ephemeral { video: bool, view: EphemeralView, media: Option<Attachment>, views: u32 },
    /// What happened in the conversation rather than what someone said: a group created, a
    /// call missed. The service words it.
    Notice { text: String },
    /// A question with options. Votes are stored apart, one set per voter.
    Poll { question: String, options: Vec<String>, multiple: bool, ended: bool },
    /// A call in this conversation; the sender is who called.
    Call { video: bool, outcome: CallOutcome },
    /// A payment or a payment activation. Amounts are only readable by a wallet: the
    /// notification shows the note.
    Payment { kind: PaymentKind, note: Option<String> },
    /// Something that happened in the conversation, for the apps to word in the person's
    /// language. The message's sender is who did it; `actor` is their name when the service
    /// gave it, `people` the names of those it concerns, `value` a title or a duration.
    Event { kind: EventKind, actor: Option<String>, people: Vec<String>, value: Option<String> },
    /// A service item Messenfeur cannot display yet. The description says what it is, in the
    /// service's words; it may be empty.
    Unsupported { description: String },
}

/// What happened, for [`MessageBody::Event`].
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
pub enum EventKind {
    /// The sender joined the service (a contact signed up).
    JoinedService,
    /// The sender created the group; `value` is its title.
    GroupCreated,
    /// The sender added `people`.
    MembersAdded,
    /// The sender joined the group (by link, request or themselves).
    MemberJoined,
    /// The sender left the group.
    MemberLeft,
    /// The sender removed `people`.
    MemberRemoved,
    /// The sender renamed the group to `value`.
    TitleChanged,
    PhotoChanged,
    PhotoRemoved,
    DescriptionChanged,
    /// The sender pinned a message.
    MessagePinned,
    ScreenshotTaken,
    /// Disappearing messages: `value` is the timer in seconds, `0` when turned off.
    TimerChanged,
    /// A group call or video chat started, or ended (`value`: its length in seconds).
    GroupCallStarted,
    GroupCallEnded,
    /// The sender made `people` admins, or no longer admins.
    AdminsAdded,
    AdminsRemoved,
    /// The sender gave a gift or a subscription.
    Gift,
    /// The group moved to a larger kind of group (Telegram's supergroups).
    GroupUpgraded,
    /// The sender's number changed (`value`: nothing, for privacy).
    NumberChanged,
    /// The conversation's safety number with the sender changed.
    SafetyNumberChanged,
    /// Anything else; `value` is the service's own wording when it gives one.
    Other,
}

impl EventKind {
    pub const ALL: [EventKind; 22] = [
        EventKind::JoinedService,
        EventKind::GroupCreated,
        EventKind::MembersAdded,
        EventKind::MemberJoined,
        EventKind::MemberLeft,
        EventKind::MemberRemoved,
        EventKind::TitleChanged,
        EventKind::PhotoChanged,
        EventKind::PhotoRemoved,
        EventKind::DescriptionChanged,
        EventKind::MessagePinned,
        EventKind::ScreenshotTaken,
        EventKind::TimerChanged,
        EventKind::GroupCallStarted,
        EventKind::GroupCallEnded,
        EventKind::AdminsAdded,
        EventKind::AdminsRemoved,
        EventKind::Gift,
        EventKind::GroupUpgraded,
        EventKind::NumberChanged,
        EventKind::SafetyNumberChanged,
        EventKind::Other,
    ];

    pub fn code(self) -> &'static str {
        match self {
            EventKind::JoinedService => "joined_service",
            EventKind::GroupCreated => "group_created",
            EventKind::MembersAdded => "members_added",
            EventKind::MemberJoined => "member_joined",
            EventKind::MemberLeft => "member_left",
            EventKind::MemberRemoved => "member_removed",
            EventKind::TitleChanged => "title_changed",
            EventKind::PhotoChanged => "photo_changed",
            EventKind::PhotoRemoved => "photo_removed",
            EventKind::DescriptionChanged => "description_changed",
            EventKind::MessagePinned => "message_pinned",
            EventKind::ScreenshotTaken => "screenshot_taken",
            EventKind::TimerChanged => "timer_changed",
            EventKind::GroupCallStarted => "group_call_started",
            EventKind::GroupCallEnded => "group_call_ended",
            EventKind::AdminsAdded => "admins_added",
            EventKind::AdminsRemoved => "admins_removed",
            EventKind::Gift => "gift",
            EventKind::GroupUpgraded => "group_upgraded",
            EventKind::NumberChanged => "number_changed",
            EventKind::SafetyNumberChanged => "safety_number_changed",
            EventKind::Other => "other",
        }
    }

    /// Unknown codes, from a newer version, read as `Other`.
    pub fn from_code(code: &str) -> EventKind {
        EventKind::ALL.into_iter().find(|kind| kind.code() == code).unwrap_or(EventKind::Other)
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
pub enum CallOutcome {
    /// Answered, on this device or another one.
    Answered,
    /// Not answered by the person called.
    Missed,
    /// Turned down by the person called.
    Declined,
}

impl CallOutcome {
    pub fn code(self) -> &'static str {
        match self {
            CallOutcome::Answered => "answered",
            CallOutcome::Missed => "missed",
            CallOutcome::Declined => "declined",
        }
    }

    pub fn from_code(code: &str) -> CallOutcome {
        match code {
            "answered" => CallOutcome::Answered,
            "declined" => CallOutcome::Declined,
            _ => CallOutcome::Missed,
        }
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
pub enum PaymentKind {
    /// Money sent; the sender says by whom.
    Payment,
    /// Asks the recipient to turn payments on.
    ActivationRequest,
    /// The sender turned payments on.
    Activated,
}

impl PaymentKind {
    pub fn code(self) -> &'static str {
        match self {
            PaymentKind::Payment => "payment",
            PaymentKind::ActivationRequest => "activation_request",
            PaymentKind::Activated => "activated",
        }
    }

    pub fn from_code(code: &str) -> PaymentKind {
        match code {
            "activation_request" => PaymentKind::ActivationRequest,
            "activated" => PaymentKind::Activated,
            _ => PaymentKind::Payment,
        }
    }
}

/// How many times the recipient may open an ephemeral photo or video.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
pub enum EphemeralView {
    Once,
    /// Once, and once more.
    Replay,
    /// As often as wanted: it stays in the chat.
    Keep,
}

impl EphemeralView {
    pub fn code(self) -> &'static str {
        match self {
            EphemeralView::Once => "once",
            EphemeralView::Replay => "replay",
            EphemeralView::Keep => "keep",
        }
    }

    /// Unknown codes read as the strictest mode.
    pub fn from_code(code: &str) -> EphemeralView {
        match code {
            "replay" => EphemeralView::Replay,
            "keep" => EphemeralView::Keep,
            _ => EphemeralView::Once,
        }
    }

    /// How many openings are allowed, `None` without limit.
    pub fn allowed_views(self) -> Option<u32> {
        match self {
            EphemeralView::Once => Some(1),
            EphemeralView::Replay => Some(2),
            EphemeralView::Keep => None,
        }
    }
}

impl MessageBody {
    /// Whether an ephemeral photo or video can still be opened here.
    pub fn can_open_ephemeral(&self) -> bool {
        match self {
            MessageBody::Ephemeral { view, media: Some(_), views, .. } => view.allowed_views().is_none_or(|allowed| *views < allowed),
            _ => false,
        }
    }

    /// The same message as the service now describes it, keeping what only this device knows:
    /// how many times an ephemeral was opened here. Once none are left, its media is dropped,
    /// even if the service still offers it.
    pub fn merged_with_local(self, local: &MessageBody) -> MessageBody {
        match (self, local) {
            (
                MessageBody::Ephemeral { video, view, media, views },
                MessageBody::Ephemeral { views: local_views, .. },
            ) => {
                let views = views.max(*local_views);
                let exhausted = view.allowed_views().is_some_and(|allowed| views >= allowed);
                MessageBody::Ephemeral { video, view, media: if exhausted { None } else { media }, views }
            }
            (body, _) => body,
        }
    }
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
            MessageBody::Ephemeral { video: false, .. } => Preview { kind: ContentKind::EphemeralPhoto, text: String::new() },
            MessageBody::Ephemeral { video: true, .. } => Preview { kind: ContentKind::EphemeralVideo, text: String::new() },
            MessageBody::Notice { text } => Preview { kind: ContentKind::Notice, text: first_line(text) },
            MessageBody::Poll { question, .. } => Preview { kind: ContentKind::Poll, text: first_line(question) },
            MessageBody::Call { .. } => Preview { kind: ContentKind::Call, text: String::new() },
            MessageBody::Payment { note, .. } => {
                Preview { kind: ContentKind::Payment, text: note.as_deref().map(first_line).unwrap_or_default() }
            }
            MessageBody::Event { kind, value, .. } => Preview {
                kind: ContentKind::Event,
                text: match value {
                    Some(value) => format!("{}:{}", kind.code(), first_line(value)),
                    None => kind.code().to_owned(),
                },
            },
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

/// A space the person sorts conversations into (Work, Family…). Local to this device.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Space {
    pub id: String,
    pub name: String,
    /// An emoji, or `icon:<name>` for one of the apps' icons.
    pub symbol: String,
    /// ARGB.
    pub color: u32,
}

/// How a conversation looks: this device's choices (ids from the catalogs) and the theme its
/// service shows to everyone in it.
#[derive(Debug, Clone, PartialEq, Eq, Default)]
pub struct ConversationLook {
    pub theme: Option<String>,
    pub palette: Option<String>,
    pub wallpaper: Option<String>,
    pub service_theme: Option<String>,
    /// When the service's theme was last read, ms.
    pub service_checked_ms: i64,
    /// The wallpaper is dimmed behind the messages.
    pub dim: bool,
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn service_codes_round_trip() {
        for service in Service::ALL {
            assert_eq!(Service::from_code(service.code()), Some(service));
        }
        assert_eq!(Service::from_code("whatsapp"), Some(Service::WhatsApp));
        assert_eq!(Service::from_code("messenger"), Some(Service::Messenger));
        assert_eq!(Service::from_code("matrix"), None);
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
        assert_eq!(
            MessageBody::Ephemeral { video: true, view: EphemeralView::Once, media: None, views: 0 }.preview().kind,
            ContentKind::EphemeralVideo
        );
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
            ContentKind::Poll,
            ContentKind::Call,
            ContentKind::Payment,
            ContentKind::Event,
            ContentKind::Other,
        ] {
            assert_eq!(ContentKind::from_code(kind.code()), Some(kind));
        }
        assert_eq!(ContentKind::for_mime_type("image/gif"), ContentKind::Gif);
        assert_eq!(ContentKind::for_mime_type("audio/mp4"), ContentKind::Audio);
    }

    #[test]
    fn event_codes_round_trip_and_preview() {
        for kind in EventKind::ALL {
            assert_eq!(EventKind::from_code(kind.code()), kind);
        }
        assert_eq!(EventKind::from_code("from_the_future"), EventKind::Other);
        let renamed = MessageBody::Event { kind: EventKind::TitleChanged, actor: None, people: vec![], value: Some("Crew\nmore".into()) };
        assert_eq!(renamed.preview(), Preview { kind: ContentKind::Event, text: "title_changed:Crew".into() });
        let joined = MessageBody::Event { kind: EventKind::JoinedService, actor: Some("Ada".into()), people: vec![], value: None };
        assert_eq!(joined.preview().text, "joined_service");
    }

    fn photo() -> Attachment {
        Attachment {
            kind: ContentKind::Photo,
            mime_type: "image/jpeg".into(),
            file_name: None,
            size_bytes: None,
            width: None,
            height: None,
            duration_ms: None,
            local_uri: None,
            remote_ref: Some("https://cdn.example/raven.jpg".into()),
            preview_ref: None,
        }
    }

    #[test]
    fn ephemeral_views_are_counted_and_kept() {
        let fresh = |view| MessageBody::Ephemeral { video: false, view, media: Some(photo()), views: 0 };
        assert!(fresh(EphemeralView::Once).can_open_ephemeral());
        let opened = MessageBody::Ephemeral { video: false, view: EphemeralView::Once, media: Some(photo()), views: 1 };
        assert!(!opened.can_open_ephemeral());
        // The service does not know it was opened here: the media stays closed.
        let merged = fresh(EphemeralView::Once).merged_with_local(&opened);
        assert_eq!(merged, MessageBody::Ephemeral { video: false, view: EphemeralView::Once, media: None, views: 1 });
        let replayed_once = MessageBody::Ephemeral { video: false, view: EphemeralView::Replay, media: Some(photo()), views: 1 };
        assert!(fresh(EphemeralView::Replay).merged_with_local(&replayed_once).can_open_ephemeral());
        let kept = MessageBody::Ephemeral { video: false, view: EphemeralView::Keep, media: Some(photo()), views: 9 };
        assert!(fresh(EphemeralView::Keep).merged_with_local(&kept).can_open_ephemeral());
        // Without media from the service, nothing opens.
        assert!(!MessageBody::Ephemeral { video: true, view: EphemeralView::Keep, media: None, views: 0 }.can_open_ephemeral());
        assert_eq!(EphemeralView::from_code("unexpected"), EphemeralView::Once);
    }
}
