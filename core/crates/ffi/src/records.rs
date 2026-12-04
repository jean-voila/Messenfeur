//! Types crossing the language boundary, and their conversions from the model.
//!
//! They mirror the model with plain fields so that Kotlin and Swift get ordinary data classes
//! and structs. Identifiers stay strings on both sides.

use messenfeur_model as model;
use messenfeur_store::ConversationSummary;

#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash, uniffi::Enum)]
pub enum ServiceKind {
    Instagram,
    Messenger,
    Signal,
    Telegram,
    WhatsApp,
    Sms,
}

impl From<model::Service> for ServiceKind {
    fn from(service: model::Service) -> Self {
        match service {
            model::Service::Instagram => ServiceKind::Instagram,
            model::Service::Messenger => ServiceKind::Messenger,
            model::Service::Signal => ServiceKind::Signal,
            model::Service::Telegram => ServiceKind::Telegram,
            model::Service::WhatsApp => ServiceKind::WhatsApp,
            model::Service::Sms => ServiceKind::Sms,
        }
    }
}

impl From<ServiceKind> for model::Service {
    fn from(service: ServiceKind) -> Self {
        match service {
            ServiceKind::Instagram => model::Service::Instagram,
            ServiceKind::Messenger => model::Service::Messenger,
            ServiceKind::Signal => model::Service::Signal,
            ServiceKind::Telegram => model::Service::Telegram,
            ServiceKind::WhatsApp => model::Service::WhatsApp,
            ServiceKind::Sms => model::Service::Sms,
        }
    }
}

#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct ServiceCapabilities {
    pub end_to_end_encrypted: bool,
    pub reactions: bool,
    pub replies: bool,
    pub edit: bool,
    pub unsend: bool,
    pub read_receipts: bool,
    pub typing_indicators: bool,
    pub media: bool,
    pub voice_messages: bool,
    pub disappearing_messages: bool,
    pub max_text_length: Option<u32>,
}

impl From<model::Capabilities> for ServiceCapabilities {
    fn from(c: model::Capabilities) -> Self {
        ServiceCapabilities {
            end_to_end_encrypted: c.end_to_end_encrypted,
            reactions: c.reactions,
            replies: c.replies,
            edit: c.edit,
            unsend: c.unsend,
            read_receipts: c.read_receipts,
            typing_indicators: c.typing_indicators,
            media: c.media,
            voice_messages: c.voice_messages,
            disappearing_messages: c.disappearing_messages,
            max_text_length: c.max_text_length,
        }
    }
}

#[derive(Debug, Clone, PartialEq, Eq, uniffi::Enum)]
pub enum AccountStatus {
    Active,
    NeedsAttention { reason: String },
    SignedOut,
}

impl From<model::AccountState> for AccountStatus {
    fn from(state: model::AccountState) -> Self {
        match state {
            model::AccountState::Active => AccountStatus::Active,
            model::AccountState::NeedsAttention { reason } => AccountStatus::NeedsAttention { reason },
            model::AccountState::SignedOut => AccountStatus::SignedOut,
        }
    }
}

impl From<AccountStatus> for model::AccountState {
    fn from(status: AccountStatus) -> Self {
        match status {
            AccountStatus::Active => model::AccountState::Active,
            AccountStatus::NeedsAttention { reason } => model::AccountState::NeedsAttention { reason },
            AccountStatus::SignedOut => model::AccountState::SignedOut,
        }
    }
}

#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct AccountRecord {
    pub id: String,
    pub service: ServiceKind,
    pub display_name: String,
    pub handle: Option<String>,
    pub status: AccountStatus,
}

impl From<model::Account> for AccountRecord {
    fn from(account: model::Account) -> Self {
        AccountRecord {
            id: account.id.to_string(),
            service: account.service.into(),
            display_name: account.display_name,
            handle: account.handle,
            status: account.state.into(),
        }
    }
}

