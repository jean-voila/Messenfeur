//! Signal for Messenfeur, through presage and libsignal-service (AGPL-3.0).
//!
//! Messenfeur can link itself as a new device of an existing account, as Signal Desktop and
//! Molly do, or register a phone number as its primary device. Each account keeps its own
//! presage store: a separate SQLCipher database holding the keys, sessions, contacts and
//! groups. Messages are translated into Messenfeur's model and stored by the core.

mod client;
mod history;
pub mod ids;
mod mapping;

pub use client::SignalClient;
pub use ids::{MessageKey, group_of_remote_id};
pub use mapping::{CallSignal, Local, RequestAnswer, Update, attachment_of, updates_from_content};

use std::sync::Arc;

/// Signal's protocol messages, for call signaling.
pub use presage::libsignal_service::proto;

/// Receives the account's events, in order, on its thread.
pub type EventHandler = Arc<dyn Fn(Event) + Send + Sync>;

#[derive(Debug, Clone, PartialEq, Eq, thiserror::Error)]
pub enum SignalError {
    /// The device is no longer linked, or the account needs to be set up again.
    #[error("{0}")]
    Auth(String),
    #[error("{0}")]
    Network(String),
    /// Signal needs a captcha before it sends a code.
    #[error("Signal asks to solve a captcha first")]
    CaptchaRequired,
    #[error("invalid {0}")]
    InvalidArgument(String),
    #[error("not found: {0}")]
    NotFound(String),
    #[error("cancelled")]
    Cancelled,
    /// The link code was not scanned before Signal closed its link connection: a new code is
    /// needed.
    #[error("the link code expired")]
    LinkExpired,
    #[error("{0}")]
    Other(String),
}

impl SignalError {
    pub(crate) fn from_presage<S: std::error::Error>(error: presage::Error<S>) -> SignalError {
        use presage::Error;
        use presage::libsignal_service::prelude::ServiceError;
        match error {
            Error::CaptchaRequired => SignalError::CaptchaRequired,
            // The link connection ended before a scan: Signal closes it after a few minutes.
            Error::NoProvisioningMessageReceived
            | Error::ProvisioningError(presage::libsignal_service::provisioning::ProvisioningError::MissingMessage) => {
                SignalError::LinkExpired
            }
            Error::NotYetRegisteredError | Error::RelinkNecessary => SignalError::Auth(error.to_string()),
            Error::ServiceError(ServiceError::Unauthorized) => SignalError::Auth("Signal no longer accepts this device".into()),
            Error::ServiceError(ref service) if matches!(service, ServiceError::WsError(_) | ServiceError::Timeout { .. }) => {
                SignalError::Network(error.to_string())
            }
            Error::Timeout(_) => SignalError::Network(error.to_string()),
            other => SignalError::Other(other.to_string()),
        }
    }

    /// Whether the person must act before the account works again.
    pub fn needs_attention(&self) -> bool {
        matches!(self, SignalError::Auth(_))
    }
}

/// The account behind a store.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct AccountInfo {
    pub aci: String,
    /// E.164 phone number.
    pub phone_number: String,
    pub device_id: u32,
    /// Profile name, when it could be read.
    pub name: Option<String>,
}

/// Someone on Signal.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Person {
    pub aci: String,
    pub name: Option<String>,
    pub phone_number: Option<String>,
    pub avatar_ref: Option<String>,
}

/// A conversation's title and members, as Signal knows them.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct ConversationInfo {
    pub remote_id: String,
    pub group: bool,
    pub title: Option<String>,
    /// The other members (the account itself is left out).
    pub participants: Vec<Person>,
    pub expire_secs: u32,
    /// Whether the account knows this person (a contact) or belongs to the group: otherwise
    /// a new conversation from them is a message request.
    pub known: bool,
}

/// Someone in a group, with their role.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct GroupMember {
    pub person: Person,
    pub admin: bool,
    /// Invited, not joined yet.
    pub pending: bool,
}

/// A group as its members see it, for its details screen.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct GroupDetails {
    pub title: String,
    pub description: Option<String>,
    /// Everyone, the account included, members first.
    pub members: Vec<GroupMember>,
    pub own_admin: bool,
    /// The account was invited and has not answered.
    pub invited: bool,
    /// Whether the account may change the title, picture, description and timer.
    pub can_edit: bool,
    /// Whether the account may add people.
    pub can_add: bool,
}

/// A change to a group, by the account.
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum GroupChange {
    Title(String),
    Description(String),
    Avatar(Option<Vec<u8>>),
    Add(Vec<String>),
    Remove(String),
    Admin(String, bool),
    Timer(u32),
    Leave,
    AcceptInvitation,
    DeclineInvitation,
}

/// A relay for calls (TURN), valid for a while.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct TurnRelay {
    pub urls: Vec<String>,
    pub username: String,
    pub password: String,
}

#[derive(Debug, Clone)]
pub enum Event {
    /// The message stream is open.
    Connected,
    /// The messages waiting on the server have all arrived.
    Synced,
    Disconnected,
    /// Signal refused the device: it was unlinked or the account moved.
    Ended { reason: String },
    Conversations(Vec<ConversationInfo>),
    /// Changes from the stream; `live` once the waiting messages are through.
    Updates { updates: Vec<Update>, live: bool },
    /// Something to write in the diagnostics report. Never contains message contents.
    Diagnostic(String),
    /// Where the transfer of the message history from the primary device stands.
    History(HistoryProgress),
}

/// A file to send.
#[derive(Debug, Clone)]
pub struct OutgoingAttachment {
    pub mime_type: String,
    pub file_name: Option<String>,
    pub data: Vec<u8>,
    pub width: Option<u32>,
    pub height: Option<u32>,
    pub voice: bool,
    pub gif: bool,
}

/// The message answered.
#[derive(Debug, Clone)]
pub struct Quote {
    pub target: MessageKey,
    pub text: Option<String>,
}

#[derive(Debug, Clone, Default)]
pub struct Outgoing {
    pub text: Option<String>,
    pub attachments: Vec<OutgoingAttachment>,
    pub quote: Option<Quote>,
    pub view_once: bool,
}

/// The message history a primary device sends to a newly linked one.
#[derive(Debug, Clone)]
pub enum HistoryProgress {
    /// Waiting for the phone to upload it.
    Waiting,
    Downloading,
    /// Conversations and messages read from the archive, in batches.
    Imported { conversations: Vec<ConversationInfo>, updates: Vec<Update> },
    Done { messages: u32 },
    /// The person chose to link without it, or asked to link again.
    Skipped,
    Failed(String),
}

#[cfg(test)]
mod error_tests {
    use super::SignalError;
    use presage::libsignal_service::provisioning::ProvisioningError;

    #[test]
    fn an_unscanned_link_reads_as_expired() {
        let ended = presage::Error::<std::io::Error>::ProvisioningError(ProvisioningError::MissingMessage);
        assert!(matches!(SignalError::from_presage(ended), SignalError::LinkExpired));
        let never = presage::Error::<std::io::Error>::NoProvisioningMessageReceived;
        assert!(matches!(SignalError::from_presage(never), SignalError::LinkExpired));
    }
}