/// Points at a conversation: the account and the service's id for it.
#[derive(Debug, Clone, PartialEq, Eq, Hash, uniffi::Record)]
pub struct ConversationRef {
    pub account_id: String,
    pub remote_id: String,
}

impl From<&model::ConversationKey> for ConversationRef {
    fn from(key: &model::ConversationKey) -> Self {
        ConversationRef { account_id: key.account.to_string(), remote_id: key.remote_id.clone() }
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum)]
pub enum ConversationKind {
    Direct,
    Group,
}

impl From<model::ConversationKind> for ConversationKind {
    fn from(kind: model::ConversationKind) -> Self {
        match kind {
            model::ConversationKind::Direct => ConversationKind::Direct,
            model::ConversationKind::Group => ConversationKind::Group,
        }
    }
}

impl From<ConversationKind> for model::ConversationKind {
    fn from(kind: ConversationKind) -> Self {
        match kind {
            ConversationKind::Direct => model::ConversationKind::Direct,
            ConversationKind::Group => model::ConversationKind::Group,
        }
    }
}

#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct ParticipantRecord {
    pub remote_id: String,
    pub display_name: Option<String>,
    pub handle: Option<String>,
    pub avatar_url: Option<String>,
}

impl From<model::Participant> for ParticipantRecord {
    fn from(p: model::Participant) -> Self {
        ParticipantRecord { remote_id: p.remote_id, display_name: p.display_name, handle: p.handle, avatar_url: p.avatar_ref }
    }
}

impl From<ParticipantRecord> for model::Participant {
    fn from(p: ParticipantRecord) -> Self {
        model::Participant { remote_id: p.remote_id, display_name: p.display_name, handle: p.handle, avatar_ref: p.avatar_url }
    }
}

#[derive(Debug, Clone, PartialEq, Eq, uniffi::Enum)]
pub enum DeliveryState {
    Received,
    Queued,
    Sending,
    Uncertain,
    Sent,
    Delivered,
    Read,
    Failed { reason: String },
}

impl From<model::MessageState> for DeliveryState {
    fn from(state: model::MessageState) -> Self {
        match state {
            model::MessageState::Received => DeliveryState::Received,
            model::MessageState::Queued => DeliveryState::Queued,
            model::MessageState::Sending => DeliveryState::Sending,
            model::MessageState::Uncertain => DeliveryState::Uncertain,
            model::MessageState::Sent => DeliveryState::Sent,
            model::MessageState::Delivered => DeliveryState::Delivered,
            model::MessageState::Read => DeliveryState::Read,
            model::MessageState::Failed { reason } => DeliveryState::Failed { reason },
        }
    }
}

impl From<DeliveryState> for model::MessageState {
    fn from(state: DeliveryState) -> Self {
        match state {
            DeliveryState::Received => model::MessageState::Received,
            DeliveryState::Queued => model::MessageState::Queued,
            DeliveryState::Sending => model::MessageState::Sending,
            DeliveryState::Uncertain => model::MessageState::Uncertain,
            DeliveryState::Sent => model::MessageState::Sent,
            DeliveryState::Delivered => model::MessageState::Delivered,
            DeliveryState::Read => model::MessageState::Read,
            DeliveryState::Failed { reason } => model::MessageState::Failed { reason },
        }
    }
}

/// A conversation as the inbox shows it.
#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct ConversationSummaryRecord {
    pub reference: ConversationRef,
    pub service: ServiceKind,
    pub kind: ConversationKind,
    /// Service title, or participants' names.
    pub title: String,
    pub participants: Vec<ParticipantRecord>,
    pub last_activity_ms: i64,
    pub unread_count: u32,
    pub muted: bool,
    pub pinned: bool,
    pub archived: bool,
    /// A message request, listed apart until accepted.
    pub request: bool,
    /// The account's conversation with itself: the apps call it Note to Self, in their language.
    pub note_to_self: bool,
    /// Text of the last message (first line, or caption). Empty for media without a caption:
    /// the apps name `last_message_kind` instead.
    pub last_message_preview: Option<String>,
    pub last_message_kind: Option<ContentKind>,
    pub last_message_from_me: bool,
    pub last_message_state: Option<DeliveryState>,
    /// The space the conversation is in.
    pub space_id: Option<String>,
}

impl From<ConversationSummary> for ConversationSummaryRecord {
    fn from(summary: ConversationSummary) -> Self {
        let conversation = summary.conversation;
        let title = conversation.display_title();
        let note_to_self = conversation.is_note_to_self();
        let last = summary.last_message;
        ConversationSummaryRecord {
            reference: (&conversation.key).into(),
            service: conversation.key.service().into(),
            kind: conversation.kind.into(),
            title,
            participants: conversation.participants.into_iter().map(Into::into).collect(),
            last_activity_ms: conversation.last_activity_ms,
            unread_count: conversation.unread_count,
            muted: conversation.muted,
            pinned: conversation.pinned,
            archived: conversation.archived,
            request: conversation.request,
            note_to_self,
            last_message_from_me: matches!(last.as_ref().map(|m| &m.sender), Some(model::Sender::Me)),
            last_message_state: last.as_ref().map(|m| m.state.clone().into()),
            last_message_kind: last.as_ref().map(|m| m.preview.kind.into()),
            last_message_preview: last.map(|m| m.preview.text),
            space_id: summary.space,
        }
    }
}

/// What a message or an attachment is. The apps put it into words in their language.
#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum)]
pub enum ContentKind {
    Text,
    Photo,
    Video,
    Voice,
    Audio,
    Gif,
    Sticker,
    Link,
    File,
    EphemeralPhoto,
    EphemeralVideo,
    Poll,
    Call,
    Payment,
    /// Something that happened in the conversation. A preview's text is the event's code,
    /// then `:` and its value when it has one.
    Event,
    /// A line from the service about the conversation; its text is the service's own.
    Notice,
    Other,
}

impl From<model::ContentKind> for ContentKind {
    fn from(kind: model::ContentKind) -> Self {
        match kind {
            model::ContentKind::Text => ContentKind::Text,
            model::ContentKind::Photo => ContentKind::Photo,
            model::ContentKind::Video => ContentKind::Video,
            model::ContentKind::Voice => ContentKind::Voice,
            model::ContentKind::Audio => ContentKind::Audio,
            model::ContentKind::Gif => ContentKind::Gif,
            model::ContentKind::Sticker => ContentKind::Sticker,
            model::ContentKind::Link => ContentKind::Link,
            model::ContentKind::File => ContentKind::File,
            model::ContentKind::EphemeralPhoto => ContentKind::EphemeralPhoto,
            model::ContentKind::EphemeralVideo => ContentKind::EphemeralVideo,
            model::ContentKind::Poll => ContentKind::Poll,
            model::ContentKind::Call => ContentKind::Call,
            model::ContentKind::Payment => ContentKind::Payment,
            model::ContentKind::Event => ContentKind::Event,
            model::ContentKind::Notice => ContentKind::Notice,
            model::ContentKind::Other => ContentKind::Other,
        }
    }
}

impl From<ContentKind> for model::ContentKind {
    fn from(kind: ContentKind) -> Self {
        match kind {
            ContentKind::Text => model::ContentKind::Text,
            ContentKind::Photo => model::ContentKind::Photo,
            ContentKind::Video => model::ContentKind::Video,
            ContentKind::Voice => model::ContentKind::Voice,
            ContentKind::Audio => model::ContentKind::Audio,
            ContentKind::Gif => model::ContentKind::Gif,
            ContentKind::Sticker => model::ContentKind::Sticker,
            ContentKind::Link => model::ContentKind::Link,
            ContentKind::File => model::ContentKind::File,
            ContentKind::EphemeralPhoto => model::ContentKind::EphemeralPhoto,
            ContentKind::EphemeralVideo => model::ContentKind::EphemeralVideo,
            ContentKind::Poll => model::ContentKind::Poll,
            ContentKind::Call => model::ContentKind::Call,
            ContentKind::Payment => model::ContentKind::Payment,
            ContentKind::Event => model::ContentKind::Event,
            ContentKind::Notice => model::ContentKind::Notice,
            ContentKind::Other => model::ContentKind::Other,
        }
    }
}

#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct AttachmentRecord {
    pub kind: ContentKind,
    pub mime_type: String,
    pub file_name: Option<String>,
    pub size_bytes: Option<u64>,
    pub width: Option<u32>,
    pub height: Option<u32>,
    pub duration_ms: Option<u64>,
    pub local_uri: Option<String>,
    pub remote_ref: Option<String>,
    pub preview_ref: Option<String>,
    /// Levels of a voice message, from 0 to 255, once the device has measured them.
    #[uniffi(default = None)]
    pub waveform: Option<Vec<u8>>,
}

impl From<model::Attachment> for AttachmentRecord {
    fn from(a: model::Attachment) -> Self {
        AttachmentRecord {
            kind: a.kind.into(),
            mime_type: a.mime_type,
            file_name: a.file_name,
            size_bytes: a.size_bytes,
            width: a.width,
            height: a.height,
            duration_ms: a.duration_ms,
            local_uri: a.local_uri,
            remote_ref: a.remote_ref,
            preview_ref: a.preview_ref,
            waveform: None,
        }
    }
}

impl From<AttachmentRecord> for model::Attachment {
    fn from(a: AttachmentRecord) -> Self {
        model::Attachment {
            kind: a.kind.into(),
            mime_type: a.mime_type,
            file_name: a.file_name,
            size_bytes: a.size_bytes,
            width: a.width,
            height: a.height,
            duration_ms: a.duration_ms,
            local_uri: a.local_uri,
            remote_ref: a.remote_ref,
            preview_ref: a.preview_ref,
        }
    }
}

/// How many times the recipient may open an ephemeral photo or video.
#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum)]
pub enum EphemeralViewMode {
    Once,
    Replay,
    Keep,
}

impl From<model::EphemeralView> for EphemeralViewMode {
    fn from(view: model::EphemeralView) -> Self {
        match view {
            model::EphemeralView::Once => EphemeralViewMode::Once,
            model::EphemeralView::Replay => EphemeralViewMode::Replay,
            model::EphemeralView::Keep => EphemeralViewMode::Keep,
        }
    }
}

impl From<EphemeralViewMode> for model::EphemeralView {
    fn from(view: EphemeralViewMode) -> Self {
        match view {
            EphemeralViewMode::Once => model::EphemeralView::Once,
            EphemeralViewMode::Replay => model::EphemeralView::Replay,
            EphemeralViewMode::Keep => model::EphemeralView::Keep,
        }
    }
}

#[derive(Debug, Clone, PartialEq, Eq, uniffi::Enum)]
pub enum MessageContent {
    Text { text: String },
    Media { attachments: Vec<AttachmentRecord>, caption: Option<String> },
    /// View-once, replayable or kept media. `media` is there while the service still offers
    /// it; `can_open` says whether this device may still open it (see `open_ephemeral`).
    Ephemeral { video: bool, view: EphemeralViewMode, media: Option<AttachmentRecord>, views: u32, can_open: bool },
    /// Something that happened in the conversation, worded by the service.
    Notice { text: String },
    /// A question with options. `options` carries the votes the core knows of.
    Poll { question: String, options: Vec<PollOptionRecord>, multiple: bool, ended: bool },
    /// A call; the message's sender is who called.
    Call { video: bool, outcome: CallOutcomeRecord },
    /// A payment (amounts stay in the wallet) or a payment activation.
    Payment { kind: PaymentKindRecord, note: Option<String> },
    /// Something that happened in the conversation, for the app to word. The message's
    /// sender did it; `actor` is their name as the service gave it.
    Event { kind: EventKindRecord, actor: Option<String>, people: Vec<String>, value: Option<String> },
    Unsupported { description: String },
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum)]
pub enum EventKindRecord {
    JoinedService,
    GroupCreated,
    MembersAdded,
    MemberJoined,
    MemberLeft,
    MemberRemoved,
    TitleChanged,
    PhotoChanged,
    PhotoRemoved,
    DescriptionChanged,
    MessagePinned,
    ScreenshotTaken,
    TimerChanged,
    GroupCallStarted,
    GroupCallEnded,
    AdminsAdded,
    AdminsRemoved,
    Gift,
    GroupUpgraded,
    NumberChanged,
    SafetyNumberChanged,
    Other,
}

macro_rules! event_kinds {
    ($($name:ident),*) => {
        impl From<model::EventKind> for EventKindRecord {
            fn from(kind: model::EventKind) -> Self {
                match kind { $(model::EventKind::$name => EventKindRecord::$name,)* }
            }
        }
        impl From<EventKindRecord> for model::EventKind {
            fn from(kind: EventKindRecord) -> Self {
                match kind { $(EventKindRecord::$name => model::EventKind::$name,)* }
            }
        }
    };
}

event_kinds!(
    JoinedService, GroupCreated, MembersAdded, MemberJoined, MemberLeft, MemberRemoved, TitleChanged, PhotoChanged,
    PhotoRemoved, DescriptionChanged, MessagePinned, ScreenshotTaken, TimerChanged, GroupCallStarted, GroupCallEnded,
    AdminsAdded, AdminsRemoved, Gift, GroupUpgraded, NumberChanged, SafetyNumberChanged, Other
);

#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct PollOptionRecord {
    pub text: String,
    /// Who chose this option: participant ids, `None` for the account itself.
    pub voters: Vec<Option<String>>,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum)]
pub enum CallOutcomeRecord {
    Answered,
    Missed,
    Declined,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum)]
pub enum PaymentKindRecord {
    Payment,
    ActivationRequest,
    Activated,
}

impl From<model::CallOutcome> for CallOutcomeRecord {
    fn from(outcome: model::CallOutcome) -> Self {
        match outcome {
            model::CallOutcome::Answered => CallOutcomeRecord::Answered,
            model::CallOutcome::Missed => CallOutcomeRecord::Missed,
            model::CallOutcome::Declined => CallOutcomeRecord::Declined,
        }
    }
}

impl From<CallOutcomeRecord> for model::CallOutcome {
    fn from(outcome: CallOutcomeRecord) -> Self {
        match outcome {
            CallOutcomeRecord::Answered => model::CallOutcome::Answered,
            CallOutcomeRecord::Missed => model::CallOutcome::Missed,
            CallOutcomeRecord::Declined => model::CallOutcome::Declined,
        }
    }
}

impl From<model::PaymentKind> for PaymentKindRecord {
    fn from(kind: model::PaymentKind) -> Self {
        match kind {
            model::PaymentKind::Payment => PaymentKindRecord::Payment,
            model::PaymentKind::ActivationRequest => PaymentKindRecord::ActivationRequest,
            model::PaymentKind::Activated => PaymentKindRecord::Activated,
        }
    }
}

impl From<PaymentKindRecord> for model::PaymentKind {
    fn from(kind: PaymentKindRecord) -> Self {
        match kind {
            PaymentKindRecord::Payment => model::PaymentKind::Payment,
            PaymentKindRecord::ActivationRequest => model::PaymentKind::ActivationRequest,
            PaymentKindRecord::Activated => model::PaymentKind::Activated,
        }
    }
}

impl From<model::MessageBody> for MessageContent {
    fn from(body: model::MessageBody) -> Self {
        match body {
            model::MessageBody::Text { text } => MessageContent::Text { text },
            model::MessageBody::Media { attachments, caption } => MessageContent::Media {
                attachments: attachments.into_iter().map(Into::into).collect(),
                caption,
            },
            body @ model::MessageBody::Ephemeral { .. } => {
                let can_open = body.can_open_ephemeral();
                let model::MessageBody::Ephemeral { video, view, media, views } = body else { unreachable!() };
                MessageContent::Ephemeral { video, view: view.into(), media: media.map(Into::into), views, can_open }
            }
            model::MessageBody::Notice { text } => MessageContent::Notice { text },
            model::MessageBody::Poll { question, options, multiple, ended } => MessageContent::Poll {
                question,
                options: options.into_iter().map(|text| PollOptionRecord { text, voters: Vec::new() }).collect(),
                multiple,
                ended,
            },
            model::MessageBody::Call { video, outcome } => MessageContent::Call { video, outcome: outcome.into() },
            model::MessageBody::Payment { kind, note } => MessageContent::Payment { kind: kind.into(), note },
            model::MessageBody::Event { kind, actor, people, value } => MessageContent::Event { kind: kind.into(), actor, people, value },
            model::MessageBody::Unsupported { description } => MessageContent::Unsupported { description },
        }
    }
}

impl From<MessageContent> for model::MessageBody {
    fn from(content: MessageContent) -> Self {
        match content {
            MessageContent::Text { text } => model::MessageBody::Text { text },
            MessageContent::Media { attachments, caption } => model::MessageBody::Media {
                attachments: attachments.into_iter().map(Into::into).collect(),
                caption,
            },
            MessageContent::Ephemeral { video, view, media, views, .. } => {
                model::MessageBody::Ephemeral { video, view: view.into(), media: media.map(Into::into), views }
            }
            MessageContent::Notice { text } => model::MessageBody::Notice { text },
            MessageContent::Poll { question, options, multiple, ended } => model::MessageBody::Poll {
                question,
                options: options.into_iter().map(|option| option.text).collect(),
                multiple,
                ended,
            },
            MessageContent::Call { video, outcome } => model::MessageBody::Call { video, outcome: outcome.into() },
            MessageContent::Payment { kind, note } => model::MessageBody::Payment { kind: kind.into(), note },
            MessageContent::Event { kind, actor, people, value } => model::MessageBody::Event { kind: kind.into(), actor, people, value },
            MessageContent::Unsupported { description } => model::MessageBody::Unsupported { description },
        }
    }
}

#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct MessageRecord {
    pub id: String,
    pub conversation: ConversationRef,
    pub remote_id: Option<String>,
    /// `None` for the account's own messages.
    pub sender_remote_id: Option<String>,
    pub sent_at_ms: i64,
    pub content: MessageContent,
    pub state: DeliveryState,
    /// The message this one answers, as far as it is stored here.
    pub reply_to: Option<ReplyRecord>,
    pub reactions: Vec<ReactionRecord>,
    /// When the message disappears, once its countdown runs.
    pub expires_at_ms: Option<i64>,
}

#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct ReplyRecord {
    pub remote_id: String,
    /// Whether the answered message is stored here; the other fields are empty when not.
    pub found: bool,
    /// `None` for the account's own messages.
    pub sender_remote_id: Option<String>,
    pub preview: String,
    pub kind: ContentKind,
}

#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct ReactionRecord {
    /// `None` for the account's own reaction.
    pub sender_remote_id: Option<String>,
    pub emoji: String,
}

impl From<model::Message> for MessageRecord {
    fn from(m: model::Message) -> Self {
        MessageRecord {
            id: m.id.0,
            conversation: (&m.conversation).into(),
            remote_id: m.remote_id,
            sender_remote_id: match m.sender {
                model::Sender::Me => None,
                model::Sender::Participant(id) => Some(id),
            },
            sent_at_ms: m.sent_at_ms,
            content: m.body.into(),
            state: m.state.into(),
            reply_to: m.reply_to.map(|remote_id| ReplyRecord {
                remote_id,
                found: false,
                sender_remote_id: None,
                preview: String::new(),
                kind: ContentKind::Other,
            }),
            reactions: m
                .reactions
                .into_iter()
                .map(|reaction| ReactionRecord {
                    sender_remote_id: match reaction.sender {
                        model::Sender::Me => None,
                        model::Sender::Participant(id) => Some(id),
                    },
                    emoji: reaction.emoji,
                })
                .collect(),
            expires_at_ms: None,
        }
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum)]
pub enum InboxFilterRecord {
    All,
    Service { service: ServiceKind },
}

impl From<InboxFilterRecord> for model::InboxFilter {
    fn from(filter: InboxFilterRecord) -> Self {
        match filter {
            InboxFilterRecord::All => model::InboxFilter::All,
            InboxFilterRecord::Service { service } => model::InboxFilter::Only(service.into()),
        }
    }
}

/// A conversation read by the platform from a store the core cannot reach (the Android SMS
/// provider).
#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct PlatformConversation {
    pub remote_id: String,
    pub kind: ConversationKind,
    pub title: Option<String>,
    pub participants: Vec<ParticipantRecord>,
    pub unread_count: u32,
    pub last_activity_ms: i64,
}

#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct PlatformMessage {
    /// Unique per account, such as `sms:42` or `mms:7`.
    pub remote_id: String,
    /// `None` for the account's own messages.
    pub sender_remote_id: Option<String>,
    pub sent_at_ms: i64,
    pub content: MessageContent,
    pub state: DeliveryState,
    /// Remote id of the message this one answers, when the platform store knows it.
    #[uniffi(default = None)]
    pub reply_to: Option<String>,
    #[uniffi(default = [])]
    pub reactions: Vec<ReactionRecord>,
}

/// A photo, video, GIF or voice message the person sends.
#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct OutgoingMedia {
    pub kind: ContentKind,
    pub mime_type: String,
    pub file_name: Option<String>,
    pub data: Vec<u8>,
    pub width: Option<u32>,
    pub height: Option<u32>,
    pub duration_ms: Option<u64>,
    /// Loudness of a voice message over time, from 0 to 1.
    pub waveform: Vec<f32>,
    /// Where the app can show it while it is being sent.
    pub local_uri: Option<String>,
}

/// What the core asks a platform transport to send.
#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct OutgoingRequest {
    pub message_id: String,
    pub conversation: ConversationRef,
    /// Participants' remote ids, such as phone numbers for SMS.
    pub recipients: Vec<String>,
    pub content: MessageContent,
    /// The bytes of the media to send, for a media message sent from Messenfeur.
    #[uniffi(default = None)]
    pub media: Option<Vec<u8>>,
}

/// Result a platform transport reports for an outgoing message.
#[derive(Debug, Clone, PartialEq, Eq, uniffi::Enum)]
pub enum OutgoingResult {
    /// The transport accepted it. `remote_id` is its id in the platform store, if any.
    Sent { remote_id: Option<String> },
    Delivered,
    Failed { reason: String },
}

#[derive(Debug, Clone, PartialEq, Eq, uniffi::Enum)]
pub enum CoreChange {
    Accounts,
    /// The inbox list changed: new conversation, new last message, unread count, flags.
    Inbox,
    /// Messages of this conversation changed.
    Conversation { reference: ConversationRef },
    /// A new message from someone else arrived in this conversation (for notifications).
    Incoming { reference: ConversationRef },
    /// Someone started or stopped typing in this conversation.
    Typing { reference: ConversationRef, participant: String, active: bool },
    /// Call signaling arrived: hand it to the calling engine at once.
    Call { signal: crate::CallSignalRecord },
    /// The message history of a newly linked Signal device is on its way.
    History { account_id: String, state: crate::HistoryStateRecord },
    /// How this conversation looks changed (theme, bubbles, wallpaper).
    Appearance { reference: ConversationRef },
    /// The list of spaces changed.
    Spaces,
}
